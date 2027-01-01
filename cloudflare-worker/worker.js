/**
 * Naqel Full Serverless Backend & GitHub Actions Bridge (Cloudflare Workers)
 * - 100% Free ($0/month), 0ms cold start, zero external dependencies
 * - Serves all Naqel Android App REST endpoints directly via Firestore REST API + Google Drive API
 * - Dispatches GitHub Actions (cloud-worker.yml) instantly for heavy >1 GB Telegram & yt-dlp transfers
 *
 * Required Cloudflare Worker Secrets / Variables:
 *   GITHUB_TOKEN                  - GitHub Fine-grained PAT (Actions: Read and write)
 *   GITHUB_REPO                   - Alssaedy50/TEL-DRIVE-BOT
 *   FIREBASE_SERVICE_ACCOUNT_JSON - Full Firebase Admin Service Account JSON
 *   GOOGLE_CLIENT_SECRET          - Google OAuth 2.0 Web Client Secret
 *   ADMIN_EMAIL                   - Admin Google email address
 *   TOKEN_ENCRYPTION_KEY          - Optional (must match GitHub Secret if set)
 */

const FIREBASE_PROJECT_ID = 'gen-lang-client-0262467357';
const FIRESTORE_DB_ID = 'ai-studio-543979cc-8458-41d6-9f80-b26823ad9a3e';
const FIREBASE_WEB_API_KEY = 'AIzaSyBw9mdRnIhEyzNBz3GXuCeu2wxqx628Les';
const DEFAULT_GOOGLE_CLIENT_ID =
  '660284763942-pr71lc0rrmv0o7hakbrclr7dk0uoc7en.apps.googleusercontent.com';
const DEFAULT_BOT_USERNAME = 'UMED_TD_bot';
const MAX_ALLOWED_MEMBERS = 50;

const DEFAULT_USER_SETTINGS = {
  defaultFolderId: null,
  defaultFolderName: 'ملفات تليجرام',
  defaultDestination: 'drive',
  defaultQuality: '720',
  autoCategorize: true,
  skipDuplicates: true,
};

let cachedSaToken = null;
let cachedSaTokenExp = 0;

function jsonResp(data, status = 200) {
  return new Response(JSON.stringify(data), {
    status,
    headers: {
      'Content-Type': 'application/json; charset=utf-8',
      'Access-Control-Allow-Origin': '*',
      'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE, OPTIONS',
      'Access-Control-Allow-Headers': 'Authorization, Content-Type, X-Trigger-Key',
    },
  });
}

function b64urlEncode(bytes) {
  let bin = '';
  const arr = bytes instanceof Uint8Array ? bytes : new Uint8Array(bytes);
  for (let i = 0; i < arr.length; i++) bin += String.fromCharCode(arr[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

function b64urlDecode(str) {
  const norm = str.replace(/-/g, '+').replace(/_/g, '/');
  const pad = norm.length % 4 === 0 ? '' : '='.repeat(4 - (norm.length % 4));
  const bin = atob(norm + pad);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}

// Byte-for-byte compatible with cloud-engine/src/crypto.ts (AES-256-GCM: [iv(12)|tag(16)|cipher])
async function getAesCryptoKey(env) {
  const secret = (env.TOKEN_ENCRYPTION_KEY || '').trim() || 'dev-only-insecure-fallback-change-me';
  const hash = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(secret));
  return crypto.subtle.importKey('raw', hash, { name: 'AES-GCM' }, false, ['encrypt', 'decrypt']);
}

async function encryptSecret(plainText, env) {
  const key = await getAesCryptoKey(env);
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const encBuf = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv, tagLength: 128 },
    key,
    new TextEncoder().encode(plainText)
  );
  const encBytes = new Uint8Array(encBuf);
  const cipher = encBytes.subarray(0, encBytes.length - 16);
  const tag = encBytes.subarray(encBytes.length - 16);
  const packed = new Uint8Array(12 + 16 + cipher.length);
  packed.set(iv, 0);
  packed.set(tag, 12);
  packed.set(cipher, 28);
  return b64urlEncode(packed);
}

async function decryptSecret(payload, env) {
  const raw = b64urlDecode(payload);
  if (raw.length < 28) throw new Error('INVALID_CIPHERTEXT');
  const iv = raw.subarray(0, 12);
  const tag = raw.subarray(12, 28);
  const data = raw.subarray(28);
  const combined = new Uint8Array(data.length + 16);
  combined.set(data, 0);
  combined.set(tag, data.length);
  const key = await getAesCryptoKey(env);
  const dec = await crypto.subtle.decrypt({ name: 'AES-GCM', iv, tagLength: 128 }, key, combined);
  return new TextDecoder().decode(dec);
}

function randomHex(byteLen = 12) {
  const arr = crypto.getRandomValues(new Uint8Array(byteLen));
  return Array.from(arr, (b) => b.toString(16).padStart(2, '0')).join('');
}

// Service Account JWT -> Google OAuth2 Access Token for Firestore REST API
function pemToArrayBuffer(pem) {
  const clean = pem
    .replace(/-----BEGIN PRIVATE KEY-----/g, '')
    .replace(/-----END PRIVATE KEY-----/g, '')
    .replace(/\s+/g, '');
  const bin = atob(clean);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out.buffer;
}

async function getServiceAccountToken(env) {
  const now = Math.floor(Date.now() / 1000);
  if (cachedSaToken && cachedSaTokenExp - 120 > now) return cachedSaToken;
  if (!env.FIREBASE_SERVICE_ACCOUNT_JSON) {
    throw new Error('FIREBASE_SERVICE_ACCOUNT_JSON غير مضبوط في إعدادات Cloudflare.');
  }
  const sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON);
  const header = b64urlEncode(new TextEncoder().encode(JSON.stringify({ alg: 'RS256', typ: 'JWT' })));
  const claim = b64urlEncode(
    new TextEncoder().encode(
      JSON.stringify({
        iss: sa.client_email,
        scope: 'https://www.googleapis.com/auth/datastore',
        aud: 'https://oauth2.googleapis.com/token',
        iat: now,
        exp: now + 3600,
      })
    )
  );
  const signingInput = `${header}.${claim}`;
  const key = await crypto.subtle.importKey(
    'pkcs8',
    pemToArrayBuffer(sa.private_key),
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' },
    false,
    ['sign']
  );
  const sig = await crypto.subtle.sign(
    'RSASSA-PKCS1-v1_5',
    key,
    new TextEncoder().encode(signingInput)
  );
  const jwt = `${signingInput}.${b64urlEncode(new Uint8Array(sig))}`;

  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion: jwt,
    }),
  });
  const data = await res.json();
  if (!res.ok || !data.access_token) {
    throw new Error('تعذّر مصادقة قاعدة البيانات.');
  }
  cachedSaToken = data.access_token;
  cachedSaTokenExp = now + Number(data.expires_in || 3600);
  return cachedSaToken;
}

async function createFirebaseCustomToken(uid, claims, env) {
  if (!env.FIREBASE_SERVICE_ACCOUNT_JSON) {
    throw new Error('FIREBASE_SERVICE_ACCOUNT_JSON غير مضبوط.');
  }
  const sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON);
  const now = Math.floor(Date.now() / 1000);
  const header = b64urlEncode(new TextEncoder().encode(JSON.stringify({ alg: 'RS256', typ: 'JWT' })));
  const payload = b64urlEncode(
    new TextEncoder().encode(
      JSON.stringify({
        iss: sa.client_email,
        sub: sa.client_email,
        aud: 'https://identitytoolkit.googleapis.com/google.identity.identitytoolkit.v1.IdentityToolkit',
        iat: now,
        exp: now + 3600,
        uid,
        claims: claims || {},
      })
    )
  );
  const signingInput = `${header}.${payload}`;
  const key = await crypto.subtle.importKey(
    'pkcs8',
    pemToArrayBuffer(sa.private_key),
    { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' },
    false,
    ['sign']
  );
  const sig = await crypto.subtle.sign(
    'RSASSA-PKCS1-v1_5',
    key,
    new TextEncoder().encode(signingInput)
  );
  return `${signingInput}.${b64urlEncode(new Uint8Array(sig))}`;
}

function authBridgeHtml(deepLink, titleAr, subtitleAr) {
  const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  return new Response(
    `<!doctype html><html lang="ar" dir="rtl"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>ناقل</title><style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#090d16;color:#f8fafc;font-family:system-ui,sans-serif;text-align:center;padding:24px}.card{max-width:360px;background:#111827;border:1px solid #1f2937;border-radius:20px;padding:28px 20px}h2{margin:0 0 8px;font-size:20px}p{margin:0 0 20px;color:#94a3b8;font-size:14px}a{display:inline-block;background:#3b82f6;color:#fff;text-decoration:none;padding:12px 24px;border-radius:12px;font-weight:700;font-size:15px}</style></head><body><div class="card"><h2>${esc(titleAr)}</h2><p>${esc(subtitleAr)}</p><a href="${esc(deepLink)}">العودة إلى تطبيق ناقل</a></div><script>setTimeout(function(){window.location.href=${JSON.stringify(deepLink)};},150);</script></body></html>`,
    { headers: { 'Content-Type': 'text/html; charset=utf-8' } }
  );
}

// Firestore REST value converters
function toFsVal(v) {
  if (v === null || v === undefined) return { nullValue: null };
  if (typeof v === 'boolean') return { booleanValue: v };
  if (typeof v === 'number') {
    return Number.isInteger(v) ? { integerValue: String(v) } : { doubleValue: v };
  }
  if (typeof v === 'string') return { stringValue: v };
  if (Array.isArray(v)) return { arrayValue: { values: v.map(toFsVal) } };
  if (typeof v === 'object') {
    const fields = {};
    for (const [k, val] of Object.entries(v)) {
      if (val !== undefined) fields[k] = toFsVal(val);
    }
    return { mapValue: { fields } };
  }
  return { stringValue: String(v) };
}

function fromFsVal(val) {
  if (!val || 'nullValue' in val) return null;
  if ('booleanValue' in val) return Boolean(val.booleanValue);
  if ('integerValue' in val) return Number(val.integerValue);
  if ('doubleValue' in val) return Number(val.doubleValue);
  if ('stringValue' in val) return String(val.stringValue);
  if ('arrayValue' in val) return (val.arrayValue.values || []).map(fromFsVal);
  if ('mapValue' in val) {
    const out = {};
    for (const [k, v] of Object.entries(val.mapValue.fields || {})) {
      out[k] = fromFsVal(v);
    }
    return out;
  }
  return null;
}

function fsBaseUrl(env) {
  const dbId = (env.FIRESTORE_DATABASE_ID || FIRESTORE_DB_ID).trim();
  return `https://firestore.googleapis.com/v1/projects/${FIREBASE_PROJECT_ID}/databases/${encodeURIComponent(dbId)}/documents`;
}

async function fsGet(env, docPath) {
  const token = await getServiceAccountToken(env);
  const res = await fetch(`${fsBaseUrl(env)}/${docPath}`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (res.status === 404) return null;
  if (!res.ok) throw new Error('تعذّر قراءة البيانات.');
  const doc = await res.json();
  return fromFsVal({ mapValue: { fields: doc.fields || {} } });
}

async function fsSet(env, docPath, obj, merge = true) {
  const token = await getServiceAccountToken(env);
  const fields = {};
  const maskParams = [];
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined) {
      fields[k] = toFsVal(v);
      if (merge) maskParams.push(`updateMask.fieldPaths=${encodeURIComponent(k)}`);
    }
  }
  const qs = merge && maskParams.length ? `?${maskParams.join('&')}` : '';
  const res = await fetch(`${fsBaseUrl(env)}/${docPath}${qs}`, {
    method: 'PATCH',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ fields }),
  });
  if (!res.ok) throw new Error('تعذّر حفظ البيانات.');
  return obj;
}

async function fsCreateIfAbsent(env, docPath, obj) {
  const token = await getServiceAccountToken(env);
  const fields = {};
  for (const [k, v] of Object.entries(obj)) {
    if (v !== undefined) fields[k] = toFsVal(v);
  }
  const res = await fetch(`${fsBaseUrl(env)}/${docPath}?currentDocument.exists=false`, {
    method: 'PATCH',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({ fields }),
  });
  if (res.ok) return true;
  if (res.status === 409 || res.status === 400) return false;
  throw new Error('تعذّر إنشاء سجل الدفعة.');
}

async function fsDelete(env, docPath) {
  const token = await getServiceAccountToken(env);
  await fetch(`${fsBaseUrl(env)}/${docPath}`, {
    method: 'DELETE',
    headers: { Authorization: `Bearer ${token}` },
  });
}

async function fsQueryJobsByUid(env, uid, limit = 40) {
  const token = await getServiceAccountToken(env);
  const dbId = (env.FIRESTORE_DATABASE_ID || FIRESTORE_DB_ID).trim();
  const queryUrl = `https://firestore.googleapis.com/v1/projects/${FIREBASE_PROJECT_ID}/databases/${encodeURIComponent(dbId)}/documents:runQuery`;
  const res = await fetch(queryUrl, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: 'jobs' }],
        where: {
          fieldFilter: {
            field: { fieldPath: 'uid' },
            op: 'EQUAL',
            value: { stringValue: String(uid) },
          },
        },
        limit: 100,
      },
    }),
  });
  if (!res.ok) return [];
  const rows = await res.json().catch(() => []);
  if (!Array.isArray(rows)) return [];
  const items = [];
  for (const r of rows) {
    if (r && r.document && r.document.fields) {
      const obj = fromFsVal({ mapValue: { fields: r.document.fields } });
      if (obj) {
        if (!obj.id) obj.id = String(r.document.name || '').split('/').pop() || '';
        items.push(obj);
      }
    }
  }
  items.sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));
  return items.slice(0, limit);
}

async function fsFindUserByTelegramChatId(env, chatId) {
  const token = await getServiceAccountToken(env);
  const dbId = (env.FIRESTORE_DATABASE_ID || FIRESTORE_DB_ID).trim();
  const queryUrl = `https://firestore.googleapis.com/v1/projects/${FIREBASE_PROJECT_ID}/databases/${encodeURIComponent(dbId)}/documents:runQuery`;
  const res = await fetch(queryUrl, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      structuredQuery: {
        from: [{ collectionId: 'users' }],
        where: {
          fieldFilter: {
            field: { fieldPath: 'telegramChatId' },
            op: 'EQUAL',
            value: { integerValue: String(chatId) },
          },
        },
        limit: 10,
      },
    }),
  });
  if (!res.ok) return null;
  const rows = await res.json().catch(() => []);
  const docs = Array.isArray(rows) ? rows.filter((r) => r && r.document && r.document.fields) : [];
  if (!docs.length) return null;
  const hit = docs.find((r) => {
    const docId = String(r.document.name || '').split('/').pop() || '';
    return !docId.startsWith('tg_');
  }) || docs[0];
  return fromFsVal({ mapValue: { fields: hit.document.fields } });
}

async function ingestTelegramUpdateInFirestore(update, env, overrideFolder = null) {
  const msg = update && update.message;
  if (!msg || !msg.chat || !msg.chat.id) return false;
  const chatId = Number(msg.chat.id);
  const text = String(msg.text || msg.caption || '').trim();
  // Let worker handle /start linking or callback_query directly
  if (text.startsWith('/start')) return false;

  const doc = msg.document || msg.video || msg.audio || msg.voice;
  const photo = Array.isArray(msg.photo) && msg.photo.length > 0 ? msg.photo[msg.photo.length - 1] : null;
  const urlMatch = !doc && !photo ? text.match(/https?:\/\/[^\s]+/i) : null;
  if (!doc && !photo && !urlMatch) return false;

  const user = (overrideFolder && overrideFolder.preloadedUser) || await fsFindUserByTelegramChatId(env, chatId);
  if (!user || !user.uid) return false;

  const settings = { ...DEFAULT_USER_SETTINGS, ...(user.settings || {}) };
  const now = Date.now();
  const msgKey = Number(msg.message_id || 0);
  const jobId = msgKey > 0 ? `tg_${chatId}_${msgKey}` : `job_${now}_${randomHex(4)}`;
  if (msgKey > 0 && !(overrideFolder && overrideFolder.skipExistingCheck)) {
    const existing = await fsGet(env, `jobs/${jobId}`).catch(() => null);
    if (existing && !existing.deleted && (existing.status === 'queued' || existing.status === 'running' || existing.status === 'completed')) {
      return false;
    }
  }

  if (doc || photo) {
    if (!user.driveLinked) return false;
    const fileName =
      (doc && doc.file_name) ||
      (msg.video
        ? `video_${msg.message_id}.mp4`
        : msg.audio || msg.voice
        ? `audio_${msg.message_id}.mp3`
        : photo
        ? `photo_${msg.message_id}.jpg`
        : `file_${msg.message_id}.bin`);
    const mimeType =
      (doc && doc.mime_type) ||
      (msg.video ? 'video/mp4' : msg.audio ? 'audio/mpeg' : photo ? 'image/jpeg' : 'application/octet-stream');
    const totalBytes = Number((doc && doc.file_size) || (photo && photo.file_size) || 0);
    const job = {
      id: jobId,
      uid: user.uid,
      source: 'telegram_file',
      destination: 'drive',
      lane: totalBytes > 50 * 1024 * 1024 ? 'heavy' : 'light',
      status: 'queued',
      fileName,
      mimeType,
      totalBytes,
      bytesTransferred: 0,
      speedBps: 0,
      queuePosition: 1,
      telegramChatId: chatId,
      telegramMessageId: Number(msg.message_id),
      telegramFileId: String((doc && doc.file_id) || (photo && photo.file_id) || '') || null,
      botStatusMessageId: (overrideFolder && overrideFolder.botStatusMessageId) ? Number(overrideFolder.botStatusMessageId) : null,
      mediaUrl: null,
      quality: settings.defaultQuality || '720',
      driveFolderId: (overrideFolder && overrideFolder.folderId !== undefined) ? overrideFolder.folderId : (settings.defaultFolderId || null),
      driveFolderName: (overrideFolder && overrideFolder.folderName) ? overrideFolder.folderName : (settings.defaultFolderName || 'ملفات تليجرام'),
      explicitFolder: Boolean(overrideFolder && overrideFolder.explicitFolder),
      driveResumableUri: null,
      driveFileId: null,
      driveWebViewLink: null,
      errorMessageAr: null,
      createdAt: now,
      updatedAt: now,
    };
    await fsSet(env, `jobs/${jobId}`, job, false);
    return true;
  }

  if (urlMatch) {
    const dest = settings.defaultDestination === 'telegram' ? 'telegram' : 'drive';
    if (dest === 'drive' && !user.driveLinked) return false;
    const job = {
      id: jobId,
      uid: user.uid,
      source: 'media_url',
      destination: dest,
      lane: 'heavy',
      status: 'queued',
      fileName: 'ملف وسائط.mp4',
      mimeType: 'video/mp4',
      totalBytes: 0,
      bytesTransferred: 0,
      speedBps: 0,
      queuePosition: 1,
      telegramChatId: chatId,
      telegramMessageId: Number(msg.message_id),
      telegramFileId: null,
      botStatusMessageId: (overrideFolder && overrideFolder.botStatusMessageId) ? Number(overrideFolder.botStatusMessageId) : null,
      mediaUrl: urlMatch[0],
      quality: settings.defaultQuality || '720',
      driveFolderId: (overrideFolder && overrideFolder.folderId !== undefined) ? overrideFolder.folderId : (settings.defaultFolderId || null),
      driveFolderName: (overrideFolder && overrideFolder.folderName) ? overrideFolder.folderName : (settings.defaultFolderName || 'ملفات تليجرام'),
      explicitFolder: Boolean(overrideFolder && overrideFolder.explicitFolder),
      driveResumableUri: null,
      driveFileId: null,
      driveWebViewLink: null,
      errorMessageAr: null,
      createdAt: now,
      updatedAt: now,
    };
    await fsSet(env, `jobs/${jobId}`, job, false);
    return true;
  }
  return false;
}

async function fsList(env, collectionName, pageSize = 100) {
  const token = await getServiceAccountToken(env);
  const res = await fetch(`${fsBaseUrl(env)}/${collectionName}?pageSize=${pageSize}`, {
    headers: { Authorization: `Bearer ${token}` },
  });
  if (res.status === 404) return [];
  if (!res.ok) return [];
  const data = await res.json();
  return (data.documents || []).map((doc) => ({
    _id: String(doc.name || '').split('/').pop() || '',
    ...fromFsVal({ mapValue: { fields: doc.fields || {} } }),
  }));
}

