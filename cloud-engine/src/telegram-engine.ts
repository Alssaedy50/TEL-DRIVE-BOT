import bigInt from 'big-integer';
import fs from 'fs';
import { Api, TelegramClient } from 'telegram';
import { StringSession } from 'telegram/sessions/index.js';
import { AR } from './arabic-copy.js';
import { listDriveFolders } from './drive-stream.js';
import { CONFIG } from './config.js';
import {
  consumeTelegramLinkToken,
  getUserByTelegramChatId,
  listQueuedJobs,
  updateUserFields,
} from './firestore.js';
import { TransferJob, UserAccount } from './types.js';

let mtprotoClient: TelegramClient | null = null;
let botUsername: string | null = null;
let pollingAbort: AbortController | null = null;
let lastUpdateId = 0;

export type OnIncomingTelegramJob = (
  user: UserAccount,
  payload: {
    source: 'telegram_file' | 'media_url';
    chatId: number;
    messageId: number;
    fileName: string;
    mimeType: string;
    totalBytes: number;
    telegramFileId?: string;
    mediaUrl?: string;
  }
) => Promise<void>;

export type OnCancelCallback = (jobId: string, chatId: number) => Promise<void>;

function preventExportedSenderAutoDisconnect(client: TelegramClient): void {
  const timeoutsMap: Map<number, any> | undefined = (client as any)._exportedSenderReleaseTimeouts;
  if (!timeoutsMap) return;
  for (const [dcId, timer] of timeoutsMap.entries()) {
    clearTimeout(timer);
    timeoutsMap.delete(dcId);
  }
}

const GATEWAY_BASE_URL = (process.env.GATEWAY_BASE_URL || 'https://tel-drive-botapp.vercel.app').trim().replace(/\/+$/, '');

function buildBotLinkUrl(chatId: number, username?: string | null): string {
  const u = username ? `&tg_user=${encodeURIComponent(username)}` : '';
  return `${GATEWAY_BASE_URL}/auth/google/start?tg_chat=${chatId}${u}`;
}

function buildSettingsMessage(user: UserAccount, chatId: number, username?: string | null) {
  const s = user.settings;
  const text = [
    'الإعدادات الحالية:',
    `البريد: ${user.email || 'غير محدد'}`,
    `جوجل درايف: ${user.driveLinked ? 'مربوط' : 'غير مربوط'}`,
    `المجلد الافتراضي: ${s.defaultFolderName || 'ملفات تليجرام'}`,
    `الترتيب التلقائي: ${s.autoCategorize ? 'مفعّل' : 'متوقف'}`,
    `تجنب التكرار: ${s.skipDuplicates ? 'مفعّل' : 'متوقف'}`,
  ].join('\n');

  const replyMarkup = {
    inline_keyboard: [
      [
        {
          text: s.autoCategorize ? 'إيقاف الترتيب التلقائي' : 'تفعيل الترتيب التلقائي',
          callback_data: 'toggle_auto',
        },
        {
          text: s.skipDuplicates ? 'إيقاف تجنب التكرار' : 'تفعيل تجنب التكرار',
          callback_data: 'toggle_dup',
        },
      ],
      [{ text: 'اختيار مجلد الحفظ في درايف', callback_data: 'pick_folder' }],
      [
        {
          text: user.driveLinked ? 'تغيير حساب جوجل ودرايف' : 'ربط حساب جوجل ودرايف',
          url: buildBotLinkUrl(chatId, username),
        },
      ],
    ],
  };
  return { text, replyMarkup };
}

async function syncBotCommandsMenu(): Promise<void> {
  await telegramBotApi('setMyCommands', {
    commands: [
      { command: 'start', description: 'ربط الحساب والبدء' },
      { command: 'settings', description: 'عرض الإعدادات المهمة' },
      { command: 'active', description: 'العمليات الجارية' },
    ],
  }).catch(() => {});
}

export function getBotUsername(): string | null {
  return botUsername;
}

export function isMtprotoReady(): boolean {
  return Boolean(mtprotoClient?.connected);
}

