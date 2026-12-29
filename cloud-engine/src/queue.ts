import crypto from 'crypto';
import fs from 'fs';
import os from 'os';
import path from 'path';
import { AR, formatBytesAr, mapErrorToArabic } from './arabic-copy.js';
import { CONFIG } from './config.js';
import {
  createResumableUploadSession,
  findDuplicateInFolder,
  getValidDriveAccessToken,
  queryResumableUploadOffset,
  resolveTargetFolder,
  streamChunksToDrive,
} from './drive-stream.js';
import {
  getJobById,
  getUserByUid,
  saveJob,
  sendPushNotification,
} from './firestore.js';
import { buildLosslessPdfFromFiles, buildLosslessZipFromFiles } from './image-bundle.js';
import { downloadMediaToTemp } from './media-resolver.js';
import {
  editBotText,
  sendBotText,
  sendLocalFileToTelegram,
  isMtprotoReady,
  streamTelegramFileViaBotApi,
  streamTelegramFileViaMtproto,
} from './telegram-engine.js';
import { JobDestination, JobSource, MediaQuality, TransferJob } from './types.js';

const pendingQueue: string[] = [];
const activeControllers = new Map<string, AbortController>();
const activeLaneByJob = new Map<string, 'light' | 'heavy'>();
const activeUidByJob = new Map<string, string>();

function countActiveInLane(lane: 'light' | 'heavy'): number {
  let count = 0;
  for (const l of activeLaneByJob.values()) {
    if (l === lane) count++;
  }
  return count;
}

function countActiveForUser(uid: string): number {
  let count = 0;
  for (const u of activeUidByJob.values()) {
    if (u === uid) count++;
  }
  return count;
}

export function getQueueMetrics() {
  return {
    activeLight: countActiveInLane('light'),
    activeHeavy: countActiveInLane('heavy'),
    pendingCount: pendingQueue.length,
    maxLight: CONFIG.maxConcurrentLightJobs,
    maxHeavy: CONFIG.maxConcurrentHeavyJobs,
  };
}

export async function enqueueJob(opts: {
  uid: string;
  source: JobSource;
  destination: JobDestination;
  fileName: string;
  mimeType: string;
  totalBytes: number;
  telegramChatId?: number | null;
  telegramMessageId?: number | null;
  telegramFileId?: string | null;
  mediaUrl?: string | null;
  quality?: MediaQuality;
  folderId?: string | null;
  folderName?: string | null;
}): Promise<TransferJob> {
  const user = await getUserByUid(opts.uid);
  const now = Date.now();
  const lane: 'light' | 'heavy' =
    opts.totalBytes >= CONFIG.heavyFileThresholdBytes || opts.totalBytes === 0 ? 'heavy' : 'light';

  const job: TransferJob = {
    id: `job_${now}_${crypto.randomBytes(4).toString('hex')}`,
    uid: opts.uid,
    source: opts.source,
    destination: opts.destination,
    lane,
    status: 'queued',
    fileName: opts.fileName,
    mimeType: opts.mimeType,
    totalBytes: opts.totalBytes,
    bytesTransferred: 0,
    speedBps: 0,
    queuePosition: pendingQueue.length + 1,
    telegramChatId: opts.telegramChatId ?? user?.telegramChatId ?? null,
    telegramMessageId: opts.telegramMessageId ?? null,
    telegramFileId: opts.telegramFileId ?? null,
    botStatusMessageId: null,
    mediaUrl: opts.mediaUrl ?? null,
    quality: opts.quality || user?.settings.defaultQuality || '720',
    driveFolderId: opts.folderId ?? user?.settings.defaultFolderId ?? null,
    driveFolderName: opts.folderName ?? user?.settings.defaultFolderName ?? 'ملفات تليجرام',
    driveResumableUri: null,
    driveFileId: null,
    driveWebViewLink: null,
    errorMessageAr: null,
    createdAt: now,
    updatedAt: now,
  };

  if (job.telegramChatId && opts.source === 'telegram_file') {
    const msgId = await sendBotText(
      job.telegramChatId,
      AR.bot.queuedNotice(job.fileName, job.queuePosition),
      { inline_keyboard: [[{ text: AR.buttons.cancel, callback_data: `cancel_${job.id}` }]] }
    );
    job.botStatusMessageId = msgId;
  }

  await saveJob(job);
  pendingQueue.push(job.id);
  void pumpQueue();
  return job;
}

