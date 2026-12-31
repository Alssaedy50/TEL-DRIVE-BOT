import crypto from 'crypto';
import { CONFIG } from './config.js';
import { encryptSecret } from './crypto.js';
import {
  initFirebaseAdmin,
  saveBotRuntimeToken,
  resolveFirestoreDatabase,
  listQueuedJobs,
  reapStaleRunningJobs,
  cleanupExpiredPendingTgUploads,
  claimJobForExecution,
  getJobById,
  saveJob,
} from './firestore.js';
import {
  initTelegramForWorker,
  drainPendingTelegramUpdates,
  processSingleTelegramUpdate,
  stopTelegramEngine,
  sendBotText,
} from './telegram-engine.js';
import { executeJobDirectly, cancelJobFromTelegram } from './queue.js';
import { getForwardConfig } from './study-store.js';
import { studyTelegramService } from './study-telegram.js';
import { AR } from './arabic-copy.js';
import type { TransferJob } from './types.js';

const MAX_RUNTIME_MINUTES = Math.max(
  1,
  Math.min(330, Number(process.env.WORKER_MAX_MINUTES || 45))
);
const MAX_CONCURRENT_JOBS = Math.max(
  1,
  Math.min(4, Number(process.env.WORKER_CONCURRENCY || 2))
);
const SPECIFIC_JOB_ID = (process.env.WORKER_JOB_ID || '').trim();
const SPECIFIC_STUDY_TASK_ID = (process.env.WORKER_STUDY_TASK_ID || '').trim();
const RAW_TELEGRAM_UPDATE = (process.env.WORKER_TELEGRAM_UPDATE || '').trim();
const WEBHOOK_MODE = Boolean(RAW_TELEGRAM_UPDATE) || process.env.TELEGRAM_WEBHOOK_MODE === 'true';

const activeControllers = new Map<string, AbortController>();

async function handleTelegramIncomingForWorker(
  user: Parameters<Parameters<typeof drainPendingTelegramUpdates>[0]>[0],
  payload: Parameters<Parameters<typeof drainPendingTelegramUpdates>[0]>[1]
): Promise<void> {
  const jobId = `job_${Date.now()}_${crypto.randomBytes(4).toString('hex')}`;
  const destination =
    payload.source === 'telegram_file' ? 'drive' : user.settings.defaultDestination;
  const isHeavy = payload.source === 'telegram_file' && payload.totalBytes > 50 * 1024 * 1024;

  const job: TransferJob = {
    id: jobId,
    uid: user.uid,
    source: payload.source,
    destination,
    lane: isHeavy ? 'heavy' : 'light',
    status: 'queued',
    fileName: payload.fileName,
    mimeType: payload.mimeType,
    totalBytes: payload.totalBytes,
    bytesTransferred: 0,
    speedBps: 0,
    queuePosition: 1,
    telegramChatId: payload.chatId,
    telegramMessageId: payload.messageId,
    telegramFileId: payload.telegramFileId ?? null,
    botStatusMessageId: null,
    mediaUrl: payload.mediaUrl ?? null,
    quality: user.settings.defaultQuality || '720',
    driveFolderId: user.settings.defaultFolderId ?? null,
    driveFolderName: user.settings.defaultFolderName || 'ملفات تليجرام',
    driveResumableUri: null,
    driveFileId: null,
    driveWebViewLink: null,
    errorMessageAr: null,
    createdAt: Date.now(),
    updatedAt: Date.now(),
  };

  if (payload.chatId) {
    const cancelMarkup = {
      inline_keyboard: [[{ text: AR.buttons.cancel, callback_data: `cancel_${job.id}` }]],
    };
    const msgId = await sendBotText(
      payload.chatId,
      AR.bot.queuedNotice(job.fileName, 1),
      cancelMarkup
    );
    if (msgId) job.botStatusMessageId = msgId;
  }

  await saveJob(job);
  console.log(`[Worker] Queued Telegram job ${job.id} (${job.fileName})`);
}

async function handleCancelForWorker(jobId: string, chatId: number): Promise<void> {
  const ctrl = activeControllers.get(jobId);
  if (ctrl) ctrl.abort();
  await cancelJobFromTelegram(jobId, chatId);
}

