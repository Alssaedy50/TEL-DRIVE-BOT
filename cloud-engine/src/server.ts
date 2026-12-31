import cors from 'cors';
import express from 'express';
import helmet from 'helmet';
import { mapErrorToArabic } from './arabic-copy.js';
import { AuthenticatedRequest, requireAdmin, requireAuth } from './auth-middleware.js';
import { assertStartupConfig, CONFIG } from './config.js';
import { generateOneTimeToken } from './crypto.js';
import {
  createDriveFolder,
  exchangeServerAuthCode,
  listDriveFolders,
} from './drive-stream.js';
import {
  addAllowedMember,
  deleteJobDoc,
  getJobById,
  initFirebaseAdmin,
  resolveFirestoreDatabase,
  listAllowedMembers,
  listUserJobs,
  removeAllowedMember,
  saveTelegramLinkToken,
  updateUserFields,
} from './firestore.js';
import { inspectMediaUrl } from './media-resolver.js';
import {
  cancelJobFromTelegram,
  controlJob,
  enqueueJob,
  getQueueMetrics,
} from './queue.js';
import {
  getBotUsername,
  isMtprotoReady,
  startTelegramEngine,
  stopTelegramEngine,
} from './telegram-engine.js';
import { studyRouter } from './study-routes.js';
import { studyTelegramService } from './study-telegram.js';
import { JobDestination, MediaQuality, UserSettings } from './types.js';

const app = express();
app.use(helmet());
app.use(cors({ origin: false })); // Native Android app only — no browser CORS needed
app.use('/api/study/analyze', express.json({ limit: '25mb' }));
app.use(express.json({ limit: '2mb' }));

// Public health endpoint for keep-alive pings (returns zero sensitive info)
app.get('/health', (_req, res) => {
  res.json({
    ok: true,
    botReady: Boolean(getBotUsername()),
    largeFilesReady: isMtprotoReady(),
    queue: getQueueMetrics(),
  });
});

// All /api/* endpoints require a valid Firebase ID Token + 50-user Allowlist membership
app.use('/api', requireAuth);

// 1. Account profile & status
app.get('/api/account/me', (req: AuthenticatedRequest, res) => {
  const u = req.user!;
  res.json({
    uid: u.uid,
    email: u.email,
    displayName: u.displayName,
    isAdmin: u.isAdmin,
    driveLinked: u.driveLinked,
    telegramLinked: Boolean(u.telegramChatId),
    telegramUsername: u.telegramUsername || null,
    botUsername: getBotUsername(),
    settings: u.settings,
  });
});

// 2. Link permanent Google Drive refresh_token from Kotlin AuthorizationClient serverAuthCode
app.post('/api/account/link-drive', async (req: AuthenticatedRequest, res) => {
  const code = typeof req.body?.serverAuthCode === 'string' ? req.body.serverAuthCode.trim() : '';
  if (!code) {
    res.status(400).json({ errorAr: 'تعذّر استلام رمز الربط من حساب جوجل.' });
    return;
  }
  try {
    await exchangeServerAuthCode(req.user!.uid, code);
    res.json({ ok: true, driveLinked: true });
  } catch (err) {
    res.status(400).json({ errorAr: mapErrorToArabic(err) });
  }
});

// 3. Unlink Google Drive
app.post('/api/account/unlink-drive', async (req: AuthenticatedRequest, res) => {
  await updateUserFields(req.user!.uid, {
    driveLinked: false,
    driveRefreshTokenEnc: null,
    driveAccessTokenEnc: null,
    driveAccessTokenExpiresAt: null,
  });
  res.json({ ok: true, driveLinked: false });
});

// 4. Generate one-tap Deep Link to bind user to the shared Telegram bot
app.post('/api/account/link-telegram', async (req: AuthenticatedRequest, res) => {
  const username = getBotUsername();
  if (!username) {
    res.status(503).json({ errorAr: 'خدمة تليجرام قيد التجهيز، أعد المحاولة بعد لحظات.' });
    return;
  }
  const token = generateOneTimeToken('link');
  await saveTelegramLinkToken(token, req.user!.uid);
  res.json({
    ok: true,
    deepLinkUrl: `https://t.me/${username}?start=${token}`,
    expiresInSeconds: Math.round(CONFIG.telegramLinkTtlMs / 1000),
  });
});

// 5. Register Android FCM Push Notification Token
app.post('/api/account/fcm-token', async (req: AuthenticatedRequest, res) => {
  const fcmToken = typeof req.body?.fcmToken === 'string' ? req.body.fcmToken.trim() : '';
  await updateUserFields(req.user!.uid, { fcmToken: fcmToken || null });
  res.json({ ok: true });
});

