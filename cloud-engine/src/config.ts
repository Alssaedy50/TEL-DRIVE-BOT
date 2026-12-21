import dotenv from 'dotenv';

dotenv.config();

const DEFAULT_TELEGRAM_API_ID = 2040;
const DEFAULT_TELEGRAM_API_HASH = 'b18441a1ff607e10a989891a5462e627';
const DEFAULT_GOOGLE_CLIENT_ID =
  '660284763942-pr71lc0rrmv0o7hakbrclr7dk0uoc7en.apps.googleusercontent.com';

const parsedApiId = Number((process.env.TELEGRAM_API_ID || '').trim());

export const CONFIG = {
  port: Number(process.env.PORT || 7860),
  telegramBotToken: (process.env.TELEGRAM_BOT_TOKEN || '').trim(),
  telegramApiId: Number.isFinite(parsedApiId) && parsedApiId > 0 ? parsedApiId : DEFAULT_TELEGRAM_API_ID,
  telegramApiHash: (process.env.TELEGRAM_API_HASH || '').trim() || DEFAULT_TELEGRAM_API_HASH,
  googleClientId: (process.env.GOOGLE_CLIENT_ID || '').trim() || DEFAULT_GOOGLE_CLIENT_ID,
  googleClientSecret: (process.env.GOOGLE_CLIENT_SECRET || '').trim(),
  tokenEncryptionKey: (process.env.TOKEN_ENCRYPTION_KEY || '').trim(),
  firebaseServiceAccountJson: (process.env.FIREBASE_SERVICE_ACCOUNT_JSON || '').trim(),
  adminEmail: (process.env.ADMIN_EMAIL || '').trim().toLowerCase(),

  // 50-user fair usage & >1 GB streaming parameters
  maxAllowedUsers: 50,
  driveChunkSizeBytes: 8 * 1024 * 1024, // 8 MB (multiple of 256 KB, ideal for >1 GB files)
  heavyFileThresholdBytes: 200 * 1024 * 1024, // 200 MB
  botApiMaxDownloadBytes: 20 * 1024 * 1024, // 20 MB official Bot API fallback cap
  maxConcurrentLightJobs: 2,
  maxConcurrentHeavyJobs: 2,
  maxActiveJobsPerUser: 1,
  telegramLinkTtlMs: 5 * 60 * 1000, // 5 minutes
  progressPersistIntervalMs: 2500,
} as const;

export function assertStartupConfig(): void {
  const missing: string[] = [];
  if (!CONFIG.telegramBotToken) missing.push('TELEGRAM_BOT_TOKEN');
  if (!CONFIG.googleClientSecret) missing.push('GOOGLE_CLIENT_SECRET');
  if (!CONFIG.firebaseServiceAccountJson) missing.push('FIREBASE_SERVICE_ACCOUNT_JSON');
  if (!CONFIG.adminEmail) missing.push('ADMIN_EMAIL');
  if (missing.length > 0) {
    console.warn(`[Config] Missing required env vars: ${missing.join(', ')}`);
  }
}