async function runJobWithCancelWatcher(job: TransferJob): Promise<void> {
  const controller = new AbortController();
  activeControllers.set(job.id, controller);

  const jobTimeout = setTimeout(() => {
    console.warn(`[Worker] Hard timeout (15m) hit for job ${job.id}, aborting.`);
    controller.abort(new Error('JOB_TIMEOUT'));
  }, 15 * 60 * 1000);
  jobTimeout.unref?.();

  const watcher = setInterval(async () => {
    try {
      const fresh = await getJobById(job.id);
      if (fresh && (fresh.status === 'cancelled' || fresh.status === 'paused')) {
        controller.abort();
      }
    } catch {
      // Ignore transient read errors
    }
  }, 15_000);
  watcher.unref?.();

  try {
    console.log(`[Worker] Executing job ${job.id} (${job.fileName}, ${job.source} -> ${job.destination})`);
    await executeJobDirectly(job, controller.signal);
    console.log(`[Worker] Finished job ${job.id}`);
  } catch (err) {
    console.error(`[Worker] Error on job ${job.id}:`, (err as Error).message);
  } finally {
    clearTimeout(jobTimeout);
    clearInterval(watcher);
    activeControllers.delete(job.id);
  }
}

async function main(): Promise<void> {
  const startedAt = Date.now();
  const deadline = startedAt + MAX_RUNTIME_MINUTES * 60 * 1000;

  if (!CONFIG.firebaseServiceAccountJson) {
    console.log('[Worker] FIREBASE_SERVICE_ACCOUNT_JSON is not configured yet. Exiting cleanly.');
    return;
  }

  initFirebaseAdmin();
  const dbId = await resolveFirestoreDatabase();
  console.log(`[Worker] Firebase Admin initialized (Firestore DB: ${dbId}).`);
  if (CONFIG.telegramBotToken) {
    let saEnc: string | undefined;
    try {
      const sa = JSON.parse(process.env.FIREBASE_SERVICE_ACCOUNT_JSON || '{}');
      if (sa.private_key) {
        const key = crypto.createHash('sha256').update(String(sa.private_key), 'utf8').digest();
        const iv = crypto.randomBytes(12);
        const cipher = crypto.createCipheriv('aes-256-gcm', key, iv);
        const enc = Buffer.concat([cipher.update(CONFIG.telegramBotToken, 'utf8'), cipher.final()]);
        const tag = cipher.getAuthTag();
        saEnc = Buffer.concat([iv, tag, enc]).toString('base64url');
      }
    } catch (e) {
      console.warn('[Worker] Failed to encrypt botTokenSaEnc:', (e as Error).message);
    }
    try {
      await saveBotRuntimeToken(encryptSecret(CONFIG.telegramBotToken), saEnc);
      console.log(`[Worker] Synced bot runtime token to Firestore (${dbId}, saEnc=${Boolean(saEnc)}).`);
    } catch (e) {
      console.warn('[Worker] Failed to save bot runtime token:', (e as Error).message);
    }
  }

  const reaped = await reapStaleRunningJobs();
  if (reaped > 0) console.log(`[Worker] Recovered ${reaped} stale running job(s).`);
  const cleanedPending = await cleanupExpiredPendingTgUploads();
  if (cleanedPending > 0) console.log(`[Worker] Cleaned ${cleanedPending} expired pending Telegram picker(s).`);

  const tgReady = await initTelegramForWorker(WEBHOOK_MODE);
  if (tgReady) {
    if (RAW_TELEGRAM_UPDATE) {
      try {
        const parsed = JSON.parse(RAW_TELEGRAM_UPDATE);
        await processSingleTelegramUpdate(
          parsed,
          handleTelegramIncomingForWorker,
          handleCancelForWorker
        );
        console.log('[Worker] Processed instant webhook Telegram update.');
      } catch (err) {
        console.error('[Worker] Failed to parse WORKER_TELEGRAM_UPDATE:', (err as Error).message);
      }
    } else if (!WEBHOOK_MODE) {
      const drained = await drainPendingTelegramUpdates(
        handleTelegramIncomingForWorker,
        handleCancelForWorker
      );
      console.log(`[Worker] Drained ${drained} pending Telegram update(s).`);
    }
  }

  let totalProcessed = 0;

  while (Date.now() < deadline) {
    let jobs: TransferJob[] = [];

    if (SPECIFIC_JOB_ID && totalProcessed === 0) {
      const single = await getJobById(SPECIFIC_JOB_ID);
      if (single && single.status === 'queued') {
        jobs = [single];
      }
    }

    if (jobs.length === 0) {
      jobs = await listQueuedJobs(20);
    }

    if (jobs.length === 0) {
      // Check Telegram one last time in case a message arrived while processing previous jobs
      if (tgReady && !WEBHOOK_MODE && totalProcessed > 0) {
        const extra = await drainPendingTelegramUpdates(
          handleTelegramIncomingForWorker,
          handleCancelForWorker
        );
        if (extra > 0) continue;
      }
      break;
    }

    const claimed: TransferJob[] = [];
    for (const candidate of jobs) {
      if (claimed.length >= MAX_CONCURRENT_JOBS) break;
      const lock = await claimJobForExecution(candidate.id).catch(() => null);
      if (lock) claimed.push(lock);
    }
    if (claimed.length === 0) break;
    await Promise.all(claimed.map((job) => runJobWithCancelWatcher(job)));
    totalProcessed += claimed.length;
  }

  // Auto-chain a continuation run if we reached the time limit with remaining queued jobs
  if (Date.now() >= deadline) {
    try {
      const remaining = await listQueuedJobs(1);
      if (remaining.length > 0) {
        console.log('[Worker] Deadline reached with queued jobs remaining; requesting continuation run.');
        await fetch('https://tel-drive-botapp.vercel.app/api/worker/auto-chain', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
        }).catch(() => {});
      }
    } catch {
      // Ignore continuation errors
    }
  }

  // Owner-only StudyAlert & MEDBOT-JS smart forwarder (strictly non-blocking for Naqel core jobs)
  try {
    const taskCount = await studyTelegramService.processPendingStudyTasks(SPECIFIC_STUDY_TASK_ID);
    if (taskCount > 0) {
      console.log(`[Worker] Processed ${taskCount} owner study task(s).`);
    }
    // On periodic/scheduled runs (when not handling a single urgent webhook update),
    // automatically scan new messages if the owner's personal Telegram session is connected.
    if (!RAW_TELEGRAM_UPDATE && !SPECIFIC_STUDY_TASK_ID && Date.now() < deadline - 60_000) {
      const studyAuth = await studyTelegramService.isAuthorized();
      if (studyAuth) {
        const evRes = await studyTelegramService.syncRecentStudyEvents(8, false);
        console.log(
          `[Worker][StudySync] processed=${evRes.processed} extracted=${evRes.extracted} errors=${evRes.errors}`
        );
        const fwdCfg = await getForwardConfig();
        if (fwdCfg.enabled) {
          const fwdRes = await studyTelegramService.syncForwardMessages(12, false);
          console.log(
            `[Worker][MedbotForward] processed=${fwdRes.processed} forwarded=${fwdRes.forwarded} dryRun=${fwdRes.dry_run} review=${fwdRes.review} skipped=${fwdRes.skipped} errors=${fwdRes.errors}`
          );
        }
      }
    }
  } catch (err) {
    console.warn('[Worker][Study] Non-fatal error:', (err as Error).message);
  } finally {
    await studyTelegramService.resetClient().catch(() => {});
  }

  console.log(
    `[Worker] Completed run. Jobs processed: ${totalProcessed}. Elapsed: ${Math.round(
      (Date.now() - startedAt) / 1000
    )}s.`
  );

  await stopTelegramEngine();
  process.exit(0);
}

main().catch(async (err) => {
  console.error('[Worker] Fatal error:', err);
  await studyTelegramService.resetClient().catch(() => {});
  await stopTelegramEngine().catch(() => {});
  process.exit(1);
});