// 6. All user settings managed strictly inside the Kotlin App
app.get('/api/settings', (req: AuthenticatedRequest, res) => {
  res.json({ settings: req.user!.settings });
});

app.put('/api/settings', async (req: AuthenticatedRequest, res) => {
  const current = req.user!.settings;
  const body = req.body || {};

  const allowedDest: JobDestination[] = ['drive', 'telegram'];
  const allowedQualities: MediaQuality[] = ['best', '1080', '720', '480', '360', 'audio'];

  const updated: UserSettings = {
    defaultFolderId:
      typeof body.defaultFolderId === 'string'
        ? body.defaultFolderId.trim() || null
        : current.defaultFolderId,
    defaultFolderName:
      typeof body.defaultFolderName === 'string' && body.defaultFolderName.trim()
        ? body.defaultFolderName.trim()
        : current.defaultFolderName,
    defaultDestination: allowedDest.includes(body.defaultDestination)
      ? body.defaultDestination
      : current.defaultDestination,
    defaultQuality: allowedQualities.includes(body.defaultQuality)
      ? body.defaultQuality
      : current.defaultQuality,
    autoCategorize:
      typeof body.autoCategorize === 'boolean' ? body.autoCategorize : current.autoCategorize,
    skipDuplicates:
      typeof body.skipDuplicates === 'boolean' ? body.skipDuplicates : current.skipDuplicates,
  };

  await updateUserFields(req.user!.uid, { settings: updated });
  res.json({ ok: true, settings: updated });
});

// 7. Google Drive folders management from inside the Kotlin App
app.get('/api/drive/folders', async (req: AuthenticatedRequest, res) => {
  try {
    const folders = await listDriveFolders(req.user!.uid);
    res.json({ folders });
  } catch (err) {
    res.status(400).json({ errorAr: mapErrorToArabic(err) });
  }
});

app.post('/api/drive/folders', async (req: AuthenticatedRequest, res) => {
  const name = typeof req.body?.name === 'string' ? req.body.name.trim() : '';
  if (!name) {
    res.status(400).json({ errorAr: 'يرجى كتابة اسم المجلد.' });
    return;
  }
  try {
    const folder = await createDriveFolder(req.user!.uid, name);
    res.json({ ok: true, folder });
  } catch (err) {
    res.status(400).json({ errorAr: mapErrorToArabic(err) });
  }
});

// 8. Inspect social media link qualities
app.post('/api/media/inspect', async (req: AuthenticatedRequest, res) => {
  const url = typeof req.body?.url === 'string' ? req.body.url.trim() : '';
  if (!url.startsWith('http://') && !url.startsWith('https://')) {
    res.status(400).json({ errorAr: 'الرابط غير صالح.' });
    return;
  }
  try {
    const result = await inspectMediaUrl(url);
    res.json(result);
  } catch (err) {
    res.status(400).json({ errorAr: mapErrorToArabic(err) });
  }
});

// 9. Cloud transfer jobs (list, start, pause/resume/cancel, delete)
app.get('/api/jobs', async (req: AuthenticatedRequest, res) => {
  const jobs = await listUserJobs(req.user!.uid);
  res.json({ jobs, queue: getQueueMetrics() });
});

app.post('/api/jobs/start', async (req: AuthenticatedRequest, res) => {
  const url = typeof req.body?.url === 'string' ? req.body.url.trim() : '';
  const destination: JobDestination = req.body?.destination === 'telegram' ? 'telegram' : 'drive';
  const quality: MediaQuality = req.body?.quality || req.user!.settings.defaultQuality;

  if (!url.startsWith('http://') && !url.startsWith('https://')) {
    res.status(400).json({ errorAr: 'يرجى لصق رابط صحيح أولاً.' });
    return;
  }
  if (destination === 'drive' && !req.user!.driveLinked) {
    res.status(400).json({ errorAr: 'يرجى ربط حساب درايف من الإعدادات أولاً.' });
    return;
  }
  if (destination === 'telegram' && !req.user!.telegramChatId) {
    res.status(400).json({ errorAr: 'يرجى ربط تليجرام من الإعدادات أولاً.' });
    return;
  }

  const job = await enqueueJob({
    uid: req.user!.uid,
    source: 'media_url',
    destination,
    fileName: typeof req.body?.title === 'string' && req.body.title.trim() ? req.body.title.trim() : 'ملف وسائط',
    mimeType: quality === 'audio' ? 'audio/mp4' : 'video/mp4',
    totalBytes: Number(req.body?.estimatedBytes || 0),
    mediaUrl: url,
    quality,
    folderId: typeof req.body?.folderId === 'string' ? req.body.folderId : undefined,
    folderName: typeof req.body?.folderName === 'string' ? req.body.folderName : undefined,
  });

  res.json({ ok: true, job });
});

