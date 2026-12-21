import dotenv from 'dotenv';

dotenv.config();

export const CONFIG = {
  port: Number(process.env.PORT || 7860),
  telegramBotToken: (process.env.TELEGRAM_BOT_TOKEN || '').trim(),
  telegramApiId: Number(process.env.TELEGRAM_API_ID || 0),
  telegramApiHash: (process.env.TELEGRAM_API_HASH || '').trim(),
  googleClientId: (process.env.GOOGLE_CLIENT_ID || '').trim(),
  googleClientSecret: (process.env.GOOGLE_CLIENT_SECRET || '').trim(),
  tokenEncryptionKey: (process.env.TOKEN_ENCRYPTION_KEY || '').trim(),
  firebaseServiceAccountJson: (process.env.FIREBASE_SERVICE_ACCOUNT_JSON || '').trim(),
  adminEmail: (process.env.ADMIN_EMAIL || '').trim().toLowerCase(),

  // 50-user fair usage & >1 GB streaming parameters
  maxAllowedUsers: 50,
  driveChunkSizeBytes: 8 * 1024 * 1024, // 8 MB (multiple of 256 KB, ideal for >1 GB files)
  heavyFileThresholdBytes: 200 * 1024 * 1024, // 200 MB
  maxConcurrentLightJobs: 2,
  maxConcurrentHeavyJobs: 2,
  maxActiveJobsPerUser: 1,
  telegramLinkTtlMs: 5 * 60 * 1000, // 5 minutes
  progressPersistIntervalMs: 2500,
} as const;

export function assertStartupConfig(): void {
  const missing: string[] = [];
  if (!CONFIG.tokenEncryptionKey) missing.push('TOKEN_ENCRYPTION_KEY');
  if (!CONFIG.firebaseServiceAccountJson) missing.push('FIREBASE_SERVICE_ACCOUNT_JSON');
  if (!CONFIG.adminEmail) missing.push('ADMIN_EMAIL');
  if (missing.length > 0) {
    console.warn(`[Config] Missing recommended env vars: ${missing.join(', ')}`);
  }
}
