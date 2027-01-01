import { Api, TelegramClient } from 'telegram';
import { NewMessage, NewMessageEvent } from 'telegram/events/index.js';
import { computeCheck } from 'telegram/Password.js';
import { StringSession } from 'telegram/sessions/index.js';
import { decryptSecret } from './crypto.js';
import { getBotUsername } from './telegram-engine.js';
import {
  AiKeys,
  analyzeStudyContent,
  buildMedbotContextHeader,
  evaluateMessageForForward,
} from './study-ai.js';
import {
  appendForwardLog,
  ForwardConfig,
  getForwardConfig,
  getStudyConfig,
  getStudyTask,
  isMsgForwarded,
  listQueuedStudyTasks,
  markMsgForwarded,
  MonitoredChannel,
  saveStudyEvent,
  setLastForwardedMsgId,
  setLastScannedMsgId,
  StudyTask,
  updateForwardLog,
  updateStudySecrets,
  updateStudyTask,
} from './study-store.js';

const MAX_INSPECT_BYTES = 15 * 1024 * 1024; // 15 MB for inline PDF/image inspection
const MAX_AUDIO_INSPECT_BYTES = 8 * 1024 * 1024; // 8 MB for Gemini inline audio check
const SUPPORTED_INSPECT_MIMES = new Set([
  'application/pdf',
  'image/jpeg',
  'image/png',
  'image/webp',
  'image/bmp',
  'text/plain',
]);
const URL_RE = /https?:\/\/\S+/i;

interface MediaMeta {
  kind:
    | 'poll'
    | 'sticker'
    | 'gif'
    | 'photo'
    | 'video'
    | 'voice'
    | 'audio'
    | 'document'
    | 'link'
    | 'text'
    | 'empty';
  mimeType: string | null;
  fileName: string | null;
  fileSizeBytes: number;
  durationSeconds: number | null;
}

class StudyTelegramService {
  private client: TelegramClient | null = null;
  private phoneCodeHashes = new Map<string, string>();
  private listenerStarted = false;
  private forwardChain: Promise<void> = Promise.resolve();
  private albumBuffers = new Map<string, Api.Message[]>();
  private albumTimers = new Map<string, NodeJS.Timeout>();

  private sleep(ms: number): Promise<void> {
    return new Promise((resolve) => setTimeout(resolve, ms));
  }

  private runForwardExclusive<T>(fn: () => Promise<T>): Promise<T> {
    const next = this.forwardChain.then(fn, fn);
    this.forwardChain = next.then(
      () => undefined,
      () => undefined
    );
    return next;
  }

  private extractFloodWaitSeconds(err: unknown): number | null {
    const anyErr = err as any;
    if (typeof anyErr?.seconds === 'number' && anyErr.seconds > 0) {
      return anyErr.seconds;
    }
    const msg = String(anyErr?.message || err || '');
    const m = msg.match(/FLOOD_WAIT[_\s]?(\d+)/i) || msg.match(/wait of (\d+) seconds/i);
    if (m) return Number(m[1]) || 60;
    return null;
  }

  public async getSafetyStatus(): Promise<{
    readOnly: boolean;
    forwardLive: boolean;
    floodWaitSeconds: number;
    status: 'cooldown' | 'protected';
  }> {
    const [cfg, fwd] = await Promise.all([getStudyConfig(), getForwardConfig()]);
    const nowSec = Date.now() / 1000;
    const remaining = Math.max(0, Math.floor((cfg.cooldownUntil || 0) - nowSec));
    const forwardLive = Boolean(fwd.enabled && !fwd.dryRun && fwd.target.trim());
    return {
      readOnly: !forwardLive,
      forwardLive,
      floodWaitSeconds: remaining,
      status: remaining > 0 ? 'cooldown' : 'protected',
    };
  }

  private async getClient(): Promise<TelegramClient> {
    const cfg = await getStudyConfig();
    if (!cfg.telegramApiId || !cfg.telegramApiHash) {
      throw new Error('يرجى إدخال Telegram API ID و API Hash أولاً.');
    }
    if (!this.client) {
      this.client = new TelegramClient(
        new StringSession(cfg.telegramSession || ''),
        cfg.telegramApiId,
        cfg.telegramApiHash,
        {
          connectionRetries: 5,
          deviceModel: 'Naqel Study Reader',
          systemVersion: 'Cloud Engine',
          appVersion: '2.0',
          langCode: 'ar',
        }
      );
    }
    if (!this.client.connected) {
      await this.client.connect();
    }
    return this.client;
  }

  private async persistSession(): Promise<void> {
    if (!this.client) return;
    const saved = this.client.session.save() as unknown;
    const sessionStr = typeof saved === 'string' ? saved : '';
    if (sessionStr) {
      await updateStudySecrets({ telegramSession: sessionStr });
    }
  }

  public async resetClient(): Promise<void> {
    for (const timer of this.albumTimers.values()) clearTimeout(timer);
    this.albumTimers.clear();
    this.albumBuffers.clear();
    if (this.client) {
      try {
        await this.persistSession();
        await this.client.disconnect();
      } catch {
        // Ignore disconnect errors during shutdown
      }
      this.client = null;
      this.listenerStarted = false;
    }
  }

  public async isAuthorized(): Promise<boolean> {
    try {
      const cfg = await getStudyConfig();
      if (!cfg.telegramApiId || !cfg.telegramApiHash || !cfg.telegramSession) {
        return false;
      }
      const client = await this.getClient();
      return await client.isUserAuthorized();
    } catch {
      return false;
    }
  }

  private normalizePhone(phone: string): string {
    const cleaned = String(phone || '').replace(/[\s\-()]+/g, '').trim();
    if (!cleaned) return '';
    if (cleaned.startsWith('00')) return '+' + cleaned.slice(2);
    return cleaned.startsWith('+') ? cleaned : '+' + cleaned;
  }