// Verify Firebase ID Token via Identity Toolkit REST API
async function verifyFirebaseUser(request, env) {
  const auth = request.headers.get('Authorization') || '';
  if (!auth.startsWith('Bearer ')) {
    return { error: jsonResp({ errorAr: 'يرجى تسجيل الدخول أولاً.' }, 401) };
  }
  const idToken = auth.slice(7).trim();
  const res = await fetch(
    `https://identitytoolkit.googleapis.com/v1/accounts:lookup?key=${FIREBASE_WEB_API_KEY}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ idToken }),
    }
  );
  const data = await res.json().catch(() => ({}));
  const fbUser = data.users && data.users[0];
  if (!res.ok || !fbUser || !fbUser.localId) {
    return { error: jsonResp({ errorAr: 'انتهت جلسة الدخول، يرجى إعادة تسجيل الدخول.' }, 401) };
  }

  const uidLookup = String(fbUser.localId);
  const existingDoc = await fsGet(env, `users/${uidLookup}`);
  const rawEmail = fbUser.email || (existingDoc && existingDoc.email) || '';
  if (!rawEmail) {
    return { error: jsonResp({ errorAr: 'انتهت جلسة الدخول، يرجى إعادة تسجيل الدخول.' }, 401) };
  }

  const email = String(rawEmail).trim().toLowerCase();
  const adminEmail = (env.ADMIN_EMAIL || '').trim().toLowerCase();
  const isAdmin = Boolean(adminEmail && email === adminEmail);

  if (!isAdmin) {
    const memberDoc = await fsGet(env, `allowed_members/${encodeURIComponent(email)}`);
    if (!memberDoc) {
      return {
        error: jsonResp(
          { errorAr: 'هذا الحساب غير مضاف في قائمة الأصدقاء المصرح لهم.' },
          403
        ),
      };
    }
  }

  const uid = String(fbUser.localId);
  const displayName = String(fbUser.displayName || email.split('@')[0]);
  let account = existingDoc;
  const now = Date.now();
  if (!account) {
    account = {
      uid,
      email,
      displayName,
      isAdmin,
      driveLinked: false,
      driveRefreshTokenEnc: null,
      driveAccessTokenEnc: null,
      driveAccessTokenExpiresAt: null,
      telegramChatId: null,
      telegramUsername: null,
      fcmToken: null,
      settings: { ...DEFAULT_USER_SETTINGS },
      createdAt: now,
      updatedAt: now,
    };
    await fsSet(env, `users/${uid}`, account, false);
  } else if (account.isAdmin !== isAdmin) {
    account.isAdmin = isAdmin;
    await fsSet(env, `users/${uid}`, { isAdmin, updatedAt: now }, true);
  }

  account.settings = { ...DEFAULT_USER_SETTINGS, ...(account.settings || {}) };
  return { user: account };
}

async function getValidDriveAccessToken(user, env) {
  if (!user.driveLinked || !user.driveRefreshTokenEnc) {
    throw new Error('يرجى ربط حساب درايف من الإعدادات أولاً.');
  }
  const now = Date.now();
  if (
    user.driveAccessTokenEnc &&
    user.driveAccessTokenExpiresAt &&
    user.driveAccessTokenExpiresAt - 120000 > now
  ) {
    try {
      return await decryptSecret(user.driveAccessTokenEnc, env);
    } catch {
      // Refresh below
    }
  }

  const refreshToken = await decryptSecret(user.driveRefreshTokenEnc, env);
  const clientId = (env.GOOGLE_CLIENT_ID || DEFAULT_GOOGLE_CLIENT_ID).trim();
  const clientSecret = (env.GOOGLE_CLIENT_SECRET || '').trim();
  if (!clientSecret) {
    throw new Error('إعداد GOOGLE_CLIENT_SECRET غير مكتمل في Cloudflare.');
  }

  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({
      client_id: clientId,
      client_secret: clientSecret,
      refresh_token: refreshToken,
      grant_type: 'refresh_token',
    }),
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || !data.access_token) {
    throw new Error('انتهت صلاحية ربط درايف، يرجى إعادة ربطه من الإعدادات.');
  }

  const expiresAt = now + Number(data.expires_in || 3600) * 1000;
  await fsSet(
    env,
    `users/${user.uid}`,
    {
      driveAccessTokenEnc: await encryptSecret(data.access_token, env),
      driveAccessTokenExpiresAt: expiresAt,
      updatedAt: now,
    },
    true
  );
  return data.access_token;
}

async function dispatchCloudWorker(env, inputs) {
  const repo = env.GITHUB_REPO || 'Alssaedy50/TEL-DRIVE-BOT';
  const apiUrl =
    'https://' +
    'api.github.com/repos/' +
    repo +
    '/actions/workflows/cloud-worker.yml/dispatches';
  const payload = JSON.stringify({ ref: 'main', inputs: inputs || { max_minutes: '40' } });
  let lastStatus = 0;
  for (let attempt = 0; attempt < 2; attempt++) {
    try {
      const res = await fetch(apiUrl, {
        method: 'POST',
        headers: {
          Authorization: 'Bearer ' + env.GITHUB_TOKEN,
          Accept: 'application/vnd.github+json',
          'User-Agent': 'naqel-cloudflare-bridge',
          'Content-Type': 'application/json',
        },
        body: payload,
      });
      lastStatus = res.status;
      if (res.ok || res.status === 204) {
        fsSet(env, 'runtime/worker_state', { lastWorkerDispatchAt: Date.now(), lastStatus }, true).catch(() => {});
        return { ok: true, status: res.status };
      }
    } catch {
      lastStatus = 0;
    }
    if (attempt === 0) {
      await new Promise((r) => setTimeout(r, 350));
    }
  }
  return { ok: false, status: lastStatus };
}

function detectPlatformAr(urlStr) {
  const low = String(urlStr || '').toLowerCase();
  if (low.includes('youtube.com') || low.includes('youtu.be')) return 'يوتيوب';
  if (low.includes('tiktok.com')) return 'تيك توك';
  if (low.includes('instagram.com') || low.includes('instagr.am')) return 'إنستغرام';
  if (low.includes('facebook.com') || low.includes('fb.watch') || low.includes('fb.com')) return 'فيسبوك';
  if (low.includes('x.com') || low.includes('twitter.com')) return 'إكس';
  if (low.includes('vimeo.com')) return 'فيميو';
  if (low.includes('dailymotion.com') || low.includes('dai.ly')) return 'ديلي موشن';
  if (low.includes('soundcloud.com')) return 'ساوند كلاود';
  if (low.includes('reddit.com') || low.includes('redd.it')) return 'ريديت';
  if (low.includes('pinterest.com') || low.includes('pin.it')) return 'بنترست';
  if (low.includes('twitch.tv')) return 'تويتش';
  if (low.includes('snapchat.com')) return 'سناب شات';
  if (low.includes('threads.net')) return 'ثريدز';
  return 'رابط وسائط';
}

function decodeHtmlEntities(str) {
  return String(str || '')
    .replace(/&amp;/g, '&')
    .replace(/&quot;/g, '"')
    .replace(/&#039;|&#39;|&apos;/g, "'")
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&#x([0-9a-fA-F]+);/g, (_, h) => String.fromCodePoint(parseInt(h, 16)))
    .replace(/&#(\d+);/g, (_, d) => String.fromCodePoint(parseInt(d, 10)))
    .trim();
}

function extractMetaTag(html, key) {
  const re1 = new RegExp(`<meta[^>]+(?:property|name)=["']${key}["'][^>]+content=["']([^"']+)["']`, 'i');
  const re2 = new RegExp(`<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']${key}["']`, 'i');
  const m = html.match(re1) || html.match(re2);
  return m ? decodeHtmlEntities(m[1]) : '';
}

function cleanSocialTitle(raw) {
  let t = String(raw || '').trim();
  // Strip Facebook/Instagram leading stats like "٥٠ ألف مشاهدة • ١٣٣ تفاعلاً | " or "60K views · 956 reactions | "
  t = t.replace(/^[^|]{0,90}(?:views|reactions|likes|comments|مشاهدة|تفاعلاً|تفاعل|إعجاب)[^|]*\|\s*/i, '');
  t = t.replace(/\s*\|\s*Facebook.*$/i, '').replace(/\s*-\s*Facebook.*$/i, '').trim();
  return t;
}


async function decryptWithSaKey(payload, env) {
  const sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON);
  const keyBytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(String(sa.private_key || '')));
  const key = await crypto.subtle.importKey('raw', keyBytes, { name: 'AES-GCM' }, false, ['decrypt']);
  const raw = b64urlDecode(payload);
  if (raw.length < 28) throw new Error('INVALID_CIPHERTEXT');
  const iv = raw.subarray(0, 12);
  const tag = raw.subarray(12, 28);
  const data = raw.subarray(28);
  const combined = new Uint8Array(data.length + 16);
  combined.set(data, 0);
  combined.set(tag, data.length);
  const dec = await crypto.subtle.decrypt({ name: 'AES-GCM', iv, tagLength: 128 }, key, combined);
  return new TextDecoder().decode(dec);
}

async function getBotToken(env) {
  if (env.TELEGRAM_BOT_TOKEN && String(env.TELEGRAM_BOT_TOKEN).trim()) {
    return String(env.TELEGRAM_BOT_TOKEN).trim();
  }
  try {
    const cfg = await fsGet(env, 'config/bot_runtime');
    if (cfg && cfg.botTokenSaEnc) {
      try {
        const dec = await decryptWithSaKey(cfg.botTokenSaEnc, env);
        if (dec) return dec.trim();
      } catch {}
    }
    if (cfg && cfg.botTokenEnc) {
      const dec = await decryptSecret(cfg.botTokenEnc, env);
      if (dec) return dec.trim();
    }
  } catch {}
  return '';
}

async function tgApi(botToken, method, payload) {
  const res = await fetch(`https://api.telegram.org/bot${botToken}/${method}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  });
  return res.json().catch(() => ({}));
}

function buildEdgeSettingsView(user, origin, chatId, username) {
  const s = user.settings || DEFAULT_USER_SETTINGS;
  const uParam = username ? `&tg_user=${encodeURIComponent(username)}` : '';
  const linkUrl = `${origin}/auth/google/start?tg_chat=${chatId}${uParam}`;
  const askFolder = s.askFolderOnTelegram !== false;
  const text = [
    'الإعدادات الحالية:',
    `حساب درايف: ${user.driveEmail || user.email || 'غير محدد'}`,
    `جوجل درايف: ${user.driveLinked ? 'مربوط' : 'غير مربوط'}`,
    `المجلد الافتراضي: ${s.defaultFolderName || 'ملفات تليجرام'}`,
    `السؤال عن المجلد قبل الحفظ: ${askFolder ? 'مفعّل' : 'متوقف'}`,
    `الترتيب التلقائي: ${s.autoCategorize ? 'مفعّل' : 'متوقف'}`,
    `تجنب التكرار: ${s.skipDuplicates ? 'مفعّل' : 'متوقف'}`,
  ].join('\n');
  const reply_markup = {
    inline_keyboard: [
      [
        { text: askFolder ? 'إيقاف سؤال المجلد' : 'تفعيل سؤال المجلد', callback_data: 'toggle_ask_folder' },
      ],
      [
        { text: s.autoCategorize ? 'إيقاف الترتيب التلقائي' : 'تفعيل الترتيب التلقائي', callback_data: 'toggle_auto' },
        { text: s.skipDuplicates ? 'إيقاف تجنب التكرار' : 'تفعيل تجنب التكرار', callback_data: 'toggle_dup' },
      ],
      [{ text: 'اختيار مجلد الحفظ في درايف', callback_data: 'pick_folder' }],
      [{ text: 'تغيير حساب جوجل ودرايف', url: linkUrl }],
    ],
  };
  return { text, reply_markup };
}

function extractImageMetaFromUpdate(update) {
  const msg = update && update.message;
  if (!msg) return null;
  const photo = Array.isArray(msg.photo) && msg.photo.length > 0 ? msg.photo[msg.photo.length - 1] : null;
  if (photo && photo.file_id) {
    return {
      telegramFileId: String(photo.file_id),
      telegramMessageId: Number(msg.message_id || 0),
      fileName: `photo_${msg.message_id || Date.now()}.jpg`,
      mimeType: 'image/jpeg',
      fileSize: Number(photo.file_size || 0),
    };
  }
  const doc = msg.document;
  if (doc && doc.file_id) {
    const mime = String(doc.mime_type || '').toLowerCase();
    const fname = String(doc.file_name || '');
    const isImg = mime.startsWith('image/') || /\.(jpe?g|png|webp|gif|tiff?|bmp)$/i.test(fname);
    if (isImg) {
      return {
        telegramFileId: String(doc.file_id),
        telegramMessageId: Number(msg.message_id || 0),
        fileName: fname || `image_${msg.message_id || Date.now()}.jpg`,
        mimeType: mime || 'image/jpeg',
        fileSize: Number(doc.file_size || 0),
      };
    }
  }
  return null;
}

function buildTgBatchPickerView(items, folders, stack, user, shortId, page = 0, mergeMode = 'none') {
  const sorted = [...(Array.isArray(items) ? items : [])].sort(
    (a, b) => Number(a.messageId || a.createdAt || 0) - Number(b.messageId || b.createdAt || 0)
  );
  const count = sorted.length;
  const imageCount = sorted.filter((it) => Boolean(extractImageMetaFromUpdate(it.update))).length;
  const effectiveMerge = imageCount >= 2 && (mergeMode === 'pdf' || mergeMode === 'zip') ? mergeMode : 'none';
  const current = Array.isArray(stack) && stack.length > 0 ? stack[stack.length - 1] : null;
  const pathLabel = Array.isArray(stack) && stack.length > 0 ? stack.map((x) => x.name).join(' / ') : 'درايف';
  const defName = user.settings?.defaultFolderName || 'ملفات تليجرام';

  const rows = [];
  if (current) {
    const saveHereText = effectiveMerge === 'pdf'
      ? `✅ دمج وحفظ PDF هنا (${current.name.slice(0, 18)})`
      : effectiveMerge === 'zip'
      ? `✅ دمج وحفظ ZIP هنا (${current.name.slice(0, 18)})`
      : count > 1
      ? `✅ حفظ الكل هنا (${current.name.slice(0, 22)})`
      : `✅ حفظ هنا (${current.name.slice(0, 26)})`;
    rows.push([{ text: saveHereText, callback_data: `tgpick:${shortId}:cur` }]);
  } else {
    const defText = effectiveMerge === 'pdf'
      ? `⭐ دمج PDF في الافتراضي (${defName.slice(0, 16)})`
      : effectiveMerge === 'zip'
      ? `⭐ دمج ZIP في الافتراضي (${defName.slice(0, 16)})`
      : count > 1
      ? `⭐ الافتراضي للكل (${defName.slice(0, 22)})`
      : `⭐ الافتراضي (${defName.slice(0, 26)})`;
    rows.push([{ text: defText, callback_data: `tgpick:${shortId}:default` }]);
  }

  if (imageCount >= 2) {
    if (effectiveMerge === 'pdf') {
      rows.push([
        { text: '✅ PDF مفعّل (إلغاء الدمج)', callback_data: `tgmode:${shortId}:none` },
        { text: '📦 تبديل إلى ZIP', callback_data: `tgmode:${shortId}:zip` },
      ]);
    } else if (effectiveMerge === 'zip') {
      rows.push([
        { text: '📄 تبديل إلى PDF', callback_data: `tgmode:${shortId}:pdf` },
        { text: '✅ ZIP مفعّل (إلغاء الدمج)', callback_data: `tgmode:${shortId}:none` },
      ]);
    } else {
      rows.push([
        { text: '📄 دمج في PDF (دقة أصلية)', callback_data: `tgmode:${shortId}:pdf` },
        { text: '📦 دمج في ZIP', callback_data: `tgmode:${shortId}:zip` },
      ]);
    }
  }

  const list = Array.isArray(folders) ? folders : [];
  const perPage = 10;
  const totalPages = Math.max(1, Math.ceil(list.length / perPage));
  const safePage = Math.max(0, Math.min(Number(page || 0), totalPages - 1));
  const startIdx = safePage * perPage;
  const endIdx = Math.min(list.length, startIdx + perPage);
  for (let i = startIdx; i < endIdx; i++) {
    rows.push([
      { text: `✅ ${String(list[i].name || '').slice(0, 20)}`, callback_data: `tgpick:${shortId}:i${i}` },
      { text: '📂 فتح', callback_data: `tgdir:${shortId}:i${i}` },
    ]);
  }

  if (totalPages > 1) {
    const navRow = [];
    if (safePage > 0) {
      navRow.push({ text: '◀️ السابق', callback_data: `tgdir:${shortId}:p${safePage - 1}` });
    }
    navRow.push({ text: `صفحة ${safePage + 1}/${totalPages}`, callback_data: `tgdir:${shortId}:p${safePage}` });
    if (safePage < totalPages - 1) {
      navRow.push({ text: 'التالي ▶️', callback_data: `tgdir:${shortId}:p${safePage + 1}` });
    }
    rows.push(navRow);
  }

  rows.push([{ text: '➕ إنشاء مجلد جديد (أو تسلسل)', callback_data: `tgmkdir:${shortId}` }]);

  const footer = [];
  if (Array.isArray(stack) && stack.length > 0) {
    footer.push({ text: '⬅️ رجوع', callback_data: `tgdir:${shortId}:up` });
  }
  footer.push({ text: count > 1 ? '✖ إلغاء الكل' : '✖ إلغاء', callback_data: `tgpick:${shortId}:cancel` });
  rows.push(footer);

  const lines = [];
  if (Array.isArray(stack) && stack.length > 0) {
    lines.push(`المسار: ${pathLabel}`);
  }
  if (count <= 1) {
    const singleLabel = String(sorted[0]?.label || 'الملف').slice(0, 48);
    lines.push(`اختر المجلد لحفظ (${singleLabel}):`);
  } else {
    lines.push(`تم استلام ${count} ملفات — اختر مجلداً واحداً لحفظها جميعاً:`);
    const preview = sorted.slice(0, 4);
    for (const it of preview) {
      lines.push(`• ${String(it.label || 'ملف').slice(0, 42)}`);
    }
    if (count > 4) {
      lines.push(`… و ${count - 4} ملفات أخرى`);
    }
  }
  if (effectiveMerge === 'pdf') {
    lines.push(`📄 وضع الحفظ: دمج ${imageCount} صورة في ملف PDF واحد (بالدقة والمقاسات الأصلية).`);
  } else if (effectiveMerge === 'zip') {
    lines.push(`📦 وضع الحفظ: تجميع ${imageCount} صورة في ملف ZIP خام بدون ضغط.`);
  }
  if (Array.isArray(stack) && stack.length > 0) {
    lines.push('اختر مجلداً للحفظ أو اضغط 📂 لتصفح المجلدات الفرعية:');
  }

  return {
    text: lines.join('\n'),
    reply_markup: { inline_keyboard: rows },
  };
}

async function handleTelegramInteractiveOnEdge(update, env, origin) {
  const botToken = await getBotToken(env);
  if (!botToken) return false;

  if (update.callback_query) {
    const cq = update.callback_query;
    const data = String(cq.data || '');
    const chatId = Number(cq.message?.chat?.id || 0);
    const msgId = Number(cq.message?.message_id || 0);
    await tgApi(botToken, 'answerCallbackQuery', { callback_query_id: cq.id }).catch(() => {});
    if (!chatId) return true;

    const user = await fsFindUserByTelegramChatId(env, chatId);
    if (!user) return true;

    if (data === 'toggle_auto' || data === 'toggle_dup' || data === 'toggle_ask_folder') {
      const s = user.settings || DEFAULT_USER_SETTINGS;
      const curAsk = s.askFolderOnTelegram !== false;
      const nextSettings = {
        ...s,
        autoCategorize: data === 'toggle_auto' ? !s.autoCategorize : Boolean(s.autoCategorize),
        skipDuplicates: data === 'toggle_dup' ? !s.skipDuplicates : Boolean(s.skipDuplicates),
        askFolderOnTelegram: data === 'toggle_ask_folder' ? !curAsk : curAsk,
      };
      await fsSet(env, `users/${user.uid}`, { settings: nextSettings, updatedAt: Date.now() }, true);
      user.settings = nextSettings;
      const view = buildEdgeSettingsView(user, origin, chatId, cq.from?.username || user.telegramUsername);
      await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
        chat_id: chatId,
        ...(msgId ? { message_id: msgId } : {}),
        text: view.text,
        reply_markup: view.reply_markup,
      });
      return true;
    }

    if (data === 'pick_folder') {
      if (!user.driveLinked) {
        await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'اربط حساب جوجل درايف أولاً.' });
        return true;
      }
      try {
        const accessToken = await getValidDriveAccessToken(user, env);
        const q = encodeURIComponent("'root' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false");
        const r = await fetch(
          `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name)&orderBy=modifiedTime%20desc&pageSize=50`,
          { headers: { Authorization: `Bearer ${accessToken}` } }
        );
        const d = await r.json().catch(() => ({}));
        const folders = Array.isArray(d.files) ? d.files : [];
        if (folders.length === 0) {
          await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'لا توجد مجلدات في درايف بعد. أنشئ مجلداً من التطبيق أولاً.' });
        } else {
          const rows = folders.map((f) => [
            {
              text: ((user.settings?.defaultFolderId === f.id) ? '✅ ' : '📁 ') + String(f.name || '').slice(0, 32),
              callback_data: `set_folder_${f.id}`,
            },
          ]);
          await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
            chat_id: chatId,
            ...(msgId ? { message_id: msgId } : {}),
            text: 'اختر المجلد الذي تُحفظ فيه الملفات المحوّلة من تليجرام:',
            reply_markup: { inline_keyboard: rows },
          });
        }
      } catch {
        await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'تعذّر جلب مجلدات درايف حالياً.' });
      }
      return true;
    }

    if (data.startsWith('set_folder_')) {
      const folderId = data.slice('set_folder_'.length);
      let folderName = user.settings?.defaultFolderName || 'ملفات تليجرام';
      try {
        const accessToken = await getValidDriveAccessToken(user, env);
        const r = await fetch(`https://www.googleapis.com/drive/v3/files/${encodeURIComponent(folderId)}?fields=name`, {
          headers: { Authorization: `Bearer ${accessToken}` },
        });
        const meta = await r.json().catch(() => ({}));
        if (meta.name) folderName = String(meta.name);
      } catch {}
      const nextSettings = {
        ...(user.settings || DEFAULT_USER_SETTINGS),
        defaultFolderId: folderId,
        defaultFolderName: folderName,
      };
      await fsSet(env, `users/${user.uid}`, { settings: nextSettings, updatedAt: Date.now() }, true);
      user.settings = nextSettings;
      const view = buildEdgeSettingsView(user, origin, chatId, cq.from?.username || user.telegramUsername);
      await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
        chat_id: chatId,
        ...(msgId ? { message_id: msgId } : {}),
        text: `تم تعيين المجلد: ${folderName}\n\n${view.text}`,
        reply_markup: view.reply_markup,
      });
      return true;
    }

    if (data === 'tgpin:15' || data === 'tgpin:off') {
      const stickyPath = `tg_sticky_folder/${chatId}`;
      if (data === 'tgpin:off') {
        await fsDelete(env, stickyPath).catch(() => {});
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: '🔓 تم إلغاء تثبيت المجلد. سيعود البوت لسؤالك عن مكان الحفظ مع الدفعة القادمة.',
        });
        return true;
      }
      const last = await fsGet(env, `tg_last_folder/${chatId}`).catch(() => null);
      if (!last || !last.folderName) {
        await tgApi(botToken, 'answerCallbackQuery', { callback_query_id: cq.id, text: 'اختر مجلداً أولاً لتثبيته.' });
        return true;
      }
      const nowPin = Date.now();
      const expiresAt = nowPin + 15 * 60 * 1000;
      await fsSet(env, stickyPath, {
        uid: user.uid,
        chatId,
        folderId: last.folderId || null,
        folderName: last.folderName,
        explicitFolder: last.explicitFolder !== false,
        pinnedAt: nowPin,
        expiresAt,
        lastDispatchedAt: nowPin,
        statusMessageId: msgId || 0,
        statusCount: 0,
      }, false);
      await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
        chat_id: chatId,
        ...(msgId ? { message_id: msgId } : {}),
        text: `📌 تم تثبيت المجلد: ${last.folderName} لمدة 15 دقيقة.\nأي ملفات أو روابط تحوّلها الآن ستُنقل تلقائياً إلى هذا المجلد بدون سؤال.`,
        reply_markup: {
          inline_keyboard: [[{ text: '🔓 إلغاء التثبيت الآن', callback_data: 'tgpin:off' }]],
        },
      });
      return true;
    }

    if (data.startsWith('tgdir:')) {
      const parts = data.split(':');
      const shortId = parts[1] || '';
      const action = parts[2] || '';
      const pending = shortId ? await fsGet(env, `pending_tg_uploads/${shortId}`) : null;
      const batchItems = shortId ? await fsList(env, `pending_tg_batches/${shortId}/items`, 100) : [];
      if (!pending || (!pending.update && batchItems.length === 0)) {
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: 'انتهت صلاحية هذا الطلب، أعد إرسال الملف أو الرابط.',
        });
        return true;
      }
      const stack = Array.isArray(pending.stack) ? [...pending.stack] : [];
      if (action.startsWith('p')) {
        const nextPage = Math.max(0, Number(action.slice(1)) || 0);
        const folders = Array.isArray(pending.folders) ? pending.folders : [];
        const effectiveItems = batchItems.length > 0
          ? batchItems
          : [{ messageId: 0, label: pending.label || 'الملف', update: pending.update }];
        const view = buildTgBatchPickerView(effectiveItems, folders, stack, user, shortId, nextPage, pending.mergeMode || 'none');
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: view.text,
          reply_markup: view.reply_markup,
        });
        return true;
      }
      if (action === 'up') {
        if (stack.length > 0) stack.pop();
      } else if (action.startsWith('i')) {
        const idx = Number(action.slice(1));
        const list = Array.isArray(pending.folders) ? pending.folders : [];
        if (Number.isInteger(idx) && list[idx]) {
          stack.push({ id: list[idx].id, name: list[idx].name });
        }
      }
      const current = stack.length > 0 ? stack[stack.length - 1] : null;
      const parentId = current ? current.id : 'root';
      try {
        const accessToken = await getValidDriveAccessToken(user, env);
        const safeParent = String(parentId).replace(/'/g, '');
        const q = encodeURIComponent(`'${safeParent}' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false`);
        const r = await fetch(
          `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name)&orderBy=modifiedTime%20desc&pageSize=50`,
          { headers: { Authorization: `Bearer ${accessToken}` } }
        );
        const d = await r.json().catch(() => ({}));
        const folders = (Array.isArray(d.files) ? d.files : []).map((f) => ({ id: String(f.id), name: String(f.name || '') }));
        const newExpires = Date.now() + 2 * 60 * 60 * 1000;
        await fsSet(env, `pending_tg_uploads/${shortId}`, {
          ...pending,
          folders,
          stack,
          expiresAt: newExpires,
        }, false);
        const activeNow = await fsGet(env, `pending_tg_active/${chatId}`).catch(() => null);
        if (activeNow && activeNow.batchId === shortId) {
          await fsSet(env, `pending_tg_active/${chatId}`, {
            folders,
            stack,
            updatedAt: Date.now(),
            expiresAt: newExpires,
          }, true).catch(() => {});
        }
        const effectiveItems = batchItems.length > 0
          ? batchItems
          : [{ messageId: 0, label: pending.label || 'الملف', update: pending.update }];
        const view = buildTgBatchPickerView(effectiveItems, folders, stack, user, shortId, 0, pending.mergeMode || 'none');
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: view.text,
          reply_markup: view.reply_markup,
        });
      } catch {
        await tgApi(botToken, 'answerCallbackQuery', { callback_query_id: cq.id, text: 'تعذّر قراءة المجلدات الفرعية.' });
      }
      return true;
    }

    if (data.startsWith('tgmode:')) {
      const parts = data.split(':');
      const shortId = parts[1] || '';
      const nextMode = parts[2] === 'pdf' || parts[2] === 'zip' ? parts[2] : 'none';
      const pending = shortId ? await fsGet(env, `pending_tg_uploads/${shortId}`) : null;
      const batchItems = shortId ? await fsList(env, `pending_tg_batches/${shortId}/items`, 100) : [];
      if (!pending || (!pending.update && batchItems.length === 0)) {
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: 'انتهت صلاحية هذا الطلب، أعد إرسال الملف أو الرابط.',
        });
        return true;
      }
      const newExpires = Date.now() + 2 * 60 * 60 * 1000;
      await Promise.all([
        fsSet(env, `pending_tg_uploads/${shortId}`, { mergeMode: nextMode, expiresAt: newExpires }, true).catch(() => {}),
        fsSet(env, `pending_tg_active/${chatId}`, { mergeMode: nextMode, updatedAt: Date.now(), expiresAt: newExpires }, true).catch(() => {}),
      ]);
      const effectiveItems = batchItems.length > 0
        ? batchItems
        : [{ messageId: 0, label: pending.label || 'الملف', update: pending.update }];
      const folders = Array.isArray(pending.folders) ? pending.folders : [];
      const stack = Array.isArray(pending.stack) ? pending.stack : [];
      const view = buildTgBatchPickerView(effectiveItems, folders, stack, user, shortId, 0, nextMode);
      await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
        chat_id: chatId,
        ...(msgId ? { message_id: msgId } : {}),
        text: view.text,
        reply_markup: view.reply_markup,
      });
      return true;
    }

    if (data.startsWith('tgmkdir_cancel:')) {
      await fsDelete(env, `tg_await_mkdir/${chatId}`).catch(() => {});
      await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
        chat_id: chatId,
        ...(msgId ? { message_id: msgId } : {}),
        text: 'تم إلغاء إنشاء المجلد. يمكنك متابعة الاختيار من القائمة أعلاه.',
      });
      return true;
    }

    if (data.startsWith('tgmkdir:')) {
      const shortId = data.split(':')[1] || '';
      const pending = shortId ? await fsGet(env, `pending_tg_uploads/${shortId}`) : null;
      if (!pending) {
        await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'انتهت صلاحية هذا الطلب، أعد إرسال الملف أو الرابط.' });
        return true;
      }
      const stack = Array.isArray(pending.stack) ? pending.stack : [];
      const current = stack.length > 0 ? stack[stack.length - 1] : null;
      const pathLabel = stack.length > 0 ? stack.map((x) => x.name).join(' / ') : 'درايف (الرئيسية)';
      await fsSet(env, `tg_await_mkdir/${chatId}`, {
        uid: user.uid,
        chatId,
        batchId: shortId,
        parentId: current ? current.id : 'root',
        stack,
        pickerMessageId: msgId || Number(pending.pickerMessageId || 0),
        expiresAt: Date.now() + 10 * 60 * 1000,
      }, false);
      await tgApi(botToken, 'sendMessage', {
        chat_id: chatId,
        text: `📁 أرسل اسم المجلد الجديد لإنشائه داخل (${pathLabel}):\n\nيمكنك إنشاء تسلسل مجلدات دفعة واحدة باستخدام / مثل:\nAnatomy / Heart / Valves`,
        reply_markup: {
          inline_keyboard: [[{ text: '✖ إلغاء', callback_data: `tgmkdir_cancel:${shortId}` }]],
        },
      });
      return true;
    }

    if (data.startsWith('tgpick:')) {
      const parts = data.split(':');
      const shortId = parts[1] || '';
      const choice = parts[2] || '';
      const pending = shortId ? await fsGet(env, `pending_tg_uploads/${shortId}`) : null;
      const batchItems = shortId ? await fsList(env, `pending_tg_batches/${shortId}/items`, 100) : [];
      if (!pending || (!pending.update && batchItems.length === 0)) {
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: 'انتهت صلاحية هذا الطلب، أعد إرسال الملف أو الرابط.',
        });
        return true;
      }

      // Close active chat batch pointer immediately so subsequent forwards start a clean new batch
      const activeNow = await fsGet(env, `pending_tg_active/${chatId}`).catch(() => null);
      if (activeNow && activeNow.batchId === shortId) {
        await fsDelete(env, `pending_tg_active/${chatId}`).catch(() => {});
      }

      const itemsToProcess = batchItems.length > 0
        ? [...batchItems].sort((a, b) => Number(a.messageId || a.createdAt || 0) - Number(b.messageId || b.createdAt || 0))
        : [{ _id: '', messageId: 0, label: pending.label || 'الملف', update: pending.update }];

      const cleanupBatch = async () => {
        await fsDelete(env, `pending_tg_uploads/${shortId}`).catch(() => {});
        const delChunkSize = 15;
        for (let i = 0; i < batchItems.length; i += delChunkSize) {
          const chunk = batchItems.slice(i, i + delChunkSize);
          await Promise.all(
            chunk.map((it) => it._id ? fsDelete(env, `pending_tg_batches/${shortId}/items/${it._id}`).catch(() => {}) : Promise.resolve())
          );
        }
      };

      if (choice === 'cancel') {
        await Promise.all([
          cleanupBatch(),
          tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
            chat_id: chatId,
            ...(msgId ? { message_id: msgId } : {}),
            text: itemsToProcess.length > 1
              ? `تم إلغاء حفظ الدفعة (${itemsToProcess.length} ملفات).`
              : 'تم إلغاء حفظ الملف.',
          }),
        ]);
        return true;
      }

      let folderId = user.settings?.defaultFolderId || null;
      let folderName = user.settings?.defaultFolderName || 'ملفات تليجرام';
      let explicitFolder = false;
      if (choice === 'cur') {
        const stack = Array.isArray(pending.stack) ? pending.stack : [];
        const current = stack.length > 0 ? stack[stack.length - 1] : null;
        if (current) {
          folderId = current.id;
          folderName = stack.map((x) => x.name).join(' / ');
          explicitFolder = true;
        }
      } else if (choice.startsWith('i')) {
        const idx = Number(choice.slice(1));
        const list = Array.isArray(pending.folders) ? pending.folders : [];
        const stack = Array.isArray(pending.stack) ? pending.stack : [];
        if (Number.isInteger(idx) && list[idx]) {
          folderId = list[idx].id || folderId;
          folderName = stack.length > 0
            ? [...stack.map((x) => x.name), list[idx].name].join(' / ')
            : (list[idx].name || folderName);
          explicitFolder = true;
        }
      }

      const validItems = itemsToProcess.filter((it) => it && it.update);
      const mergeMode = pending.mergeMode === 'pdf' || pending.mergeMode === 'zip' ? pending.mergeMode : 'none';
      const imageEntries = [];
      const nonImageItems = [];
      if (mergeMode !== 'none') {
        for (const it of validItems) {
          const meta = extractImageMetaFromUpdate(it.update);
          if (meta) imageEntries.push(meta);
          else nonImageItems.push(it);
        }
      }

      let queuedCount = 0;
      let mergedSummaryLine = '';

      if (mergeMode !== 'none' && imageEntries.length >= 2) {
        const isPdf = mergeMode === 'pdf';
        const nowMerge = Date.now();
        const dObj = new Date(nowMerge);
        const stamp = `${dObj.getUTCFullYear()}-${String(dObj.getUTCMonth() + 1).padStart(2, '0')}-${String(dObj.getUTCDate()).padStart(2, '0')}_${String(dObj.getUTCHours()).padStart(2, '0')}${String(dObj.getUTCMinutes()).padStart(2, '0')}`;
        const leafRaw = String(folderName || 'images').split('/').pop() || 'images';
        const safeLeaf = leafRaw.trim().replace(/[\\/:*?"<>|]/g, '_').slice(0, 40) || 'images';
        const outFileName = `${safeLeaf}_${stamp}.${isPdf ? 'pdf' : 'zip'}`;
        const mergeJobId = `tgm_${chatId}_${shortId}`;
        const totalEst = imageEntries.reduce((acc, x) => acc + Number(x.fileSize || 0), 0);
        const mergeJob = {
          id: mergeJobId,
          uid: user.uid,
          source: isPdf ? 'telegram_merge_pdf' : 'telegram_merge_zip',
          destination: 'drive',
          lane: totalEst > 50 * 1024 * 1024 ? 'heavy' : 'light',
          status: 'queued',
          fileName: outFileName,
          mimeType: isPdf ? 'application/pdf' : 'application/zip',
          totalBytes: totalEst,
          bytesTransferred: 0,
          speedBps: 0,
          queuePosition: 1,
          telegramChatId: chatId,
          telegramMessageId: imageEntries[0].telegramMessageId || null,
          telegramFileId: null,
          mergeItems: imageEntries,
          botStatusMessageId: msgId || null,
          mediaUrl: null,
          quality: user.settings?.defaultQuality || '720',
          driveFolderId: folderId || null,
          driveFolderName: folderName,
          explicitFolder,
          driveResumableUri: null,
          driveFileId: null,
          driveWebViewLink: null,
          errorMessageAr: null,
          createdAt: nowMerge,
          updatedAt: nowMerge,
        };
        await fsSet(env, `jobs/${mergeJobId}`, mergeJob, false);
        queuedCount += 1;
        mergedSummaryLine = isPdf
          ? `جارٍ دمج ${imageEntries.length} صورة في ملف PDF واحد (${outFileName}) بالدقة والمقاسات الأصلية ورفعه سحابياً الآن...`
          : `جارٍ تجميع ${imageEntries.length} صورة في ملف ZIP خام (${outFileName}) ورفعه سحابياً الآن...`;

        // Also enqueue any non-image items that were forwarded in the same batch
        if (nonImageItems.length > 0) {
          const chunkSize = 10;
          for (let i = 0; i < nonImageItems.length; i += chunkSize) {
            const chunk = nonImageItems.slice(i, i + chunkSize);
            const results = await Promise.all(
              chunk.map((item) =>
                ingestTelegramUpdateInFirestore(item.update, env, {
                  folderId,
                  folderName,
                  explicitFolder,
                  botStatusMessageId: null,
                  preloadedUser: user,
                  skipExistingCheck: true,
                }).catch(() => false)
              )
            );
            for (const ok of results) {
              if (ok) queuedCount += 1;
            }
          }
        }
      } else {
        // Enqueue in parallel chunks of 10 using preloadedUser & skipExistingCheck (1 Firestore write per file)
        // so 30-100 files finish in ~1-3 seconds well inside Vercel Edge timeout, BEFORE cleaning up batch docs.
        const singleMode = validItems.length === 1;
        const chunkSize = 10;
        for (let i = 0; i < validItems.length; i += chunkSize) {
          const chunk = validItems.slice(i, i + chunkSize);
          const results = await Promise.all(
            chunk.map((item) =>
              ingestTelegramUpdateInFirestore(item.update, env, {
                folderId,
                folderName,
                explicitFolder,
                botStatusMessageId: singleMode ? (msgId || null) : null,
                preloadedUser: user,
                skipExistingCheck: true,
              }).catch(() => false)
            )
          );
          for (const ok of results) {
            if (ok) queuedCount += 1;
          }
        }
      }

      if (queuedCount > 0) {
        const summaryText = mergedSummaryLine
          ? `تم اختيار المجلد: ${folderName}\n${mergedSummaryLine}`
          : queuedCount === 1
          ? `تم اختيار المجلد: ${folderName}\nجارٍ النقل السحابي الآن...`
          : `تم اختيار المجلد: ${folderName}\nتمت إضافة ${queuedCount} ملفات إلى طابور النقل السحابي الآن...`;
        // Dispatch cloud worker, update picker UI, and remember last folder in parallel BEFORE cleanup
        await Promise.all([
          fsSet(env, `tg_last_folder/${chatId}`, {
            uid: user.uid,
            folderId: folderId || null,
            folderName,
            explicitFolder,
            savedAt: Date.now(),
          }, false).catch(() => {}),
          tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
            chat_id: chatId,
            ...(msgId ? { message_id: msgId } : {}),
            text: summaryText,
            reply_markup: {
              inline_keyboard: [[{ text: '📌 تثبيت هذا المجلد لـ 15 دقيقة', callback_data: 'tgpin:15' }]],
            },
          }).catch(() => {}),
          dispatchCloudWorker(env, { max_minutes: '40' }).catch(() => {}),
        ]);
        await cleanupBatch();
      } else {
        await tgApi(botToken, msgId ? 'editMessageText' : 'sendMessage', {
          chat_id: chatId,
          ...(msgId ? { message_id: msgId } : {}),
          text: 'تعذّر بدء النقل، تأكد من ربط حساب درايف.',
        });
      }
      return true;
    }

    if (data.startsWith('cancel_')) {
      const jobId = data.slice('cancel_'.length);
      await fsSet(env, `jobs/${jobId}`, { status: 'cancelled', updatedAt: Date.now() }, true);
      await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'تم إلغاء العملية.' });
      return true;
    }
    return false;
  }

  const msg = update.message;
  if (!msg || !msg.chat?.id) return false;
  const chatId = Number(msg.chat.id);
  const text = String(msg.text || msg.caption || '').trim();
  if (!text.startsWith('/')) {
    const doc = msg.document || msg.video || msg.audio || msg.voice;
    const photo = Array.isArray(msg.photo) && msg.photo.length > 0 ? msg.photo[msg.photo.length - 1] : null;
    const urlMatch = !doc && !photo ? text.match(/https?:\/\/[^\s]+/i) : null;
    if (!doc && !photo && !urlMatch) {
      if (!text) return false;
      const awaitMkdir = await fsGet(env, `tg_await_mkdir/${chatId}`).catch(() => null);
      if (!awaitMkdir || Number(awaitMkdir.expiresAt || 0) <= Date.now()) {
        if (awaitMkdir) await fsDelete(env, `tg_await_mkdir/${chatId}`).catch(() => {});
        return false;
      }
      const user = await fsFindUserByTelegramChatId(env, chatId);
      if (!user || !user.driveLinked) {
        await fsDelete(env, `tg_await_mkdir/${chatId}`).catch(() => {});
        await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'اربط حساب جوجل درايف أولاً.' });
        return true;
      }
      const segments = text.split('/').map((s) => s.trim()).filter(Boolean).slice(0, 5);
      if (segments.length === 0) {
        await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'أرسل اسماً صالحاً للمجلد.' });
        return true;
      }
      await fsDelete(env, `tg_await_mkdir/${chatId}`).catch(() => {});
      try {
        const accessToken = await getValidDriveAccessToken(user, env);
        let currentParentId = String(awaitMkdir.parentId || 'root');
        const nextStack = Array.isArray(awaitMkdir.stack) ? [...awaitMkdir.stack] : [];
        for (const segName of segments) {
          const safeParent = currentParentId.replace(/'/g, '');
          const safeName = segName.replace(/\\/g, '\\\\').replace(/'/g, "\\'");
          const checkQ = encodeURIComponent(`'${safeParent}' in parents and name='${safeName}' and mimeType='application/vnd.google-apps.folder' and trashed=false`);
          const checkRes = await fetch(
            `https://www.googleapis.com/drive/v3/files?q=${checkQ}&fields=files(id,name)&pageSize=1`,
            { headers: { Authorization: `Bearer ${accessToken}` } }
          );
          const checkData = await checkRes.json().catch(() => ({}));
          let folderObj = Array.isArray(checkData.files) && checkData.files[0] ? checkData.files[0] : null;
          if (!folderObj) {
            const createRes = await fetch('https://www.googleapis.com/drive/v3/files?fields=id,name', {
              method: 'POST',
              headers: {
                Authorization: `Bearer ${accessToken}`,
                'Content-Type': 'application/json',
              },
              body: JSON.stringify({
                name: segName,
                mimeType: 'application/vnd.google-apps.folder',
                parents: [currentParentId],
              }),
            });
            folderObj = await createRes.json().catch(() => null);
          }
          if (!folderObj || !folderObj.id) {
            throw new Error('FOLDER_CREATE_FAILED');
          }
          currentParentId = String(folderObj.id);
          nextStack.push({ id: currentParentId, name: String(folderObj.name || segName) });
        }

        const shortId = String(awaitMkdir.batchId || '');
        const pending = shortId ? await fsGet(env, `pending_tg_uploads/${shortId}`).catch(() => null) : null;
        const batchItems = shortId ? await fsList(env, `pending_tg_batches/${shortId}/items`, 100).catch(() => []) : [];
        const newExpires = Date.now() + 2 * 60 * 60 * 1000;
        const safeLeaf = currentParentId.replace(/'/g, '');
        const subQ = encodeURIComponent(`'${safeLeaf}' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false`);
        const subRes = await fetch(
          `https://www.googleapis.com/drive/v3/files?q=${subQ}&fields=files(id,name)&orderBy=modifiedTime%20desc&pageSize=50`,
          { headers: { Authorization: `Bearer ${accessToken}` } }
        );
        const subData = await subRes.json().catch(() => ({}));
        const subFolders = (Array.isArray(subData.files) ? subData.files : []).map((f) => ({ id: String(f.id), name: String(f.name || '') }));

        if (pending) {
          await Promise.all([
            fsSet(env, `pending_tg_uploads/${shortId}`, {
              ...pending,
              folders: subFolders,
              stack: nextStack,
              expiresAt: newExpires,
            }, false),
            fsSet(env, `pending_tg_active/${chatId}`, {
              folders: subFolders,
              stack: nextStack,
              updatedAt: Date.now(),
              expiresAt: newExpires,
            }, true).catch(() => {}),
          ]);
          const effectiveItems = batchItems.length > 0
            ? batchItems
            : [{ messageId: 0, label: pending.label || 'الملف', update: pending.update }];
          const view = buildTgBatchPickerView(effectiveItems, subFolders, nextStack, user, shortId, 0, pending.mergeMode || 'none');
          await tgApi(botToken, 'sendMessage', {
            chat_id: chatId,
            text: `✅ تم تجهيز المسار الجديد بنجاح!\n\n${view.text}`,
            reply_markup: view.reply_markup,
          });
        } else {
          const fullPath = nextStack.map((x) => x.name).join(' / ');
          await tgApi(botToken, 'sendMessage', {
            chat_id: chatId,
            text: `✅ تم إنشاء المجلد بنجاح: ${fullPath}`,
          });
        }
      } catch {
        await tgApi(botToken, 'sendMessage', {
          chat_id: chatId,
          text: 'تعذّر إنشاء المجلد في درايف. تأكد من ربط الحساب ثم أعد المحاولة.',
        });
      }
      return true;
    }
    const user = await fsFindUserByTelegramChatId(env, chatId);
    if (!user || !user.uid) {
      await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'حسابك غير مربوط بعد. أرسل /start لربط حسابك أولاً.' });
      return true;
    }
    if (!user.driveLinked) {
      await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'اربط حساب جوجل درايف أولاً من التطبيق أو عبر /settings.' });
      return true;
    }
    const stickyPath = `tg_sticky_folder/${chatId}`;
    const sticky = await fsGet(env, stickyPath).catch(() => null);
    if (sticky && Number(sticky.expiresAt || 0) > Date.now() && sticky.folderName) {
      const ok = await ingestTelegramUpdateInFirestore(update, env, {
        folderId: sticky.folderId || null,
        folderName: sticky.folderName,
        explicitFolder: sticky.explicitFolder !== false,
        botStatusMessageId: null,
        preloadedUser: user,
      }).catch(() => false);
      if (ok) {
        const nowSticky = Date.now();
        const remainingMin = Math.max(1, Math.ceil((Number(sticky.expiresAt) - nowSticky) / 60000));
        const nextCount = Number(sticky.statusCount || 0) + 1;
        const statusMsgId = Number(sticky.statusMessageId || 0);
        const statusText = `📌 النقل التلقائي مفعّل إلى: ${sticky.folderName} (المتبقي ~${remainingMin} د)\nتمت إضافة ${nextCount} ملف/ملفات تلقائياً إلى طابور النقل السحابي.`;
        const replyMarkup = {
          inline_keyboard: [[{ text: '🔓 إلغاء التثبيت الآن', callback_data: 'tgpin:off' }]],
        };
        let finalMsgId = statusMsgId;
        if (statusMsgId > 0) {
          const edited = await tgApi(botToken, 'editMessageText', {
            chat_id: chatId,
            message_id: statusMsgId,
            text: statusText,
            reply_markup: replyMarkup,
          }).catch(() => null);
          if (!edited || edited.ok === false) {
            const sent = await tgApi(botToken, 'sendMessage', {
              chat_id: chatId,
              text: statusText,
              reply_markup: replyMarkup,
            }).catch(() => null);
            finalMsgId = Number(sent?.result?.message_id || statusMsgId);
          }
        } else {
          const sent = await tgApi(botToken, 'sendMessage', {
            chat_id: chatId,
            text: statusText,
            reply_markup: replyMarkup,
          }).catch(() => null);
          finalMsgId = Number(sent?.result?.message_id || 0);
        }
        const shouldDispatch = nowSticky - Number(sticky.lastDispatchedAt || 0) > 12000;
        await fsSet(env, stickyPath, {
          statusCount: nextCount,
          statusMessageId: finalMsgId,
          ...(shouldDispatch ? { lastDispatchedAt: nowSticky } : {}),
        }, true).catch(() => {});
        if (shouldDispatch) {
          await dispatchCloudWorker(env, { max_minutes: '40' }).catch(() => {});
        }
        return true;
      }
    } else if (sticky && Number(sticky.expiresAt || 0) <= Date.now()) {
      await fsDelete(env, stickyPath).catch(() => {});
    }

    const askFolder = user.settings?.askFolderOnTelegram !== false;
    if (!askFolder) return false;

    const label = (doc && doc.file_name)
      || (msg.video ? 'فيديو' : msg.audio ? 'ملف صوتي' : msg.voice ? 'رسالة صوتية' : photo ? 'صورة' : urlMatch ? 'رابط' : 'ملف');
    const itemDocId = `${String(msg.message_id || Date.now()).padStart(12, '0')}_${randomHex(2)}`;
    const activePath = `pending_tg_active/${chatId}`;
    const now = Date.now();
    const expiresAt = now + 2 * 60 * 60 * 1000;

    try {
      let batchId = randomHex(4);
      let isCreator = await fsCreateIfAbsent(env, activePath, {
        batchId,
        uid: user.uid,
        chatId,
        pickerMessageId: 0,
        folders: [],
        stack: [],
        createdAt: now,
        updatedAt: now,
        expiresAt,
      });

      if (!isCreator) {
        const existing = await fsGet(env, activePath);
        if (!existing || !existing.batchId || Number(existing.expiresAt || 0) < now) {
          await fsDelete(env, activePath).catch(() => {});
          batchId = randomHex(4);
          isCreator = await fsCreateIfAbsent(env, activePath, {
            batchId,
            uid: user.uid,
            chatId,
            pickerMessageId: 0,
            folders: [],
            stack: [],
            createdAt: now,
            updatedAt: now,
            expiresAt,
          });
        }
      }

      if (isCreator) {
        await fsSet(env, `pending_tg_batches/${batchId}/items/${itemDocId}`, {
          messageId: Number(msg.message_id || 0),
          label: String(label).slice(0, 64),
          update,
          createdAt: now,
        }, false);

        const [, folders] = await Promise.all([
          new Promise((resolve) => setTimeout(resolve, 900)),
          (async () => {
            const accessToken = await getValidDriveAccessToken(user, env);
            const q = encodeURIComponent("'root' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false");
            const r = await fetch(
              `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name)&orderBy=modifiedTime%20desc&pageSize=50`,
              { headers: { Authorization: `Bearer ${accessToken}` } }
            );
            const d = await r.json().catch(() => ({}));
            return (Array.isArray(d.files) ? d.files : []).map((f) => ({ id: String(f.id), name: String(f.name || '') }));
          })(),
        ]);

        const items = await fsList(env, `pending_tg_batches/${batchId}/items`, 100);
        const effectiveItems = items.length > 0 ? items : [{ messageId: Number(msg.message_id || 0), label, update }];
        const view = buildTgBatchPickerView(effectiveItems, folders, [], user, batchId);

        const sent = await tgApi(botToken, 'sendMessage', {
          chat_id: chatId,
          ...(effectiveItems.length === 1 ? { reply_to_message_id: msg.message_id } : {}),
          text: view.text,
          reply_markup: view.reply_markup,
        });
        const pickerMsgId = Number(sent?.result?.message_id || 0);

        await Promise.all([
          fsSet(env, `pending_tg_uploads/${batchId}`, {
            uid: user.uid,
            chatId,
            batchId,
            isBatch: true,
            label: String(label).slice(0, 64),
            folders,
            stack: [],
            pickerMessageId: pickerMsgId,
            createdAt: now,
            expiresAt,
          }, false),
          fsSet(env, activePath, {
            pickerMessageId: pickerMsgId,
            folders,
            updatedAt: Date.now(),
            expiresAt,
          }, true),
        ]);

        if (pickerMsgId > 0) {
          const latestItems = await fsList(env, `pending_tg_batches/${batchId}/items`, 100);
          if (latestItems.length > effectiveItems.length) {
            const updatedView = buildTgBatchPickerView(latestItems, folders, [], user, batchId);
            await tgApi(botToken, 'editMessageText', {
              chat_id: chatId,
              message_id: pickerMsgId,
              text: updatedView.text,
              reply_markup: updatedView.reply_markup,
            }).catch(() => {});
          }
        }
        return true;
      }

      const active = await fsGet(env, activePath);
      if (!active || !active.batchId) return false;
      const joinedBatchId = String(active.batchId);
      await fsSet(env, `pending_tg_batches/${joinedBatchId}/items/${itemDocId}`, {
        messageId: Number(msg.message_id || 0),
        label: String(label).slice(0, 64),
        update,
        createdAt: now,
      }, false);

      const pickerMsgId = Number(active.pickerMessageId || 0);
      if (pickerMsgId > 0) {
        const items = await fsList(env, `pending_tg_batches/${joinedBatchId}/items`, 100);
        const folders = Array.isArray(active.folders) ? active.folders : [];
        const stack = Array.isArray(active.stack) ? active.stack : [];
        const updatedView = buildTgBatchPickerView(items, folders, stack, user, joinedBatchId, 0, active.mergeMode || 'none');
        await tgApi(botToken, 'editMessageText', {
          chat_id: chatId,
          message_id: pickerMsgId,
          text: updatedView.text,
          reply_markup: updatedView.reply_markup,
        }).catch(() => {});
      }
      return true;
    } catch {
      return false;
    }
  }

  const uParam = msg.from?.username ? `&tg_user=${encodeURIComponent(msg.from.username)}` : '';
  const linkUrl = `${origin}/auth/google/start?tg_chat=${chatId}${uParam}`;

  if (text.startsWith('/start')) {
    const arg = text.split(/\s+/)[1] || '';
    if (arg.startsWith('link_')) {
      const tok = await fsGet(env, `telegram_link_tokens/${arg}`);
      if (!tok || !tok.uid || Number(tok.expiresAt || 0) < Date.now()) {
        await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'انتهت صلاحية رابط الربط. أعد المحاولة من التطبيق.' });
        return true;
      }
      await fsSet(env, `users/${tok.uid}`, {
        telegramChatId: chatId,
        telegramUsername: msg.from?.username || null,
        updatedAt: Date.now(),
      }, true);
      await tgApi(botToken, 'sendMessage', {
        chat_id: chatId,
        text: 'تم ربط حسابك بنجاح. أرسل أو حوّل أي ملف هنا ليُحفظ مباشرة في درايف حسب إعداداتك في التطبيق.',
      });
      return true;
    }

    const user = await fsFindUserByTelegramChatId(env, chatId);
    if (user) {
      const summary = [
        'حسابك مربوط وجاهز.',
        `حساب درايف: ${user.driveEmail || user.email}`,
        `جوجل درايف: ${user.driveLinked ? 'مربوط' : 'غير مربوط'}`,
        `المجلد الافتراضي: ${user.settings?.defaultFolderName || 'ملفات تليجرام'}`,
        'أرسل أو حوّل أي ملف هنا ليُحفظ مباشرة في درايف.',
      ].join('\n');
      await tgApi(botToken, 'sendMessage', {
        chat_id: chatId,
        text: summary,
        reply_markup: { inline_keyboard: [[{ text: 'تغيير حساب جوجل ودرايف', url: linkUrl }]] },
      });
    } else {
      await tgApi(botToken, 'sendMessage', {
        chat_id: chatId,
        text: 'مرحباً بك في ناقل. اضغط الزر أدناه لربط حسابك في جوجل ودرايف مباشرة من هنا، أو اربطه عبر التطبيق.',
        reply_markup: { inline_keyboard: [[{ text: 'ربط حساب جوجل ودرايف', url: linkUrl }]] },
      });
    }
    return true;
  }

  const user = await fsFindUserByTelegramChatId(env, chatId);
  if (!user) {
    await tgApi(botToken, 'sendMessage', {
      chat_id: chatId,
      text: 'حسابك غير مربوط بعد. اضغط الزر أدناه لربط حسابك في جوجل ودرايف مباشرة.',
      reply_markup: { inline_keyboard: [[{ text: 'ربط حساب جوجل ودرايف', url: linkUrl }]] },
    });
    return true;
  }

  if (text.startsWith('/settings')) {
    const view = buildEdgeSettingsView(user, origin, chatId, msg.from?.username || user.telegramUsername);
    await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: view.text, reply_markup: view.reply_markup });
    return true;
  }

  if (text.startsWith('/active')) {
    const jobs = await fsQueryJobsByUid(env, user.uid, 20);
    const active = jobs.filter((j) => j.status === 'queued' || j.status === 'running');
    if (active.length === 0) {
      await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: 'لا توجد عمليات جارية حالياً.' });
    } else {
      const lines = active.slice(0, 10).map((j, i) => `${i + 1}. ${j.fileName}`);
      await tgApi(botToken, 'sendMessage', { chat_id: chatId, text: `العمليات الجارية (${active.length}):\n${lines.join('\n')}` });
    }
    return true;
  }

  return false;
}

