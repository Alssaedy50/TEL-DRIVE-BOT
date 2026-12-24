import admin from 'firebase-admin';
import { getFirestore } from 'firebase-admin/firestore';
import { CONFIG } from './config.js';
import { DEFAULT_USER_SETTINGS, TransferJob, UserAccount, UserSettings } from './types.js';

let initialized = false;
let resolvedProjectId = '';
let resolvedDatabaseId = (process.env.FIRESTORE_DATABASE_ID || '').trim();
let cachedDb: FirebaseFirestore.Firestore | null = null;

const configuredDbs = new WeakSet<FirebaseFirestore.Firestore>();

function configureDb(db: FirebaseFirestore.Firestore): FirebaseFirestore.Firestore {
  if (!configuredDbs.has(db)) {
    try {
      db.settings({ ignoreUndefinedProperties: true });
    } catch {
      // Already initialized
    }
    configuredDbs.add(db);
  }
  return db;
}


export function initFirebaseAdmin(): void {
  if (initialized) return;
  if (admin.apps.length > 0) {
    initialized = true;
    return;
  }

  if (CONFIG.firebaseServiceAccountJson) {
    const credObj = JSON.parse(CONFIG.firebaseServiceAccountJson);
    resolvedProjectId = String(credObj.project_id || '');
    admin.initializeApp({
      credential: admin.credential.cert(credObj),
      projectId: resolvedProjectId || undefined,
    });
  } else {
    // Allows running with GOOGLE_APPLICATION_CREDENTIALS or local ADC
    admin.initializeApp();
  }
  initialized = true;
}

export async function resolveFirestoreDatabase(): Promise<string> {
  initFirebaseAdmin();
  if (resolvedDatabaseId) {
    cachedDb = configureDb(getFirestore(admin.app(), resolvedDatabaseId));
    return resolvedDatabaseId;
  }

  try {
    const projectId = resolvedProjectId || admin.app().options.projectId || '';
    const cred = admin.app().options.credential;
    if (projectId && cred) {
      const tokenResp = await cred.getAccessToken();
      const accessToken = tokenResp?.access_token;
      if (accessToken) {
        const res = await fetch(
          `https://firestore.googleapis.com/v1/projects/${encodeURIComponent(projectId)}/databases`,
          {
            headers: {
              Authorization: `Bearer ${accessToken}`,
              Accept: 'application/json',
            },
          }
        );
        if (res.ok) {
          const data = (await res.json()) as { databases?: Array<{ name?: string }> };
          const ids = (data.databases || [])
            .map((d) => String(d.name || '').split('/').pop() || '')
            .filter(Boolean);
          if (ids.length > 0) {
            resolvedDatabaseId = ids.includes('(default)') ? '(default)' : ids[0];
            cachedDb = configureDb(getFirestore(admin.app(), resolvedDatabaseId));
            console.log(`[Firestore] Auto-selected database: ${resolvedDatabaseId}`);
            return resolvedDatabaseId;
          }
        }
      }
    }
  } catch (err) {
    console.warn('[Firestore] Database auto-discovery skipped:', (err as Error).message);
  }

  resolvedDatabaseId = '(default)';
  cachedDb = configureDb(getFirestore(admin.app()));
  return resolvedDatabaseId;
}

export function getDb(): FirebaseFirestore.Firestore {
  initFirebaseAdmin();
  if (cachedDb) return cachedDb;
  cachedDb = configureDb(resolvedDatabaseId
    ? getFirestore(admin.app(), resolvedDatabaseId)
    : getFirestore(admin.app()));
  return cachedDb;
}

export function getAuthAdmin(): admin.auth.Auth {
  initFirebaseAdmin();
  return admin.auth();
}

export async function isEmailAllowed(email: string): Promise<boolean> {
  const normalized = email.trim().toLowerCase();
  if (!normalized) return false;
  if (CONFIG.adminEmail && normalized === CONFIG.adminEmail) return true;

  const doc = await getDb().collection('allowed_members').doc(normalized).get();
  return doc.exists && doc.data()?.enabled !== false;
}

export async function listAllowedMembers(): Promise<{ email: string; addedAt: number; note?: string }[]> {
  const snap = await getDb().collection('allowed_members').orderBy('addedAt', 'desc').get();
  return snap.docs.map((d) => ({
    email: d.id,
    addedAt: Number(d.data().addedAt || 0),
    note: d.data().note ? String(d.data().note) : undefined,
  }));
}