  private formatTelegramAuthError(err: any): Error {
    const raw = String(err?.errorMessage || err?.message || err || '');
    if (raw.includes('API_ID_INVALID') || raw.includes('API_ID_PUBLISHED_FLOOD')) {
      return new Error('قيم Telegram API ID أو API Hash غير صالحة — تحقق منها في my.telegram.org.');
    }
    if (raw.includes('PHONE_NUMBER_INVALID')) {
      return new Error('رقم الهاتف غير صالح — تأكد من رمز الدولة (مثل +967...).');
    }
    if (raw.includes('PHONE_NUMBER_BANNED')) {
      return new Error('رقم الهاتف محظور من تليجرام.');
    }
    if (raw.includes('PHONE_NUMBER_FLOOD') || raw.includes('FLOOD_WAIT')) {
      const secs = Number(err?.seconds || raw.match(/FLOOD_WAIT_(\d+)/)?.[1] || 0);
      return new Error(secs > 0 ? `تقييد مؤقت من تليجرام — انتظر ${secs} ثانية ثم أعد المحاولة.` : 'تقييد مؤقت من تليجرام — انتظر قليلاً ثم أعد المحاولة.');
    }
    if (raw.includes('PHONE_CODE_INVALID')) {
      return new Error('رمز التحقق غير صحيح — أعد التأكد من الأرقام.');
    }
    if (raw.includes('PHONE_CODE_EXPIRED')) {
      return new Error('انتهت صلاحية رمز التحقق — اضغط «إرسال الرمز» لطلب رمز جديد.');
    }
    if (raw.includes('PASSWORD_HASH_INVALID')) {
      return new Error('كلمة مرور التحقق بخطوتين (2FA) غير صحيحة.');
    }
    return err instanceof Error ? err : new Error(raw || 'تعذّر الاتصال بتليجرام.');
  }

  public async sendLoginCode(phone: string): Promise<{ status: string; phone?: string }> {
    const cleanPhone = this.normalizePhone(phone);
    if (!cleanPhone) throw new Error('يرجى إدخال رقم الهاتف مع رمز الدولة.');
    const client = await this.getClient();
    if (await client.isUserAuthorized()) {
      await this.persistSession();
      await this.startRealtimeListener();
      return { status: 'already_authorized' };
    }
    const cfg = await getStudyConfig();
    let sent: Api.auth.SentCode;
    try {
      sent = (await client.invoke(
        new Api.auth.SendCode({
          phoneNumber: cleanPhone,
          apiId: cfg.telegramApiId!,
          apiHash: cfg.telegramApiHash,
          settings: new Api.CodeSettings({}),
        })
      )) as Api.auth.SentCode;
    } catch (err: any) {
      throw this.formatTelegramAuthError(err);
    }
    this.phoneCodeHashes.set(cleanPhone, sent.phoneCodeHash);
    const updatedHashes = { ...(cfg.phoneCodeHashes || {}), [cleanPhone]: sent.phoneCodeHash };
    await updateStudySecrets({ phoneCodeHashes: updatedHashes });
    await this.persistSession();
    return { status: 'code_sent', phone: cleanPhone };
  }

  public async verifyLoginCode(
    phone: string,
    code: string,
    password?: string | null
  ): Promise<{ status: string }> {
    const cleanPhone = this.normalizePhone(phone);
    const cleanCode = code.replace(/\s+/g, '').trim();
    const cfg = await getStudyConfig();
    const client = await this.getClient();
    const phoneCodeHash =
      this.phoneCodeHashes.get(cleanPhone) || cfg.phoneCodeHashes?.[cleanPhone] || '';
    if (!phoneCodeHash && !password) {
      throw new Error('يرجى طلب رمز التحقق أولاً.');
    }

    try {
      await client.invoke(
        new Api.auth.SignIn({
          phoneNumber: cleanPhone,
          phoneCodeHash,
          phoneCode: cleanCode,
        })
      );
    } catch (err: any) {
      const msg = String(err?.errorMessage || err?.message || '');
      if (msg.includes('SESSION_PASSWORD_NEEDED')) {
        if (!password) return { status: '2fa_required' };
        try {
          const pwdInfo = await client.invoke(new Api.account.GetPassword());
          const srp = await computeCheck(pwdInfo, password);
          await client.invoke(new Api.auth.CheckPassword({ password: srp }));
        } catch (pwdErr: any) {
          throw this.formatTelegramAuthError(pwdErr);
        }
      } else {
        throw this.formatTelegramAuthError(err);
      }
    }

    this.phoneCodeHashes.delete(cleanPhone);
    const nextHashes = { ...(cfg.phoneCodeHashes || {}) };
    delete nextHashes[cleanPhone];
    await updateStudySecrets({ phoneCodeHashes: nextHashes });
    await this.persistSession();
    await this.startRealtimeListener();
    return { status: 'authorized' };
  }

  public async listSubscribedChannels(): Promise<
    Array<{
      id: string;
      title: string;
      username: string | null;
      isPrivate: boolean;
      isMonitored: boolean;
    }>
  > {
    const client = await this.getClient();
    if (!(await client.isUserAuthorized())) {
      throw new Error('الحساب الشخصي غير مسجل الدخول في تليجرام.');
    }
    const cfg = await getStudyConfig();
    const monitoredSet = new Set(cfg.monitoredChannels.map((c) => String(c.id)));
    const dialogs = await client.getDialogs({ limit: 200 });
    const out: Array<{
      id: string;
      title: string;
      username: string | null;
      isPrivate: boolean;
      isMonitored: boolean;
    }> = [];

    for (const d of dialogs) {
      const ent = d.entity as any;
      if (ent && ent.className === 'Channel' && (ent.broadcast || ent.megagroup)) {
        const idStr = String(d.id);
        out.push({
          id: idStr,
          title: d.title || 'قناة بدون اسم',
          username: ent.username ? String(ent.username) : null,
          isPrivate: !ent.username,
          isMonitored: monitoredSet.has(idStr),
        });
      }
    }
    await updateStudySecrets({ cachedChannels: out });
    return out;
  }

