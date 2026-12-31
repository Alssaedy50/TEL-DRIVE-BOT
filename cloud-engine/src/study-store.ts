import { encryptSecret, decryptSecret } from './crypto.js';
import { getDb } from './firestore.js';

export type StudyEventType =
  | 'lecture'
  | 'exam'
  | 'assignment'
  | 'cancellation'
  | 'announcement';

export interface StudyEvent {
  id: string;
  channelId: string;
  channelTitle: string;
  messageId: number;
  eventType: StudyEventType;
  course: string;
  title: string;
  date: string | null;
  startTime: string | null;
  endTime: string | null;
  locationOrLink: string | null;
  notes: string;
  rawText: string;
  isUrgent: boolean;
  createdAt: string;
}

export interface MonitoredChannel {
  id: string;
  title: string;
  username: string | null;
}

export interface CachedStudyChannel {
  id: string;
  title: string;
  username: string | null;
  isPrivate: boolean;
  isMonitored: boolean;
}

export interface StudyTask {
  id: string;
  action:
    | 'send_code'
    | 'verify_code'
    | 'list_channels'
    | 'sync_events'
    | 'forward_run'
    | 'forward_one';
  status: 'queued' | 'running' | 'completed' | 'failed';
  payload?: {
    phone?: string;
    code?: string;
    passwordEnc?: string;
    limit?: number;
    force?: boolean;
    channelId?: string;
    messageIds?: number[];
    contextHeader?: string | null;
    logId?: string;
  };
  result?: Record<string, unknown> | null;
  errorAr?: string | null;
  createdAt: number;
  updatedAt: number;
}

export interface StudySecretsConfig {
  telegramApiId: number | null;
  telegramApiHash: string;
  telegramSession: string;
  phoneCodeHashes: Record<string, string>;
  geminiApiKey: string;
  groqApiKey: string;
  openrouterApiKey: string;
  monitoredChannels: MonitoredChannel[];
  cachedChannels: CachedStudyChannel[];
  lastScannedMsgIds: Record<string, number>;
  lastForwardedMsgIds: Record<string, number>;
  lastAiProvider: string;
  lastAiModel: string;
  lastAiStatus: string;
  cooldownUntil: number;
}

export interface ForwardConfig {
  enabled: boolean;
  target: string;
  dryRun: boolean;
  sendContextHeader: boolean;
  minConfidence: number;
  delaySeconds: number;
  excludeRules: string;
  blockedKeywords: string;
  includeVideos: boolean;
  includeAudio: boolean;
  includePhotos: boolean;
  includeDocuments: boolean;
  includeLinks: boolean;
  sourceChannelIds: string[];
}

export interface ForwardLogEntry {
  id: string;
  channelId: string;
  channelTitle: string;
  messageId: number;
  messageIds: number[];
  mediaKind: string;
  fileName: string | null;
  snippet: string;
  status: 'forwarded' | 'dry_run' | 'skipped' | 'review' | 'error';
  confidence: number;
  reason: string;
  category: string;
  course: string | null;
  contextHeader: string | null;
  target: string;
  provider: string;
  createdAt: string;
  sortTs: number;
}

export interface ForwardStats {
  total: number;
  forwarded: number;
  dry_run: number;
  skipped: number;
  review: number;
  error: number;
}

export const DEFAULT_EXCLUDE_RULES =
  'استبعد الرسائل التي لا تضيف قيمة دراسية مثل: ' +
  'الدردشة الجانبية، التحيات والتهاني، الميمز، الملصقات، ' +
  'إعلانات الدورات المدفوعة أو القنوات الأخرى، الروابط الترويجية، ' +
  'الاستطلاعات غير الأكاديمية، والرسائل المكررة أو القصيرة جدًا بدون معلومات (مثل: تمام، شكرا، يعطيك العافية).';

export const DEFAULT_FORWARD_CONFIG: ForwardConfig = {
  enabled: false,
  target: '',
  dryRun: true,
  sendContextHeader: true,
  minConfidence: 0.85,
  delaySeconds: 3,
  excludeRules: DEFAULT_EXCLUDE_RULES,
  blockedKeywords: '',
  includeVideos: true,
  includeAudio: true,
  includePhotos: true,
  includeDocuments: true,
  includeLinks: true,
  sourceChannelIds: [],
};

