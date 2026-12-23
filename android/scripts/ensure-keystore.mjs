import crypto from 'node:crypto';
import fs from 'node:fs';
import { execFileSync } from 'node:child_process';

const DB_ID = 'ai-studio-543979cc-8458-41d6-9f80-b26823ad9a3e';
const KEYSTORE_PATH = '/tmp/naqel-release.jks';
const KEY_ALIAS = 'naqel';

function b64url(input) {
  return Buffer.from(input)
    .toString('base64')
    .replace(/=/g, '')
    .replace(/\+/g, '-')
    .replace(/\//g, '_');
}

async function getAccessToken(sa) {
  const now = Math.floor(Date.now() / 1000);
  const header = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
  const claim = b64url(JSON.stringify({
    iss: sa.client_email,
    scope: 'https://www.googleapis.com/auth/datastore',
    aud: 'https://oauth2.googleapis.com/token',
    iat: now,
    exp: now + 3600,
  }));
  const unsigned = `${header}.${claim}`;
  const sig = crypto.sign('RSA-SHA256', Buffer.from(unsigned), sa.private_key);
  const jwt = `${unsigned}.${b64url(sig)}`;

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
    throw new Error(`OAuth token error: ${res.status} ${JSON.stringify(data)}`);
  }
  return data.access_token;
}

function deriveKey(sa) {
  const secret = (process.env.TOKEN_ENCRYPTION_KEY || '').trim() || sa.private_key;
  return crypto.createHash('sha256').update(secret).digest();
}

function encryptJson(obj, key) {
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const pt = Buffer.from(JSON.stringify(obj), 'utf8');
  const ct = Buffer.concat([cipher.update(pt), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([iv, tag, ct]).toString('base64');
}

function decryptJson(b64, key) {
  const raw = Buffer.from(b64, 'base64');
  const iv = raw.subarray(0, 12);
  const tag = raw.subarray(12, 28);
  const ct = raw.subarray(28);
  const decipher = crypto.createDecipheriv('aes-256-gcm', key, iv);
  decipher.setAuthTag(tag);
  const pt = Buffer.concat([decipher.update(ct), decipher.final()]);
  return JSON.parse(pt.toString('utf8'));
}

function appendGithubEnv(vars) {
  const envFile = process.env.GITHUB_ENV;
  for (const [k, v] of Object.entries(vars)) {
    if (k.includes('PASS')) {
      console.log(`::add-mask::${v}`);
    }
    if (envFile) {
      fs.appendFileSync(envFile, `${k}=${v}\n`, 'utf8');
    }
  }
}

async function main() {
  const saRaw = (process.env.FIREBASE_SERVICE_ACCOUNT_JSON || '').trim();
  if (!saRaw) {
    console.log('FIREBASE_SERVICE_ACCOUNT_JSON not set; skipping persistent keystore.');
    return;
  }
  const sa = JSON.parse(saRaw);
  const projectId = sa.project_id;
  const token = await getAccessToken(sa);
  const encKey = deriveKey(sa);
  const docUrl = `https://firestore.googleapis.com/v1/projects/${projectId}/databases/${DB_ID}/documents/config/android_signing`;

  const getRes = await fetch(docUrl, {
    headers: { Authorization: `Bearer ${token}` },
  });

  if (getRes.ok) {
    const doc = await getRes.json();
    const encBlob = doc?.fields?.encryptedPayload?.stringValue;
    if (encBlob) {
      const payload = decryptJson(encBlob, encKey);
      fs.writeFileSync(KEYSTORE_PATH, Buffer.from(payload.keystoreB64, 'base64'));
      appendGithubEnv({
        NAQEL_KEYSTORE_PATH: KEYSTORE_PATH,
        NAQEL_KEYSTORE_PASS: payload.storePass,
        NAQEL_KEY_ALIAS: payload.keyAlias || KEY_ALIAS,
        NAQEL_KEY_PASS: payload.keyPass || payload.storePass,
      });
      console.log('Loaded persistent release keystore from Firestore (config/android_signing).');
      return;
    }
  }

  // First time: generate permanent 2048-bit RSA keystore and persist encrypted to Firestore
  const storePass = crypto.randomBytes(24).toString('hex');
  if (fs.existsSync(KEYSTORE_PATH)) fs.unlinkSync(KEYSTORE_PATH);
  execFileSync('keytool', [
    '-genkeypair',
    '-v',
    '-keystore', KEYSTORE_PATH,
    '-storetype', 'PKCS12',
    '-keyalg', 'RSA',
    '-keysize', '2048',
    '-validity', '10000',
    '-alias', KEY_ALIAS,
    '-storepass', storePass,
    '-keypass', storePass,
    '-dname', 'CN=Naqel, OU=Mobile, O=Alssaedy, L=Sanaa, C=YE',
  ], { stdio: 'inherit' });

  const keystoreB64 = fs.readFileSync(KEYSTORE_PATH).toString('base64');
  const encryptedPayload = encryptJson({
    keystoreB64,
    storePass,
    keyPass: storePass,
    keyAlias: KEY_ALIAS,
  }, encKey);

  const saveRes = await fetch(docUrl, {
    method: 'PATCH',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      fields: {
        encryptedPayload: { stringValue: encryptedPayload },
        updatedAt: { integerValue: String(Date.now()) },
      },
    }),
  });
  if (!saveRes.ok) {
    throw new Error(`Failed saving persistent keystore to Firestore: ${saveRes.status} ${await saveRes.text()}`);
  }

  appendGithubEnv({
    NAQEL_KEYSTORE_PATH: KEYSTORE_PATH,
    NAQEL_KEYSTORE_PASS: storePass,
    NAQEL_KEY_ALIAS: KEY_ALIAS,
    NAQEL_KEY_PASS: storePass,
  });
  console.log('Generated and persisted new permanent release keystore in Firestore (config/android_signing).');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