  public async selectMonitoredChannels(channelIds: string[]): Promise<MonitoredChannel[]> {
    const all = await this.listSubscribedChannels();
    const wanted = new Set(channelIds.map((x) => String(x)));
    const chosen: MonitoredChannel[] = all
      .filter((c) => wanted.has(c.id))
      .map((c) => ({ id: c.id, title: c.title, username: c.username }));
    const updatedCached = all.map((c) => ({ ...c, isMonitored: wanted.has(c.id) }));
    await updateStudySecrets({ monitoredChannels: chosen, cachedChannels: updatedCached });
    await this.startRealtimeListener();
    return chosen;
  }

  public detectMediaInfo(msg: Api.Message): MediaMeta {
    const media = (msg as any)?.media;
    if (media?.className === 'MessageMediaPoll') {
      return { kind: 'poll', mimeType: null, fileName: null, fileSizeBytes: 0, durationSeconds: null };
    }
    if (media?.className === 'MessageMediaPhoto') {
      return {
        kind: 'photo',
        mimeType: 'image/jpeg',
        fileName: 'photo.jpg',
        fileSizeBytes: 0,
        durationSeconds: null,
      };
    }
    if (media?.className === 'MessageMediaDocument' && media.document) {
      const doc = media.document as any;
      const mimeType = String(doc.mimeType || '');
      const fileSizeBytes = Number(doc.size || 0);
      let fileName: string | null = null;
      let durationSeconds: number | null = null;
      let isSticker = false;
      let isAnimated = false;
      let isVideo = false;
      let isAudio = false;
      let isVoice = false;

      for (const attr of Array.isArray(doc.attributes) ? doc.attributes : []) {
        if (attr?.className === 'DocumentAttributeSticker') isSticker = true;
        else if (attr?.className === 'DocumentAttributeAnimated') isAnimated = true;
        else if (attr?.className === 'DocumentAttributeFilename') fileName = String(attr.fileName || '');
        else if (attr?.className === 'DocumentAttributeVideo') {
          isVideo = true;
          durationSeconds = Number(attr.duration || 0) || null;
        } else if (attr?.className === 'DocumentAttributeAudio') {
          isAudio = true;
          isVoice = Boolean(attr.voice);
          durationSeconds = Number(attr.duration || 0) || null;
        }
      }

      if (isSticker) return { kind: 'sticker', mimeType: mimeType || 'image/webp', fileName, fileSizeBytes, durationSeconds };
      if (isAnimated) return { kind: 'gif', mimeType: mimeType || 'video/mp4', fileName, fileSizeBytes, durationSeconds };
      if (isVideo || mimeType.startsWith('video/')) {
        return { kind: 'video', mimeType: mimeType || 'video/mp4', fileName, fileSizeBytes, durationSeconds };
      }
      if (isVoice) return { kind: 'voice', mimeType: mimeType || 'audio/ogg', fileName, fileSizeBytes, durationSeconds };
      if (isAudio || mimeType.startsWith('audio/')) {
        return { kind: 'audio', mimeType: mimeType || 'audio/mpeg', fileName, fileSizeBytes, durationSeconds };
      }
      if (mimeType.startsWith('image/')) {
        return { kind: 'photo', mimeType, fileName, fileSizeBytes, durationSeconds };
      }
      return {
        kind: 'document',
        mimeType: mimeType || 'application/octet-stream',
        fileName,
        fileSizeBytes,
        durationSeconds,
      };
    }

    const rawText = String(msg.message || '').trim();
    if (rawText) {
      return {
        kind: URL_RE.test(rawText) ? 'link' : 'text',
        mimeType: rawText ? 'text/plain' : null,
        fileName: null,
        fileSizeBytes: Buffer.byteLength(rawText, 'utf8'),
        durationSeconds: null,
      };
    }
    return { kind: 'empty', mimeType: null, fileName: null, fileSizeBytes: 0, durationSeconds: null };
  }

  public checkHardFilters(
    meta: MediaMeta,
    text: string,
    fwdCfg: ForwardConfig
  ): string | null {
    if (meta.kind === 'empty' || meta.kind === 'sticker' || meta.kind === 'gif' || meta.kind === 'poll') {
      return `استبعاد تلقائي: نوع غير مطلوب (${meta.kind})`;
    }
    if (meta.kind === 'text') {
      return 'استبعاد تلقائي: رسالة نصية فقط (MEDBOT يستقبل الداتا والوسائط فقط)';
    }
    if (meta.kind === 'video' && !fwdCfg.includeVideos) return 'استبعاد تلقائي: تم تعطيل الفيديوهات';
    if ((meta.kind === 'audio' || meta.kind === 'voice') && !fwdCfg.includeAudio) {
      return 'استبعاد تلقائي: تم تعطيل الصوتيات';
    }
    if (meta.kind === 'photo' && !fwdCfg.includePhotos) return 'استبعاد تلقائي: تم تعطيل الصور';
    if (meta.kind === 'document' && !fwdCfg.includeDocuments) return 'استبعاد تلقائي: تم تعطيل الملفات';
    if (meta.kind === 'link' && !fwdCfg.includeLinks) return 'استبعاد تلقائي: تم تعطيل الروابط';

    const rawKw = (fwdCfg.blockedKeywords || '').trim();
    if (rawKw) {
      const haystack = `${text || ''} ${meta.fileName || ''}`.toLowerCase();
      const tokens = rawKw
        .split(/[,،\n]+/)
        .map((t) => t.trim().toLowerCase())
        .filter(Boolean);
      for (const tok of tokens) {
        if (haystack.includes(tok)) {
          return `استبعاد تلقائي: كلمة محظورة (${tok})`;
        }
      }
    }
    return null;
  }

  private async downloadLightweightBytes(
    client: TelegramClient,
    msg: Api.Message,
    meta: MediaMeta
  ): Promise<Buffer | null> {
    if (meta.kind === 'video') return null; // Never download large videos — Telethon/GramJS forwards server-side
    if (meta.kind === 'audio' || meta.kind === 'voice') {
      if (meta.fileSizeBytes <= 0 || meta.fileSizeBytes > MAX_AUDIO_INSPECT_BYTES) return null;
    } else if (meta.kind === 'document') {
      if (
        !meta.mimeType ||
        !SUPPORTED_INSPECT_MIMES.has(meta.mimeType) ||
        meta.fileSizeBytes <= 0 ||
        meta.fileSizeBytes > MAX_INSPECT_BYTES
      ) {
        return null;
      }
    } else if (meta.kind !== 'photo') {
      return null;
    }

    try {
      const res = await client.downloadMedia(msg, {});
      await this.sleep(200);
      if (Buffer.isBuffer(res) && res.length <= MAX_INSPECT_BYTES) {
        return res;
      }
      return null;
    } catch {
      return null;
    }
  }

