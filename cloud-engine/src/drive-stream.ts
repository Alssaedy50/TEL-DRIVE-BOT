import { AR } from './arabic-copy.js';
import { CONFIG } from './config.js';
import { decryptSecret, encryptSecret } from './crypto.js';
import { getUserByUid, updateUserFields } from './firestore.js';
import { TransferJob, UserAccount } from './types.js';

export interface DriveFolder {
  id: string;
  name: string;
}

/**
 * Exchanges one-time Android AuthorizationClient serverAuthCode for a permanent refresh_token.
 * Requires Google Cloud OAuth Consent Screen in Production mode with drive.file scope.
 */
export async function exchangeServerAuthCode(
  uid: string,
  serverAuthCode: string
): Promise<{ ok: boolean }> {
  if (!CONFIG.googleClientId || !CONFIG.googleClientSecret) {
    throw new Error('GOOGLE_OAUTH_NOT_CONFIGURED');
  }

  const body = new URLSearchParams({
    code: serverAuthCode.trim(),
    client_id: CONFIG.googleClientId,
    client_secret: CONFIG.googleClientSecret,
    grant_type: 'authorization_code',
    redirect_uri: '',
  });

  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  });

  const data = (await res.json()) as any;
  if (!res.ok || !data.access_token) {
    throw new Error(`DRIVE_AUTH_REQUIRED: ${data.error_description || data.error || res.status}`);
  }

  const updates: Partial<UserAccount> = {
    driveLinked: true,
    driveAccessTokenEnc: encryptSecret(data.access_token),
    driveAccessTokenExpiresAt: Date.now() + Math.max(60, Number(data.expires_in || 3500) - 120) * 1000,
  };

  if (data.refresh_token) {
    updates.driveRefreshTokenEnc = encryptSecret(data.refresh_token);
  }

  await updateUserFields(uid, updates);
  return { ok: true };
}

/**
 * Returns a fresh valid Drive access_token, automatically refreshing from the encrypted refresh_token.
 */
export async function getValidDriveAccessToken(uid: string): Promise<string> {
  const user = await getUserByUid(uid);
  if (!user || !user.driveLinked) {
    throw new Error('DRIVE_AUTH_REQUIRED');
  }

  if (
    user.driveAccessTokenEnc &&
    user.driveAccessTokenExpiresAt &&
    user.driveAccessTokenExpiresAt > Date.now() + 60_000
  ) {
    return decryptSecret(user.driveAccessTokenEnc);
  }

  if (!user.driveRefreshTokenEnc) {
    await updateUserFields(uid, { driveLinked: false });
    throw new Error('DRIVE_AUTH_REQUIRED');
  }

  const refreshToken = decryptSecret(user.driveRefreshTokenEnc);
  const body = new URLSearchParams({
    client_id: CONFIG.googleClientId,
    client_secret: CONFIG.googleClientSecret,
    refresh_token: refreshToken,
    grant_type: 'refresh_token',
  });

  const res = await fetch('https://oauth2.googleapis.com/token', {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: body.toString(),
  });

  const data = (await res.json()) as any;
  if (!res.ok || !data.access_token) {
    if (data.error === 'invalid_grant') {
      await updateUserFields(uid, {
        driveLinked: false,
        driveRefreshTokenEnc: null,
        driveAccessTokenEnc: null,
      });
    }
    throw new Error('DRIVE_AUTH_REQUIRED');
  }

  await updateUserFields(uid, {
    driveAccessTokenEnc: encryptSecret(data.access_token),
    driveAccessTokenExpiresAt: Date.now() + Math.max(60, Number(data.expires_in || 3500) - 120) * 1000,
  });

  return data.access_token;
}

export async function listDriveFolders(uid: string): Promise<DriveFolder[]> {
  const token = await getValidDriveAccessToken(uid);
  const q = encodeURIComponent("mimeType = 'application/vnd.google-apps.folder' and trashed = false");
  const res = await fetch(
    `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name)&orderBy=name&pageSize=100`,
    { headers: { Authorization: `Bearer ${token}` } }
  );
  if (!res.ok) throw new Error(`DRIVE_LIST_ERROR_${res.status}`);
  const data = (await res.json()) as any;
  return Array.isArray(data.files) ? data.files : [];
}

export async function createDriveFolder(
  uid: string,
  name: string,
  parentId?: string | null
): Promise<DriveFolder> {
  const token = await getValidDriveAccessToken(uid);
  const res = await fetch('https://www.googleapis.com/drive/v3/files?fields=id,name', {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    body: JSON.stringify({
      name: name.trim(),
      mimeType: 'application/vnd.google-apps.folder',
      parents: parentId ? [parentId] : undefined,
    }),
  });
  if (!res.ok) throw new Error(`DRIVE_CREATE_FOLDER_ERROR_${res.status}`);
  return (await res.json()) as DriveFolder;
}