export default {
  async fetch(request, env, ctx) {
    if (request.method === 'OPTIONS') return jsonResp({ ok: true });

    const url = new URL(request.url);
    const path = url.pathname.replace(/\/+$/, '') || '/';

    try {
      // Public endpoints
      if (request.method === 'GET' && path === '/health') {
        const edgeBotReady = Boolean(await getBotToken(env).catch(() => ''));
        return jsonResp({
          ok: true,
          ver: '1.2.28',
          edgeBotReady,
          mode: 'github-actions-bridge',
          botUsername: (env.TELEGRAM_BOT_USERNAME || DEFAULT_BOT_USERNAME).trim(),
        });
      }

      // POST /api/worker/auto-chain (rate-limited continuation trigger when worker hits 40m deadline)
      if (request.method === 'POST' && path === '/api/worker/auto-chain') {
        const now = Date.now();
        const state = await fsGet(env, 'runtime/worker_state').catch(() => null);
        const lastDispatch = Number(state?.lastWorkerDispatchAt || 0);
        if (now - lastDispatch < 90000) {
          return jsonResp({ ok: true, throttled: true });
        }
        const dRes = await dispatchCloudWorker(env, { max_minutes: '40' });
        return jsonResp({ ok: Boolean(dRes && dRes.ok) });
      }

      // Browser OAuth Sign-In + Drive Linking (works on all Android devices with zero SHA-1 needed)
      if (request.method === 'GET' && path === '/auth/google/start') {
        const clientId = (env.GOOGLE_CLIENT_ID || DEFAULT_GOOGLE_CLIENT_ID).trim();
        const redirectUri = `${url.origin}/auth/google/callback`;
        const authUrl = new URL('https://accounts.google.com/o/oauth2/v2/auth');
        authUrl.searchParams.set('client_id', clientId);
        authUrl.searchParams.set('redirect_uri', redirectUri);
        authUrl.searchParams.set('response_type', 'code');
        authUrl.searchParams.set(
          'scope',
          'openid email profile https://www.googleapis.com/auth/drive'
        );
        authUrl.searchParams.set('access_type', 'offline');
        authUrl.searchParams.set('prompt', 'consent select_account');
        const tgChat = (url.searchParams.get('tg_chat') || '').trim();
        const tgUser = (url.searchParams.get('tg_user') || '').trim();
        if (tgChat && /^\d+$/.test(tgChat)) {
          const st = b64urlEncode(
            new TextEncoder().encode(JSON.stringify({ tgChatId: Number(tgChat), tgUsername: tgUser || null }))
          );
          authUrl.searchParams.set('state', st);
        }
        return Response.redirect(authUrl.toString(), 302);
      }

      if (request.method === 'GET' && path === '/auth/google/callback') {
        const errParam = url.searchParams.get('error');
        if (errParam) {
          return authBridgeHtml(
            `naqel://auth?error=${encodeURIComponent('تم إلغاء تسجيل الدخول.')}`,
            'تم إلغاء الدخول',
            'يمكنك العودة للتطبيق والمحاولة مرة أخرى.'
          );
        }
        const code = (url.searchParams.get('code') || '').trim();
        if (!code) {
          return authBridgeHtml(
            `naqel://auth?error=${encodeURIComponent('رمز الدخول غير مكتمل.')}`,
            'تعذّر الدخول',
            'لم يصل رمز التحقق من جوجل.'
          );
        }

        const clientId = (env.GOOGLE_CLIENT_ID || DEFAULT_GOOGLE_CLIENT_ID).trim();
        const clientSecret = (env.GOOGLE_CLIENT_SECRET || '').trim();
        const redirectUri = `${url.origin}/auth/google/callback`;

        const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
          method: 'POST',
          headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
          body: new URLSearchParams({
            code,
            client_id: clientId,
            client_secret: clientSecret,
            redirect_uri: redirectUri,
            grant_type: 'authorization_code',
          }),
        });
        const tokenData = await tokenRes.json().catch(() => ({}));
        if (!tokenRes.ok || !tokenData.access_token) {
          return authBridgeHtml(
            `naqel://auth?error=${encodeURIComponent('تعذّر التحقق من حساب جوجل.')}`,
            'تعذّر التحقق',
            'تأكد من إضافة رابط التحويل في Google Cloud ثم حاول مجدداً.'
          );
        }

        const userInfoRes = await fetch('https://www.googleapis.com/oauth2/v3/userinfo', {
          headers: { Authorization: `Bearer ${tokenData.access_token}` },
        });
        const profile = await userInfoRes.json().catch(() => ({}));
        const email = String(profile.email || '').trim().toLowerCase();
        const sub = String(profile.sub || '').trim();
        const displayName = String(profile.name || email.split('@')[0] || 'مستخدم');
        if (!email || !sub) {
          return authBridgeHtml(
            `naqel://auth?error=${encodeURIComponent('تعذّر قراءة البريد الإلكتروني.')}`,
            'تعذّر الدخول',
            'لم يتمكن التطبيق من قراءة بريد حسابك.'
          );
        }

        const adminEmail = (env.ADMIN_EMAIL || '').trim().toLowerCase();
        const isAdmin = Boolean(adminEmail && email === adminEmail);
        if (!isAdmin) {
          const allowed = await fsGet(env, `allowed_members/${encodeURIComponent(email)}`);
          if (!allowed) {
            return authBridgeHtml(
              `naqel://auth?error=${encodeURIComponent('هذا الحساب غير مضاف في قائمة الأصدقاء المصرح لهم.')}`,
              'الحساب غير مصرح له',
              'اطلب من المدير إضافة بريدك في قائمة الأصدقاء.'
            );
          }
        }

        let tgState = null;
        const rawState = (url.searchParams.get('state') || '').trim();
        if (rawState) {
          try {
            tgState = JSON.parse(new TextDecoder().decode(b64urlDecode(rawState)));
          } catch {
            tgState = null;
          }
        }

        const now = Date.now();
        // If linking from Telegram and an existing account already owns this telegramChatId,
        // update THAT SAME account's Drive tokens & driveEmail so App and Bot stay 100% unified!
        let targetUser = null;
        if (tgState && tgState.tgChatId) {
          targetUser = await fsFindUserByTelegramChatId(env, Number(tgState.tgChatId));
        }

        const uid = targetUser ? targetUser.uid : `g_${sub}`;
        const existing = targetUser || (await fsGet(env, `users/${uid}`));
        const patch = {
          uid,
          driveEmail: email,
          driveLinked: true,
          driveAccessTokenEnc: await encryptSecret(tokenData.access_token, env),
          driveAccessTokenExpiresAt: now + Number(tokenData.expires_in || 3600) * 1000,
          updatedAt: now,
        };
        if (!targetUser) {
          patch.email = email;
          patch.displayName = displayName;
          patch.isAdmin = isAdmin;
        }
        if (tokenData.refresh_token) {
          patch.driveRefreshTokenEnc = await encryptSecret(tokenData.refresh_token, env);
        }
        if (tgState && tgState.tgChatId) {
          patch.telegramChatId = Number(tgState.tgChatId);
          if (tgState.tgUsername) patch.telegramUsername = String(tgState.tgUsername);
        }

        if (!existing) {
          if (!('telegramChatId' in patch)) patch.telegramChatId = null;
          if (!('telegramUsername' in patch)) patch.telegramUsername = null;
          patch.fcmToken = null;
          patch.settings = { ...DEFAULT_USER_SETTINGS };
          patch.createdAt = now;
          await fsSet(env, `users/${uid}`, patch, false);
        } else {
          await fsSet(env, `users/${uid}`, patch, true);
        }

        if (tgState && tgState.tgChatId) {
          const botName = (env.TELEGRAM_BOT_USERNAME || DEFAULT_BOT_USERNAME).trim();
          return authBridgeHtml(
            `https://t.me/${botName}`,
            'تم ربط حساب جوجل ودرايف بنجاح',
            `البريد المربوط: ${email} — يمكنك العودة الآن إلى تليجرام وإرسال الملفات مباشرة.`
          );
        }

        const customToken = await createFirebaseCustomToken(uid, { email, isAdmin }, env);
        return authBridgeHtml(
          `naqel://auth?token=${encodeURIComponent(customToken)}`,
          'تم تسجيل الدخول وربط درايف بنجاح',
          'جاري العودة تلقائياً إلى تطبيق ناقل...'
        );
      }

      if (request.method === 'POST' && path === '/telegram') {
        const rawBody = await request.text();
        if (!rawBody || rawBody.length > 60000) {
          return jsonResp({ ok: true, skipped: true });
        }
        let parsed = null;
        try {
          parsed = JSON.parse(rawBody);
        } catch {
          return jsonResp({ ok: true, invalid: true });
        }
        try {
          const handledFast = await handleTelegramInteractiveOnEdge(parsed, env, url.origin);
          if (handledFast) {
            return jsonResp({ ok: true, edge: true });
          }
        } catch {}
        ctx.waitUntil(
          (async () => {
            try {
              const queuedDirectly = await ingestTelegramUpdateInFirestore(parsed, env);
              if (queuedDirectly) {
                await dispatchCloudWorker(env, { max_minutes: '40' });
                return;
              }
            } catch {}
            await dispatchCloudWorker(env, { telegram_update: rawBody, max_minutes: '40' });
          })()
        );
        return jsonResp({ ok: true });
      }

      if (request.method === 'POST' && path === '/trigger') {
        if (env.TRIGGER_KEY && request.headers.get('X-Trigger-Key') !== env.TRIGGER_KEY) {
          return jsonResp({ ok: false, errorAr: 'غير مصرح.' }, 401);
        }
        const body = await request.json().catch(() => ({}));
        const ghRes = await dispatchCloudWorker(env, {
          job_id: typeof body.jobId === 'string' ? body.jobId : '',
          max_minutes: '40',
        });
        return ghRes.ok
          ? jsonResp({ ok: true, dispatched: true })
          : jsonResp({ ok: false, status: ghRes.status }, 502);
      }

      // Authenticated Naqel Android App API endpoints
      if (path.startsWith('/api/')) {
        const authResult = await verifyFirebaseUser(request, env);
        if (authResult.error) return authResult.error;
        const user = authResult.user;
        const botUsername = (env.TELEGRAM_BOT_USERNAME || DEFAULT_BOT_USERNAME).trim();

        // GET /api/account/me
        if (request.method === 'GET' && path === '/api/account/me') {
          return jsonResp({
            uid: user.uid,
            email: user.email,
            driveEmail: user.driveEmail || user.email,
            displayName: user.displayName,
            isAdmin: Boolean(user.isAdmin),
            driveLinked: Boolean(user.driveLinked),
            telegramLinked: Boolean(user.telegramChatId),
            telegramUsername: user.telegramUsername || null,
            botUsername,
            settings: user.settings,
          });
        }

        // POST /api/account/link-drive
        if (request.method === 'POST' && path === '/api/account/link-drive') {
          const body = await request.json().catch(() => ({}));
          const code = String(body.serverAuthCode || '').trim();
          if (!code) return jsonResp({ errorAr: 'رمز تفويض درايف مفقود.' }, 400);

          const clientId = (env.GOOGLE_CLIENT_ID || DEFAULT_GOOGLE_CLIENT_ID).trim();
          const clientSecret = (env.GOOGLE_CLIENT_SECRET || '').trim();
          if (!clientSecret) {
            return jsonResp({ errorAr: 'إعداد GOOGLE_CLIENT_SECRET غير مكتمل.' }, 500);
          }

          const tokenRes = await fetch('https://oauth2.googleapis.com/token', {
            method: 'POST',
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: new URLSearchParams({
              code,
              client_id: clientId,
              client_secret: clientSecret,
              redirect_uri: '',
              grant_type: 'authorization_code',
            }),
          });
          const tokenData = await tokenRes.json().catch(() => ({}));
          if (!tokenRes.ok || !tokenData.access_token) {
            return jsonResp({ errorAr: 'تعذّر إتمام ربط درايف، حاول مرة أخرى.' }, 400);
          }

          let linkedDriveEmail = user.email;
          try {
            const uiRes = await fetch('https://www.googleapis.com/oauth2/v3/userinfo', {
              headers: { Authorization: `Bearer ${tokenData.access_token}` },
            });
            if (uiRes.ok) {
              const ui = await uiRes.json().catch(() => ({}));
              if (ui.email) linkedDriveEmail = String(ui.email).trim().toLowerCase();
            }
          } catch {}
          const now = Date.now();
          const patch = {
            driveLinked: true,
            driveEmail: linkedDriveEmail,
            driveAccessTokenEnc: await encryptSecret(tokenData.access_token, env),
            driveAccessTokenExpiresAt: now + Number(tokenData.expires_in || 3600) * 1000,
            updatedAt: now,
          };
          if (tokenData.refresh_token) {
            patch.driveRefreshTokenEnc = await encryptSecret(tokenData.refresh_token, env);
          }
          await fsSet(env, `users/${user.uid}`, patch, true);
          return jsonResp({ ok: true, driveLinked: true });
        }

        // POST /api/account/unlink-drive
        if (request.method === 'POST' && path === '/api/account/unlink-drive') {
          await fsSet(
            env,
            `users/${user.uid}`,
            {
              driveLinked: false,
              driveRefreshTokenEnc: null,
              driveAccessTokenEnc: null,
              driveAccessTokenExpiresAt: null,
              updatedAt: Date.now(),
            },
            true
          );
          return jsonResp({ ok: true });
        }

        // POST /api/account/link-telegram
        if (request.method === 'POST' && path === '/api/account/link-telegram') {
          const token = `link_${randomHex(14)}`;
          await fsSet(
            env,
            `telegram_link_tokens/${token}`,
            {
              uid: user.uid,
              expiresAt: Date.now() + 15 * 60 * 1000,
            },
            false
          );
          return jsonResp({
            ok: true,
            deepLinkUrl: `https://t.me/${botUsername}?start=${token}`,
          });
        }

        // POST /api/account/fcm-token
        if (request.method === 'POST' && path === '/api/account/fcm-token') {
          const body = await request.json().catch(() => ({}));
          const fcmToken = String(body.fcmToken || '').trim();
          if (fcmToken) {
            await fsSet(env, `users/${user.uid}`, { fcmToken, updatedAt: Date.now() }, true);
          }
          return jsonResp({ ok: true });
        }

        // PUT /api/settings
        if (request.method === 'PUT' && path === '/api/settings') {
          const body = await request.json().catch(() => ({}));
          const nextSettings = {
            defaultFolderId: body.defaultFolderId ? String(body.defaultFolderId) : null,
            defaultFolderName:
              String(body.defaultFolderName || '').trim() || 'ملفات تليجرام',
            defaultDestination: body.defaultDestination === 'telegram' ? 'telegram' : 'drive',
            defaultQuality: ['best', '1080', '720', '480', '360', 'audio', 'audio_mp3', 'audio_low'].includes(
              body.defaultQuality
            )
              ? body.defaultQuality
              : '720',
            autoCategorize: body.autoCategorize !== false,
            skipDuplicates: body.skipDuplicates !== false,
          };
          await fsSet(
            env,
            `users/${user.uid}`,
            { settings: nextSettings, updatedAt: Date.now() },
            true
          );
          return jsonResp({ ok: true, settings: nextSettings });
        }

        // GET /api/drive/folders
        if (request.method === 'GET' && path === '/api/drive/folders') {
          const accessToken = await getValidDriveAccessToken(user, env);
          const includeAll = url.searchParams.get('all') === '1';
          const q = encodeURIComponent(
            includeAll
              ? "mimeType='application/vnd.google-apps.folder' and trashed=false"
              : "'root' in parents and mimeType='application/vnd.google-apps.folder' and trashed=false"
          );
          const res = await fetch(
            `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name)&orderBy=modifiedTime%20desc&pageSize=50`,
            { headers: { Authorization: `Bearer ${accessToken}` } }
          );
          const data = await res.json().catch(() => ({}));
          if (!res.ok) return jsonResp({ errorAr: 'تعذّر قراءة مجلدات درايف.' }, 502);
          return jsonResp({ folders: data.files || [] });
        }

        // POST /api/drive/folders
        if (request.method === 'POST' && path === '/api/drive/folders') {
          const body = await request.json().catch(() => ({}));
          const name = String(body.name || '').trim();
          if (!name) return jsonResp({ errorAr: 'أدخل اسم المجلد أولاً.' }, 400);
          const accessToken = await getValidDriveAccessToken(user, env);
          const res = await fetch(
            'https://www.googleapis.com/drive/v3/files?fields=id,name',
            {
              method: 'POST',
              headers: {
                Authorization: `Bearer ${accessToken}`,
                'Content-Type': 'application/json',
              },
              body: JSON.stringify({
                name,
                mimeType: 'application/vnd.google-apps.folder',
                ...(body.parentId ? { parents: [String(body.parentId)] } : {}),
              }),
            }
          );
          const folder = await res.json().catch(() => ({}));
          if (!res.ok || !folder.id) {
            return jsonResp({ errorAr: 'تعذّر إنشاء المجلد في درايف.' }, 502);
          }
          return jsonResp({ folder: { id: folder.id, name: folder.name } });
        }

        // GET /api/drive/upload-session — returns fresh Drive OAuth token for direct phone-to-Drive upload
        if (request.method === 'GET' && path === '/api/drive/upload-session') {
          if (!user.driveLinked) {
            return jsonResp({ errorAr: 'يرجى ربط حساب جوجل درايف أولاً.' }, 400);
          }
          const accessToken = await getValidDriveAccessToken(user, env);
          return jsonResp({
            accessToken,
            defaultFolderId: user.settings?.defaultFolderId || null,
            defaultFolderName: user.settings?.defaultFolderName || 'ملفات تليجرام',
          });
        }

        // POST /api/telegram/send-file — direct small/medium file relay from phone to user's Telegram chat
        if (request.method === 'POST' && path === '/api/telegram/send-file') {
          if (!user.telegramChatId) {
            return jsonResp({ errorAr: 'يرجى ربط حساب تليجرام أولاً.' }, 400);
          }
          const botToken = await getBotToken(env);
          if (!botToken) {
            return jsonResp({ errorAr: 'البوت غير جاهز حالياً.' }, 503);
          }
          const rawName = request.headers.get('X-File-Name') || 'media.mp4';
          let fileName = rawName;
          try { fileName = decodeURIComponent(rawName.replace(/\+/g, '%20')); } catch {}
          const mimeType = request.headers.get('X-Mime-Type') || 'application/octet-stream';
          const bytes = await request.arrayBuffer();
          if (!bytes || bytes.byteLength === 0) {
            return jsonResp({ errorAr: 'الملف فارغ.' }, 400);
          }
          const isVideo = mimeType.startsWith('video/') || /\.(mp4|mkv|webm|mov)$/i.test(fileName);
          const isAudio = mimeType.startsWith('audio/') || /\.(mp3|m4a|ogg|wav|opus)$/i.test(fileName);
          const primaryField = isVideo ? 'video' : isAudio ? 'audio' : 'document';
          const primaryMethod = isVideo ? 'sendVideo' : isAudio ? 'sendAudio' : 'sendDocument';

          const sendAttempt = async (method, field) => {
            const form = new FormData();
            form.append('chat_id', String(user.telegramChatId));
            form.append(field, new Blob([bytes], { type: mimeType }), fileName);
            if (method === 'sendVideo') form.append('supports_streaming', 'true');
            const res = await fetch(`https://api.telegram.org/bot${botToken}/${method}`, {
              method: 'POST',
              body: form,
            });
            const json = await res.json().catch(() => ({}));
            return { ok: res.ok && Boolean(json.ok), json };
          };

          let tgOut = await sendAttempt(primaryMethod, primaryField);
          if (!tgOut.ok && primaryMethod !== 'sendDocument') {
            tgOut = await sendAttempt('sendDocument', 'document');
          }
          if (!tgOut.ok) {
            return jsonResp({ errorAr: 'تعذّر إرسال الملف إلى تليجرام.', detail: tgOut.json?.description || '' }, 502);
          }
          return jsonResp({ ok: true, messageId: tgOut.json?.result?.message_id || 0 });
        }

        // GET /api/drive/files?folderId=...
        if (request.method === 'GET' && path === '/api/drive/files') {
          const folderId = (url.searchParams.get('folderId') || 'root').trim();
          const sortParam = (url.searchParams.get('sort') || 'date_desc').trim();
          const orderBy =
            sortParam === 'name_asc'
              ? 'folder,name'
              : sortParam === 'size_desc'
                ? 'folder,quotaBytesUsed%20desc'
                : 'folder,modifiedTime%20desc';
          const accessToken = await getValidDriveAccessToken(user, env);
          const safeId = folderId.replace(/'/g, "\\'");
          const q = encodeURIComponent(`'${safeId}' in parents and trashed=false`);
          const res = await fetch(
            `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name,mimeType,size,modifiedTime)&orderBy=${orderBy}&pageSize=100`,
            { headers: { Authorization: `Bearer ${accessToken}` } }
          );
          const data = await res.json().catch(() => ({}));
          if (!res.ok) return jsonResp({ errorAr: 'تعذّر قراءة ملفات هذا المجلد.' }, 502);
          const files = (data.files || []).map((f) => ({
            id: String(f.id || ''),
            name: String(f.name || 'ملف'),
            mimeType: String(f.mimeType || 'application/octet-stream'),
            size: Number(f.size || 0),
            modifiedTime: String(f.modifiedTime || ''),
            isFolder: f.mimeType === 'application/vnd.google-apps.folder',
          }));
          return jsonResp({ files });
        }

        // GET /api/drive/files/:fileId/download
        const dlDriveMatch = path.match(/^\/api\/drive\/files\/([^/]+)\/download$/);
        if (request.method === 'GET' && dlDriveMatch) {
          const fileId = decodeURIComponent(dlDriveMatch[1]);
          const accessToken = await getValidDriveAccessToken(user, env);
          const metaRes = await fetch(
            `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?fields=name,mimeType,size`,
            { headers: { Authorization: `Bearer ${accessToken}` } }
          );
          const meta = metaRes.ok ? await metaRes.json().catch(() => ({})) : {};
          const driveRes = await fetch(
            `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?alt=media`,
            { headers: { Authorization: `Bearer ${accessToken}` } }
          );
          if (!driveRes.ok || !driveRes.body) {
            return jsonResp({ errorAr: 'تعذّر تنزيل الملف من درايف.' }, 502);
          }
          const headers = new Headers();
          headers.set('Content-Type', meta.mimeType || driveRes.headers.get('Content-Type') || 'application/octet-stream');
          const contentLen = driveRes.headers.get('Content-Length') || (meta.size ? String(meta.size) : '');
          if (contentLen) headers.set('Content-Length', contentLen);
          const dlName = encodeURIComponent(String(meta.name || 'file'));
          headers.set('Content-Disposition', `attachment; filename*=UTF-8''${dlName}`);
          return new Response(driveRes.body, { status: 200, headers });
        }

        // POST /api/drive/files/:fileId/send-telegram
        const sendTgMatch = path.match(/^\/api\/drive\/files\/([^/]+)\/send-telegram$/);
        if (request.method === 'POST' && sendTgMatch) {
          if (!user.telegramChatId) {
            return jsonResp({ errorAr: 'اربط حساب تليجرام أولاً من الإعدادات أو البوت.' }, 400);
          }
          const fileId = decodeURIComponent(sendTgMatch[1]);
          const body = await request.json().catch(() => ({}));
          let fileName = String(body.fileName || '').trim();
          let mimeType = String(body.mimeType || 'application/octet-stream').trim();
          let totalBytes = Number(body.size || 0);
          if (!fileName || !totalBytes) {
            const accessToken = await getValidDriveAccessToken(user, env);
            const metaRes = await fetch(
              `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?fields=name,mimeType,size`,
              { headers: { Authorization: `Bearer ${accessToken}` } }
            );
            if (metaRes.ok) {
              const meta = await metaRes.json().catch(() => ({}));
              if (!fileName && meta.name) fileName = String(meta.name);
              if (meta.mimeType) mimeType = String(meta.mimeType);
              if (!totalBytes && meta.size) totalBytes = Number(meta.size);
            }
          }
          if (!fileName) fileName = 'ملف من درايف';
          const now = Date.now();
          const jobId = `job_${now}_${Math.random().toString(36).slice(2, 8)}`;
          const job = {
            id: jobId,
            uid: user.uid,
            source: 'drive_file',
            destination: 'telegram',
            lane: totalBytes > 50 * 1024 * 1024 ? 'heavy' : 'light',
            status: 'queued',
            fileName,
            mimeType,
            totalBytes,
            bytesTransferred: 0,
            speedBps: 0,
            queuePosition: 1,
            telegramChatId: user.telegramChatId,
            driveFileId: fileId,
            errorMessageAr: null,
            createdAt: now,
            updatedAt: now,
          };
          await fsSet(env, `jobs/${jobId}`, job, false);
          await dispatchCloudWorker(env, { job_id: jobId, max_minutes: '40' });
          return jsonResp({ ok: true, jobId });
        }

        // PATCH /api/drive/files/:fileId (rename and/or move to another folder)
        const patchDriveMatch = path.match(/^\/api\/drive\/files\/([^/]+)$/);
        if (request.method === 'PATCH' && patchDriveMatch) {
          const fileId = decodeURIComponent(patchDriveMatch[1]);
          const body = await request.json().catch(() => ({}));
          const accessToken = await getValidDriveAccessToken(user, env);
          const queryParts = ['fields=id,name,mimeType,size,parents'];
          const newName = typeof body.name === 'string' ? body.name.trim() : '';
          const targetFolderId = typeof body.targetFolderId === 'string' ? body.targetFolderId.trim() : '';
          let currentParentId = typeof body.currentParentId === 'string' ? body.currentParentId.trim() : '';

          if (targetFolderId) {
            if (!currentParentId) {
              const metaRes = await fetch(
                `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?fields=parents`,
                { headers: { Authorization: `Bearer ${accessToken}` } }
              );
              if (metaRes.ok) {
                const meta = await metaRes.json().catch(() => ({}));
                if (Array.isArray(meta.parents) && meta.parents.length > 0) {
                  currentParentId = meta.parents.join(',');
                }
              }
            }
            queryParts.push(`addParents=${encodeURIComponent(targetFolderId)}`);
            if (currentParentId) {
              queryParts.push(`removeParents=${encodeURIComponent(currentParentId)}`);
            }
          }

          const patchBody = {};
          if (newName) patchBody.name = newName;

          const res = await fetch(
            `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}?${queryParts.join('&')}`,
            {
              method: 'PATCH',
              headers: {
                Authorization: `Bearer ${accessToken}`,
                'Content-Type': 'application/json',
              },
              body: JSON.stringify(patchBody),
            }
          );
          const updated = await res.json().catch(() => ({}));
          if (!res.ok || !updated.id) {
            return jsonResp({ errorAr: 'تعذّر تعديل الملف في درايف.' }, 502);
          }
          return jsonResp({ ok: true, file: updated });
        }

        // DELETE /api/drive/files/:fileId (moves to Drive Trash safely)
        const delDriveMatch = path.match(/^\/api\/drive\/files\/([^/]+)$/);
        if (request.method === 'DELETE' && delDriveMatch) {
          const fileId = decodeURIComponent(delDriveMatch[1]);
          const accessToken = await getValidDriveAccessToken(user, env);
          const res = await fetch(
            `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(fileId)}`,
            {
              method: 'PATCH',
              headers: {
                Authorization: `Bearer ${accessToken}`,
                'Content-Type': 'application/json',
              },
              body: JSON.stringify({ trashed: true }),
            }
          );
          if (!res.ok) {
            return jsonResp({ errorAr: 'تعذّر حذف الملف من درايف.' }, 502);
          }
          return jsonResp({ ok: true });
        }

        // Admin-only YouTube Cloud Cookies management
        if (path === '/api/admin/youtube-cookies') {
          if (!user.isAdmin) {
            return jsonResp({ errorAr: 'هذا الإعداد متاح للمشرف فقط.' }, 403);
          }
          if (request.method === 'GET') {
            const cfg = await fsGet(env, 'config/youtube_cookies');
            const configured = Boolean(cfg && typeof cfg.cookiesText === 'string' && cfg.cookiesText.includes('youtube.com'));
            return jsonResp({ configured, updatedAt: Number(cfg?.updatedAt || 0) });
          }
          if (request.method === 'PUT') {
            const body = await request.json().catch(() => ({}));
            const raw = String(body.cookiesText || '').trim();
            const hasAuthSession = /(LOGIN_INFO|SAPISID|__Secure-3PAPISID|\tSID\t)/i.test(raw);
            if (!raw || !raw.includes('youtube.com') || !hasAuthSession) {
              return jsonResp({ errorAr: 'لم يتم تسجيل الدخول إلى يوتيوب بعد — اضغط على You ثم تسجيل الدخول أولاً قبل التقاط الكوكيز.' }, 400);
            }
            const now = Date.now();
            await fsSet(env, 'config/youtube_cookies', {
              cookiesText: raw,
              updatedAt: now,
              updatedBy: user.email,
            }, false);
            return jsonResp({ ok: true, configured: true, updatedAt: now });
          }
          if (request.method === 'DELETE') {
            await fsSet(env, 'config/youtube_cookies', {
              cookiesText: '',
              updatedAt: Date.now(),
              updatedBy: user.email,
            }, false);
            return jsonResp({ ok: true, configured: false });
          }
        }

        // POST /api/media/inspect
        if (request.method === 'POST' && path === '/api/media/inspect') {
          const body = await request.json().catch(() => ({}));
          const mediaUrl = String(body.url || '').trim();
          if (!mediaUrl.startsWith('http://') && !mediaUrl.startsWith('https://')) {
            return jsonResp({ errorAr: 'يرجى إدخال رابط صحيح.' }, 400);
          }
          const platformAr = detectPlatformAr(mediaUrl);
          let title = `ملف من ${platformAr}`;
          let author = '';
          let durationSec = 0;
          let exactBestBytes = 0;
          let isDirectFile = false;
          try {
            const oembedUrls = {
              'يوتيوب': `https://www.youtube.com/oembed?url=${encodeURIComponent(mediaUrl)}&format=json`,
              'تيك توك': `https://www.tiktok.com/oembed?url=${encodeURIComponent(mediaUrl)}`,
              'فيميو': `https://vimeo.com/api/oembed.json?url=${encodeURIComponent(mediaUrl)}`,
              'ساوند كلاود': `https://soundcloud.com/oembed?format=json&url=${encodeURIComponent(mediaUrl)}`,
              'ديلي موشن': `https://www.dailymotion.com/services/oembed?format=json&url=${encodeURIComponent(mediaUrl)}`,
            };
            if (oembedUrls[platformAr]) {
              const r = await fetch(oembedUrls[platformAr], {
                headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36' },
              });
              if (r.ok) {
                const j = await r.json().catch(() => ({}));
                if (j.title) title = String(j.title).slice(0, 120);
                if (j.author_name) author = String(j.author_name).slice(0, 80);
                if (Number(j.duration || 0) > 0) durationSec = Number(j.duration);
              }
            } else {
              const pageRes = await fetch(mediaUrl, {
                method: 'GET',
                redirect: 'follow',
                headers: {
                  'User-Agent': 'facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)',
                  'Accept-Language': 'ar,en-US;q=0.9,en;q=0.8',
                },
              });
              const ctype = (pageRes.headers.get('content-type') || '').toLowerCase();
              const clen = Number(pageRes.headers.get('content-length') || 0);
              if (pageRes.ok && ctype && !ctype.includes('text/html') && !ctype.includes('application/xhtml')) {
                isDirectFile = true;
                const urlObj = new URL(pageRes.url || mediaUrl);
                const rawName = decodeURIComponent(urlObj.pathname.split('/').pop() || 'file');
                const ext = rawName.includes('.') ? rawName.split('.').pop().toLowerCase() : (ctype.includes('pdf') ? 'pdf' : 'mp4');
                title = rawName;
                return jsonResp({
                  title,
                  author: urlObj.hostname,
                  platformAr: 'رابط مباشر',
                  durationSec: 0,
                  isDirectFile: true,
                  formats: [
                    { id: 'direct', labelAr: `ملف مباشر (${ext.toUpperCase()})`, quality: 'best', ext, estimatedBytes: clen, isAudioOnly: ctype.startsWith('audio/') },
                  ],
                });
              }
              if (pageRes.ok && pageRes.body) {
                const reader = pageRes.body.getReader();
                const decoder = new TextDecoder('utf-8', { fatal: false });
                let html = '';
                while (html.length < 196608) {
                  const { done, value } = await reader.read();
                  if (done) break;
                  html += decoder.decode(value, { stream: true });
                  if (
                    html.length > 48000 &&
                    html.includes('</head>') &&
                    (html.includes('playable_duration_in_ms') || html.includes('browser_native_') || html.includes('og:video'))
                  ) {
                    break;
                  }
                }
                try { reader.cancel(); } catch {}
                const ogTitle = extractMetaTag(html, 'og:title') || extractMetaTag(html, 'twitter:title');
                const ogDesc = extractMetaTag(html, 'og:description');
                const ogSite = extractMetaTag(html, 'og:site_name');
                const titleTag = (html.match(/<title[^>]*>([^<]+)<\/title>/i) || [])[1] || '';
                const bestTitle = cleanSocialTitle(ogTitle || decodeHtmlEntities(titleTag) || '');
                if (bestTitle && bestTitle.toLowerCase() !== 'facebook' && bestTitle.toLowerCase() !== 'instagram' && bestTitle.toLowerCase() !== 'log in or sign up') {
                  title = bestTitle.slice(0, 120);
                } else if (ogDesc) {
                  title = ogDesc.slice(0, 100);
                }
                if (ogSite && !author) author = ogSite.slice(0, 60);
                const durMeta = Number(extractMetaTag(html, 'video:duration') || extractMetaTag(html, 'og:video:duration') || 0);
                if (durMeta > 0) durationSec = durMeta;
                if (durationSec <= 0) {
                  const msMatch = html.match(/"(?:playable_duration_in_ms|duration_in_ms)"\s*:\s*(\d+)/i);
                  if (msMatch && Number(msMatch[1]) > 0) durationSec = Math.round(Number(msMatch[1]) / 1000);
                }
                if (durationSec <= 0) {
                  const secMatch = html.match(/"(?:length_in_second|video_duration|duration)"\s*:\s*(\d+(?:\.\d+)?)/i);
                  if (secMatch && Number(secMatch[1]) > 0 && Number(secMatch[1]) < 86400) {
                    durationSec = Math.round(Number(secMatch[1]));
                  }
                }
                // Try to locate a direct media stream URL to probe exact Content-Length via HEAD
                let probeVideoUrl =
                  extractMetaTag(html, 'og:video:secure_url') ||
                  extractMetaTag(html, 'og:video:url') ||
                  extractMetaTag(html, 'og:video') ||
                  '';
                if (!probeVideoUrl) {
                  const jsonUrlMatch = html.match(
                    /"(?:browser_native_hd_url|playable_url_quality_hd|browser_native_sd_url|playable_url)"\s*:\s*"(https?:\\?\/\\?\/[^"]+)"/i
                  );
                  if (jsonUrlMatch) {
                    probeVideoUrl = jsonUrlMatch[1].replace(/\\u0025/g, '%').replace(/\\\//g, '/').replace(/\\u0026/g, '&');
                  }
                }
                if (probeVideoUrl && (probeVideoUrl.startsWith('http://') || probeVideoUrl.startsWith('https://'))) {
                  try {
                    const ctrl = new AbortController();
                    const t = setTimeout(() => ctrl.abort(), 3200);
                    const headRes = await fetch(probeVideoUrl, {
                      method: 'HEAD',
                      redirect: 'follow',
                      signal: ctrl.signal,
                      headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36' },
                    });
                    clearTimeout(t);
                    const headLen = Number(headRes.headers.get('content-length') || 0);
                    if (headLen > 50000) {
                      exactBestBytes = headLen;
                    }
                  } catch {
                    // Non-fatal probe failure
                  }
                }
                // Secondary Desktop Chrome fetch for Facebook/Instagram/TikTok when crawler HTML omitted stream URLs & duration
                if (exactBestBytes === 0 && durationSec === 0 && (platformAr === 'فيسبوك' || platformAr === 'إنستغرام' || platformAr === 'تيك توك')) {
                  try {
                    const ctrl2 = new AbortController();
                    const t2 = setTimeout(() => ctrl2.abort(), 4500);
                    const deskRes = await fetch(pageRes.url || mediaUrl, {
                      method: 'GET',
                      redirect: 'follow',
                      signal: ctrl2.signal,
                      headers: {
                        'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36',
                        Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
                        'Accept-Language': 'en-US,en;q=0.9',
                        'Sec-Fetch-Dest': 'document',
                        'Sec-Fetch-Mode': 'navigate',
                        'Sec-Fetch-Site': 'none',
                      },
                    });
                    clearTimeout(t2);
                    if (deskRes.ok && deskRes.body) {
                      const r2 = deskRes.body.getReader();
                      const d2 = new TextDecoder('utf-8', { fatal: false });
                      let h2 = '';
                      while (h2.length < 950000) {
                        const { done, value } = await r2.read();
                        if (done) break;
                        h2 += d2.decode(value, { stream: true });
                        if (h2.includes('browser_native_hd_url') || h2.includes('browser_native_sd_url') || h2.includes('playable_duration_in_ms')) {
                          if (h2.length > 60000) break;
                        }
                      }
                      try { r2.cancel(); } catch {}
                      const ms2 = h2.match(/"(?:playable_duration_in_ms|duration_in_ms)"\s*:\s*(\d+)/i);
                      if (ms2 && Number(ms2[1]) > 0) durationSec = Math.round(Number(ms2[1]) / 1000);
                      const u2 = h2.match(
                        /"(?:browser_native_hd_url|playable_url_quality_hd|browser_native_sd_url|playable_url)"\s*:\s*"(https?:\\?\/\\?\/[^"]+)"/i
                      );
                      if (u2) {
                        const directStream = u2[1].replace(/\\u0025/g, '%').replace(/\\\//g, '/').replace(/\\u0026/g, '&');
                        const ctrl3 = new AbortController();
                        const t3 = setTimeout(() => ctrl3.abort(), 3000);
                        const hRes2 = await fetch(directStream, {
                          method: 'HEAD',
                          redirect: 'follow',
                          signal: ctrl3.signal,
                          headers: { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36' },
                        });
                        clearTimeout(t3);
                        const len2 = Number(hRes2.headers.get('content-length') || 0);
                        if (len2 > 50000) exactBestBytes = len2;
                      }
                    }
                  } catch {
                    // Non-fatal secondary probe
                  }
                }
              }
            }
          } catch {
            // Fallback metadata
          }
          const estByQuality = (q) => {
            if (exactBestBytes > 0) {
              if (q === 'best' || q === '1080') return exactBestBytes;
              if (q === '720') return Math.round(exactBestBytes * 0.58);
              if (q === '480') return Math.round(exactBestBytes * 0.34);
              if (q === 'audio_mp3') return durationSec > 0 ? durationSec * 24000 : Math.max(120000, Math.round(exactBestBytes * 0.08));
              if (q === 'audio') return durationSec > 0 ? durationSec * 16000 : Math.max(90000, Math.round(exactBestBytes * 0.06));
              if (q === 'audio_low') return durationSec > 0 ? durationSec * 8000 : Math.max(50000, Math.round(exactBestBytes * 0.03));
            }
            if (durationSec > 0) {
              const bps = { best: 320000, '1080': 320000, '720': 175000, '480': 95000, audio_mp3: 24000, audio: 16000, audio_low: 8000 }[q] || 150000;
              return durationSec * bps;
            }
            return 0;
          };
          const isAudioPlatform = platformAr === 'ساوند كلاود';
          const audioFormats = [
            { id: 'audio_mp3', labelAr: 'MP3 عالي', quality: 'audio_mp3', ext: 'mp3', estimatedBytes: estByQuality('audio_mp3'), isAudioOnly: true },
            { id: 'audio', labelAr: 'M4A أصلي', quality: 'audio', ext: 'm4a', estimatedBytes: estByQuality('audio'), isAudioOnly: true },
            { id: 'audio_low', labelAr: 'MP3 خفيف', quality: 'audio_low', ext: 'mp3', estimatedBytes: estByQuality('audio_low'), isAudioOnly: true },
          ];
          return jsonResp({
            title,
            author,
            platformAr,
            durationSec,
            isDirectFile,
            formats: isAudioPlatform
              ? audioFormats
              : [
                  { id: 'best', labelAr: 'أفضل جودة', quality: 'best', ext: 'mp4', estimatedBytes: estByQuality('best'), isAudioOnly: false },
                  { id: '1080', labelAr: '1080p', quality: '1080', ext: 'mp4', estimatedBytes: estByQuality('1080'), isAudioOnly: false },
                  { id: '720', labelAr: '720p', quality: '720', ext: 'mp4', estimatedBytes: estByQuality('720'), isAudioOnly: false },
                  { id: '480', labelAr: '480p', quality: '480', ext: 'mp4', estimatedBytes: estByQuality('480'), isAudioOnly: false },
                  ...audioFormats,
                ],
          });
        }

        // GET /api/jobs (with self-healing cloud worker watchdog)
        if (request.method === 'GET' && path === '/api/jobs') {
          const allJobs = await fsQueryJobsByUid(env, user.uid, 40);
          const jobs = allJobs.filter((j) => !j.deleted);
          const hasRunning = jobs.some((j) => j.status === 'running');
          const now = Date.now();
          const staleQueued = jobs.some(
            (j) => j.status === 'queued' && now - Number(j.updatedAt || j.createdAt || 0) > 45000
          );
          if (staleQueued && !hasRunning) {
            try {
              const state = await fsGet(env, 'runtime/worker_state').catch(() => null);
              const lastDispatch = Number(state?.lastWorkerDispatchAt || 0);
              if (now - lastDispatch > 90000) {
                await fsSet(env, 'runtime/worker_state', { lastWorkerDispatchAt: now }, true).catch(() => {});
                await dispatchCloudWorker(env, { max_minutes: '40' });
              }
            } catch {
              // Non-fatal watchdog error
            }
          }
          return jsonResp({ jobs });
        }

        // POST /api/worker/wake (manual cloud worker wake button)
        if (request.method === 'POST' && path === '/api/worker/wake') {
          const now = Date.now();
          const state = await fsGet(env, 'runtime/worker_state').catch(() => null);
          const lastDispatch = Number(state?.lastWorkerDispatchAt || 0);
          if (now - lastDispatch < 25000) {
            return jsonResp({
              ok: true,
              dispatched: true,
              messageAr: 'العامل السحابي قيد التشغيل بالفعل، سيبدأ النقل خلال لحظات.',
            });
          }
          const res = await dispatchCloudWorker(env, { max_minutes: '40' });
          if (res.ok) {
            return jsonResp({
              ok: true,
              dispatched: true,
              messageAr: 'تم تشغيل العامل السحابي بنجاح، سيبدأ النقل خلال ثوانٍ.',
            });
          }
          return jsonResp(
            {
              ok: false,
              dispatched: false,
              errorAr: 'تعذّر تنشيط العامل السحابي حالياً، حاول مرة أخرى بعد لحظة.',
            },
            502
          );
        }

        // GET /api/jobs/:jobId/download (streams completed Drive file to Android phone)
        const dlJobMatch = path.match(/^\/api\/jobs\/([^/]+)\/download$/);
        if (request.method === 'GET' && dlJobMatch) {
          const jobId = decodeURIComponent(dlJobMatch[1]);
          const job = await fsGet(env, `jobs/${jobId}`);
          if (!job || job.uid !== user.uid || !job.driveFileId) {
            return jsonResp({ errorAr: 'الملف غير جاهز للتحميل بعد.' }, 404);
          }
          const accessToken = await getValidDriveAccessToken(user, env);
          const driveRes = await fetch(
            `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(job.driveFileId)}?alt=media`,
            { headers: { Authorization: `Bearer ${accessToken}` } }
          );
          if (!driveRes.ok || !driveRes.body) {
            return jsonResp({ errorAr: 'تعذّر قراءة الملف من درايف.' }, 502);
          }
          const headers = new Headers();
          headers.set('Content-Type', job.mimeType || 'application/octet-stream');
          const cl = driveRes.headers.get('Content-Length');
          if (cl) headers.set('Content-Length', cl);
          headers.set('Access-Control-Allow-Origin', '*');
          return new Response(driveRes.body, { status: 200, headers });
        }

        // POST /api/jobs/start
        if (request.method === 'POST' && path === '/api/jobs/start') {
          const body = await request.json().catch(() => ({}));
          const mediaUrl = String(body.url || '').trim();
          if (!mediaUrl) return jsonResp({ errorAr: 'الرابط غير صالح.' }, 400);

          const destination =
            body.destination === 'telegram'
              ? 'telegram'
              : body.destination === 'phone'
              ? 'phone'
              : 'drive';
          if ((destination === 'drive' || destination === 'phone') && !user.driveLinked) {
            return jsonResp({ errorAr: 'يرجى ربط حساب درايف من الإعدادات أولاً.' }, 400);
          }
          if (destination === 'telegram' && !user.telegramChatId) {
            return jsonResp({ errorAr: 'يرجى ربط حساب تليجرام من الإعدادات أولاً.' }, 400);
          }

          const now = Date.now();
          const quality = ['best', '1080', '720', '480', '360', 'audio', 'audio_mp3', 'audio_low'].includes(body.quality)
            ? body.quality
            : user.settings.defaultQuality;

          // Prevent accidental duplicate active jobs for the exact same URL + destination + quality
          const recentJobs = await fsQueryJobsByUid(env, user.uid, 20).catch(() => []);
          const duplicate = recentJobs.find(
            (j) =>
              !j.deleted &&
              (j.status === 'queued' || j.status === 'running') &&
              j.mediaUrl === mediaUrl &&
              j.destination === destination &&
              (j.quality || '') === quality &&
              now - Number(j.createdAt || 0) < 10 * 60 * 1000
          );
          if (duplicate) {
            return jsonResp({ ok: true, job: duplicate, deduplicated: true });
          }

          const jobId = `job_${now}_${randomHex(4)}`;
          const isAudio = quality === 'audio' || quality === 'audio_mp3' || quality === 'audio_low';
          const rawTitle = String(body.title || 'ملف وسائط').trim().replace(/[\\/:*?"<>|]/g, '_');
          const fileName = rawTitle.endsWith(isAudio ? '.mp3' : '.mp4')
            ? rawTitle
            : `${rawTitle}.${isAudio ? 'mp3' : 'mp4'}`;

          const job = {
            id: jobId,
            uid: user.uid,
            source: 'media_url',
            destination,
            lane: 'light',
            status: 'queued',
            fileName,
            mimeType: isAudio ? 'audio/mpeg' : 'video/mp4',
            totalBytes: Number(body.estimatedBytes || 0),
            bytesTransferred: 0,
            speedBps: 0,
            queuePosition: 1,
            telegramChatId: user.telegramChatId || null,
            mediaUrl,
            quality,
            driveFolderId: body.folderId || user.settings.defaultFolderId || null,
            driveFolderName: body.folderName || user.settings.defaultFolderName || 'درايف',
            explicitFolder: Boolean(body.folderId),
            errorMessageAr: null,
            createdAt: now,
            updatedAt: now,
          };

          await fsSet(env, `jobs/${jobId}`, job, false);
          const dRes = await dispatchCloudWorker(env, { job_id: jobId, max_minutes: '40' });
          return jsonResp({ ok: true, job, workerDispatched: Boolean(dRes && dRes.ok) });
        }

        // POST /api/jobs/start-batch (YouTube Playlist batch enqueue)
        if (request.method === 'POST' && path === '/api/jobs/start-batch') {
          const body = await request.json().catch(() => ({}));
          const rawItems = Array.isArray(body.items) ? body.items.slice(0, 100) : [];
          if (rawItems.length === 0) {
            return jsonResp({ errorAr: 'اختر فيديو واحداً على الأقل من القائمة.' }, 400);
          }
          const destination =
            body.destination === 'telegram'
              ? 'telegram'
              : body.destination === 'phone'
              ? 'phone'
              : 'drive';
          if ((destination === 'drive' || destination === 'phone') && !user.driveLinked) {
            return jsonResp({ errorAr: 'يرجى ربط حساب درايف من الإعدادات أولاً.' }, 400);
          }
          if (destination === 'telegram' && !user.telegramChatId) {
            return jsonResp({ errorAr: 'يرجى ربط حساب تليجرام من الإعدادات أولاً.' }, 400);
          }
          const quality = ['best', '1080', '720', '480', '360', 'audio', 'audio_mp3', 'audio_low'].includes(body.quality)
            ? body.quality
            : user.settings.defaultQuality;
          const isAudio = quality === 'audio' || quality === 'audio_mp3' || quality === 'audio_low';
          const folderId = body.folderId || user.settings.defaultFolderId || null;
          const folderName = body.folderName || user.settings.defaultFolderName || 'درايف';
          const explicitFolder = Boolean(body.folderId);

          const recentJobs = await fsQueryJobsByUid(env, user.uid, 40).catch(() => []);
          const activeKeys = new Set(
            recentJobs
              .filter((j) => !j.deleted && (j.status === 'queued' || j.status === 'running'))
              .map((j) => `${j.mediaUrl}|${j.destination}|${j.quality || ''}`)
          );

          const now = Date.now();
          const toWrite = [];
          let skippedCount = 0;
          for (let idx = 0; idx < rawItems.length; idx++) {
            const it = rawItems[idx] || {};
            const mediaUrl = String(it.url || '').trim();
            if (!mediaUrl.startsWith('http://') && !mediaUrl.startsWith('https://')) continue;
            const key = `${mediaUrl}|${destination}|${quality}`;
            if (activeKeys.has(key)) {
              skippedCount++;
              continue;
            }
            activeKeys.add(key);
            const rawTitle = String(it.title || `فيديو ${idx + 1}`).trim().replace(/[\/:*?"<>|]/g, '_');
            const ext = quality === 'audio' ? '.m4a' : isAudio ? '.mp3' : '.mp4';
            const fileName = rawTitle.endsWith(ext) ? rawTitle : `${rawTitle}${ext}`;
            const jobId = `job_${now + idx}_${randomHex(4)}`;
            const estBytes = Number(it.estimatedBytes || 0);
            toWrite.push({
              id: jobId,
              uid: user.uid,
              source: 'media_url',
              destination,
              lane: 'light',
              status: 'queued',
              fileName,
              mimeType: quality === 'audio' ? 'audio/mp4' : isAudio ? 'audio/mpeg' : 'video/mp4',
              totalBytes: estBytes > 0 ? estBytes : 0,
              bytesTransferred: 0,
              speedBps: 0,
              queuePosition: idx + 1,
              telegramChatId: user.telegramChatId || null,
              mediaUrl,
              quality,
              driveFolderId: folderId,
              driveFolderName: folderName,
              explicitFolder,
              errorMessageAr: null,
              createdAt: now + idx,
              updatedAt: now + idx,
            });
          }
          for (let i = 0; i < toWrite.length; i += 6) {
            const chunk = toWrite.slice(i, i + 6);
            await Promise.all(chunk.map((job) => fsSet(env, `jobs/${job.id}`, job, false)));
          }
          const queuedCount = toWrite.length;
          let workerDispatched = false;
          if (queuedCount > 0) {
            const dRes = await dispatchCloudWorker(env, { max_minutes: '40' });
            workerDispatched = Boolean(dRes && dRes.ok);
          }
          return jsonResp({ ok: true, queuedCount, skippedCount, workerDispatched });
        }

        // POST /api/jobs/:jobId/action
        const actionMatch = path.match(/^\/api\/jobs\/([^/]+)\/action$/);
        if (request.method === 'POST' && actionMatch) {
          const jobId = decodeURIComponent(actionMatch[1]);
          const body = await request.json().catch(() => ({}));
          const action = String(body.action || '').trim();
          const job = await fsGet(env, `jobs/${jobId}`);
          if (!job || job.uid !== user.uid) {
            return jsonResp({ errorAr: 'المهمة غير موجودة.' }, 404);
          }

          if (action === 'pause') {
            await fsSet(env, `jobs/${jobId}`, { status: 'paused', updatedAt: Date.now() }, true);
          } else if (action === 'cancel') {
            await fsSet(env, `jobs/${jobId}`, { status: 'cancelled', updatedAt: Date.now() }, true);
          } else if (action === 'resume') {
            await fsSet(
              env,
              `jobs/${jobId}`,
              { status: 'queued', errorMessageAr: null, updatedAt: Date.now() },
              true
            );
            ctx.waitUntil(
              dispatchCloudWorker(env, { job_id: jobId, max_minutes: '40' })
            );
          }
          return jsonResp({ ok: true });
        }

        // POST /api/jobs/:jobId/cleanup-phone-temp (deletes temporary Drive bridge file + job doc ONLY after phone download succeeds)
        const cleanupMatch = path.match(/^\/api\/jobs\/([^/]+)\/cleanup-phone-temp$/);
        if (request.method === 'POST' && cleanupMatch) {
          const jobId = decodeURIComponent(cleanupMatch[1]);
          const job = await fsGet(env, `jobs/${jobId}`);
          if (!job || job.uid !== user.uid || job.destination !== 'phone') {
            return jsonResp({ ok: true, skipped: true });
          }
          let driveDeleted = false;
          if (job.driveFileId && user.driveLinked) {
            try {
              const accessToken = await getValidDriveAccessToken(user, env);
              const delRes = await fetch(
                `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(job.driveFileId)}`,
                { method: 'DELETE', headers: { Authorization: `Bearer ${accessToken}` } }
              );
              driveDeleted = delRes.ok || delRes.status === 404;
            } catch {
              driveDeleted = false;
            }
          }
          await fsDelete(env, `jobs/${jobId}`).catch(() => {});
          return jsonResp({ ok: true, driveDeleted });
        }

        // DELETE /api/jobs/:jobId
        const deleteJobMatch = path.match(/^\/api\/jobs\/([^/]+)$/);
        if (request.method === 'DELETE' && deleteJobMatch) {
          const jobId = decodeURIComponent(deleteJobMatch[1]);
          const job = await fsGet(env, `jobs/${jobId}`);
          if (job && job.uid === user.uid) {
            if (job.status === 'queued' || job.status === 'running') {
              await fsSet(env, `jobs/${jobId}`, { status: 'cancelled', deleted: true, updatedAt: Date.now() }, true).catch(() => {});
            }
            await fsDelete(env, `jobs/${jobId}`);
          }
          return jsonResp({ ok: true });
        }

        // Admin endpoints (50-friend allowlist)
        if (path.startsWith('/api/admin/members')) {
          if (!user.isAdmin) {
            return jsonResp({ errorAr: 'هذه الميزة متاحة للمدير فقط.' }, 403);
          }

          if (request.method === 'GET' && path === '/api/admin/members') {
            const docs = await fsList(env, 'allowed_members', 100);
            const members = docs
              .map((d) => ({
                email: String(d.email || d._id || ''),
                note: String(d.note || ''),
                addedAt: Number(d.addedAt || 0),
              }))
              .sort((a, b) => b.addedAt - a.addedAt);
            return jsonResp({ members, maxMembers: MAX_ALLOWED_MEMBERS });
          }

          if (request.method === 'POST' && path === '/api/admin/members') {
            const body = await request.json().catch(() => ({}));
            const email = String(body.email || '').trim().toLowerCase();
            const note = String(body.note || '').trim();
            if (!email || !email.includes('@')) {
              return jsonResp({ errorAr: 'أدخل بريداً إلكترونياً صحيحاً.' }, 400);
            }
            const current = await fsList(env, 'allowed_members', 100);
            if (current.length >= MAX_ALLOWED_MEMBERS) {
              return jsonResp({ errorAr: 'وصلت إلى الحد الأقصى (50 صديقاً).' }, 400);
            }
            await fsSet(
              env,
              `allowed_members/${encodeURIComponent(email)}`,
              { email, note, addedAt: Date.now() },
              false
            );
            return jsonResp({ ok: true });
          }

          const delMemberMatch = path.match(/^\/api\/admin\/members\/(.+)$/);
          if (request.method === 'DELETE' && delMemberMatch) {
            const email = decodeURIComponent(delMemberMatch[1]).trim().toLowerCase();
            await fsDelete(env, `allowed_members/${encodeURIComponent(email)}`);
            return jsonResp({ ok: true });
          }
        }

        // Owner-only StudyAlert & MEDBOT-JS smart forwarder endpoints (strictly isolated to ADMIN_EMAIL)
        if (path.startsWith('/api/study/')) {
          if (!user.isAdmin) {
            return jsonResp({ errorAr: 'هذه الميزة مخصصة لمشرف التطبيق فقط.' }, 403);
          }

          const DEFAULT_STUDY_EXCLUDE =
            'استبعد الرسائل التي لا تضيف قيمة دراسية مثل: الدردشة الجانبية، التحيات والتهاني، الميمز، الملصقات، إعلانات الدورات المدفوعة أو القنوات الأخرى، الروابط الترويجية، الاستطلاعات غير الأكاديمية، والرسائل المكررة أو القصيرة جدًا بدون معلومات.';
          const DEFAULT_FWD_CFG = {
            enabled: false,
            target: '',
            dryRun: true,
            sendContextHeader: true,
            minConfidence: 0.85,
            delaySeconds: 3,
            excludeRules: DEFAULT_STUDY_EXCLUDE,
            blockedKeywords: '',
            includeVideos: true,
            includeAudio: true,
            includePhotos: true,
            includeDocuments: true,
            includeLinks: true,
            sourceChannelIds: [],
          };

          const getEdgeStudyCfg = async () => {
            const d = (await fsGet(env, 'study_assistant/config').catch(() => null)) || {};
            return {
              telegramApiId: Number(d.telegramApiId || 0) || null,
              hasApiHash: Boolean(d.telegramApiHashEnc),
              hasSession: Boolean(d.telegramSessionEnc),
              hasGemini: Boolean(d.geminiApiKeyEnc),
              hasGroq: Boolean(d.groqApiKeyEnc),
              hasOpenrouter: Boolean(d.openrouterApiKeyEnc),
              geminiApiKeyEnc: d.geminiApiKeyEnc || '',
              groqApiKeyEnc: d.groqApiKeyEnc || '',
              openrouterApiKeyEnc: d.openrouterApiKeyEnc || '',
              monitoredChannels: Array.isArray(d.monitoredChannels) ? d.monitoredChannels : [],
              cachedChannels: Array.isArray(d.cachedChannels) ? d.cachedChannels : [],
              lastAiProvider: String(d.lastAiProvider || ''),
              lastAiModel: String(d.lastAiModel || ''),
              lastAiStatus: String(d.lastAiStatus || 'ready'),
              cooldownUntil: Number(d.cooldownUntil || 0),
            };
          };

          const getEdgeFwdCfg = async () => {
            const d = (await fsGet(env, 'study_assistant/forward_config').catch(() => null)) || {};
            return {
              enabled: Boolean(d.enabled),
              target: String(d.target || '').trim(),
              dryRun: d.dryRun !== false,
              sendContextHeader: d.sendContextHeader !== false,
              minConfidence: Math.max(0.5, Math.min(0.99, Number(d.minConfidence ?? 0.85))),
              delaySeconds: Math.max(1, Math.min(30, Number(d.delaySeconds ?? 3))),
              excludeRules: typeof d.excludeRules === 'string' ? d.excludeRules : DEFAULT_STUDY_EXCLUDE,
              blockedKeywords: String(d.blockedKeywords || ''),
              includeVideos: d.includeVideos !== false,
              includeAudio: d.includeAudio !== false,
              includePhotos: d.includePhotos !== false,
              includeDocuments: d.includeDocuments !== false,
              includeLinks: d.includeLinks !== false,
              sourceChannelIds: Array.isArray(d.sourceChannelIds) ? d.sourceChannelIds.map(String) : [],
            };
          };

          const computeEdgeFwdStats = (logs) => {
            const s = { total: logs.length, forwarded: 0, dry_run: 0, skipped: 0, review: 0, error: 0 };
            for (const item of logs) {
              const st = String(item?.status || '').toLowerCase();
              if (st in s) s[st] += 1;
            }
            return s;
          };

          const enqueueStudyTask = async (action, payload = {}) => {
            const taskId = `st_${Date.now()}_${randomHex(4)}`;
            const taskDoc = {
              id: taskId,
              action,
              status: 'queued',
              payload,
              result: null,
              errorAr: null,
              createdAt: Date.now(),
              updatedAt: Date.now(),
            };
            await fsSet(env, `study_tasks/${taskId}`, taskDoc, false);
            const dispatched = await dispatchCloudWorker(env, { study_task_id: taskId, max_minutes: '10' });
            return { ok: true, queued: true, taskId, workerDispatched: Boolean(dispatched && dispatched.ok) };
          };

          const safeDecryptEdge = async (enc) => {
            if (!enc) return '';
            try { return await decryptSecret(enc, env); } catch { return ''; }
          };

          const parseJsonEdge = (raw) => {
            let txt = String(raw || '').trim();
            if (txt.startsWith('```')) {
              const lines = txt.split('\n');
              if (lines.length && lines[0].startsWith('```')) lines.shift();
              if (lines.length && lines[lines.length - 1].startsWith('```')) lines.pop();
              txt = lines.join('\n').trim();
            }
            const s = txt.indexOf('{');
            const e = txt.lastIndexOf('}');
            if (s >= 0 && e >= s) txt = txt.slice(s, e + 1);
            return JSON.parse(txt);
          };

          const runEdgeAiJson = async (cfg, prompt, inlineMedia = null) => {
            const gKey = await safeDecryptEdge(cfg.geminiApiKeyEnc);
            const grKey = await safeDecryptEdge(cfg.groqApiKeyEnc);
            const orKey = await safeDecryptEdge(cfg.openrouterApiKeyEnc);
            const errs = [];
            const isImg = Boolean(inlineMedia && String(inlineMedia.mimeType || '').startsWith('image/'));
            const isPdf = Boolean(inlineMedia && inlineMedia.mimeType === 'application/pdf');
            if (gKey) {
              const gParts = [{ text: prompt }];
              if (inlineMedia && inlineMedia.base64 && (isImg || isPdf)) {
                gParts.push({ inline_data: { mime_type: inlineMedia.mimeType, data: inlineMedia.base64 } });
              }
              const gModels = (isImg || isPdf)
                ? ['gemini-4-neon', 'gemini-4-carbon', 'gemini-helium', 'gemini-4-hydrogen', 'gemini-3.8-flash', 'gemini-3.5-flash-lite']
                : ['gemini-helium', 'gemini-4-neon', 'gemini-4-hydrogen', 'gemini-3.8-flash', 'gemini-3.5-flash-lite'];
              for (const model of gModels) {
                try {
                  const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`, {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json', 'x-goog-api-key': gKey },
                    body: JSON.stringify({
                      contents: [{ parts: gParts }],
                      generationConfig: { temperature: 0.1, responseMimeType: 'application/json' },
                    }),
                  });
                  if (!r.ok) { errs.push(`Gemini ${model} HTTP ${r.status}`); continue; }
                  const j = await r.json();
                  const t = (j?.candidates?.[0]?.content?.parts || []).map((p) => p?.text || '').join('\n');
                  return { data: parseJsonEdge(t), provider: 'Gemini', model };
                } catch (e) { errs.push(String(e?.message || e)); }
              }
            }
            if (!isPdf && grKey) {
              const uContent = isImg
                ? [{ type: 'text', text: prompt }, { type: 'image_url', image_url: { url: `data:${inlineMedia.mimeType};base64,${inlineMedia.base64}` } }]
                : prompt;
              const grModels = isImg
                ? ['qwen/qwen3.8-27b', 'meta-llama/llama-4-scout-17b-16e-instruct']
                : ['openai/gpt-oss-120b', 'qwen/qwen3.8-27b', 'llama-3.3-70b-versatile'];
              for (const model of grModels) {
                try {
                  const r = await fetch('https://api.groq.com/openai/v1/chat/completions', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${grKey}` },
                    body: JSON.stringify({ model, messages: [{ role: 'user', content: uContent }], temperature: 0.1, response_format: { type: 'json_object' } }),
                  });
                  if (!r.ok) { errs.push(`Groq ${model} HTTP ${r.status}`); continue; }
                  const j = await r.json();
                  return { data: parseJsonEdge(j?.choices?.[0]?.message?.content || ''), provider: 'Groq', model };
                } catch (e) { errs.push(String(e?.message || e)); }
              }
            }
            if (!isPdf && orKey) {
              const uContent = isImg
                ? [{ type: 'text', text: prompt }, { type: 'image_url', image_url: { url: `data:${inlineMedia.mimeType};base64,${inlineMedia.base64}` } }]
                : prompt;
              const orModels = isImg
                ? ['google/gemma-4-31b-it:free', 'nvidia/nemotron-3.5-super-vl:free', 'openrouter/free']
                : ['nvidia/nemotron-3-ultra-550b-a55b:free', 'google/gemma-4-31b-it:free', 'openrouter/free'];
              for (const model of orModels) {
                try {
                  const r = await fetch('https://openrouter.ai/api/v1/chat/completions', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${orKey}`, 'HTTP-Referer': 'https://naqel-cloud-engine.app', 'X-Title': 'NaqelStudyAI' },
                    body: JSON.stringify({ model, messages: [{ role: 'user', content: uContent }], temperature: 0.1, response_format: { type: 'json_object' } }),
                  });
                  if (!r.ok) { errs.push(`OpenRouter ${model} HTTP ${r.status}`); continue; }
                  const j = await r.json();
                  return { data: parseJsonEdge(j?.choices?.[0]?.message?.content || ''), provider: 'OpenRouter', model };
                } catch (e) { errs.push(String(e?.message || e)); }
              }
            }
            throw new Error(errs.length ? errs.slice(0, 3).join(' | ') : 'يرجى إدخال مفتاح Gemini أو Groq أو OpenRouter أولاً.');
          };

          const transferBotUser = (env.TELEGRAM_BOT_USERNAME || DEFAULT_BOT_USERNAME).trim().replace(/^@/, '');
          const transferBotId = String(env.TELEGRAM_BOT_TOKEN || '').trim().split(':')[0].replace(/[^0-9]/g, '');
          const normalizeTgTarget = (raw) => {
            let s = String(raw || '').trim();
            s = s.replace(/^https?:\/\//i, '').replace(/^(?:www\.)?(?:t\.me|telegram\.me|telegram\.dog)\//i, '');
            s = s.split(/[/?#]/)[0].trim().replace(/^@+/, '').toLowerCase();
            return s;
          };
          const isTransferBotTarget = (raw) => {
            const cleaned = normalizeTgTarget(raw);
            if (!cleaned) return false;
            if (transferBotUser && cleaned === transferBotUser.toLowerCase()) return true;
            if (transferBotId && (cleaned === transferBotId || cleaned.replace(/^-?(?:100)?/, '') === transferBotId)) return true;
            return false;
          };

          if (request.method === 'GET' && path === '/api/study/health') {
            const [cfg, fwd, logs] = await Promise.all([
              getEdgeStudyCfg(),
              getEdgeFwdCfg(),
              fsList(env, 'study_forward_logs', 150).catch(() => []),
            ]);
            const nowSec = Date.now() / 1000;
            const remaining = Math.max(0, Math.floor((cfg.cooldownUntil || 0) - nowSec));
            const forwardLive = Boolean(fwd.enabled && !fwd.dryRun && fwd.target);
            return jsonResp({
              ok: true,
              transferBotUsername: transferBotUser,
              hasAi: cfg.hasGemini || cfg.hasGroq || cfg.hasOpenrouter,
              hasGemini: cfg.hasGemini,
              hasGroq: cfg.hasGroq,
              hasOpenrouter: cfg.hasOpenrouter,
              hasMtproto: Boolean(cfg.telegramApiId && cfg.hasApiHash),
              telegramApiId: cfg.telegramApiId,
              telegramAuthorized: cfg.hasSession,
              monitoredCount: cfg.monitoredChannels.length,
              aiStatus: cfg.lastAiStatus,
              aiProvider: cfg.lastAiProvider,
              aiModel: cfg.lastAiModel,
              telegramSafety: { readOnly: !forwardLive, forwardLive, floodWaitSeconds: remaining, status: remaining > 0 ? 'cooldown' : 'protected' },
              forwardStatus: { enabled: fwd.enabled, dryRun: fwd.dryRun, targetConfigured: Boolean(fwd.target), stats: computeEdgeFwdStats(logs) },
            });
          }

          if (request.method === 'POST' && path === '/api/study/config') {
            const body = await request.json().catch(() => ({}));
            const patch = { updatedAt: Date.now() };
            const apiIdNum = Number(body.telegramApiId ?? body.telegram_api_id ?? 0);
            if (Number.isFinite(apiIdNum) && apiIdNum > 0) patch.telegramApiId = apiIdNum;
            const apiHash = String(body.telegramApiHash ?? body.telegram_api_hash ?? '').trim();
            if (apiHash) patch.telegramApiHashEnc = await encryptSecret(apiHash, env);
            const gKey = String(body.geminiApiKey ?? body.gemini_api_key ?? '').trim();
            if (gKey) patch.geminiApiKeyEnc = await encryptSecret(gKey, env);
            const grKey = String(body.groqApiKey ?? body.groq_api_key ?? '').trim();
            if (grKey) patch.groqApiKeyEnc = await encryptSecret(grKey, env);
            const orKey = String(body.openrouterApiKey ?? body.openrouter_api_key ?? '').trim();
            if (orKey) patch.openrouterApiKeyEnc = await encryptSecret(orKey, env);
            await fsSet(env, 'study_assistant/config', patch, true);
            return jsonResp({ ok: true, status: 'saved' });
          }

          const delKeyMatch = path.match(/^\/api\/study\/config\/key\/([^/]+)$/);
          if (request.method === 'DELETE' && delKeyMatch) {
            const kName = decodeURIComponent(delKeyMatch[1]).trim().toLowerCase();
            const map = {
              gemini: 'geminiApiKeyEnc',
              groq: 'groqApiKeyEnc',
              openrouter: 'openrouterApiKeyEnc',
              telegram_api_hash: 'telegramApiHashEnc',
              telegram_session: 'telegramSessionEnc',
            };
            if (!map[kName]) return jsonResp({ errorAr: 'اسم المفتاح غير صالح.' }, 400);
            await fsSet(env, 'study_assistant/config', { [map[kName]]: '', updatedAt: Date.now() }, true);
            return jsonResp({ ok: true });
          }

          if (request.method === 'POST' && path === '/api/study/auth/logout') {
            await fsSet(env, 'study_assistant/config', { telegramSessionEnc: '', phoneCodeHashesEnc: '', updatedAt: Date.now() }, true);
            return jsonResp({ ok: true });
          }

          if (request.method === 'POST' && path === '/api/study/cooldown/clear') {
            const cfg = await getEdgeStudyCfg();
            const remainingSec = Math.max(0, Math.ceil(Number(cfg.cooldownUntil || 0) - Date.now() / 1000));
            if (remainingSec > 0 && remainingSec <= 86400) {
              return jsonResp({
                errorAr: `لا يمكن إزالة التهدئة أثناء سريان مهلة تليجرام الفعلية (متبقي ${remainingSec} ثانية) لحماية حسابك الشخصي من التقييد.`,
                remainingSec,
              }, 400);
            }
            await fsSet(env, 'study_assistant/config', { cooldownUntil: 0, updatedAt: Date.now() }, true);
            return jsonResp({ ok: true });
          }

          const normalizeStudyPhone = (raw) => {
            const cleaned = String(raw || '').replace(/[\s\-()]+/g, '').trim();
            if (!cleaned) return '';
            if (cleaned.startsWith('00')) return '+' + cleaned.slice(2);
            return cleaned.startsWith('+') ? cleaned : '+' + cleaned;
          };

          if (request.method === 'POST' && path === '/api/study/auth/send-code') {
            const body = await request.json().catch(() => ({}));
            const phone = normalizeStudyPhone(body.phone);
            if (!phone || phone.length < 8) return jsonResp({ errorAr: 'يرجى إدخال رقم الهاتف مع رمز الدولة (مثل +967...).' }, 400);
            const cfg = await getEdgeStudyCfg();
            if (!cfg.telegramApiId || !cfg.hasApiHash) {
              return jsonResp({ errorAr: 'احفظ Telegram API ID و API Hash أولاً من بطاقة المفاتيح.' }, 400);
            }
            return jsonResp(await enqueueStudyTask('send_code', { phone }));
          }

          if (request.method === 'POST' && path === '/api/study/auth/verify') {
            const body = await request.json().catch(() => ({}));
            const phone = normalizeStudyPhone(body.phone);
            const code = String(body.code || '').replace(/\s+/g, '').trim();
            const pwd = body.password ? String(body.password) : '';
            if (!phone || !code) return jsonResp({ errorAr: 'أدخل رقم الهاتف ورمز التحقق.' }, 400);
            const cfg = await getEdgeStudyCfg();
            if (!cfg.telegramApiId || !cfg.hasApiHash) {
              return jsonResp({ errorAr: 'احفظ Telegram API ID و API Hash أولاً من بطاقة المفاتيح.' }, 400);
            }
            const payload = { phone, code };
            if (pwd) payload.passwordEnc = await encryptSecret(pwd, env);
            return jsonResp(await enqueueStudyTask('verify_code', payload));
          }

          if (request.method === 'GET' && path === '/api/study/channels') {
            const cfg = await getEdgeStudyCfg();
            const monitoredSet = new Set(cfg.monitoredChannels.map((c) => String(c.id)));
            const baseList = cfg.cachedChannels.length ? cfg.cachedChannels : cfg.monitoredChannels.map((c) => ({ ...c, isPrivate: !c.username }));
            return jsonResp({ channels: baseList.map((c) => ({ ...c, isMonitored: monitoredSet.has(String(c.id)) })) });
          }

          if (request.method === 'POST' && path === '/api/study/channels/refresh') {
            return jsonResp(await enqueueStudyTask('list_channels'));
          }

          if (request.method === 'POST' && path === '/api/study/channels/select') {
            const body = await request.json().catch(() => ({}));
            const ids = Array.isArray(body.channelIds ?? body.channel_ids) ? (body.channelIds ?? body.channel_ids).map(String) : [];
            const idSet = new Set(ids);
            const cfg = await getEdgeStudyCfg();
            const sourceList = cfg.cachedChannels.length ? cfg.cachedChannels : cfg.monitoredChannels;
            const chosen = sourceList.filter((c) => idSet.has(String(c.id))).map((c) => ({ id: String(c.id), title: String(c.title || 'قناة دراسية'), username: c.username || null }));
            const updatedCached = cfg.cachedChannels.map((c) => ({ ...c, isMonitored: idSet.has(String(c.id)) }));
            await fsSet(env, 'study_assistant/config', { monitoredChannels: chosen, cachedChannels: updatedCached, updatedAt: Date.now() }, true);
            return jsonResp({ ok: true, count: chosen.length, channels: chosen });
          }

          if (request.method === 'GET' && path === '/api/study/events') {
            const docs = await fsList(env, 'study_events', 200).catch(() => []);
            const nowYemen = new Date(Date.now() + 3 * 3600 * 1000);
            const today = nowYemen.toISOString().slice(0, 10);
            const in5 = new Date(nowYemen.getTime() + 5 * 86400 * 1000).toISOString().slice(0, 10);
            const rank = { exam: 0, cancellation: 1, assignment: 2, lecture: 3, announcement: 4 };
            const events = docs
              .filter((d) => d && d.title)
              .map((d) => {
                const ev = { ...d, id: String(d.id || d._id || '') };
                if (ev.date) {
                  if (ev.date < today) ev.isUrgent = false;
                  else if (ev.date <= in5 && ['exam', 'cancellation', 'lecture', 'assignment'].includes(ev.eventType)) ev.isUrgent = true;
                  else if (ev.date > in5) ev.isUrgent = false;
                }
                return ev;
              })
              .sort((a, b) => {
                const bOf = (x) => (!x.date ? (x.isUrgent ? 0 : 2) : x.date < today ? 3 : x.isUrgent ? 0 : 1);
                const ba = bOf(a), bb = bOf(b);
                if (ba !== bb) return ba - bb;
                if (a.date !== b.date) return (ba === 3 ? (b.date || '').localeCompare(a.date || '') : (a.date || '9999').localeCompare(b.date || '9999'));
                return (rank[a.eventType] ?? 5) - (rank[b.eventType] ?? 5);
              });
            return jsonResp({ events });
          }

          if (request.method === 'POST' && path === '/api/study/events') {
            const b = await request.json().catch(() => ({}));
            const title = String(b.title || '').trim();
            if (!title) return jsonResp({ errorAr: 'عنوان الموعد مطلوب.' }, 400);
            const msgId = Number(b.messageId || Date.now());
            const chId = String(b.channelId || 'manual');
            const id = String(b.id || `${chId}_${msgId}`);
            const ev = {
              id,
              channelId: chId,
              channelTitle: String(b.channelTitle || 'إضافة يدوية'),
              messageId: msgId,
              eventType: ['lecture', 'exam', 'assignment', 'cancellation', 'announcement'].includes(String(b.eventType)) ? String(b.eventType) : 'announcement',
              course: String(b.course || 'عام').trim(),
              title,
              date: b.date ? String(b.date).trim() : null,
              startTime: b.startTime ? String(b.startTime).trim() : null,
              endTime: b.endTime ? String(b.endTime).trim() : null,
              locationOrLink: b.locationOrLink ? String(b.locationOrLink).trim() : null,
              notes: String(b.notes || '').trim(),
              rawText: String(b.rawText || title).trim(),
              isUrgent: Boolean(b.isUrgent),
              createdAt: new Date().toISOString(),
            };
            await fsSet(env, `study_events/${encodeURIComponent(id)}`, ev, true);
            return jsonResp({ ok: true, event: ev });
          }

          const delEvMatch = path.match(/^\/api\/study\/events\/([^/]+)$/);
          if (request.method === 'DELETE' && delEvMatch) {
            await fsDelete(env, `study_events/${encodeURIComponent(decodeURIComponent(delEvMatch[1]))}`);
            return jsonResp({ ok: true });
          }

          if (request.method === 'POST' && path === '/api/study/analyze') {
            const b = await request.json().catch(() => ({}));
            const text = String(b.text || '').trim();
            const rawB64 = String(b.fileBase64 || '').trim();
            const mimeType = String(b.mimeType || '').trim();
            const fileName = String(b.fileName || '').trim();
            if (!text && !rawB64) return jsonResp({ errorAr: 'أدخل نصاً أو اختر صورة/ملف PDF أولاً.' }, 400);
            const cfg = await getEdgeStudyCfg();
            const nowYemen = new Date(Date.now() + 3 * 3600 * 1000);
            const today = nowYemen.toISOString().slice(0, 10);
            const in5 = new Date(nowYemen.getTime() + 5 * 86400 * 1000).toISOString().slice(0, 10);
            const inlineMedia = rawB64 && mimeType ? { mimeType, base64: rawB64.includes(',') ? rawB64.split(',', 2)[1] : rawB64 } : null;
            const prompt =
              `أنت مساعد أكاديمي طبي فائق الدقة. استخرج جميع المواعيد والمهام الدراسية من المحتوى.\n` +
              `اليوم (بتوقيت اليمن UTC+3): ${today} | نطاق العاجل: ${today} إلى ${in5}\n` +
              (fileName ? `اسم الملف: ${fileName}\n` : '') +
              `أعد JSON فقط: {"is_study_related":bool,"items":[{"event_type":"lecture|exam|assignment|cancellation|announcement","course":"المادة","title":"عنوان","date":"YYYY-MM-DD|null","start_time":"HH:MM|null","end_time":"HH:MM|null","location_or_link":"المكان|null","notes":"تفاصيل","is_urgent":bool}]}\n` +
              (text ? `\nالنص:\n${text.slice(0, 12000)}` : '');
            const { data, provider, model } = await runEdgeAiJson(cfg, prompt, inlineMedia);
            const items = data?.is_study_related && Array.isArray(data.items) ? data.items : [];
            const saved = [];
            const baseMsgId = Date.now();
            for (let i = 0; i < items.length; i++) {
              const it = items[i];
              const mId = items.length > 1 ? baseMsgId * 10 + i : baseMsgId;
              const id = `direct_${mId}`;
              const ev = {
                id,
                channelId: 'direct',
                channelTitle: String(b.channelTitle || 'تحليل مباشر'),
                messageId: mId,
                eventType: ['lecture', 'exam', 'assignment', 'cancellation', 'announcement'].includes(String(it?.event_type)) ? String(it.event_type) : 'announcement',
                course: String(it?.course || 'عام').trim(),
                title: String(it?.title || 'موعد دراسي').trim(),
                date: it?.date && /^\d{4}-\d{2}-\d{2}$/.test(String(it.date)) ? String(it.date) : null,
                startTime: it?.start_time ? String(it.start_time).slice(0, 5) : null,
                endTime: it?.end_time ? String(it.end_time).slice(0, 5) : null,
                locationOrLink: it?.location_or_link ? String(it.location_or_link).trim() : null,
                notes: String(it?.notes || '').trim(),
                rawText: text.slice(0, 800) || `[ملف: ${fileName || mimeType}]`,
                isUrgent: Boolean(it?.is_urgent),
                createdAt: new Date().toISOString(),
              };
              await fsSet(env, `study_events/${encodeURIComponent(id)}`, ev, true);
              saved.push(ev);
            }
            return jsonResp({ ok: true, extracted: saved.length > 0, count: saved.length, events: saved, provider, model });
          }

          if (request.method === 'POST' && path === '/api/study/summarize-page') {
            const b = await request.json().catch(() => ({}));
            const text = String(b.text || '').trim();
            const pageNumber = Number(b.pageNumber || 1);
            const fileName = String(b.fileName || '').trim();
            const mode = String(b.mode || 'summary').trim().toLowerCase();
            if (!text || text.length < 15) {
              return jsonResp({ errorAr: 'لا يوجد نص كافٍ في هذه الصفحة للتلخيص (قد تكون مصوّرة).' }, 400);
            }
            const cfg = await getEdgeStudyCfg();
            const isQuestions = mode === 'questions';
            const prompt = isQuestions
              ? `أنت أستاذ جامعي ومساعد دراسي طبي فائق الدقة. أنشئ 4 إلى 6 أسئلة مراجعة قصيرة ومباشرة مع إجاباتها النموذجية المختصرة بالعربية (مع الحفاظ على المصطلحات الطبية/العلمية الإنجليزية كما هي) استناداً فقط إلى نص الصفحة التالية.\n` +
                (fileName ? `اسم الملف: ${fileName} | صفحة ${pageNumber}\n` : `صفحة ${pageNumber}\n`) +
                `أعد JSON فقط بهذا الشكل: {"title":"عنوان مختصر للموضوع","summary":"جملة تمهيدية قصيرة عن محتوى الصفحة","key_points":["س1: ... — ج: ..."],"terms":["مصطلح مهم: تعريف مختصر"]}\n` +
                `النص:\n${text.slice(0, 14000)}`
              : `أنت أستاذ جامعي ومساعد دراسي طبي فائق الدقة. لخّص الصفحة التالية بالعربية بوضوح وإيجاز (مع الإبقاء على المصطلحات الطبية والعلمية الإنجليزية بين قوسين عند الحاجة) استناداً فقط إلى النص المرفق.\n` +
                (fileName ? `اسم الملف: ${fileName} | صفحة ${pageNumber}\n` : `صفحة ${pageNumber}\n`) +
                `أعد JSON فقط بهذا الشكل: {"title":"عنوان مختصر للصفحة","summary":"ملخص مركز في 2-4 جمل","key_points":["نقطة رئيسية 1","نقطة رئيسية 2"],"terms":["المصطلح: شرح مختصر"]}\n` +
                `النص:\n${text.slice(0, 14000)}`;
            const { data, provider, model } = await runEdgeAiJson(cfg, prompt);
            const title = String(data?.title || `ملخص صفحة ${pageNumber}`).trim();
            const summary = String(data?.summary || '').trim();
            const keyPoints = Array.isArray(data?.key_points)
              ? data.key_points.map((x) => String(x || '').trim()).filter(Boolean).slice(0, 10)
              : [];
            const terms = Array.isArray(data?.terms)
              ? data.terms.map((x) => String(x || '').trim()).filter(Boolean).slice(0, 10)
              : [];
            return jsonResp({ ok: true, title, summary, keyPoints, terms, provider, model, pageNumber, mode });
          }

          if (request.method === 'POST' && path === '/api/study/sync') {
            const body = await request.json().catch(() => ({}));
            return jsonResp(await enqueueStudyTask('sync_events', { limit: Number(url.searchParams.get('limit') || body.limit || 8), force: url.searchParams.get('force') === 'true' || Boolean(body.force) }));
          }

          if (request.method === 'GET' && path === '/api/study/forward/config') {
            const [config, logs, cfg] = await Promise.all([getEdgeFwdCfg(), fsList(env, 'study_forward_logs', 150).catch(() => []), getEdgeStudyCfg()]);
            const nowSec = Date.now() / 1000;
            const remaining = Math.max(0, Math.floor((cfg.cooldownUntil || 0) - nowSec));
            const forwardLive = Boolean(config.enabled && !config.dryRun && config.target);
            return jsonResp({ config, transferBotUsername: transferBotUser, stats: computeEdgeFwdStats(logs), safety: { readOnly: !forwardLive, forwardLive, floodWaitSeconds: remaining, status: remaining > 0 ? 'cooldown' : 'protected' } });
          }

          if (request.method === 'POST' && path === '/api/study/forward/config') {
            const b = await request.json().catch(() => ({}));
            const targetCandidate = typeof b.target === 'string' ? b.target.trim() : '';
            if (isTransferBotTarget(targetCandidate)) {
              return jsonResp({ errorAr: `لا يمكن تعيين بوت النقل الخاص بتطبيق ناقل (@${transferBotUser}) كوجهة لـ MEDBOT-JS! اختر @username بوت MEDBOT أو معرّف قناة /connect_input.` }, 400);
            }
            const cur = await getEdgeFwdCfg();
            const next = {
              ...DEFAULT_FWD_CFG,
              ...cur,
              enabled: typeof b.enabled === 'boolean' ? b.enabled : cur.enabled,
              target: typeof b.target === 'string' ? b.target.trim() : cur.target,
              dryRun: typeof b.dryRun === 'boolean' ? b.dryRun : cur.dryRun,
              sendContextHeader: typeof b.sendContextHeader === 'boolean' ? b.sendContextHeader : cur.sendContextHeader,
              minConfidence: b.minConfidence !== undefined ? Math.max(0.5, Math.min(0.99, Number(b.minConfidence) || 0.85)) : cur.minConfidence,
              delaySeconds: b.delaySeconds !== undefined ? Math.max(1, Math.min(30, Number(b.delaySeconds) || 3)) : cur.delaySeconds,
              excludeRules: typeof b.excludeRules === 'string' ? b.excludeRules.trim() : cur.excludeRules,
              blockedKeywords: typeof b.blockedKeywords === 'string' ? b.blockedKeywords.trim() : cur.blockedKeywords,
              includeVideos: typeof b.includeVideos === 'boolean' ? b.includeVideos : cur.includeVideos,
              includeAudio: typeof b.includeAudio === 'boolean' ? b.includeAudio : cur.includeAudio,
              includePhotos: typeof b.includePhotos === 'boolean' ? b.includePhotos : cur.includePhotos,
              includeDocuments: typeof b.includeDocuments === 'boolean' ? b.includeDocuments : cur.includeDocuments,
              includeLinks: typeof b.includeLinks === 'boolean' ? b.includeLinks : cur.includeLinks,
              sourceChannelIds: Array.isArray(b.sourceChannelIds) ? b.sourceChannelIds.map(String) : cur.sourceChannelIds,
              updatedAt: Date.now(),
            };
            await fsSet(env, 'study_assistant/forward_config', next, false);
            return jsonResp({ ok: true, config: next });
          }

          if (request.method === 'POST' && path === '/api/study/forward/reset-dedup') {
            const body = await request.json().catch(() => ({}));
            const channelId = body && body.channelId ? String(body.channelId).trim() : '';
            const curCfg = await getEdgeStudyCfg();
            let nextMap = {};
            if (channelId && curCfg && curCfg.lastForwardedMsgIds && typeof curCfg.lastForwardedMsgIds === 'object') {
              nextMap = { ...curCfg.lastForwardedMsgIds };
              delete nextMap[channelId];
            }
            await Promise.all([
              fsSet(env, 'study_assistant/config', { lastForwardedMsgIds: nextMap, updatedAt: Date.now() }, true),
              fsSet(env, 'study_assistant/forward_config', { dryRun: true, updatedAt: Date.now() }, true),
            ]);
            return jsonResp({ ok: true, dryRunEnforced: true, scope: channelId || 'all' });
          }

          if (request.method === 'POST' && path === '/api/study/forward/run') {
            const body = await request.json().catch(() => ({}));
            return jsonResp(await enqueueStudyTask('forward_run', { limit: Number(url.searchParams.get('limit') || body.limit || 15), force: url.searchParams.get('force') === 'true' || Boolean(body.force) }));
          }

          if (request.method === 'POST' && path === '/api/study/forward/test') {
            const body = await request.json().catch(() => ({}));
            const [cfg, fwd] = await Promise.all([getEdgeStudyCfg(), getEdgeFwdCfg()]);
            const rules = typeof body.excludeRules === 'string' ? body.excludeRules : fwd.excludeRules;
            const testKind = String(body.mediaKind || 'text').trim().toLowerCase();
            const testText = String(body.text || '').trim();
            const hasUrl = /https?:\/\//i.test(testText);
            if (testKind === 'text' && !hasUrl) {
              return jsonResp({
                decision: {
                  decision: 'skip',
                  confidence: 1.0,
                  reason: 'استبعاد تلقائي: رسالة نصية فقط (MEDBOT يستقبل الداتا والوسائط فقط)',
                  category: 'announcement',
                  level: null, term: null, block: null, course: null, teachingMode: null, instructor: null, tags: []
                },
                effectiveAction: 'skip',
                contextHeader: null,
                provider: 'Rule',
                model: 'data-only'
              });
            }
            const prompt =
              `أنت نظام فلترة وتصنيف أكاديمي فائق الدقة لطلاب الطب لتقييم تحويل الداتا والملفات إلى بوت MEDBOT (يُستبعد النص المجرد بدون ملف أو وسيط أو رابط داتا).\n` +
              `القناة: ${String(body.channelTitle || 'قناة طبية')}\n` +
              `النوع: ${String(body.mediaKind || 'text')}\n` +
              `الملف: ${String(body.fileName || 'غير متاح')}\n` +
              `سياق سابق: ${Array.isArray(body.contextBefore) ? body.contextBefore.join(' | ') : 'لا يوجد'}\n` +
              `قواعد الاستبعاد: ${rules}\n` +
              `النص: ${String(body.text || '').slice(0, 6000)}\n` +
              `أعد JSON فقط: {"decision":"forward|skip|review","confidence":0.0,"reason":"سبب بالعربية","category":"lecture|video|audio|slides|pdf_book|summary|exam|assignment|announcement|link|other","level":null,"term":null,"block":null,"course":null,"teachingMode":null,"instructor":null,"tags":[]}`;
            const { data, provider, model } = await runEdgeAiJson(cfg, prompt);
            const dec = ['forward', 'skip', 'review'].includes(String(data.decision)) ? String(data.decision) : 'review';
            const conf = Math.max(0, Math.min(1, Number(data.confidence || 0)));
            const parts = [data.level, data.term, data.block, data.course, data.teachingMode, data.instructor ? (String(data.instructor).startsWith('د') ? data.instructor : `د. ${data.instructor}`) : null].filter(Boolean);
            const contextHeader = parts.length && (data.course || data.block || data.level || data.instructor) ? `#سياق ${parts.join(' | ')}` : null;
            const effectiveAction = dec === 'forward' && conf < fwd.minConfidence ? 'review' : dec;
            return jsonResp({ decision: { ...data, decision: dec, confidence: conf }, effectiveAction, contextHeader, provider, model });
          }

          if (request.method === 'GET' && path === '/api/study/forward/logs') {
            const docs = await fsList(env, 'study_forward_logs', 150).catch(() => []);
            const logs = docs.sort((a, b) => Number(b.sortTs || 0) - Number(a.sortTs || 0)).slice(0, Number(url.searchParams.get('limit') || 80));
            return jsonResp({ logs, stats: computeEdgeFwdStats(docs) });
          }

          const approveLogMatch = path.match(/^\/api\/study\/forward\/logs\/([^/]+)\/approve$/);
          if (request.method === 'POST' && approveLogMatch) {
            const logId = decodeURIComponent(approveLogMatch[1]);
            const body = await request.json().catch(() => ({}));
            const logDoc = await fsGet(env, `study_forward_logs/${encodeURIComponent(logId)}`);
            if (!logDoc) return jsonResp({ errorAr: 'السجل غير موجود.' }, 404);
            const fwd = await getEdgeFwdCfg();
            if (!fwd.target) return jsonResp({ errorAr: 'حدد وجهة التحويل (MEDBOT-JS) واحفظها أولاً.' }, 400);
            if (isTransferBotTarget(fwd.target)) return jsonResp({ errorAr: `لا يمكن التحويل إلى بوت النقل @${transferBotUser}!` }, 400);
            const msgIds = Array.isArray(logDoc.messageIds) && logDoc.messageIds.length
              ? logDoc.messageIds.map(Number)
              : [Number(logDoc.messageId || 0)].filter((n) => n > 0);
            const ctxHdr = typeof body.contextHeader === 'string' ? body.contextHeader.trim() : (logDoc.contextHeader || null);
            await fsSet(env, `study_forward_logs/${encodeURIComponent(logId)}`, { reason: 'في انتظار التحويل اليدوي إلى MEDBOT...' }, true);
            return jsonResp(await enqueueStudyTask('forward_one', {
              channelId: String(logDoc.channelId || ''),
              messageIds: msgIds,
              contextHeader: ctxHdr,
              logId,
            }));
          }

          const dismissLogMatch = path.match(/^\/api\/study\/forward\/logs\/([^/]+)\/dismiss$/);
          if (request.method === 'POST' && dismissLogMatch) {
            const logId = decodeURIComponent(dismissLogMatch[1]);
            await fsSet(env, `study_forward_logs/${encodeURIComponent(logId)}`, { status: 'skipped', reason: 'تم التجاهل يدوياً من التطبيق' }, true);
            return jsonResp({ ok: true });
          }

          if (request.method === 'DELETE' && path === '/api/study/forward/logs') {
            const docs = await fsList(env, 'study_forward_logs', 200).catch(() => []);
            await Promise.all(docs.map((d) => fsDelete(env, `study_forward_logs/${encodeURIComponent(String(d.id || d._id))}`).catch(() => {})));
            return jsonResp({ ok: true, stats: { total: 0, forwarded: 0, dry_run: 0, skipped: 0, review: 0, error: 0 } });
          }

          if (request.method === 'GET' && path === '/api/study/tasks') {
            const docs = await fsList(env, 'study_tasks', 30).catch(() => []);
            const tasks = docs
              .sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0))
              .slice(0, 10)
              .map((t) => ({ id: t.id, action: t.action, status: t.status, errorAr: t.errorAr || null, createdAt: t.createdAt, updatedAt: t.updatedAt }));
            return jsonResp({ tasks });
          }

          if (request.method === 'DELETE' && path === '/api/study/tasks/pending') {
            const docs = await fsList(env, 'study_tasks', 50).catch(() => []);
            const pending = docs.filter((d) => d && d.status === 'queued');
            await Promise.all(pending.map((d) => fsSet(env, `study_tasks/${encodeURIComponent(String(d.id || d._id))}`, { status: 'failed', errorAr: 'تم الإلغاء يدوياً من التطبيق.', updatedAt: Date.now() }, true)));
            return jsonResp({ ok: true, cancelled: pending.length });
          }

          const taskMatch = path.match(/^\/api\/study\/tasks\/([^/]+)$/);
          if (request.method === 'GET' && taskMatch) {
            const task = await fsGet(env, `study_tasks/${encodeURIComponent(decodeURIComponent(taskMatch[1]))}`);
            if (!task) return jsonResp({ errorAr: 'المهمة غير موجودة.' }, 404);
            return jsonResp({ task });
          }
        }
      }

      return jsonResp({ ok: false, errorAr: 'المسار غير موجود.' }, 404);
    } catch (err) {
      return jsonResp(
        { errorAr: (err && err.message) || 'حدث خطأ غير متوقع في الخدمة السحابية.' },
        500
      );
    }
  },
};