export async function telegramBotApi<T = any>(
  method: string,
  body?: Record<string, unknown>,
  signal?: AbortSignal
): Promise<T> {
  if (!CONFIG.telegramBotToken) {
    throw new Error('TELEGRAM_BOT_TOKEN_MISSING');
  }
  let res: Response | null = null;
  let lastErr: unknown = null;
  for (let attempt = 1; attempt <= 3; attempt++) {
    try {
      res = await fetch(`https://api.telegram.org/bot${CONFIG.telegramBotToken}/${method}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: body ? JSON.stringify(body) : undefined,
        signal,
      });
      break;
    } catch (err) {
      if (signal?.aborted) throw err;
      lastErr = err;
      console.warn(`[Telegram API] ${method} attempt ${attempt} failed:`, (err as Error).message);
      if (attempt < 3) await new Promise((r) => setTimeout(r, attempt * 1500));
    }
  }
  if (!res) throw lastErr || new Error('TELEGRAM_FETCH_FAILED');
  const data = (await res.json()) as any;
  if (!data.ok) {
    throw new Error(data.description || `TELEGRAM_API_${res.status}`);
  }
  return data.result as T;
}

export async function sendBotText(
  chatId: number,
  text: string,
  replyMarkup?: Record<string, unknown>
): Promise<number | null> {
  try {
    const msg = await telegramBotApi<any>('sendMessage', {
      chat_id: chatId,
      text,
      reply_markup: replyMarkup,
    });
    return typeof msg?.message_id === 'number' ? msg.message_id : null;
  } catch {
    return null;
  }
}

export async function editBotText(
  chatId: number,
  messageId: number,
  text: string,
  replyMarkup?: Record<string, unknown>
): Promise<void> {
  try {
    await telegramBotApi('editMessageText', {
      chat_id: chatId,
      message_id: messageId,
      text,
      reply_markup: replyMarkup,
    });
  } catch {
    // Ignore "message is not modified" or rate limit hiccups
  }
}

export async function startTelegramEngine(
  onIncomingJob: OnIncomingTelegramJob,
  onCancelCallback: OnCancelCallback
): Promise<void> {
  if (!CONFIG.telegramBotToken) {
    console.warn('[Telegram] TELEGRAM_BOT_TOKEN not set; bot engine skipped.');
    return;
  }

  const me = await telegramBotApi<any>('getMe');
  botUsername = me?.username || null;
  console.log(`[Telegram] Shared bot connected: @${botUsername}`);

  // Clear webhook so long-polling works cleanly on Docker / Hugging Face Spaces / Oracle VPS
  await telegramBotApi('deleteWebhook', { drop_pending_updates: false }).catch(() => {});

  // Connect GramJS MTProto for > 20 MB and > 1 GB file streaming (up to 2 GB / 4 GB)
  if (CONFIG.telegramApiId && CONFIG.telegramApiHash) {
    try {
      const client = new TelegramClient(
        new StringSession(''),
        CONFIG.telegramApiId,
        CONFIG.telegramApiHash,
        { connectionRetries: 5, autoReconnect: true }
      );
      (client as any).setLogLevel?.('none');
      await client.start({ botAuthToken: CONFIG.telegramBotToken });
      mtprotoClient = client;

      const keepAlive = setInterval(() => {
        if (mtprotoClient) preventExportedSenderAutoDisconnect(mtprotoClient);
      }, 25_000);
      keepAlive.unref?.();

      console.log('[Telegram] MTProto streaming engine ready for >1 GB files.');
    } catch (err) {
      console.error('[Telegram] MTProto startup failed:', (err as Error).message);
    }
  }

  // Start resilient Bot API polling loop
  pollingAbort = new AbortController();
  void runPollingLoop(onIncomingJob, onCancelCallback, pollingAbort.signal);
}

export async function initTelegramForWorker(keepWebhook: boolean = false): Promise<boolean> {
  if (!CONFIG.telegramBotToken) {
    console.warn('[Telegram] TELEGRAM_BOT_TOKEN not set; worker Telegram init skipped.');
    return false;
  }

  const me = await telegramBotApi<any>('getMe');
  botUsername = me?.username || null;
  console.log(`[Telegram Worker] Connected as @${botUsername}`);
  await syncBotCommandsMenu();

  if (!keepWebhook) {
    await telegramBotApi('deleteWebhook', { drop_pending_updates: false }).catch(() => {});
  }

  if (CONFIG.telegramApiId && CONFIG.telegramApiHash) {
    try {
      const client = new TelegramClient(
        new StringSession(''),
        CONFIG.telegramApiId,
        CONFIG.telegramApiHash,
        { connectionRetries: 5, autoReconnect: true }
      );
      (client as any).setLogLevel?.('none');
      await client.start({ botAuthToken: CONFIG.telegramBotToken });
      mtprotoClient = client;

      const keepAlive = setInterval(() => {
        if (mtprotoClient) preventExportedSenderAutoDisconnect(mtprotoClient);
      }, 25_000);
      keepAlive.unref?.();

      console.log('[Telegram Worker] MTProto streaming engine ready for >1 GB files.');
    } catch (err) {
      console.error('[Telegram Worker] MTProto startup failed (Bot API fallback active):', (err as Error).message);
    }
  }
  return true;
}

export async function drainPendingTelegramUpdates(
  onIncomingJob: OnIncomingTelegramJob,
  onCancelCallback: OnCancelCallback
): Promise<number> {
  if (!CONFIG.telegramBotToken) return 0;

  let processed = 0;
  let offset = lastUpdateId > 0 ? lastUpdateId + 1 : 0;

  for (let batch = 0; batch < 10; batch++) {
    const params: Record<string, any> = {
      timeout: 0,
      limit: 100,
      allowed_updates: ['message', 'callback_query'],
    };
    if (offset > 0) params.offset = offset;

    const updates = await telegramBotApi<any[]>('getUpdates', params);
    if (!Array.isArray(updates) || updates.length === 0) break;

    for (const update of updates) {
      const uid = Number(update.update_id || 0);
      if (uid > lastUpdateId) lastUpdateId = uid;
      offset = lastUpdateId + 1;
      await handleUpdate(update, onIncomingJob, onCancelCallback);
      processed++;
    }

    if (updates.length < 100) break;
  }

  // Acknowledge last processed update_id so next GitHub Actions run does not re-read it
  if (lastUpdateId > 0) {
    await telegramBotApi('getUpdates', {
      offset: lastUpdateId + 1,
      timeout: 0,
      limit: 1,
    }).catch(() => {});
  }

  return processed;
}

export async function processSingleTelegramUpdate(
  update: any,
  onIncomingJob: OnIncomingTelegramJob,
  onCancelCallback: OnCancelCallback
): Promise<void> {
  if (!update || typeof update !== 'object') return;
  await handleUpdate(update, onIncomingJob, onCancelCallback);
}

export async function stopTelegramEngine(): Promise<void> {
  pollingAbort?.abort();
  if (mtprotoClient) {
    await mtprotoClient.disconnect().catch(() => {});
    mtprotoClient = null;
  }
}

async function runPollingLoop(
  onIncomingJob: OnIncomingTelegramJob,
  onCancelCallback: OnCancelCallback,
  signal: AbortSignal
): Promise<void> {
  while (!signal.aborted) {
    try {
      const updates = await telegramBotApi<any[]>(
        'getUpdates',
        {
          offset: lastUpdateId + 1,
          timeout: 25,
          allowed_updates: ['message', 'callback_query'],
        },
        signal
      );

      for (const update of updates) {
        lastUpdateId = Math.max(lastUpdateId, Number(update.update_id || 0));
        await handleUpdate(update, onIncomingJob, onCancelCallback);
      }
    } catch (err: any) {
      if (signal.aborted) break;
      await new Promise((r) => setTimeout(r, 2500));
    }
  }
}

async function handleUpdate(
  update: any,
  onIncomingJob: OnIncomingTelegramJob,
  onCancelCallback: OnCancelCallback
): Promise<void> {
  if (update.callback_query) {
    const cq = update.callback_query;
    const data = String(cq.data || '');
    const chatId = Number(cq.message?.chat?.id || 0);
    await telegramBotApi('answerCallbackQuery', { callback_query_id: cq.id }).catch(() => {});
    if (data.startsWith('cancel_') && chatId) {
      await onCancelCallback(data.slice('cancel_'.length), chatId);
    } else if ((data === 'toggle_auto' || data === 'toggle_dup') && chatId) {
      const user = await getUserByTelegramChatId(chatId);
      if (user) {
        const nextSettings = {
          ...user.settings,
          autoCategorize: data === 'toggle_auto' ? !user.settings.autoCategorize : user.settings.autoCategorize,
          skipDuplicates: data === 'toggle_dup' ? !user.settings.skipDuplicates : user.settings.skipDuplicates,
        };
        await updateUserFields(user.uid, { settings: nextSettings });
        user.settings = nextSettings;
        const view = buildSettingsMessage(user, chatId, cq.from?.username || user.telegramUsername);
        const msgId = Number(cq.message?.message_id || 0);
        if (msgId) {
          await editBotText(chatId, msgId, view.text, view.replyMarkup);
        } else {
          await sendBotText(chatId, view.text, view.replyMarkup);
        }
      }
    } else if (data === 'pick_folder' && chatId) {
      const user = await getUserByTelegramChatId(chatId);
      if (user && user.driveLinked) {
        try {
          const folders = await listDriveFolders(user.uid);
          const rows = folders.slice(0, 12).map((f) => [
            {
              text: (user.settings.defaultFolderId === f.id ? '✅ ' : '📁 ') + f.name.slice(0, 32),
              callback_data: `set_folder_${f.id}`,
            },
          ]);
          if (rows.length === 0) {
            await sendBotText(chatId, 'لا توجد مجلدات في درايف بعد. أنشئ مجلداً من التطبيق أولاً.');
          } else {
            const msgId = Number(cq.message?.message_id || 0);
            const title = 'اختر المجلد الذي تُحفظ فيه الملفات المحوّلة من تليجرام:';
            if (msgId) {
              await editBotText(chatId, msgId, title, { inline_keyboard: rows });
            } else {
              await sendBotText(chatId, title, { inline_keyboard: rows });
            }
          }
        } catch {
          await sendBotText(chatId, 'تعذّر جلب مجلدات درايف حالياً.');
        }
      } else if (user) {
        await sendBotText(chatId, 'اربط حساب جوجل درايف أولاً.');
      }
    } else if (data.startsWith('set_folder_') && chatId) {
      const folderId = data.slice('set_folder_'.length);
      const user = await getUserByTelegramChatId(chatId);
      if (user && user.driveLinked) {
        let folderName = user.settings.defaultFolderName;
        try {
          const folders = await listDriveFolders(user.uid);
          const match = folders.find((f) => f.id === folderId);
          if (match) folderName = match.name;
        } catch {}
        const nextSettings = {
          ...user.settings,
          defaultFolderId: folderId,
          defaultFolderName: folderName,
        };
        await updateUserFields(user.uid, { settings: nextSettings });
        user.settings = nextSettings;
        const view = buildSettingsMessage(user, chatId, cq.from?.username || user.telegramUsername);
        const msgId = Number(cq.message?.message_id || 0);
        if (msgId) {
          await editBotText(chatId, msgId, `تم تعيين المجلد: ${folderName}\n\n${view.text}`, view.replyMarkup);
        } else {
          await sendBotText(chatId, `تم تعيين المجلد: ${folderName}\n\n${view.text}`, view.replyMarkup);
        }
      }
    }
    return;
  }

  const msg = update.message;
  if (!msg || !msg.chat?.id) return;
  const chatId = Number(msg.chat.id);
  const text = String(msg.text || msg.caption || '').trim();

  // 1. One-tap deep-link binding from the Kotlin App: /start link_<token>
  if (text.startsWith('/start')) {
    const arg = text.split(/\s+/)[1] || '';
    if (arg.startsWith('link_')) {
      const uid = await consumeTelegramLinkToken(arg);
      if (!uid) {
        await sendBotText(chatId, AR.bot.linkExpired);
        return;
      }
      await updateUserFields(uid, {
        telegramChatId: chatId,
        telegramUsername: msg.from?.username || null,
      });
      await sendBotText(chatId, AR.bot.welcomeLinked);
      return;
    }

    const existing = await getUserByTelegramChatId(chatId);
    const linkUrl = buildBotLinkUrl(chatId, msg.from?.username);
    if (existing) {
      const summary = [
        'حسابك مربوط وجاهز.',
        `البريد: ${existing.email}`,
        `جوجل درايف: ${existing.driveLinked ? 'مربوط' : 'غير مربوط'}`,
        'أرسل أو حوّل أي ملف هنا ليُحفظ مباشرة في درايف.',
      ].join('\n');
      await sendBotText(chatId, summary, {
        inline_keyboard: [[{ text: 'تغيير حساب جوجل ودرايف', url: linkUrl }]],
      });
    } else {
      await sendBotText(
        chatId,
        'مرحباً بك في ناقل. اضغط الزر أدناه لربط حسابك في جوجل ودرايف مباشرة من هنا، أو اربطه عبر التطبيق.',
        {
          inline_keyboard: [[{ text: 'ربط حساب جوجل ودرايف', url: linkUrl }]],
        }
      );
    }
    return;
  }

  // 2. Identify user bound to this shared bot chat
  const user = await getUserByTelegramChatId(chatId);
  if (!user) {
    const linkUrl = buildBotLinkUrl(chatId, msg.from?.username);
    await sendBotText(
      chatId,
      'حسابك غير مربوط بعد. اضغط الزر أدناه لربط حسابك في جوجل ودرايف مباشرة.',
      {
        inline_keyboard: [[{ text: 'ربط حساب جوجل ودرايف', url: linkUrl }]],
      }
    );
    return;
  }

  // 2b. Essential bot commands: /settings & /active
  if (text.startsWith('/settings')) {
    const view = buildSettingsMessage(user, chatId, msg.from?.username || user.telegramUsername);
    await sendBotText(chatId, view.text, view.replyMarkup);
    return;
  }

  if (text.startsWith('/active')) {
    const queued = await listQueuedJobs(30);
    const mine = queued.filter((j) => j.uid === user.uid);
    if (mine.length === 0) {
      await sendBotText(chatId, 'لا توجد عمليات في الانتظار حالياً.');
    } else {
      const lines = mine.slice(0, 10).map((j, i) => `${i + 1}. ${j.fileName}`);
      await sendBotText(chatId, `العمليات الجارية (${mine.length}):\n${lines.join('\n')}`);
    }
    return;
  }

  // 3. Detect media/file attachment (supports > 1 GB files via MTProto)
  const doc = msg.document || msg.video || msg.audio || msg.voice || msg.animation;
  const photo = Array.isArray(msg.photo) && msg.photo.length > 0 ? msg.photo[msg.photo.length - 1] : null;

  if (doc || photo) {
    if (!user.driveLinked) {
      await sendBotText(chatId, AR.bot.driveNotLinked);
      return;
    }
    const fileName =
      doc?.file_name ||
      (msg.video
        ? `video_${msg.message_id}.mp4`
        : msg.audio || msg.voice
        ? `audio_${msg.message_id}.mp3`
        : photo
        ? `photo_${msg.message_id}.jpg`
        : `file_${msg.message_id}.bin`);
    const mimeType =
      doc?.mime_type ||
      (msg.video ? 'video/mp4' : msg.audio ? 'audio/mpeg' : photo ? 'image/jpeg' : 'application/octet-stream');
    const totalBytes = Number(doc?.file_size || photo?.file_size || 0);

    await onIncomingJob(user, {
      source: 'telegram_file',
      chatId,
      messageId: Number(msg.message_id),
      fileName,
      mimeType,
      totalBytes,
      telegramFileId: String(doc?.file_id || photo?.file_id || '') || undefined,
    });
    return;
  }

  // 4. Detect social media URL sent directly to the shared bot
  const urlMatch = text.match(/https?:\/\/[^\s]+/i);
  if (urlMatch) {
    if (user.settings.defaultDestination === 'drive' && !user.driveLinked) {
      await sendBotText(chatId, AR.bot.driveNotLinked);
      return;
    }
    await onIncomingJob(user, {
      source: 'media_url',
      chatId,
      messageId: Number(msg.message_id),
      fileName: 'ملف وسائط',
      mimeType: 'video/mp4',
      totalBytes: 0,
      mediaUrl: urlMatch[0],
    });
  }
}

/**
 * Streams a Telegram file (including > 1 GB up to 2 GB / 4 GB) directly via MTProto iterDownload,
 * supporting byte-level resume offset so zero disk space is consumed.
 */
export async function* streamTelegramFileViaMtproto(
  job: TransferJob,
  startOffsetBytes: number,
  signal: AbortSignal
): AsyncGenerator<Uint8Array> {
  if (!mtprotoClient) {
    throw new Error('MTPROTO_NOT_READY');
  }
  if (!job.telegramChatId || !job.telegramMessageId) {
    throw new Error('MISSING_TELEGRAM_REFERENCE');
  }

  let message: any = null;
  try {
    const rawRes: any = await mtprotoClient.invoke(
      new Api.messages.GetMessages({
        id: [new Api.InputMessageID({ id: job.telegramMessageId })],
      })
    );
    message = rawRes?.messages?.[0] || null;
  } catch {
    // Fall back to peer-scoped lookup below
  }
  if (!message || !message.media) {
    const messages = await mtprotoClient.getMessages(job.telegramChatId, {
      ids: [job.telegramMessageId],
    });
    message = messages?.[0] || null;
  }
  if (!message || !message.media) {
    throw new Error('TELEGRAM_MEDIA_NOT_FOUND');
  }

  preventExportedSenderAutoDisconnect(mtprotoClient);

  const iterable = mtprotoClient.iterDownload({
    file: message.media,
    offset: bigInt(Math.max(0, startOffsetBytes)),
    requestSize: 512 * 1024, // 512 KB MTProto chunk size (optimal for high throughput)
  });

  for await (const chunk of iterable) {
    if (signal.aborted) {
      throw new Error(String(signal.reason || 'CANCELLED_BY_USER'));
    }
    yield chunk as Uint8Array;
  }
}

/**
 * Pushes a downloaded social media file directly to the user's Telegram chat via MTProto.
 */
export async function sendLocalFileToTelegram(
  chatId: number,
  filePath: string,
  fileName: string,
  captionAr: string,
  onProgress?: (bytesTransferred: number, speedBps: number) => Promise<void> | void
): Promise<void> {
  const stat = fs.statSync(filePath);
  const startTime = Date.now();
  let lastEmitAt = 0;

  if (CONFIG.telegramBotToken && stat.size <= 49 * 1024 * 1024 && !onProgress) {
    const lower = fileName.toLowerCase();
    const isVideo = lower.endsWith('.mp4') || lower.endsWith('.mkv') || lower.endsWith('.mov');
    const isAudio = lower.endsWith('.m4a') || lower.endsWith('.mp3');
    const method = isVideo ? 'sendVideo' : isAudio ? 'sendAudio' : 'sendDocument';
    const field = isVideo ? 'video' : isAudio ? 'audio' : 'document';
    const mime = isVideo ? 'video/mp4' : isAudio ? 'audio/mp4' : 'application/octet-stream';

    const buf = fs.readFileSync(filePath);
    const form = new FormData();
    form.append('chat_id', String(chatId));
    form.append('caption', captionAr.slice(0, 1000));
    form.append(field, new Blob([buf], { type: mime }), fileName);

    const res = await fetch(`https://api.telegram.org/bot${CONFIG.telegramBotToken}/${method}`, {
      method: 'POST',
      body: form,
    });
    const data = (await res.json().catch(() => ({}))) as { ok?: boolean; description?: string };
    if (res.ok && data.ok) {
      return;
    }
    console.warn(`[Telegram] Bot API ${method} fallback warning:`, data.description || res.status);
  }

  if (!mtprotoClient) {
    throw new Error('MTPROTO_NOT_READY');
  }
  preventExportedSenderAutoDisconnect(mtprotoClient);
  await mtprotoClient.sendFile(chatId, {
    file: filePath,
    caption: captionAr,
    forceDocument: stat.size > 50 * 1024 * 1024,
    attributes: [new Api.DocumentAttributeFilename({ fileName })],
    progressCallback: (progress: number) => {
      if (!onProgress) return;
      const now = Date.now();
      if (progress < 1 && now - lastEmitAt < 1800) return;
      lastEmitAt = now;
      const clamped = Math.max(0, Math.min(1, Number(progress) || 0));
      const bytes = Math.round(stat.size * clamped);
      const elapsedSec = Math.max(0.25, (now - startTime) / 1000);
      const speed = Math.round(bytes / elapsedSec);
      Promise.resolve(onProgress(bytes, speed)).catch(() => {});
    },
  });
}

/**
 * Automatic Bot API streaming fallback for files <= 20 MB if MTProto is temporarily disconnected.
 */
export async function* streamTelegramFileViaBotApi(
  fileId: string,
  signal: AbortSignal
): AsyncGenerator<Uint8Array> {
  const info = await telegramBotApi<{ file_path?: string }>('getFile', { file_id: fileId }, signal);
  if (!info?.file_path) {
    throw new Error('BOT_API_FILE_PATH_MISSING');
  }
  const downloadUrl = `https://api.telegram.org/file/bot${CONFIG.telegramBotToken}/${info.file_path}`;
  const res = await fetch(downloadUrl, { signal });
  if (!res.ok || !res.body) {
    throw new Error(`BOT_API_DOWNLOAD_${res.status}`);
  }
  const reader = res.body.getReader();
  try {
    while (true) {
      if (signal.aborted) {
        throw new Error(String(signal.reason || 'CANCELLED_BY_USER'));
      }
      const { done, value } = await reader.read();
      if (done) break;
      if (value) yield value;
    }
  } finally {
    reader.releaseLock();
  }
}