app.post('/api/jobs/:id/action', async (req: AuthenticatedRequest, res) => {
  const action = req.body?.action;
  if (action !== 'pause' && action !== 'resume' && action !== 'cancel') {
    res.status(400).json({ errorAr: 'إجراء غير معروف.' });
    return;
  }
  try {
    const job = await controlJob(req.user!.uid, req.params.id, action);
    res.json({ ok: true, job });
  } catch {
    res.status(404).json({ errorAr: 'لم يتم العثور على العملية المطلوبة.' });
  }
});

app.delete('/api/jobs/:id', async (req: AuthenticatedRequest, res) => {
  const job = await getJobById(req.params.id);
  if (!job || job.uid !== req.user!.uid) {
    res.status(404).json({ errorAr: 'لم يتم العثور على العملية المطلوبة.' });
    return;
  }
  if (job.status === 'running' || job.status === 'queued') {
    await controlJob(req.user!.uid, job.id, 'cancel');
  }
  await deleteJobDoc(job.id);
  res.json({ ok: true });
});

// 10. Admin endpoints (restricted strictly to ADMIN_EMAIL inside the Kotlin App)
app.get('/api/admin/members', requireAdmin, async (_req, res) => {
  const members = await listAllowedMembers();
  res.json({
    members,
    maxMembers: CONFIG.maxAllowedUsers,
    queue: getQueueMetrics(),
  });
});

app.post('/api/admin/members', requireAdmin, async (req, res) => {
  const email = typeof req.body?.email === 'string' ? req.body.email.trim().toLowerCase() : '';
  const note = typeof req.body?.note === 'string' ? req.body.note.trim() : '';
  if (!email || !email.includes('@')) {
    res.status(400).json({ errorAr: 'يرجى إدخال بريد إلكتروني صحيح.' });
    return;
  }
  try {
    await addAllowedMember(email, note);
    res.json({ ok: true });
  } catch (err: any) {
    const msg = String(err?.message || '');
    res.status(400).json({
      errorAr: msg.includes('MAX_MEMBERS')
        ? `تم الوصول للحد الأقصى (${CONFIG.maxAllowedUsers} عضواً).`
        : 'تعذّر إضافة العضو.',
    });
  }
});

app.delete('/api/admin/members/:email', requireAdmin, async (req, res) => {
  try {
    await removeAllowedMember(decodeURIComponent(req.params.email));
    res.json({ ok: true });
  } catch {
    res.status(400).json({ errorAr: 'لا يمكن إزالة حساب المشرف.' });
  }
});

app.use('/api/study', studyRouter);

async function bootstrap(): Promise<void> {
  assertStartupConfig();
  initFirebaseAdmin();
  await resolveFirestoreDatabase();

  const server = app.listen(CONFIG.port, () => {
    console.log(`[Engine] TeleDrive Cloud Engine listening on port ${CONFIG.port}`);
  });

  await startTelegramEngine(
    async (user, payload) => {
      await enqueueJob({
        uid: user.uid,
        source: payload.source,
        destination:
          payload.source === 'telegram_file' ? 'drive' : user.settings.defaultDestination,
        fileName: payload.fileName,
        mimeType: payload.mimeType,
        totalBytes: payload.totalBytes,
        telegramChatId: payload.chatId,
        telegramMessageId: payload.messageId,
        telegramFileId: payload.telegramFileId,
        mediaUrl: payload.mediaUrl,
        quality: user.settings.defaultQuality,
      });
    },
    async (jobId, chatId) => {
      await cancelJobFromTelegram(jobId, chatId);
    }
  );

  // Non-blocking startup of owner-only personal-account study reader & MEDBOT forwarder
  void studyTelegramService
    .isAuthorized()
    .then(async (ok) => {
      if (ok) await studyTelegramService.startRealtimeListener();
    })
    .catch((err) => {
      console.warn('[StudyTelegram] Startup listener skipped:', (err as Error).message);
    });

  const shutdown = async () => {
    console.log('[Engine] Shutting down gracefully...');
    await studyTelegramService.resetClient().catch(() => {});
    await stopTelegramEngine();
    server.close(() => process.exit(0));
  };

  process.on('SIGTERM', shutdown);
  process.on('SIGINT', shutdown);
}

bootstrap().catch((err) => {
  console.error('[Engine] Fatal startup error:', err);
  process.exit(1);
});