const CONFIG_DOC = () => getDb().collection('study_assistant').doc('config');
const FORWARD_CFG_DOC = () => getDb().collection('study_assistant').doc('forward_config');
const EVENTS_COL = () => getDb().collection('study_events');
const FORWARDED_COL = () => getDb().collection('study_forwarded_messages');
const FORWARD_LOGS_COL = () => getDb().collection('study_forward_logs');
const TASKS_COL = () => getDb().collection('study_tasks');

function safeDecrypt(enc: unknown): string {
  if (typeof enc !== 'string' || !enc) return '';
  try {
    return decryptSecret(enc);
  } catch {
    return '';
  }
}

export async function getStudyConfig(): Promise<StudySecretsConfig> {
  const snap = await CONFIG_DOC().get();
  const data = snap.exists ? snap.data() || {} : {};
  const apiIdNum = Number(data.telegramApiId || 0);
  const hashesRaw = safeDecrypt(data.phoneCodeHashesEnc);
  let phoneCodeHashes: Record<string, string> = {};
  if (hashesRaw) {
    try {
      const parsed = JSON.parse(hashesRaw);
      if (parsed && typeof parsed === 'object') phoneCodeHashes = parsed;
    } catch {
      phoneCodeHashes = {};
    }
  }
  return {
    telegramApiId: Number.isFinite(apiIdNum) && apiIdNum > 0 ? apiIdNum : null,
    telegramApiHash: safeDecrypt(data.telegramApiHashEnc),
    telegramSession: safeDecrypt(data.telegramSessionEnc),
    phoneCodeHashes,
    geminiApiKey: safeDecrypt(data.geminiApiKeyEnc),
    groqApiKey: safeDecrypt(data.groqApiKeyEnc),
    openrouterApiKey: safeDecrypt(data.openrouterApiKeyEnc),
    monitoredChannels: Array.isArray(data.monitoredChannels) ? data.monitoredChannels : [],
    cachedChannels: Array.isArray(data.cachedChannels) ? data.cachedChannels : [],
    lastScannedMsgIds:
      data.lastScannedMsgIds && typeof data.lastScannedMsgIds === 'object'
        ? data.lastScannedMsgIds
        : {},
    lastForwardedMsgIds:
      data.lastForwardedMsgIds && typeof data.lastForwardedMsgIds === 'object'
        ? data.lastForwardedMsgIds
        : {},
    lastAiProvider: typeof data.lastAiProvider === 'string' ? data.lastAiProvider : '',
    lastAiModel: typeof data.lastAiModel === 'string' ? data.lastAiModel : '',
    lastAiStatus: typeof data.lastAiStatus === 'string' ? data.lastAiStatus : 'ready',
    cooldownUntil: Number(data.cooldownUntil || 0),
  };
}

export async function updateStudySecrets(patch: {
  telegramApiId?: number | null;
  telegramApiHash?: string;
  telegramSession?: string;
  phoneCodeHashes?: Record<string, string>;
  geminiApiKey?: string;
  groqApiKey?: string;
  openrouterApiKey?: string;
  monitoredChannels?: MonitoredChannel[];
  cachedChannels?: CachedStudyChannel[];
  lastAiProvider?: string;
  lastAiModel?: string;
  lastAiStatus?: string;
  cooldownUntil?: number;
}): Promise<void> {
  const payload: Record<string, unknown> = { updatedAt: Date.now() };
  if (patch.telegramApiId !== undefined) payload.telegramApiId = patch.telegramApiId;
  if (patch.telegramApiHash !== undefined && patch.telegramApiHash.trim()) {
    payload.telegramApiHashEnc = encryptSecret(patch.telegramApiHash.trim());
  }
  if (patch.telegramSession !== undefined) {
    payload.telegramSessionEnc = patch.telegramSession
      ? encryptSecret(patch.telegramSession)
      : '';
  }
  if (patch.phoneCodeHashes !== undefined) {
    payload.phoneCodeHashesEnc = encryptSecret(JSON.stringify(patch.phoneCodeHashes));
  }
  if (patch.geminiApiKey !== undefined && patch.geminiApiKey.trim()) {
    payload.geminiApiKeyEnc = encryptSecret(patch.geminiApiKey.trim());
  }
  if (patch.groqApiKey !== undefined && patch.groqApiKey.trim()) {
    payload.groqApiKeyEnc = encryptSecret(patch.groqApiKey.trim());
  }
  if (patch.openrouterApiKey !== undefined && patch.openrouterApiKey.trim()) {
    payload.openrouterApiKeyEnc = encryptSecret(patch.openrouterApiKey.trim());
  }
  if (patch.monitoredChannels !== undefined) {
    payload.monitoredChannels = patch.monitoredChannels;
  }
  if (patch.cachedChannels !== undefined) {
    payload.cachedChannels = patch.cachedChannels;
  }
  if (patch.lastAiProvider !== undefined) payload.lastAiProvider = patch.lastAiProvider;
  if (patch.lastAiModel !== undefined) payload.lastAiModel = patch.lastAiModel;
  if (patch.lastAiStatus !== undefined) payload.lastAiStatus = patch.lastAiStatus;
  if (patch.cooldownUntil !== undefined) payload.cooldownUntil = patch.cooldownUntil;

  await CONFIG_DOC().set(payload, { merge: true });
}