export async function controlJob(
  uid: string,
  jobId: string,
  action: 'pause' | 'resume' | 'cancel'
): Promise<TransferJob> {
  const job = await getJobById(jobId);
  if (!job || job.uid !== uid) {
    throw new Error('JOB_NOT_FOUND');
  }

  if (action === 'cancel') {
    const idx = pendingQueue.indexOf(jobId);
    if (idx >= 0) pendingQueue.splice(idx, 1);

    const ctrl = activeControllers.get(jobId);
    if (ctrl) {
      ctrl.abort('CANCELLED_BY_USER');
    } else {
      job.status = 'cancelled';
      job.queuePosition = 0;
      await saveJob(job);
      if (job.telegramChatId && job.botStatusMessageId) {
        await editBotText(job.telegramChatId, job.botStatusMessageId, AR.bot.cancelledNotice(job.fileName));
      }
    }
    return job;
  }

  if (action === 'pause') {
    const idx = pendingQueue.indexOf(jobId);
    if (idx >= 0) pendingQueue.splice(idx, 1);

    const ctrl = activeControllers.get(jobId);
    if (ctrl) {
      ctrl.abort('PAUSED_BY_USER');
    } else if (job.status === 'queued') {
      job.status = 'paused';
      job.queuePosition = 0;
      await saveJob(job);
    }
    return job;
  }

  // resume
  if (job.status === 'paused' || job.status === 'failed') {
    job.status = 'queued';
    job.errorMessageAr = null;
    job.queuePosition = pendingQueue.length + 1;
    await saveJob(job);
    if (!pendingQueue.includes(job.id)) {
      pendingQueue.push(job.id);
    }
    void pumpQueue();
  }
  return job;
}

export async function cancelJobFromTelegram(jobId: string, chatId: number): Promise<void> {
  const job = await getJobById(jobId);
  if (!job || job.telegramChatId !== chatId) return;
  await controlJob(job.uid, jobId, 'cancel');
}

async function pumpQueue(): Promise<void> {
  for (let i = 0; i < pendingQueue.length; ) {
    const jobId = pendingQueue[i];
    const job = await getJobById(jobId);
    if (!job || job.status !== 'queued') {
      pendingQueue.splice(i, 1);
      continue;
    }

    const laneCap =
      job.lane === 'heavy' ? CONFIG.maxConcurrentHeavyJobs : CONFIG.maxConcurrentLightJobs;
    if (
      countActiveInLane(job.lane) >= laneCap ||
      countActiveForUser(job.uid) >= CONFIG.maxActiveJobsPerUser
    ) {
      i++;
      continue;
    }

    pendingQueue.splice(i, 1);
    const controller = new AbortController();
    activeControllers.set(job.id, controller);
    activeLaneByJob.set(job.id, job.lane);
    activeUidByJob.set(job.id, job.uid);

    void runJob(job, controller.signal).finally(() => {
      activeControllers.delete(job.id);
      activeLaneByJob.delete(job.id);
      activeUidByJob.delete(job.id);
      void pumpQueue();
    });
  }
}

export async function executeJobDirectly(
  job: TransferJob,
  signal: AbortSignal
): Promise<void> {
  await runJob(job, signal);
}