export function getCategorySubfolderAr(mimeType: string): string {
  const m = (mimeType || '').toLowerCase();
  if (m.startsWith('video/')) return AR.categories.video;
  if (m.startsWith('audio/')) return AR.categories.audio;
  if (m.startsWith('image/')) return AR.categories.image;
  if (m.includes('zip') || m.includes('rar') || m.includes('7z') || m.includes('tar')) {
    return AR.categories.archive;
  }
  if (m.includes('pdf') || m.includes('document') || m.includes('word') || m.includes('sheet') || m.includes('text')) {
    return AR.categories.document;
  }
  return AR.categories.other;
}

export async function resolveTargetFolder(
  uid: string,
  baseFolderId: string | null,
  baseFolderName: string,
  mimeType: string,
  autoCategorize: boolean
): Promise<DriveFolder> {
  const token = await getValidDriveAccessToken(uid);
  let parentId = baseFolderId;
  let parentName = baseFolderName || 'ملفات تليجرام';

  if (!parentId) {
    const existing = await findFolderByName(token, parentName, null);
    if (existing) {
      parentId = existing.id;
    } else {
      const created = await createDriveFolder(uid, parentName, null);
      parentId = created.id;
    }
  }

  if (!autoCategorize) {
    return { id: parentId, name: parentName };
  }

  const subName = getCategorySubfolderAr(mimeType);
  const existingSub = await findFolderByName(token, subName, parentId);
  if (existingSub) return existingSub;
  return createDriveFolder(uid, subName, parentId);
}