export async function getStudyTask(taskId: string): Promise<StudyTask | null> {
  const snap = await TASKS_COL().doc(taskId).get();
  if (!snap.exists) return null;
  return snap.data() as StudyTask;
}

export async function listQueuedStudyTasks(limit = 10): Promise<StudyTask[]> {
  const snap = await TASKS_COL().where('status', '==', 'queued').limit(limit).get();
  return snap.docs
    .map((d) => d.data() as StudyTask)
    .sort((a, b) => (a.createdAt || 0) - (b.createdAt || 0));
}

export async function updateStudyTask(
  taskId: string,
  patch: Partial<StudyTask>
): Promise<void> {
  await TASKS_COL()
    .doc(taskId)
    .set({ ...patch, updatedAt: Date.now() }, { merge: true });
}

export async function setLastScannedMsgId(channelId: string, msgId: number): Promise<void> {
  await CONFIG_DOC().set(
    { [`lastScannedMsgIds.${channelId}`]: Math.floor(msgId), updatedAt: Date.now() },
    { merge: true }
  );
}

export async function setLastForwardedMsgId(channelId: string, msgId: number): Promise<void> {
  await CONFIG_DOC().set(
    { [`lastForwardedMsgIds.${channelId}`]: Math.floor(msgId), updatedAt: Date.now() },
    { merge: true }
  );
}

export async function getForwardConfig(): Promise<ForwardConfig> {
  const snap = await FORWARD_CFG_DOC().get();
  if (!snap.exists) return { ...DEFAULT_FORWARD_CONFIG };
  const d = snap.data() || {};
  return {
    enabled: Boolean(d.enabled),
    target: typeof d.target === 'string' ? d.target.trim() : '',
    dryRun: d.dryRun !== false,
    sendContextHeader: d.sendContextHeader !== false,
    minConfidence: Math.max(0.5, Math.min(0.99, Number(d.minConfidence ?? 0.85))),
    delaySeconds: Math.max(1, Math.min(30, Number(d.delaySeconds ?? 3))),
    excludeRules:
      typeof d.excludeRules === 'string' ? d.excludeRules : DEFAULT_EXCLUDE_RULES,
    blockedKeywords: typeof d.blockedKeywords === 'string' ? d.blockedKeywords : '',
    includeVideos: d.includeVideos !== false,
    includeAudio: d.includeAudio !== false,
    includePhotos: d.includePhotos !== false,
    includeDocuments: d.includeDocuments !== false,
    includeLinks: d.includeLinks !== false,
    sourceChannelIds: Array.isArray(d.sourceChannelIds)
      ? d.sourceChannelIds.map((id) => String(id).trim()).filter(Boolean)
      : [],
  };
}

export async function saveForwardConfig(input: Partial<ForwardConfig>): Promise<ForwardConfig> {
  const current = await getForwardConfig();
  const next: ForwardConfig = {
    enabled: typeof input.enabled === 'boolean' ? input.enabled : current.enabled,
    target: typeof input.target === 'string' ? input.target.trim() : current.target,
    dryRun: typeof input.dryRun === 'boolean' ? input.dryRun : current.dryRun,
    sendContextHeader:
      typeof input.sendContextHeader === 'boolean'
        ? input.sendContextHeader
        : current.sendContextHeader,
    minConfidence:
      input.minConfidence !== undefined
        ? Math.max(0.5, Math.min(0.99, Number(input.minConfidence) || 0.85))
        : current.minConfidence,
    delaySeconds:
      input.delaySeconds !== undefined
        ? Math.max(1, Math.min(30, Number(input.delaySeconds) || 3))
        : current.delaySeconds,
    excludeRules:
      typeof input.excludeRules === 'string'
        ? input.excludeRules.trim()
        : current.excludeRules,
    blockedKeywords:
      typeof input.blockedKeywords === 'string'
        ? input.blockedKeywords.trim()
        : current.blockedKeywords,
    includeVideos:
      typeof input.includeVideos === 'boolean' ? input.includeVideos : current.includeVideos,
    includeAudio:
      typeof input.includeAudio === 'boolean' ? input.includeAudio : current.includeAudio,
    includePhotos:
      typeof input.includePhotos === 'boolean' ? input.includePhotos : current.includePhotos,
    includeDocuments:
      typeof input.includeDocuments === 'boolean'
        ? input.includeDocuments
        : current.includeDocuments,
    includeLinks:
      typeof input.includeLinks === 'boolean' ? input.includeLinks : current.includeLinks,
    sourceChannelIds: Array.isArray(input.sourceChannelIds)
      ? input.sourceChannelIds.map((id) => String(id).trim()).filter(Boolean)
      : current.sourceChannelIds,
  };
  await FORWARD_CFG_DOC().set({ ...next, updatedAt: Date.now() });
  return next;
}