  private getAiKeys(cfg: Awaited<ReturnType<typeof getStudyConfig>>): AiKeys {
    return {
      geminiApiKey: cfg.geminiApiKey,
      groqApiKey: cfg.groqApiKey,
      openrouterApiKey: cfg.openrouterApiKey,
    };
  }

  private getForwardSourceIds(
    studyCfg: Awaited<ReturnType<typeof getStudyConfig>>,
    fwdCfg: ForwardConfig
  ): Set<string> {
    if (fwdCfg.sourceChannelIds.length > 0) {
      return new Set(fwdCfg.sourceChannelIds.map((x) => String(x)));
    }
    return new Set(studyCfg.monitoredChannels.map((c) => String(c.id)));
  }

  public normalizeTargetHandle(targetRaw: string): string {
    return String(targetRaw || '')
      .trim()
      .replace(/^https?:\/\//i, '')
      .replace(/^(?:www\.)?(?:t\.me|telegram\.me|telegram\.dog)\//i, '')
      .split(/[/?#]/)[0]
      .trim()
      .replace(/^@+/, '')
      .toLowerCase();
  }

  public assertNotTransferBot(targetRaw: string): void {
    const cleaned = this.normalizeTargetHandle(targetRaw);
    const transferBot = (getBotUsername() || process.env.TELEGRAM_BOT_USERNAME || 'UMED_TD_bot')
      .trim()
      .replace(/^@+/, '')
      .toLowerCase();
    const transferBotId = String(process.env.TELEGRAM_BOT_TOKEN || '')
      .trim()
      .split(':')[0]
      .replace(/[^0-9]/g, '');
    const isUsernameMatch = Boolean(cleaned && transferBot && cleaned === transferBot);
    const isIdMatch = Boolean(
      cleaned &&
        transferBotId &&
        (cleaned === transferBotId || cleaned.replace(/^-?(?:100)?/, '') === transferBotId)
    );
    if (isUsernameMatch || isIdMatch) {
      throw new Error(
        `لا يمكن تعيين بوت النقل الخاص بتطبيق ناقل (@${transferBot}) كوجهة لتحويل MEDBOT-JS! اختر @username بوت MEDBOT أو معرّف قناة /connect_input.`
      );
    }
  }

  private async resolveTargetEntity(client: TelegramClient, targetRaw: string): Promise<any> {
    const cleaned = targetRaw.trim();
    if (!cleaned) throw new Error('يرجى تحديد وجهة التحويل (@username أو معرف القناة/القروب).');
    this.assertNotTransferBot(cleaned);
    const entity: any = /^-?\d+$/.test(cleaned)
      ? await client.getEntity(Number(cleaned))
      : await client.getEntity(cleaned);
    if (entity?.username) this.assertNotTransferBot(String(entity.username));
    if (entity?.id !== undefined && entity?.id !== null) this.assertNotTransferBot(String(entity.id));
    return entity;
  }

  public async startRealtimeListener(): Promise<void> {
    const client = await this.getClient();
    if (this.listenerStarted) return;

    client.addEventHandler(async (event: NewMessageEvent) => {
      const msg = event.message;
      if (!msg || !event.chatId) return;
      const chatId = String(event.chatId);

      // 1) Smart Forwarder for MEDBOT-JS (handles videos, audio, albums, custom sources)
      try {
        await this.handleRealtimeForward(client, chatId, msg);
      } catch (err) {
        console.warn('[StudyForward Listener Error]', (err as Error).message);
      }

      // 2) StudyAlert Event & Alarm Extractor
      try {
        const cfg = await getStudyConfig();
        const monitored = new Set(cfg.monitoredChannels.map((c) => String(c.id)));
        if (!monitored.has(chatId)) return;
        const keys = this.getAiKeys(cfg);
        if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) return;

        const meta = this.detectMediaInfo(msg);
        const text = String(msg.message || '').trim();
        const fileBytes =
          meta.kind === 'photo' || meta.kind === 'document'
            ? await this.downloadLightweightBytes(client, msg, meta)
            : null;
        if (!text && !fileBytes) return;

        const chat = await event.getChat();
        const title = String((chat as any)?.title || 'قناة دراسية');
        const msgDate = msg.date ? new Date(msg.date * 1000).toISOString() : null;

        const events = await analyzeStudyContent({
          keys,
          channelId: chatId,
          channelTitle: title,
          messageId: Number(msg.id),
          text,
          messageDateIso: msgDate,
          fileBytes,
          mimeType: meta.mimeType,
          fileName: meta.fileName,
        });
        for (const ev of events) {
          await saveStudyEvent(ev);
        }
        await setLastScannedMsgId(chatId, Number(msg.id));
      } catch (err) {
        console.warn('[StudyAI Listener Error]', (err as Error).message);
      }
    }, new NewMessage({}));

    this.listenerStarted = true;
    console.log('[StudyTelegram] Owner realtime listener active.');
  }

  private async handleRealtimeForward(
    client: TelegramClient,
    chatId: string,
    msg: Api.Message
  ): Promise<void> {
    const [studyCfg, fwdCfg] = await Promise.all([getStudyConfig(), getForwardConfig()]);
    if (!fwdCfg.enabled) return;
    if (!this.getForwardSourceIds(studyCfg, fwdCfg).has(chatId)) return;
    const keys = this.getAiKeys(studyCfg);
    if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) return;

    const groupedId = (msg as any).groupedId ? String((msg as any).groupedId) : null;
    if (groupedId) {
      const key = `${chatId}:${groupedId}`;
      const list = this.albumBuffers.get(key) || [];
      list.push(msg);
      this.albumBuffers.set(key, list);
      if (this.albumTimers.has(key)) return;
      const timer = setTimeout(() => {
        void this.flushAlbum(key);
      }, 2500);
      this.albumTimers.set(key, timer);
      return;
    }

    const entity = await client.getEntity(Number(chatId));
    const title = String((entity as any)?.title || 'قناة دراسية');
    const ctxBefore: string[] = [];
    try {
      const prevMsgs = await client.getMessages(entity, { limit: 4, maxId: msg.id });
      for (const pm of [...prevMsgs].reverse()) {
        if (pm.id !== msg.id && pm.message?.trim()) {
          ctxBefore.push(pm.message.trim().slice(0, 300));
        }
      }
    } catch {
      // Optional context fetch
    }

    await this.processForwardGroup({
      client,
      channelId: chatId,
      channelTitle: title,
      messages: [msg],
      contextBefore: ctxBefore,
      contextAfter: [],
      fwdCfg,
      keys,
    });
  }

  private async flushAlbum(key: string): Promise<void> {
    const msgs = this.albumBuffers.get(key) || [];
    this.albumBuffers.delete(key);
    this.albumTimers.delete(key);
    if (!msgs.length) return;

    const [chatId] = key.split(':');
    const [studyCfg, fwdCfg] = await Promise.all([getStudyConfig(), getForwardConfig()]);
    if (!fwdCfg.enabled) return;
    const keys = this.getAiKeys(studyCfg);
    if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) return;

    try {
      const client = await this.getClient();
      const entity = await client.getEntity(Number(chatId));
      const title = String((entity as any)?.title || 'قناة دراسية');
      msgs.sort((a, b) => a.id - b.id);
      const ctxBefore: string[] = [];
      try {
        const prevMsgs = await client.getMessages(entity, { limit: 4, maxId: msgs[0].id });
        for (const pm of [...prevMsgs].reverse()) {
          if (pm.id < msgs[0].id && pm.message?.trim()) {
            ctxBefore.push(pm.message.trim().slice(0, 300));
          }
        }
      } catch {
        // Optional context
      }
      await this.processForwardGroup({
        client,
        channelId: chatId,
        channelTitle: title,
        messages: msgs,
        contextBefore: ctxBefore,
        contextAfter: [],
        fwdCfg,
        keys,
      });
    } catch (err) {
      console.warn('[StudyForward Album Flush Error]', (err as Error).message);
    }
  }

  private async processForwardGroup(params: {
    client: TelegramClient;
    channelId: string;
    channelTitle: string;
    messages: Api.Message[];
    contextBefore: string[];
    contextAfter: string[];
    fwdCfg: ForwardConfig;
    keys: AiKeys;
    targetEntity?: any;
    force?: boolean;
  }): Promise<{ status: string; count: number; reason?: string }> {
    const msgs = [...params.messages].sort((a, b) => a.id - b.id);
    const msgIds = msgs.map((m) => Number(m.id));
    if (!msgIds.length) return { status: 'skipped', count: 0 };

    if (!params.force) {
      const checks = await Promise.all(msgIds.map((id) => isMsgForwarded(params.channelId, id)));
      if (checks.every(Boolean)) return { status: 'already_processed', count: 0 };
    }

    const textSet = new Set<string>();
    for (const m of msgs) {
      const t = String(m.message || '').trim();
      if (t) textSet.add(t);
    }
    const combinedText = Array.from(textSet).join('\n');

    const metaList = msgs.map((m) => ({ msg: m, meta: this.detectMediaInfo(m) }));
    const primaryMeta: MediaMeta = {
      kind: metaList[0].meta.kind,
      mimeType: metaList.find((x) => x.meta.mimeType)?.meta.mimeType || null,
      fileName: metaList.find((x) => x.meta.fileName)?.meta.fileName || null,
      fileSizeBytes: metaList.reduce((acc, x) => acc + (x.meta.fileSizeBytes || 0), 0),
      durationSeconds: metaList.find((x) => x.meta.durationSeconds)?.meta.durationSeconds || null,
    };
    const inspectEntry =
      metaList.find((x) => ['photo', 'document', 'audio', 'voice'].includes(x.meta.kind)) ||
      metaList[0];

    const snippet = combinedText
      ? combinedText.slice(0, 180)
      : primaryMeta.fileName || primaryMeta.kind;

    const hardSkip = this.checkHardFilters(primaryMeta, combinedText, params.fwdCfg);
    if (hardSkip) {
      await Promise.all(msgIds.map((id) => markMsgForwarded(params.channelId, id, 'skipped')));
      await appendForwardLog({
        channelId: params.channelId,
        channelTitle: params.channelTitle,
        messageId: msgIds[0],
        messageIds: msgIds,
        mediaKind: primaryMeta.kind,
        fileName: primaryMeta.fileName,
        snippet,
        status: 'skipped',
        confidence: 1,
        reason: hardSkip,
        category: 'other',
        course: null,
        contextHeader: null,
        target: params.fwdCfg.target,
        provider: 'hard_filter',
      });
      return { status: 'skipped', count: msgIds.length, reason: hardSkip };
    }

    const inspectBytes = await this.downloadLightweightBytes(
      params.client,
      inspectEntry.msg,
      inspectEntry.meta
    );

    const msgDateIso = msgs[0].date ? new Date(msgs[0].date * 1000).toISOString() : null;
    let evalResult;
    try {
      evalResult = await evaluateMessageForForward({
        keys: params.keys,
        channelTitle: params.channelTitle,
        text: combinedText,
        messageDateIso: msgDateIso,
        mediaKind: msgs.length > 1 ? `album (${primaryMeta.kind})` : primaryMeta.kind,
        fileName: primaryMeta.fileName,
        mimeType: inspectEntry.meta.mimeType || primaryMeta.mimeType,
        fileSizeBytes: primaryMeta.fileSizeBytes,
        durationSeconds: primaryMeta.durationSeconds,
        contextBefore: params.contextBefore,
        contextAfter: params.contextAfter,
        excludeRules: params.fwdCfg.excludeRules,
        fileBytes: inspectBytes,
      });
    } catch (err) {
      const reason = `خطأ تحليل AI: ${String((err as Error)?.message || err).slice(0, 220)}`;
      await appendForwardLog({
        channelId: params.channelId,
        channelTitle: params.channelTitle,
        messageId: msgIds[0],
        messageIds: msgIds,
        mediaKind: primaryMeta.kind,
        fileName: primaryMeta.fileName,
        snippet,
        status: 'error',
        confidence: 0,
        reason,
        category: 'other',
        course: null,
        contextHeader: null,
        target: params.fwdCfg.target,
        provider: 'error',
      });
      return { status: 'error', count: 0, reason };
    }

    const { decision, provider, model } = evalResult;
    const contextHeader = params.fwdCfg.sendContextHeader
      ? buildMedbotContextHeader(decision)
      : null;

    let finalStatus: 'forwarded' | 'dry_run' | 'skipped' | 'review' | 'error' = 'skipped';
    let reasonOut = decision.reason || '';

    if (decision.decision === 'skip') {
      finalStatus = 'skipped';
      await Promise.all(msgIds.map((id) => markMsgForwarded(params.channelId, id, 'skipped')));
    } else if (
      decision.decision === 'review' ||
      decision.confidence < params.fwdCfg.minConfidence
    ) {
      finalStatus = 'review';
      if (decision.decision === 'forward' && decision.confidence < params.fwdCfg.minConfidence) {
        reasonOut = `${reasonOut} (الثقة ${Math.round(decision.confidence * 100)}% أقل من الحد ${Math.round(
          params.fwdCfg.minConfidence * 100
        )}%)`.trim();
      }
      await Promise.all(msgIds.map((id) => markMsgForwarded(params.channelId, id, 'review')));
    } else if (params.fwdCfg.dryRun || !params.fwdCfg.target.trim()) {
      finalStatus = 'dry_run';
      if (!params.fwdCfg.target.trim()) {
        reasonOut = `${reasonOut} [لم تُحدد وجهة MEDBOT بعد — معاينة فقط]`.trim();
      }
      await Promise.all(msgIds.map((id) => markMsgForwarded(params.channelId, id, 'dry_run')));
    } else {
      const outcome = await this.runForwardExclusive(async () => {
        const latestCfg = await getStudyConfig();
        if (latestCfg.cooldownUntil > Date.now() / 1000) {
          return {
            status: 'error' as const,
            reason: 'تهدئة تلقائية لحماية حساب تليجرام (FloodWait)',
          };
        }
        try {
          const dest =
            params.targetEntity ||
            (await this.resolveTargetEntity(params.client, params.fwdCfg.target));
          const destId = dest?.id !== undefined ? String(dest.id) : '';
          if (
            destId &&
            (destId === params.channelId || `-100${destId}` === params.channelId)
          ) {
            throw new Error('وجهة التحويل مطابقة للقناة المصدر (تم الإلغاء لمنع التكرار).');
          }
          if (contextHeader) {
            await params.client.sendMessage(dest, { message: contextHeader });
            await this.sleep(800);
          }
          await params.client.forwardMessages(dest, {
            messages: msgIds,
            fromPeer: Number(params.channelId),
          });
          await Promise.all(
            msgIds.map((id) => markMsgForwarded(params.channelId, id, 'forwarded'))
          );
          await this.sleep(Math.max(1, Math.min(params.fwdCfg.delaySeconds, 30)) * 1000);
          return { status: 'forwarded' as const, reason: reasonOut };
        } catch (err) {
          const fwSec = this.extractFloodWaitSeconds(err);
          if (fwSec) {
            const waitS = fwSec + 5;
            await updateStudySecrets({ cooldownUntil: Date.now() / 1000 + waitS });
            return {
              status: 'error' as const,
              reason: `تم الإيقاف المؤقت ${waitS}ث لحماية حساب تليجرام (FloodWait)`,
            };
          }
          return {
            status: 'error' as const,
            reason: `تعذر التحويل: ${String((err as Error)?.message || err).slice(0, 220)}`,
          };
        }
      });
      finalStatus = outcome.status;
      reasonOut = outcome.reason;
    }

    await appendForwardLog({
      channelId: params.channelId,
      channelTitle: params.channelTitle,
      messageId: msgIds[0],
      messageIds: msgIds,
      mediaKind: primaryMeta.kind,
      fileName: primaryMeta.fileName,
      snippet,
      status: finalStatus,
      confidence: Number(decision.confidence.toFixed(3)),
      reason: reasonOut,
      category: decision.category,
      course: decision.course,
      contextHeader,
      target: params.fwdCfg.target,
      provider: model ? `${provider}/${model}` : provider,
    });

    return { status: finalStatus, count: msgIds.length, reason: reasonOut };
  }

  public async syncRecentStudyEvents(limitPerChannel = 8, force = false): Promise<{
    processed: number;
    extracted: number;
    errors: number;
    lastError: string | null;
  }> {
    const cfg = await getStudyConfig();
    if (cfg.cooldownUntil > Date.now() / 1000) {
      const waitSec = Math.ceil(cfg.cooldownUntil - Date.now() / 1000);
      return {
        processed: 0,
        extracted: 0,
        errors: 1,
        lastError: `تهدئة تلقائية لحماية حساب تليجرام (${waitSec} ثانية متبقية)`,
      };
    }
    const keys = this.getAiKeys(cfg);
    if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) {
      throw new Error('يرجى إدخال مفتاح Gemini أو Groq أو OpenRouter أولاً.');
    }
    const client = await this.getClient();
    if (!(await client.isUserAuthorized())) {
      throw new Error('الحساب الشخصي غير مسجل الدخول في تليجرام.');
    }
    if (!cfg.monitoredChannels.length) {
      return { processed: 0, extracted: 0, errors: 0, lastError: null };
    }

    const safeLimit = Math.max(1, Math.min(Number(limitPerChannel) || 8, 12));
    let processed = 0;
    let extracted = 0;
    let errors = 0;
    let lastError: string | null = null;

    for (let i = 0; i < cfg.monitoredChannels.length; i += 1) {
      const ch = cfg.monitoredChannels[i];
      try {
        if (i > 0) await this.sleep(350);
        const entity = await client.getEntity(Number(ch.id));
        const lastSeen = force ? 0 : Number(cfg.lastScannedMsgIds[ch.id] || 0);
        let maxSeen = lastSeen;
        const msgs = await client.getMessages(entity, { limit: safeLimit });

        for (const msg of msgs) {
          if (!force && Number(msg.id) <= lastSeen) continue;
          const meta = this.detectMediaInfo(msg);
          const text = String(msg.message || '').trim();
          const fileBytes =
            meta.kind === 'photo' || meta.kind === 'document'
              ? await this.downloadLightweightBytes(client, msg, meta)
              : null;
          if (Number(msg.id) > maxSeen) maxSeen = Number(msg.id);
          if (!text && !fileBytes) continue;
          processed += 1;

          const events = await analyzeStudyContent({
            keys,
            channelId: ch.id,
            channelTitle: ch.title,
            messageId: Number(msg.id),
            text,
            messageDateIso: msg.date ? new Date(msg.date * 1000).toISOString() : null,
            fileBytes,
            mimeType: meta.mimeType,
            fileName: meta.fileName,
          });
          for (const ev of events) {
            await saveStudyEvent(ev);
            extracted += 1;
          }
        }
        if (maxSeen > lastSeen && errors === 0) {
          await setLastScannedMsgId(ch.id, maxSeen);
        }
      } catch (err) {
        const fwSec = this.extractFloodWaitSeconds(err);
        if (fwSec) {
          const waitS = fwSec + 5;
          await updateStudySecrets({ cooldownUntil: Date.now() / 1000 + waitS });
          errors += 1;
          lastError = `تم إيقاف الفحص مؤقتاً ${waitS}ث لحماية حساب تليجرام (FloodWait)`;
          break;
        }
        errors += 1;
        lastError = (err as Error).message;
      }
    }

    await updateStudySecrets({
      lastAiStatus: errors === 0 ? 'ok' : `error: ${String(lastError || '').slice(0, 180)}`,
    });
    return { processed, extracted, errors, lastError };
  }