export async function addAllowedMember(email: string, note?: string): Promise<void> {
  const normalized = email.trim().toLowerCase();
  const current = await listAllowedMembers();
  const exists = current.some((m) => m.email === normalized);
  if (!exists && current.length >= CONFIG.maxAllowedUsers) {
    throw new Error(`MAX_MEMBERS_REACHED_${CONFIG.maxAllowedUsers}`);
  }
  await getDb().collection('allowed_members').doc(normalized).set({
    email: normalized,
    enabled: true,
    note: (note || '').trim(),
    addedAt: Date.now(),
  });
}

export async function removeAllowedMember(email: string): Promise<void> {
  const normalized = email.trim().toLowerCase();
  if (normalized === CONFIG.adminEmail) {
    throw new Error('CANNOT_REMOVE_ADMIN');
  }
  await getDb().collection('allowed_members').doc(normalized).delete();
}

export async function getOrCreateUserAccount(
  uid: string,
  email: string,
  displayName: string
): Promise<UserAccount> {
  const ref = getDb().collection('users').doc(uid);
  const snap = await ref.get();
  const isAdmin = Boolean(CONFIG.adminEmail && email.trim().toLowerCase() === CONFIG.adminEmail);

  if (snap.exists) {
    const data = snap.data() as UserAccount;
    const mergedSettings: UserSettings = { ...DEFAULT_USER_SETTINGS, ...(data.settings || {}) };
    return {
      ...data,
      uid,
      email: data.email || email,
      displayName: data.displayName || displayName,
      isAdmin,
      settings: mergedSettings,
    };
  }

  const now = Date.now();
  const account: UserAccount = {
    uid,
    email: email.trim().toLowerCase(),
    displayName: displayName || email.split('@')[0],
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
  await ref.set(account);
  return account;
}

export async function getUserByUid(uid: string): Promise<UserAccount | null> {
  const snap = await getDb().collection('users').doc(uid).get();
  if (!snap.exists) return null;
  const data = snap.data() as UserAccount;
  return {
    ...data,
    uid,
    settings: { ...DEFAULT_USER_SETTINGS, ...(data.settings || {}) },
  };
}

export async function getUserByTelegramChatId(chatId: number): Promise<UserAccount | null> {
  const snap = await getDb()
    .collection('users')
    .where('telegramChatId', '==', chatId)
    .limit(10)
    .get();
  if (snap.empty) return null;
  const doc = snap.docs.find((d) => !d.id.startsWith('tg_')) || snap.docs[0];
  const data = doc.data() as UserAccount;
  return {
    ...data,
    uid: doc.id,
    settings: { ...DEFAULT_USER_SETTINGS, ...(data.settings || {}) },
  };
}

export async function updateUserFields(uid: string, fields: Partial<UserAccount>): Promise<void> {
  await getDb()
    .collection('users')
    .doc(uid)
    .set({ ...fields, updatedAt: Date.now() }, { merge: true });
}

export async function saveTelegramLinkToken(token: string, uid: string): Promise<void> {
  await getDb().collection('telegram_link_tokens').doc(token).set({
    uid,
    expiresAt: Date.now() + CONFIG.telegramLinkTtlMs,
    createdAt: Date.now(),
  });
}

export async function consumeTelegramLinkToken(token: string): Promise<string | null> {
  const ref = getDb().collection('telegram_link_tokens').doc(token);
  const snap = await ref.get();
  if (!snap.exists) return null;
  const data = snap.data() as { uid: string; expiresAt: number };
  await ref.delete().catch(() => {});
  if (!data.uid || Date.now() > data.expiresAt) return null;
  return data.uid;
}

export async function saveJob(job: TransferJob, allowCreate: boolean = false): Promise<boolean> {
  const ref = getDb().collection('jobs').doc(job.id);
  if (allowCreate) {
    await ref.set({ ...job, updatedAt: Date.now() }, { merge: true });
    return true;
  }
  const snap = await ref.get();
  if (!snap.exists || (snap.data() as any)?.deleted === true) {
    return false;
  }
  await ref.set({ ...job, updatedAt: Date.now() }, { merge: true });
  return true;
}

export async function claimJobForExecution(jobId: string): Promise<TransferJob | null> {
  const db = getDb();
  const ref = db.collection('jobs').doc(jobId);
  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    if (!snap.exists) return null;
    const data = snap.data() as TransferJob & { deleted?: boolean };
    if (data.deleted || data.status !== 'queued') return null;
    const updated: TransferJob = {
      ...data,
      status: 'running',
      errorMessageAr: null,
      updatedAt: Date.now(),
    };
    tx.set(ref, updated, { merge: true });
    return updated;
  });
}

export async function getJobById(jobId: string): Promise<TransferJob | null> {
  const snap = await getDb().collection('jobs').doc(jobId).get();
  if (!snap.exists) return null;
  return snap.data() as TransferJob;
}