export async function saveStudyEvent(
  event: Omit<StudyEvent, 'id' | 'createdAt'>
): Promise<StudyEvent> {
  const id = `${event.channelId}_${event.messageId}`;
  const full: StudyEvent = {
    ...event,
    id,
    createdAt: new Date().toISOString(),
  };
  await EVENTS_COL().doc(id).set(full, { merge: true });
  return full;
}

export async function deleteStudyEvent(id: string): Promise<void> {
  await EVENTS_COL().doc(id).delete();
}

const URGENT_KEYWORDS = [
  'اختبار',
  'امتحان',
  'كويز',
  'تأجيل',
  'إلغاء',
  'الغاء',
  'موعد',
  'تسليم',
  'مطلوب',
  'جدول',
  'قاعة',
  'تغيير',
  'هام',
  'تنبيه',
  'تكليف',
];

const TYPE_RANK: Record<string, number> = {
  exam: 0,
  cancellation: 1,
  assignment: 2,
  lecture: 3,
  announcement: 4,
};

function yemenNowParts(): { today: string; nowTime: string; in5Days: string } {
  const now = new Date(Date.now() + 3 * 3600 * 1000);
  const in5 = new Date(now.getTime() + 5 * 86400 * 1000);
  return {
    today: now.toISOString().slice(0, 10),
    nowTime: now.toISOString().slice(11, 16),
    in5Days: in5.toISOString().slice(0, 10),
  };
}

export async function listStudyEvents(limit: number = 100): Promise<StudyEvent[]> {
  const snap = await EVENTS_COL().get();
  const { today, nowTime, in5Days } = yemenNowParts();

  const events: StudyEvent[] = snap.docs
    .map((d) => d.data() as StudyEvent)
    .filter((ev) => Boolean(ev && ev.title))
    .map((ev) => {
      let isUrgent = Boolean(ev.isUrgent);
      const combined = `${ev.title} ${ev.notes || ''}`.trim();
      const hasUrgentKw = URGENT_KEYWORDS.some((kw) => combined.includes(kw));

      if (ev.date) {
        if (ev.date < today) {
          isUrgent = false;
        } else if (ev.date === today) {
          const cutoff = ev.endTime || ev.startTime;
          if (cutoff && cutoff < nowTime) {
            isUrgent = false;
          } else if (
            ['exam', 'cancellation', 'lecture', 'assignment'].includes(ev.eventType) ||
            hasUrgentKw
          ) {
            isUrgent = true;
          }
        } else if (ev.date <= in5Days) {
          if (
            ['exam', 'cancellation', 'lecture', 'assignment'].includes(ev.eventType) ||
            hasUrgentKw
          ) {
            isUrgent = true;
          }
        } else {
          isUrgent = false;
        }
      } else if (!['exam', 'cancellation'].includes(ev.eventType) && !isUrgent) {
        isUrgent = false;
      }
      return { ...ev, isUrgent };
    });

  events.sort((a, b) => {
    const bucket = (e: StudyEvent): number => {
      if (!e.date) return e.isUrgent ? 0 : 2;
      if (e.date < today) return 3;
      if (e.date === today) {
        const cutoff = e.endTime || e.startTime;
        if (cutoff && cutoff < nowTime) return 3;
      }
      return e.isUrgent ? 0 : 1;
    };
    const ba = bucket(a);
    const bb = bucket(b);
    if (ba !== bb) return ba - bb;
    if (ba === 3 && a.date && b.date && a.date !== b.date) {
      return b.date.localeCompare(a.date);
    }
    if (a.date !== b.date) {
      return (a.date || '9999-99-99').localeCompare(b.date || '9999-99-99');
    }
    const ra = TYPE_RANK[a.eventType] ?? 5;
    const rb = TYPE_RANK[b.eventType] ?? 5;
    if (ra !== rb) return ra - rb;
    return (a.startTime || '99:99').localeCompare(b.startTime || '99:99');
  });

  return events.slice(0, Math.max(1, Math.min(limit, 300)));
}