async function runJob(job: TransferJob, signal: AbortSignal): Promise<void> {
  const user = await getUserByUid(job.uid);
  if (!user) return;

  job.status = 'running';
  job.queuePosition = 0;
  job.errorMessageAr = null;
  if (job.telegramChatId && !job.botStatusMessageId && job.source === 'telegram_file') {
    const msgId = await sendBotText(
      job.telegramChatId,
      AR.bot.queuedNotice(job.fileName, 1),
      { inline_keyboard: [[{ text: AR.buttons.cancel, callback_data: `cancel_${job.id}` }]] }
    );
    if (msgId) job.botStatusMessageId = msgId;
  }
  await saveJob(job);

  let lastPersistAt = 0;
  const cancelMarkup = {
    inline_keyboard: [[{ text: AR.buttons.cancel, callback_data: `cancel_${job.id}` }]],
  };

  const reportProgress = async (bytesTransferred: number, speedBps: number, folderName: string) => {
    job.bytesTransferred = bytesTransferred;
    job.speedBps = speedBps;
    const now = Date.now();
    if (now - lastPersistAt < CONFIG.progressPersistIntervalMs) return;
    lastPersistAt = now;

    await saveJob(job);
    if (job.telegramChatId && job.botStatusMessageId) {
      const pct =
        job.totalBytes > 0 ? Math.min(99, Math.round((bytesTransferred / job.totalBytes) * 100)) : 0;
      await editBotText(
        job.telegramChatId,
        job.botStatusMessageId,
        AR.bot.progressNotice(
          job.fileName,
          pct,
          formatBytesAr(bytesTransferred),
          job.totalBytes > 0 ? formatBytesAr(job.totalBytes) : '',
          `${formatBytesAr(speedBps)}/ث`,
          folderName
        ),
        cancelMarkup
      );
    }
  };

  try {
    if (job.source === 'telegram_file') {
      // Zero-Disk Streaming: Telegram MTProto -> Google Drive (>1 GB safe + resumable)
      const useAutoCat = job.explicitFolder ? false : user.settings.autoCategorize;
      const folder = await resolveTargetFolder(
        user.uid,
        job.driveFolderId || user.settings.defaultFolderId,
        job.driveFolderName || user.settings.defaultFolderName,
        job.mimeType,
        useAutoCat
      );
      job.driveFolderId = folder.id;
      job.driveFolderName = folder.name;

      if (user.settings.skipDuplicates && !job.driveResumableUri) {
        const dup = await findDuplicateInFolder(user.uid, folder.id, job.fileName, job.totalBytes);
        if (dup) {
          job.status = 'completed';
          job.bytesTransferred = job.totalBytes;
          job.driveFileId = dup.id;
          job.driveWebViewLink = dup.webViewLink || null;
          await saveJob(job);
          if (job.telegramChatId && job.botStatusMessageId) {
            await editBotText(
              job.telegramChatId,
              job.botStatusMessageId,
              AR.bot.duplicateNotice(job.fileName, folder.name)
            );
          }
          await sendPushNotification(user.fcmToken, 'الملف موجود مسبقاً', `${job.fileName} في ${folder.name}`, { jobId: job.id }, user.uid);
          return;
        }
      }

      let initialOffset = 0;
      let sessionUri = job.driveResumableUri || '';
      if (sessionUri) {
        initialOffset = await queryResumableUploadOffset(sessionUri, job.totalBytes, signal);
      }
      if (!sessionUri || initialOffset === 0) {
        sessionUri = await createResumableUploadSession(
          user.uid,
          job.fileName,
          job.mimeType,
          folder.id,
          job.totalBytes,
          signal
        );
        job.driveResumableUri = sessionUri;
        await saveJob(job);
      }

      let uploaded: { id: string; webViewLink?: string } | null = null;
      let streamErr: unknown = null;
      for (let attempt = 1; attempt <= 3; attempt++) {
        try {
          const useBotApiFallback =
            Boolean(job.telegramFileId) &&
            initialOffset === 0 &&
            job.totalBytes > 0 &&
            job.totalBytes <= CONFIG.botApiMaxDownloadBytes;
          const sourceStream = useBotApiFallback
            ? streamTelegramFileViaBotApi(job.telegramFileId!, signal)
            : streamTelegramFileViaMtproto(job, initialOffset, signal);
          uploaded = await streamChunksToDrive({
            job,
            sessionUri,
            chunkSource: sourceStream,
            initialOffset,
            signal,
            onProgress: (b, s) => reportProgress(b, s, folder.name),
          });
          streamErr = null;
          break;
        } catch (err) {
          const msg = String((err as any)?.message || err || '');
          if (signal.aborted || msg.includes('PAUSED_BY_USER') || msg.includes('CANCELLED_BY_USER')) {
            throw err;
          }
          streamErr = err;
          console.warn(`[Job] Telegram->Drive attempt ${attempt}/3 failed for ${job.fileName}:`, msg.slice(0, 220));
          if (attempt < 3) {
            await new Promise((r) => setTimeout(r, attempt * 2500));
            sessionUri = await createResumableUploadSession(
              user.uid,
              job.fileName,
              job.mimeType,
              folder.id,
              job.totalBytes,
              signal
            );
            initialOffset = 0;
            job.driveResumableUri = sessionUri;
          }
        }
      }
      if (streamErr || !uploaded) throw streamErr || new Error('UPLOAD_FAILED');

      job.status = 'completed';
      job.bytesTransferred = job.totalBytes || job.bytesTransferred;
      job.driveFileId = uploaded.id;
      job.driveWebViewLink = uploaded.webViewLink || null;
      job.driveResumableUri = null;
      await saveJob(job);

      if (job.telegramChatId && job.botStatusMessageId) {
        await editBotText(
          job.telegramChatId,
          job.botStatusMessageId,
          AR.bot.completedNotice(job.fileName, folder.name)
        );
      }
      await sendPushNotification(user.fcmToken, 'اكتمل النقل إلى درايف', job.fileName, {
        jobId: job.id,
      }, user.uid);
      return;
    }

    if (job.source === 'telegram_merge_pdf' || job.source === 'telegram_merge_zip') {
      const items = Array.isArray(job.mergeItems) ? job.mergeItems : [];
      if (items.length === 0) throw new Error('NO_MERGE_ITEMS');
      const isPdf = job.source === 'telegram_merge_pdf';
      const labelExt = isPdf ? 'PDF' : 'ZIP';
      const useAutoCat = job.explicitFolder ? false : user.settings.autoCategorize;
      const folder = await resolveTargetFolder(
        user.uid,
        job.driveFolderId || user.settings.defaultFolderId,
        job.driveFolderName || user.settings.defaultFolderName,
        isPdf ? 'application/pdf' : 'application/zip',
        useAutoCat
      );
      job.driveFolderId = folder.id;
      job.driveFolderName = folder.name;
      await saveJob(job);

      const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'naqel-merge-'));
      try {
        const downloadedEntries: Array<{ path: string; name: string }> = new Array(items.length);
        let doneCount = 0;
        let lastNoticeAt = 0;

        const downloadOne = async (idx: number) => {
          const item = items[idx];
          const safeName = String(item.fileName || `image_${idx + 1}.jpg`).replace(/[\\/:*?"<>|]/g, '_');
          const localPath = path.join(tmpDir, `${String(idx + 1).padStart(4, '0')}_${safeName}`);
          const fileSize = Number(item.fileSize || 0);
          const useBotApi =
            Boolean(item.telegramFileId) &&
            (fileSize === 0 || fileSize <= CONFIG.botApiMaxDownloadBytes);
          const pseudoJob: TransferJob = {
            ...job,
            telegramMessageId: item.telegramMessageId || job.telegramMessageId || null,
            telegramFileId: item.telegramFileId || null,
            totalBytes: fileSize,
          };
          const sourceStream = useBotApi
            ? streamTelegramFileViaBotApi(item.telegramFileId!, signal)
            : streamTelegramFileViaMtproto(pseudoJob, 0, signal);

          const ws = fs.createWriteStream(localPath);
          try {
            for await (const chunk of sourceStream) {
              if (signal.aborted) throw new Error('CANCELLED_BY_USER');
              if (!ws.write(chunk)) {
                await new Promise<void>((resolve) => ws.once('drain', resolve));
              }
            }
          } finally {
            await new Promise<void>((resolve, reject) => {
              ws.on('finish', resolve);
              ws.on('error', reject);
              ws.end();
            });
          }
          downloadedEntries[idx] = { path: localPath, name: safeName };
          doneCount += 1;
          const now = Date.now();
          if (job.telegramChatId && job.botStatusMessageId && (now - lastNoticeAt > 3500 || doneCount === items.length)) {
            lastNoticeAt = now;
            await editBotText(
              job.telegramChatId,
              job.botStatusMessageId,
              `جارٍ تجهيز ملف ${labelExt} (${job.fileName})…\nتم تنزيل ${doneCount} من ${items.length} صورة بالدقة الأصلية.`
            ).catch(() => {});
          }
        };

        // Download 3 images concurrently while preserving exact original order
        const concurrency = 3;
        let cursor = 0;
        const runners = Array.from({ length: Math.min(concurrency, items.length) }, async () => {
          while (cursor < items.length) {
            const myIdx = cursor++;
            await downloadOne(myIdx);
          }
        });
        await Promise.all(runners);

        const validEntries = downloadedEntries.filter((e) => e && fs.existsSync(e.path));
        if (validEntries.length === 0) throw new Error('NO_DOWNLOADED_IMAGES');

        if (job.telegramChatId && job.botStatusMessageId) {
          await editBotText(
            job.telegramChatId,
            job.botStatusMessageId,
            `جارٍ دمج ${validEntries.length} صورة في ملف ${labelExt} واحد بدون فقدان جودة…`
          ).catch(() => {});
        }

        const outPath = path.join(tmpDir, isPdf ? 'merged.pdf' : 'merged.zip');
        const built = isPdf
          ? await buildLosslessPdfFromFiles(validEntries.map((e) => e.path), outPath)
          : await buildLosslessZipFromFiles(validEntries, outPath);

        job.totalBytes = built.sizeBytes;
        job.mimeType = isPdf ? 'application/pdf' : 'application/zip';
        await saveJob(job);

        const sessionUri = await createResumableUploadSession(
          user.uid,
          job.fileName,
          job.mimeType,
          folder.id,
          built.sizeBytes,
          signal
        );
        const fileStream = fs.createReadStream(outPath, { highWaterMark: 1024 * 1024 });
        const uploaded = await streamChunksToDrive({
          job,
          sessionUri,
          chunkSource: fileStream,
          initialOffset: 0,
          signal,
          onProgress: (b, s) => reportProgress(b, s, folder.name),
        });

        job.status = 'completed';
        job.bytesTransferred = built.sizeBytes;
        job.driveFileId = uploaded.id;
        job.driveWebViewLink = uploaded.webViewLink || null;
        job.driveResumableUri = null;
        await saveJob(job);

        if (job.telegramChatId && job.botStatusMessageId) {
          const linkLine = uploaded.webViewLink ? `\nالرابط: ${uploaded.webViewLink}` : '';
          await editBotText(
            job.telegramChatId,
            job.botStatusMessageId,
            `✅ تم دمج ${validEntries.length} صورة وحفظها بنجاح!\nالملف: ${job.fileName}\nالحجم: ${formatBytesAr(built.sizeBytes)}\nالمجلد: ${folder.name}${linkLine}`
          );
        }
        await sendPushNotification(user.fcmToken, `اكتمل دمج ورفع ملف ${labelExt}`, `${job.fileName} (${validEntries.length} صورة)`, {
          jobId: job.id,
        }, user.uid);
        return;
      } finally {
        try {
          fs.rmSync(tmpDir, { recursive: true, force: true });
        } catch {}
      }
    }

    if (job.source === 'drive_file') {
      if (!user.telegramChatId) throw new Error('TELEGRAM_NOT_LINKED');
      if (!job.driveFileId) throw new Error('MISSING_DRIVE_FILE_ID');
      const accessToken = await getValidDriveAccessToken(user.uid);
      const res = await fetch(
        `https://www.googleapis.com/drive/v3/files/${encodeURIComponent(job.driveFileId)}?alt=media`,
        { headers: { Authorization: `Bearer ${accessToken}` }, signal }
      );
      if (!res.ok || !res.body) {
        throw new Error(`DRIVE_DOWNLOAD_HTTP_${res.status}`);
      }
      const totalFromHeader = Number(res.headers.get('content-length') || 0);
      if (totalFromHeader > 0) {
        job.totalBytes = totalFromHeader;
        await saveJob(job);
      }
      const safeName = (job.fileName || 'drive_file').replace(/[^a-zA-Z0-9._\u0600-\u06FF -]/g, '_');
      const tmpPath = path.join(os.tmpdir(), `naqel_drive_${job.id}_${safeName}`);
      const out = fs.createWriteStream(tmpPath);
      const reader = res.body.getReader();
      let copied = 0;
      const started = Date.now();
      try {
        while (true) {
          const { done, value } = await reader.read();
          if (done) break;
          if (value) {
            out.write(Buffer.from(value));
            copied += value.byteLength;
            const elapsedSec = Math.max(0.2, (Date.now() - started) / 1000);
            await reportProgress(copied, Math.round(copied / elapsedSec), 'تليجرام');
          }
        }
        await new Promise<void>((resolve, reject) => {
          out.on('finish', resolve);
          out.on('error', reject);
          out.end();
        });
        if (!job.totalBytes && copied > 0) {
          job.totalBytes = copied;
        }
        await sendLocalFileToTelegram(
          user.telegramChatId,
          tmpPath,
          job.fileName || safeName,
          `تم الإرسال من درايف: ${job.fileName || safeName}`,
          (b, s) => reportProgress(b, s, job.driveFolderName || 'تليجرام')
        );
        job.status = 'completed';
        job.bytesTransferred = job.totalBytes || copied;
        await saveJob(job);
        await sendPushNotification(user.fcmToken, 'تم الإرسال إلى تليجرام', job.fileName, {
          jobId: job.id,
        }, user.uid);
      } finally {
        try { fs.unlinkSync(tmpPath); } catch {}
      }
      return;
    }

    // Social Media URL -> Drive or Telegram
    if (!job.mediaUrl) throw new Error('MISSING_MEDIA_URL');
    const downloaded = await downloadMediaToTemp({
      url: job.mediaUrl,
      quality: job.quality || '720',
      signal,
    });

    try {
      job.fileName = downloaded.fileName;
      job.mimeType = downloaded.mimeType;
      job.totalBytes = downloaded.sizeBytes;
      await saveJob(job);

      if (job.destination === 'telegram') {
        if (!user.telegramChatId) throw new Error('TELEGRAM_NOT_LINKED');
        await sendLocalFileToTelegram(
          user.telegramChatId,
          downloaded.filePath,
          downloaded.fileName,
          `اكتمل التحميل: ${downloaded.fileName}`,
          (b, s) => reportProgress(b, s, job.driveFolderName || 'تليجرام')
        );
        job.status = 'completed';
        job.bytesTransferred = downloaded.sizeBytes;
        await saveJob(job);
        await sendPushNotification(user.fcmToken, 'تم الإرسال إلى تليجرام', downloaded.fileName, {
          jobId: job.id,
        }, user.uid);
      } else {
        const useAutoCat = job.explicitFolder ? false : user.settings.autoCategorize;
        const folder = await resolveTargetFolder(
          user.uid,
          job.driveFolderId || user.settings.defaultFolderId,
          job.driveFolderName || user.settings.defaultFolderName,
          downloaded.mimeType,
          useAutoCat
        );
        const sessionUri = await createResumableUploadSession(
          user.uid,
          downloaded.fileName,
          downloaded.mimeType,
          folder.id,
          downloaded.sizeBytes,
          signal
        );
        const fileStream = fs.createReadStream(downloaded.filePath, { highWaterMark: 1024 * 1024 });
        const uploaded = await streamChunksToDrive({
          job,
          sessionUri,
          chunkSource: fileStream,
          initialOffset: 0,
          signal,
          onProgress: (b, s) => reportProgress(b, s, folder.name),
        });
        job.status = 'completed';
        job.bytesTransferred = downloaded.sizeBytes;
        job.driveFileId = uploaded.id;
        job.driveWebViewLink = uploaded.webViewLink || null;
        await saveJob(job);
        await sendPushNotification(user.fcmToken, 'اكتمل الحفظ في درايف', downloaded.fileName, {
          jobId: job.id,
        }, user.uid);
      }
    } finally {
      downloaded.cleanup();
    }
  } catch (err) {
    const reasonStr = String((err as any)?.message || err || '');
    if (reasonStr.includes('PAUSED_BY_USER')) {
      job.status = 'paused';
      job.errorMessageAr = null;
      await saveJob(job);
      if (job.telegramChatId && job.botStatusMessageId) {
        await editBotText(job.telegramChatId, job.botStatusMessageId, AR.bot.pausedNotice(job.fileName));
      }
      return;
    }

    if (reasonStr.includes('CANCELLED_BY_USER')) {
      job.status = 'cancelled';
      job.driveResumableUri = null;
      job.errorMessageAr = null;
      await saveJob(job);
      if (job.telegramChatId && job.botStatusMessageId) {
        await editBotText(job.telegramChatId, job.botStatusMessageId, AR.bot.cancelledNotice(job.fileName));
      }
      return;
    }

    console.error(`[Job] Failed ${job.id} (${job.source} -> ${job.destination}):`, reasonStr.slice(0, 400));
    const errorAr = mapErrorToArabic(err);
    job.status = 'failed';
    job.errorMessageAr = errorAr;
    await saveJob(job);

    if (job.telegramChatId && job.botStatusMessageId) {
      await editBotText(
        job.telegramChatId,
        job.botStatusMessageId,
        AR.bot.failedNotice(job.fileName, errorAr)
      );
    }
    await sendPushNotification(user.fcmToken, 'تعذّر النقل', `${job.fileName}: ${errorAr}`, {
      jobId: job.id,
    });
  }
}