export async function listUserJobs(uid: string, limitCount: number = 40): Promise<TransferJob[]> {
  const snap = await getDb()
    .collection('jobs')
    .where('uid', '==', uid)
    .orderBy('createdAt', 'desc')
    .limit(limitCount)
    .get();
  return snap.docs.map((d) => d.data() as TransferJob);
}

export async function listQueuedJobs(limitCount: number = 25): Promise<TransferJob[]> {
  const snap = await getDb()
    .collection('jobs')
    .where('status', '==', 'queued')
    .limit(Math.max(limitCount * 2, 50))
    .get();
  return snap.docs
    .map((d) => d.data() as TransferJob & { deleted?: boolean })
    .filter((j) => !j.deleted)
    .sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0))
    .slice(0, limitCount);
}

export async function reapStaleRunningJobs(maxAgeMs: number = 12 * 60 * 1000): Promise<number> {
  try {
    const snap = await getDb()
      .collection('jobs')
      .where('status', '==', 'running')
      .limit(30)
      .get();
    const now = Date.now();
    let reaped = 0;
    for (const doc of snap.docs) {
      const job = doc.data() as TransferJob;
      const lastTouch = Number(job.updatedAt || job.createdAt || 0);
      if (now - lastTouch < maxAgeMs) continue;
      const retries = Number(job.retryCount || 0);
      if (retries < 2) {
        await doc.ref.set(
          {
            status: 'queued',
            retryCount: retries + 1,
            speedBps: 0,
            errorMessageAr: null,
            updatedAt: now,
          },
          { merge: true }
        );
      } else {
        await doc.ref.set(
          {
            status: 'failed',
            speedBps: 0,
            errorMessageAr: 'انتهت مهلة النقل السحابي بعد عدة محاولات. أعد المحاولة لاحقاً.',
            updatedAt: now,
          },
          { merge: true }
        );
      }
      reaped++;
    }
    return reaped;
  } catch (err) {
    console.warn('[Firestore] reapStaleRunningJobs failed:', (err as Error).message);
    return 0;
  }
}

export async function cleanupExpiredPendingTgUploads(ttlMs: number = 2 * 60 * 60 * 1000): Promise<number> {
  try {
    const snap = await getDb().collection('pending_tg_uploads').limit(50).get();
    const now = Date.now();
    let deleted = 0;
    for (const doc of snap.docs) {
      const data = doc.data() as any;
      const exp = Number(data?.expiresAt || 0);
      const created = Number(data?.createdAt || 0);
      const isExpired = (exp > 0 && now > exp) || (created > 0 && now - created > ttlMs);
      if (isExpired) {
        await doc.ref.delete().catch(() => {});
        deleted++;
      }
    }
    return deleted;
  } catch {
    return 0;
  }
}

export async function deleteJobDoc(jobId: string): Promise<void> {
  await getDb().collection('jobs').doc(jobId).delete();
}

export async function sendPushNotification(
  fcmToken: string | null | undefined,
  title: string,
  body: string,
  data?: Record<string, string>,
  uid?: string
): Promise<void> {
  if (!fcmToken) return;
  try {
    initFirebaseAdmin();
    await admin.messaging().send({
      token: fcmToken,
      notification: { title, body },
      data,
      android: {
        priority: 'high',
      },
    });
  } catch (err: any) {
    const code = String(err?.code || err?.errorInfo?.code || '');
    const msg = String(err?.message || '');
    console.warn('[FCM] Failed to send notification:', msg);
    if (
      uid &&
      (code.includes('registration-token-not-registered') ||
        msg.includes('NotRegistered') ||
        msg.includes('Requested entity was not found'))
    ) {
      await getDb()
        .collection('users')
        .doc(uid)
        .set({ fcmToken: null, updatedAt: Date.now() }, { merge: true })
        .catch(() => {});
      console.log(`[FCM] Cleared stale token for user ${uid}`);
    }
  }
}

export async function getYoutubeCookiesFromConfig(): Promise<string | null> {
  try {
    const snap = await getDb().collection('config').doc('youtube_cookies').get();
    if (!snap.exists) return null;
    const data = snap.data() as any;
    const raw = typeof data?.cookiesText === 'string' ? data.cookiesText.trim() : '';
    return raw.includes('youtube.com') ? raw : null;
  } catch {
    return null;
  }
}

export async function saveBotRuntimeToken(botTokenEnc: string, botTokenSaEnc?: string): Promise<void> {
  try {
    await getDb().collection('config').doc('bot_runtime').set(
      {
        botTokenEnc,
        ...(botTokenSaEnc ? { botTokenSaEnc } : {}),
        updatedAt: Date.now(),
      },
      { merge: true }
    );
  } catch {}
}