export async function isMsgForwarded(channelId: string, messageId: number): Promise<boolean> {
  const snap = await FORWARDED_COL().doc(`${channelId}_${messageId}`).get();
  return snap.exists;
}

export async function markMsgForwarded(
  channelId: string,
  messageId: number,
  status: string
): Promise<void> {
  await FORWARDED_COL().doc(`${channelId}_${messageId}`).set({
    channelId,
    messageId,
    status,
    updatedAt: new Date().toISOString(),
  });
}

export async function appendForwardLog(
  entry: Omit<ForwardLogEntry, 'id' | 'createdAt' | 'sortTs'>
): Promise<ForwardLogEntry> {
  const now = Date.now();
  const id = `${now}_${entry.channelId}_${entry.messageId}`;
  const full: ForwardLogEntry = {
    ...entry,
    id,
    createdAt: new Date(now).toISOString(),
    sortTs: now,
  };
  await FORWARD_LOGS_COL().doc(id).set(full);
  return full;
}

export async function listForwardLogs(limit: number = 100): Promise<ForwardLogEntry[]> {
  const safe = Math.max(1, Math.min(limit, 300));
  const snap = await FORWARD_LOGS_COL().orderBy('sortTs', 'desc').limit(safe).get();
  return snap.docs.map((d) => d.data() as ForwardLogEntry);
}

export async function getForwardStats(): Promise<ForwardStats> {
  const logs = await listForwardLogs(300);
  const stats: ForwardStats = {
    total: logs.length,
    forwarded: 0,
    dry_run: 0,
    skipped: 0,
    review: 0,
    error: 0,
  };
  for (const item of logs) {
    if (item.status in stats) {
      stats[item.status as keyof Omit<ForwardStats, 'total'>] += 1;
    }
  }
  return stats;
}

export async function clearForwardLogs(): Promise<void> {
  const snap = await FORWARD_LOGS_COL().limit(500).get();
  const batch = getDb().batch();
  for (const doc of snap.docs) {
    batch.delete(doc.ref);
  }
  if (!snap.empty) {
    await batch.commit();
  }
}

export async function updateForwardLog(
  logId: string,
  patch: Partial<ForwardLogEntry>
): Promise<void> {
  await FORWARD_LOGS_COL().doc(logId).set(patch, { merge: true });
}

export async function listRecentStudyTasks(limit = 10): Promise<StudyTask[]> {
  const snap = await TASKS_COL()
    .orderBy('createdAt', 'desc')
    .limit(Math.max(1, Math.min(limit, 30)))
    .get();
  return snap.docs.map((d) => d.data() as StudyTask);
}

export async function cancelQueuedStudyTasks(): Promise<number> {
  const snap = await TASKS_COL().where('status', '==', 'queued').limit(50).get();
  const batch = getDb().batch();
  for (const doc of snap.docs) {
    batch.set(
      doc.ref,
      { status: 'failed', errorAr: 'تم الإلغاء يدوياً من التطبيق.', updatedAt: Date.now() },
      { merge: true }
    );
  }
  if (!snap.empty) await batch.commit();
  return snap.size;
}

export async function deleteStudySecretKey(
  keyName: 'gemini' | 'groq' | 'openrouter' | 'telegram_api_hash' | 'telegram_session'
): Promise<void> {
  const fieldMap: Record<typeof keyName, string> = {
    gemini: 'geminiApiKeyEnc',
    groq: 'groqApiKeyEnc',
    openrouter: 'openrouterApiKeyEnc',
    telegram_api_hash: 'telegramApiHashEnc',
    telegram_session: 'telegramSessionEnc',
  };
  await CONFIG_DOC().set({ [fieldMap[keyName]]: '', updatedAt: Date.now() }, { merge: true });
}

export async function resetForwardCursors(): Promise<void> {
  await CONFIG_DOC().set({ lastForwardedMsgIds: {}, updatedAt: Date.now() }, { merge: true });
}