  public async syncForwardMessages(limitPerChannel = 15, force = false): Promise<{
    processed: number;
    forwarded: number;
    dry_run: number;
    skipped: number;
    review: number;
    errors: number;
    lastError: string | null;
  }> {
    const [studyCfg, fwdCfg] = await Promise.all([getStudyConfig(), getForwardConfig()]);
    if (studyCfg.cooldownUntil > Date.now() / 1000) {
      const waitSec = Math.ceil(studyCfg.cooldownUntil - Date.now() / 1000);
      return {
        processed: 0,
        forwarded: 0,
        dry_run: 0,
        skipped: 0,
        review: 0,
        errors: 1,
        lastError: `تهدئة تلقائية لحماية حساب تليجرام (${waitSec} ثانية متبقية)`,
      };
    }
    if (!fwdCfg.enabled) {
      return {
        processed: 0,
        forwarded: 0,
        dry_run: 0,
        skipped: 0,
        review: 0,
        errors: 0,
        lastError: 'نظام التحويل الذكي غير مفعل حالياً.',
      };
    }

    const keys = this.getAiKeys(studyCfg);
    if (!keys.geminiApiKey && !keys.groqApiKey && !keys.openrouterApiKey) {
      throw new Error('يرجى إدخال مفتاح Gemini أو Groq أو OpenRouter أولاً.');
    }
    const client = await this.getClient();
    if (!(await client.isUserAuthorized())) {
      throw new Error('الحساب الشخصي غير مسجل الدخول في تليجرام.');
    }

    const sourceIds = Array.from(this.getForwardSourceIds(studyCfg, fwdCfg)).sort();
    if (!sourceIds.length) {
      return {
        processed: 0,
        forwarded: 0,
        dry_run: 0,
        skipped: 0,
        review: 0,
        errors: 0,
        lastError: 'لا توجد قنوات مراقبة محددة للتحويل.',
      };
    }

    const targetEntity =
      !fwdCfg.dryRun && fwdCfg.target.trim()
        ? await this.resolveTargetEntity(client, fwdCfg.target)
        : undefined;

    const safeLimit = Math.max(1, Math.min(Number(limitPerChannel) || 15, 30));
    const summary = {
      processed: 0,
      forwarded: 0,
      dry_run: 0,
      skipped: 0,
      review: 0,
      errors: 0,
      lastError: null as string | null,
    };

    for (let i = 0; i < sourceIds.length; i += 1) {
      const chId = sourceIds[i];
      try {
        if (i > 0) await this.sleep(400);
        const entity = await client.getEntity(Number(chId));
        const title = String((entity as any)?.title || 'قناة دراسية');
        const lastSeen = force ? 0 : Number(studyCfg.lastForwardedMsgIds[chId] || 0);
        const rawMsgs = await client.getMessages(entity, { limit: safeLimit });
        const ordered = [...rawMsgs].sort((a, b) => a.id - b.id);

        const groups: Api.Message[][] = [];
        const albumMap = new Map<string, Api.Message[]>();
        for (const m of ordered) {
          const gid = (m as any).groupedId ? String((m as any).groupedId) : null;
          if (gid) {
            const existing = albumMap.get(gid);
            if (existing) existing.push(m);
            else {
              const g = [m];
              albumMap.set(gid, g);
              groups.push(g);
            }
          } else {
            groups.push([m]);
          }
        }

        let maxSeen = lastSeen;
        for (let gIdx = 0; gIdx < groups.length; gIdx += 1) {
          const grp = groups[gIdx];
          const maxGid = Math.max(...grp.map((m) => Number(m.id)));
          if (!force && maxGid <= lastSeen) continue;

          const ctxBefore = groups
            .slice(Math.max(0, gIdx - 2), gIdx)
            .map((pg) => pg.map((pm) => String(pm.message || '').trim()).filter(Boolean).join(' '))
            .filter(Boolean)
            .map((s) => s.slice(0, 300));
          const ctxAfter = groups
            .slice(gIdx + 1, gIdx + 2)
            .map((ng) => ng.map((nm) => String(nm.message || '').trim()).filter(Boolean).join(' '))
            .filter(Boolean)
            .map((s) => s.slice(0, 300));

          const res = await this.processForwardGroup({
            client,
            channelId: chId,
            channelTitle: title,
            messages: grp,
            contextBefore: ctxBefore,
            contextAfter: ctxAfter,
            fwdCfg,
            keys,
            targetEntity,
            force,
          });
          if (res.status === 'already_processed') {
            if (maxGid > maxSeen) maxSeen = maxGid;
            continue;
          }
          summary.processed += 1;
          if (res.status === 'forwarded') summary.forwarded += 1;
          else if (res.status === 'dry_run') summary.dry_run += 1;
          else if (res.status === 'skipped') summary.skipped += 1;
          else if (res.status === 'review') summary.review += 1;
          else if (res.status === 'error') {
            summary.errors += 1;
            summary.lastError = res.reason || 'error';
          }
          if (res.status !== 'error' && maxGid > maxSeen) maxSeen = maxGid;
        }

        if (maxSeen > lastSeen && summary.errors === 0) {
          await setLastForwardedMsgId(chId, maxSeen);
        }
      } catch (err) {
        const fwSec = this.extractFloodWaitSeconds(err);
        if (fwSec) {
          const waitS = fwSec + 5;
          await updateStudySecrets({ cooldownUntil: Date.now() / 1000 + waitS });
          summary.errors += 1;
          summary.lastError = `تم الإيقاف المؤقت ${waitS}ث لحماية حساب تليجرام (FloodWait)`;
          break;
        }
        summary.errors += 1;
        summary.lastError = (err as Error).message;
      }
    }
    return summary;
  }

