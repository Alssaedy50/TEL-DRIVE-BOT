import crypto from 'crypto';
import { CONFIG } from './config.js';

function getAesKey(): Buffer {
  const secret = CONFIG.tokenEncryptionKey || 'dev-only-insecure-fallback-change-me';
  return crypto.createHash('sha256').update(secret, 'utf8').digest();
}

/**
 * Encrypts sensitive strings (e.g. Google Drive refresh_token) using AES-256-GCM.
 */
export function encryptSecret(plainText: string): string {
  const key = getAesKey();
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
  const encrypted = Buffer.concat([cipher.update(plainText, 'utf8'), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([iv, tag, encrypted]).toString('base64url');
}

export function decryptSecret(cipherPayload: string): string {
  const raw = Buffer.from(cipherPayload, 'base64url');
  if (raw.length < 28) {
    throw new Error('INVALID_CIPHERTEXT');
  }
  const iv = raw.subarray(0, 12);
  const tag = raw.subarray(12, 28);
  const data = raw.subarray(28);
  const decipher = crypto.createDecipheriv('aes-256-gcm', getAesKey(), iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(data), decipher.final()]).toString('utf8');
}

export function generateOneTimeToken(prefix: string = 'link'): string {
  return `${prefix}_${crypto.randomBytes(18).toString('base64url')}`;
}