async function findFolderByName(
  token: string,
  name: string,
  parentId: string | null
): Promise<DriveFolder | null> {
  const escaped = name.replace(/'/g, "\\'");
  const parentFilter = parentId ? ` and '${parentId}' in parents` : '';
  const q = encodeURIComponent(
    `mimeType = 'application/vnd.google-apps.folder' and name = '${escaped}' and trashed = false${parentFilter}`
  );
  const res = await fetch(
    `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,name)&pageSize=1`,
    { headers: { Authorization: `Bearer ${token}` } }
  );
  if (!res.ok) return null;
  const data = (await res.json()) as any;
  return data.files?.[0] || null;
}

export async function findDuplicateInFolder(
  uid: string,
  folderId: string,
  fileName: string,
  totalBytes: number
): Promise<{ id: string; webViewLink?: string } | null> {
  const token = await getValidDriveAccessToken(uid);
  const escaped = fileName.replace(/'/g, "\\'");
  const q = encodeURIComponent(
    `'${folderId}' in parents and name = '${escaped}' and trashed = false`
  );
  const res = await fetch(
    `https://www.googleapis.com/drive/v3/files?q=${q}&fields=files(id,size,webViewLink)&pageSize=5`,
    { headers: { Authorization: `Bearer ${token}` } }
  );
  if (!res.ok) return null;
  const data = (await res.json()) as any;
  const files: any[] = data.files || [];
  for (const f of files) {
    if (totalBytes <= 0 || Number(f.size || 0) === totalBytes) {
      return { id: f.id, webViewLink: f.webViewLink };
    }
  }
  return null;
}

export async function createResumableUploadSession(
  uid: string,
  fileName: string,
  mimeType: string,
  folderId: string,
  totalBytes: number,
  signal?: AbortSignal
): Promise<string> {
  const token = await getValidDriveAccessToken(uid);
  const headers: Record<string, string> = {
    Authorization: `Bearer ${token}`,
    'Content-Type': 'application/json; charset=UTF-8',
    'X-Upload-Content-Type': mimeType || 'application/octet-stream',
  };
  if (totalBytes > 0) {
    headers['X-Upload-Content-Length'] = String(totalBytes);
  }

  const res = await fetch(
    'https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,name,size,webViewLink',
    {
      method: 'POST',
      headers,
      body: JSON.stringify({
        name: fileName,
        parents: [folderId],
      }),
      signal,
    }
  );

  if (!res.ok) {
    const errText = await res.text().catch(() => '');
    throw new Error(`DRIVE_SESSION_INIT_${res.status}: ${errText}`);
  }

  const location = res.headers.get('location');
  if (!location) throw new Error('DRIVE_NO_LOCATION_HEADER');
  return location;
}

/**
 * Probes Google Drive to find the exact last committed byte offset for >1 GB resumable recovery.
 */
export async function queryResumableUploadOffset(
  sessionUri: string,
  totalBytes: number,
  signal?: AbortSignal
): Promise<number> {
  try {
    const res = await fetch(sessionUri, {
      method: 'PUT',
      headers: {
        'Content-Length': '0',
        'Content-Range': `bytes */${totalBytes > 0 ? totalBytes : '*'}`,
      },
      signal,
    });
    if (res.status === 308) {
      const range = res.headers.get('range') || '';
      const match = range.match(/bytes=0-(\d+)/i);
      if (match && match[1]) {
        const committed = Number(match[1]) + 1;
        return Math.floor(committed / CONFIG.driveChunkSizeBytes) * CONFIG.driveChunkSizeBytes;
      }
    }
  } catch {
    // Fallback to 0 if session expired or unreachable
  }
  return 0;
}

/**
 * Zero-Disk Streaming Uploader for files > 1 GB.
 * Buffers only 8 MB at a time in RAM and streams directly into Google Drive with retry + checkpointing.
 */
export async function streamChunksToDrive(opts: {
  job: TransferJob;
  sessionUri: string;
  chunkSource: AsyncIterable<Uint8Array>;
  initialOffset: number;
  signal: AbortSignal;
  onProgress: (bytesTransferred: number, speedBps: number) => Promise<void>;
}): Promise<{ id: string; webViewLink?: string }> {
  const { job, sessionUri, chunkSource, initialOffset, signal, onProgress } = opts;
  const chunkSize = CONFIG.driveChunkSizeBytes;
  const startTime = Date.now();

  let uploadedOffset = initialOffset;
  let pendingChunks: Buffer[] = [];
  let pendingLength = 0;

  const flushChunk = async (buf: Buffer, isFinal: boolean): Promise<any | null> => {
    const startByte = uploadedOffset;
    const endByte = startByte + buf.length - 1;
    const totalLabel = isFinal
      ? String(uploadedOffset + buf.length)
      : job.totalBytes > 0
      ? String(job.totalBytes)
      : '*';

    let attempt = 0;
    while (true) {
      if (signal.aborted) {
        throw new Error(String(signal.reason || 'CANCELLED_BY_USER'));
      }
      try {
        const res = await fetch(sessionUri, {
          method: 'PUT',
          headers: {
            'Content-Length': String(buf.length),
            'Content-Range': `bytes ${startByte}-${endByte}/${totalLabel}`,
          },
          body: new Uint8Array(buf),
          signal,
        });

        if (res.status === 308) {
          uploadedOffset += buf.length;
          const elapsed = Math.max(0.2, (Date.now() - startTime) / 1000);
          const speed = Math.round(Math.max(0, uploadedOffset - initialOffset) / elapsed);
          await onProgress(uploadedOffset, speed);
          return null;
        }

        if (res.ok) {
          uploadedOffset += buf.length;
          const elapsed = Math.max(0.2, (Date.now() - startTime) / 1000);
          const speed = Math.round(Math.max(0, uploadedOffset - initialOffset) / elapsed);
          await onProgress(uploadedOffset, speed);
          return (await res.json().catch(() => ({}))) as any;
        }

        if (res.status >= 500 || res.status === 429) {
          throw new Error(`RETRYABLE_HTTP_${res.status}`);
        }
        throw new Error(`DRIVE_UPLOAD_HTTP_${res.status}`);
      } catch (err: any) {
        if (signal.aborted) {
          throw new Error(String(signal.reason || 'CANCELLED_BY_USER'));
        }
        attempt++;
        if (attempt >= 5) throw err;
        const backoffMs = Math.min(15_000, 1000 * Math.pow(2, attempt));
        await new Promise((r) => setTimeout(r, backoffMs));
      }
    }
  };

  let finalDriveFile: any = null;

  for await (const rawPiece of chunkSource) {
    if (signal.aborted) {
      throw new Error(String(signal.reason || 'CANCELLED_BY_USER'));
    }
    const piece = Buffer.isBuffer(rawPiece) ? rawPiece : Buffer.from(rawPiece);
    pendingChunks.push(piece);
    pendingLength += piece.length;

    while (pendingLength >= chunkSize) {
      const combined = Buffer.concat(pendingChunks, pendingLength);
      const toSend = combined.subarray(0, chunkSize);
      const remainder = combined.subarray(chunkSize);
      pendingChunks = remainder.length > 0 ? [remainder] : [];
      pendingLength = remainder.length;

      const isExactEnd = job.totalBytes > 0 && uploadedOffset + toSend.length >= job.totalBytes;
      const result = await flushChunk(toSend, isExactEnd);
      if (result) finalDriveFile = result;
    }
  }

  if (pendingLength > 0 && !finalDriveFile) {
    const finalBuf = Buffer.concat(pendingChunks, pendingLength);
    finalDriveFile = await flushChunk(finalBuf, true);
  }

  if (!finalDriveFile || !finalDriveFile.id) {
    throw new Error('DRIVE_UPLOAD_INCOMPLETE');
  }

  return {
    id: finalDriveFile.id,
    webViewLink: finalDriveFile.webViewLink,
  };
}