  public async processPendingStudyTasks(specificTaskId?: string): Promise<number> {
    const tasks: StudyTask[] = [];
    if (specificTaskId && specificTaskId.trim()) {
      const t = await getStudyTask(specificTaskId.trim());
      if (t && t.status === 'queued') tasks.push(t);
    }
    if (tasks.length === 0) {
      tasks.push(...(await listQueuedStudyTasks(10)));
    }
    let processed = 0;

    for (const task of tasks) {
      processed += 1;
      await updateStudyTask(task.id, { status: 'running', errorAr: null });
      try {
        let result: Record<string, unknown> = {};
        if (task.action === 'send_code') {
          result = await this.sendLoginCode(String(task.payload?.phone || ''));
        } else if (task.action === 'verify_code') {
          let password: string | null = null;
          if (task.payload?.passwordEnc) {
            try {
              password = decryptSecret(task.payload.passwordEnc);
            } catch {
              password = null;
            }
          }
          result = await this.verifyLoginCode(
            String(task.payload?.phone || ''),
            String(task.payload?.code || ''),
            password
          );
          // Scrub encrypted password immediately after verification attempt
          await updateStudyTask(task.id, {
            payload: { phone: task.payload?.phone || '' },
          });
        } else if (task.action === 'list_channels') {
          const channels = await this.listSubscribedChannels();
          result = { count: channels.length };
        } else if (task.action === 'sync_events') {
          result = await this.syncRecentStudyEvents(
            Number(task.payload?.limit || 8),
            Boolean(task.payload?.force)
          );
        } else if (task.action === 'forward_run') {
          result = await this.syncForwardMessages(
            Number(task.payload?.limit || 15),
            Boolean(task.payload?.force)
          );
        } else if (task.action === 'forward_one') {
          result = await this.forwardSingleManual({
            channelId: String(task.payload?.channelId || ''),
            messageIds: Array.isArray(task.payload?.messageIds)
              ? task.payload!.messageIds.map(Number)
              : [],
            contextHeader: task.payload?.contextHeader || null,
            logId: task.payload?.logId || undefined,
          });
        }
        await updateStudyTask(task.id, { status: 'completed', result, errorAr: null });
      } catch (err) {
        await updateStudyTask(task.id, {
          status: 'failed',
          errorAr: String((err as Error)?.message || err).slice(0, 300),
        });
      }
    }
    return processed;
  }

  public async forwardSingleManual(params: {
    channelId: string;
    messageIds: number[];
    contextHeader?: string | null;
    logId?: string;
  }): Promise<{ status: string; count: number; target: string }> {
    const fwdCfg = await getForwardConfig();
    const target = fwdCfg.target.trim();
    if (!target) {
      throw new Error('يرجى تحديد وجهة التحويل (بوت MEDBOT أو قناة /connect_input) أولاً.');
    }
    const ids = params.messageIds.filter((n) => Number.isFinite(n) && n > 0);
    if (!params.channelId || !ids.length) {
      throw new Error('بيانات الرسالة المطلوب تحويلها غير مكتملة.');
    }
    const client = await this.getClient();
    if (!(await client.isUserAuthorized())) {
      throw new Error('الحساب الشخصي غير مسجل الدخول في تليجرام.');
    }
    return this.runForwardExclusive(async () => {
      const dest = await this.resolveTargetEntity(client, target);
      const header = (params.contextHeader || '').trim();
      if (header) {
        const formatted = header.startsWith('#سياق') || header.startsWith('#دفعة') ? header : `#سياق ${header}`;
        await client.sendMessage(dest, { message: formatted });
        await this.sleep(800);
      }
      await client.forwardMessages(dest, {
        messages: ids,
        fromPeer: Number(params.channelId),
      });
      await Promise.all(ids.map((id) => markMsgForwarded(params.channelId, id, 'forwarded')));
      if (params.logId) {
        await updateForwardLog(params.logId, {
          status: 'forwarded',
          reason: 'تم التحويل يدوياً بموافقة المشرف من التطبيق ✓',
          contextHeader: header
            ? header.startsWith('#سياق') || header.startsWith('#دفعة')
              ? header
              : `#سياق ${header}`
            : null,
          target,
        });
      }
      await this.sleep(Math.max(1, Math.min(fwdCfg.delaySeconds, 30)) * 1000);
      return { status: 'forwarded', count: ids.length, target };
    });
  }

  public async logout(): Promise<void> {
    await updateStudySecrets({ telegramSession: '', phoneCodeHashes: {} });
    await this.resetClient();
  }
}

export const studyTelegramService = new StudyTelegramService();
