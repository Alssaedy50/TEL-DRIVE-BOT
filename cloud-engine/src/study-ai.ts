import { StudyEvent, StudyEventType, updateStudySecrets } from './study-store.js';

export interface ForwardDecision {
  decision: 'forward' | 'skip' | 'review';
  confidence: number;
  reason: string;
  category:
    | 'lecture'
    | 'video'
    | 'audio'
    | 'slides'
    | 'pdf_book'
    | 'summary'
    | 'exam'
    | 'assignment'
    | 'announcement'
    | 'link'
    | 'other';
  level: string | null;
  term: string | null;
  block: string | null;
  course: string | null;
  teachingMode: 'نظري' | 'عملي' | null;
  instructor: string | null;
  tags: string[];
}

export interface AiKeys {
  geminiApiKey: string;
  groqApiKey: string;
  openrouterApiKey: string;
}

const ARABIC_WEEKDAYS = [
  'الأحد',
  'الإثنين',
  'الثلاثاء',
  'الأربعاء',
  'الخميس',
  'الجمعة',
  'السبت',
];

const CATEGORY_LABELS: Record<string, string> = {
  lecture: 'محاضرة',
  video: 'فيديو شرح',
  audio: 'تسجيل صوتي',
  slides: 'شرائح / سلايدات',
  pdf_book: 'مرجع / ملزمة PDF',
  summary: 'ملخص',
  exam: 'اختبار / نموذج',
  assignment: 'تكليف',
  announcement: 'إعلان دراسي',
  link: 'رابط تعليمي',
  other: 'محتوى دراسي',
};

const GEMINI_MEDIA_MODELS = [
  'gemini-4-neon',
  'gemini-4-carbon',
  'gemini-helium',
  'gemini-4-hydrogen',
  'gemini-3.8-flash',
  'gemini-3.5-flash-lite',
];

const GEMINI_TEXT_MODELS = [
  'gemini-helium',
  'gemini-4-neon',
  'gemini-4-hydrogen',
  'gemini-3.8-flash',
  'gemini-3.5-flash-lite',
];

const unsupportedCache = new Map<string, number>();

function toAsciiDigits(val: string): string {
  const map: Record<string, string> = {
    '٠': '0', '١': '1', '٢': '2', '٣': '3', '٤': '4',
    '٥': '5', '٦': '6', '٧': '7', '٨': '8', '٩': '9',
    '۰': '0', '۱': '1', '۲': '2', '۳': '3', '۴': '4',
    '۵': '5', '۶': '6', '۷': '7', '۸': '8', '۹': '9',
  };
  return val.replace(/[٠-٩۰-۹]/g, (ch) => map[ch] || ch);
}

function normalizeDate(raw: unknown): string | null {
  if (!raw) return null;
  const cleaned = toAsciiDigits(String(raw).trim()).replace(/\//g, '-');
  const m = cleaned.match(/(\d{4})-(\d{1,2})-(\d{1,2})/);
  if (!m) return null;
  const y = Number(m[1]);
  const mo = Number(m[2]);
  const d = Number(m[3]);
  if (mo < 1 || mo > 12 || d < 1 || d > 31) return null;
  return `${String(y).padStart(4, '0')}-${String(mo).padStart(2, '0')}-${String(d).padStart(2, '0')}`;
}

function normalizeTime(raw: unknown): string | null {
  if (!raw) return null;
  const cleaned = toAsciiDigits(String(raw).trim()).toLowerCase();
  const isPm = /(pm|p\.m|مساء|م)/.test(cleaned);
  const isAm = /(am|a\.m|صباح|ص)/.test(cleaned);
  const m = cleaned.match(/(\d{1,2}):(\d{2})/);
  let hh = 0;
  let mm = 0;
  if (m) {
    hh = Number(m[1]);
    mm = Number(m[2]);
  } else {
    const mh = cleaned.match(/\b(\d{1,2})\b/);
    if (!mh) return null;
    hh = Number(mh[1]);
  }
  if (isPm && hh >= 1 && hh < 12) hh += 12;
  else if (isAm && hh === 12) hh = 0;
  if (hh < 0 || hh > 23 || mm < 0 || mm > 59) return null;
  return `${String(hh).padStart(2, '0')}:${String(mm).padStart(2, '0')}`;
}

function extractJsonObject(raw: string): Record<string, any> {
  let cleaned = (raw || '').trim();
  if (cleaned.startsWith('```')) {
    const lines = cleaned.split('\n');
    if (lines.length && lines[0].startsWith('```')) lines.shift();
    if (lines.length && lines[lines.length - 1].startsWith('```')) lines.pop();
    cleaned = lines.join('\n').trim();
  }
  const start = cleaned.indexOf('{');
  const end = cleaned.lastIndexOf('}');
  if (start !== -1 && end !== -1 && end >= start) {
    cleaned = cleaned.slice(start, end + 1);
  }
  return JSON.parse(cleaned);
}

function isTierError(err: unknown): boolean {
  const msg = String(err || '').toLowerCase();
  return [
    'free tier',
    'billing',
    'not found',
    '404',
    'not supported for',
    'permission_denied',
    '403',
  ].some((tok) => msg.includes(tok));
}

const discoveryCache = new Map<string, { exp: number; models: string[] }>();

async function discoverGeminiModels(apiKey: string): Promise<string[]> {
  const key = `gemini:${apiKey.slice(-8)}`;
  const cached = discoveryCache.get(key);
  if (cached && cached.exp > Date.now()) return cached.models;
  try {
    const res = await fetch('https://generativelanguage.googleapis.com/v1beta/models?pageSize=100', {
      headers: { 'x-goog-api-key': apiKey.trim() },
      signal: AbortSignal.timeout(12_000),
    });
    if (!res.ok) return [];
    const data = (await res.json()) as any;
    const excluded = ['tts', 'image', 'embedding', 'whisper', 'rerank', 'moderation', 'veo', 'imagen'];
    const models: string[] = [];
    for (const m of data?.models || []) {
      const methods: string[] = m?.supportedGenerationMethods || [];
      const id = String(m?.name || '').split('/').pop() || '';
      const low = id.toLowerCase();
      if (!id || !methods.includes('generateContent')) continue;
      if (!(low.startsWith('gemini-') || low.startsWith('gemma-'))) continue;
      if (excluded.some((t) => low.includes(t))) continue;
      models.push(id);
    }
    if (models.length) discoveryCache.set(key, { exp: Date.now() + 300_000, models: models.slice(0, 12) });
    return models.slice(0, 12);
  } catch {
    return [];
  }
}

async function discoverGroqModels(apiKey: string): Promise<string[]> {
  const key = `groq:${apiKey.slice(-8)}`;
  const cached = discoveryCache.get(key);
  if (cached && cached.exp > Date.now()) return cached.models;
  try {
    const res = await fetch('https://api.groq.com/openai/v1/models', {
      headers: { Authorization: `Bearer ${apiKey.trim()}` },
      signal: AbortSignal.timeout(12_000),
    });
    if (!res.ok) return [];
    const data = (await res.json()) as any;
    const excluded = ['whisper', 'canopylabs/orpheus', 'meta-llama/llama-prompt-guard', 'guard'];
    const models: string[] = [];
    for (const m of data?.data || []) {
      const id = String(m?.id || '').trim();
      const low = id.toLowerCase();
      if (!id || excluded.some((p) => low.startsWith(p) || low.includes(p))) continue;
      models.push(id);
    }
    if (models.length) discoveryCache.set(key, { exp: Date.now() + 300_000, models: models.slice(0, 12) });
    return models.slice(0, 12);
  } catch {
    return [];
  }
}

async function discoverOpenRouterFreeModels(apiKey: string, needVision: boolean): Promise<string[]> {
  const key = `openrouter:${needVision ? 'vl' : 'txt'}:${apiKey.slice(-8)}`;
  const cached = discoveryCache.get(key);
  if (cached && cached.exp > Date.now()) return cached.models;
  try {
    const res = await fetch('https://openrouter.ai/api/v1/models', {
      headers: {
        Authorization: `Bearer ${apiKey.trim()}`,
        'HTTP-Referer': 'https://naqel-cloud-engine.app',
        'X-Title': 'NaqelStudyAI',
      },
      signal: AbortSignal.timeout(15_000),
    });
    if (!res.ok) return [];
    const data = (await res.json()) as any;
    const excluded = ['embedding', 'whisper', 'rerank', 'moderation', 'tts', 'transcribe', 'speech'];
    const models: string[] = [];
    for (const m of data?.data || []) {
      const id = String(m?.id || '').trim();
      const low = id.toLowerCase();
      if (!id || excluded.some((t) => low.includes(t))) continue;
      const inputs: string[] = m?.architecture?.input_modalities || [];
      if (needVision && !inputs.includes('image')) continue;
      if (!needVision && inputs.length && !inputs.includes('text')) continue;
      const pricing = m?.pricing || {};
      const isFree =
        low.endsWith(':free') ||
        (pricing.prompt != null &&
          pricing.completion != null &&
          Number.parseFloat(pricing.prompt) === 0 &&
          Number.parseFloat(pricing.completion) === 0);
      if (!isFree) continue;
      models.push(id);
    }
    if (models.length) discoveryCache.set(key, { exp: Date.now() + 300_000, models: models.slice(0, 10) });
    return models.slice(0, 10);
  } catch {
    return [];
  }
}

async function callGeminiJson(
  apiKey: string,
  prompt: string,
  fileBytes?: Buffer | null,
  mimeType?: string | null
): Promise<{ data: Record<string, any>; model: string }> {
  const isImage = Boolean(fileBytes && mimeType?.startsWith('image/'));
  const isPdf = Boolean(fileBytes && mimeType === 'application/pdf');
  const isAudio = Boolean(fileBytes && mimeType?.startsWith('audio/'));
  const baseModels = isImage || isPdf || isAudio ? GEMINI_MEDIA_MODELS : GEMINI_TEXT_MODELS;

  const parts: Array<Record<string, unknown>> = [{ text: prompt }];
  if (fileBytes && mimeType && (isImage || isPdf || isAudio)) {
    parts.push({
      inline_data: {
        mime_type: mimeType,
        data: fileBytes.toString('base64'),
      },
    });
  }

  const tried = new Set<string>();
  let lastErr: unknown = null;
  const keySuffix = apiKey.slice(-8);

  const tryList = async (models: string[]) => {
    const now = Date.now();
    for (const model of models) {
      if (tried.has(model)) continue;
      tried.add(model);
      const cacheKey = `${keySuffix}:${model}`;
      if ((unsupportedCache.get(cacheKey) || 0) > now) continue;

      try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 45_000);
        const url = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
          model
        )}:generateContent`;
        const res = await fetch(url, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'x-goog-api-key': apiKey.trim(),
          },
          body: JSON.stringify({
            contents: [{ parts }],
            generationConfig: {
              temperature: 0.1,
              responseMimeType: 'application/json',
            },
          }),
          signal: controller.signal,
        }).finally(() => clearTimeout(timer));

        if (!res.ok) {
          const body = (await res.text().catch(() => '')).slice(0, 260);
          const err = new Error(`HTTP ${res.status}: ${body}`);
          if (res.status === 403 || res.status === 404 || isTierError(err)) {
            unsupportedCache.set(cacheKey, now + 3600_000);
          }
          lastErr = err;
          continue;
        }

        const json = (await res.json()) as any;
        const text =
          json?.candidates?.[0]?.content?.parts
            ?.map((p: any) => (typeof p?.text === 'string' ? p.text : ''))
            .join('\n') || '';
        if (!text.trim()) {
          lastErr = new Error(`Empty response from ${model}`);
          continue;
        }
        return { data: extractJsonObject(text), model };
      } catch (err) {
        if (isTierError(err)) unsupportedCache.set(cacheKey, now + 3600_000);
        lastErr = err;
      }
    }
    return null;
  };

  const first = await tryList(baseModels);
  if (first) return first;

  // Dynamic fallback discovery (matching MEDBOT-JS)
  const discovered = await discoverGeminiModels(apiKey);
  const second = await tryList(discovered);
  if (second) return second;

  throw new Error(`Gemini: ${String(lastErr || 'unknown error')}`);
}

async function callOpenAiCompatJson(
  endpoint: string,
  apiKey: string,
  models: string[],
  prompt: string,
  fileBytes?: Buffer | null,
  mimeType?: string | null,
  extraHeaders?: Record<string, string>,
  label = 'AI',
  discoverFn?: () => Promise<string[]>
): Promise<{ data: Record<string, any>; model: string }> {
  const isImage = Boolean(fileBytes && mimeType?.startsWith('image/'));
  const content: unknown =
    isImage && fileBytes && mimeType
      ? [
          { type: 'text', text: prompt },
          {
            type: 'image_url',
            image_url: {
              url: `data:${mimeType};base64,${fileBytes.toString('base64')}`,
              detail: 'high',
            },
          },
        ]
      : prompt;

  const headers: Record<string, string> = {
    Authorization: `Bearer ${apiKey.trim()}`,
    'Content-Type': 'application/json',
    ...(extraHeaders || {}),
  };

  const tried = new Set<string>();
  let lastErr: unknown = null;

  const tryList = async (list: string[]) => {
    for (const model of list) {
      if (tried.has(model)) continue;
      tried.add(model);
      try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 40_000);
        const payload: Record<string, unknown> = {
          model,
          messages: [{ role: 'user', content }],
          temperature: 0.1,
          response_format: { type: 'json_object' },
        };
        let res = await fetch(endpoint, {
          method: 'POST',
          headers,
          body: JSON.stringify(payload),
          signal: controller.signal,
        }).finally(() => clearTimeout(timer));

        if (res.status === 400) {
          const txt = await res.text().catch(() => '');
          if (txt.includes('response_format')) {
            delete payload.response_format;
            const retryCtrl = new AbortController();
            const retryTimer = setTimeout(() => retryCtrl.abort(), 40_000);
            res = await fetch(endpoint, {
              method: 'POST',
              headers,
              body: JSON.stringify(payload),
              signal: retryCtrl.signal,
            }).finally(() => clearTimeout(retryTimer));
          } else {
            throw new Error(`HTTP ${res.status}: ${txt.slice(0, 220)}`);
          }
        }
        if (!res.ok) {
          const errTxt = (await res.text().catch(() => '')).slice(0, 220);
          throw new Error(`HTTP ${res.status}: ${errTxt}`);
        }
        const json = (await res.json()) as any;
        const out = String(json?.choices?.[0]?.message?.content || '');
        return { data: extractJsonObject(out), model };
      } catch (err) {
        lastErr = err;
      }
    }
    return null;
  };

  const first = await tryList(models);
  if (first) return first;
  if (discoverFn) {
    const discovered = await discoverFn();
    const second = await tryList(discovered);
    if (second) return second;
  }
  throw new Error(`${label}: ${String(lastErr || 'unknown error')}`);
}

async function runWithProviderCascade(
  keys: AiKeys,
  prompt: string,
  fileBytes?: Buffer | null,
  mimeType?: string | null
): Promise<{ data: Record<string, any>; provider: string; model: string }> {
  const isImage = Boolean(fileBytes && mimeType?.startsWith('image/'));
  const isPdf = Boolean(fileBytes && mimeType === 'application/pdf');
  const isAudio = Boolean(fileBytes && mimeType?.startsWith('audio/'));
  const errors: string[] = [];

  if (keys.geminiApiKey.trim()) {
    try {
      const res = await callGeminiJson(keys.geminiApiKey, prompt, fileBytes, mimeType);
      void updateStudySecrets({ lastAiProvider: 'Gemini', lastAiModel: res.model }).catch(() => {});
      return { ...res, provider: 'Gemini' };
    } catch (err) {
      errors.push((err as Error).message);
    }
  }

  // Groq & OpenRouter handle text + images cleanly
  if (!isPdf && !isAudio) {
    if (keys.groqApiKey.trim()) {
      const groqModels = isImage
        ? ['qwen/qwen3.8-27b', 'meta-llama/llama-4-scout-17b-16e-instruct']
        : ['openai/gpt-oss-120b', 'qwen/qwen3.8-27b', 'llama-3.3-70b-versatile', 'llama-3.1-8b-instant'];
      try {
        const res = await callOpenAiCompatJson(
          'https://api.groq.com/openai/v1/chat/completions',
          keys.groqApiKey,
          groqModels,
          prompt,
          isImage ? fileBytes : null,
          isImage ? mimeType : null,
          undefined,
          'Groq',
          isImage ? undefined : () => discoverGroqModels(keys.groqApiKey)
        );
        void updateStudySecrets({ lastAiProvider: 'Groq', lastAiModel: res.model }).catch(() => {});
        return { ...res, provider: 'Groq' };
      } catch (err) {
        errors.push((err as Error).message);
      }
    }

    if (keys.openrouterApiKey.trim()) {
      const orModels = isImage
        ? [
            'google/gemma-4-31b-it:free',
            'nvidia/nemotron-3.5-super-vl:free',
            'google/gemma-4-26b-a4b-it:free',
            'openrouter/free',
          ]
        : ['nvidia/nemotron-3-ultra-550b-a55b:free', 'google/gemma-4-31b-it:free', 'openrouter/free'];
      try {
        const res = await callOpenAiCompatJson(
          'https://openrouter.ai/api/v1/chat/completions',
          keys.openrouterApiKey,
          orModels,
          prompt,
          isImage ? fileBytes : null,
          isImage ? mimeType : null,
          { 'HTTP-Referer': 'https://naqel-cloud-engine.app', 'X-Title': 'NaqelStudyAI' },
          'OpenRouter',
          () => discoverOpenRouterFreeModels(keys.openrouterApiKey, isImage)
        );
        void updateStudySecrets({ lastAiProvider: 'OpenRouter', lastAiModel: res.model }).catch(
          () => {}
        );
        return { ...res, provider: 'OpenRouter' };
      } catch (err) {
        errors.push((err as Error).message);
      }
    }
  }

  if (errors.length) {
    throw new Error(errors.join(' | '));
  }
  throw new Error('لم يتم توفير أي مفتاح ذكاء اصطناعي صالح (Gemini أو Groq أو OpenRouter).');
}

export function buildMedbotContextHeader(decision: ForwardDecision): string | null {
  const parts: string[] = [];
  if (decision.level?.trim()) parts.push(decision.level.trim());
  if (decision.term?.trim()) parts.push(decision.term.trim());
  if (decision.block?.trim()) parts.push(decision.block.trim());
  if (decision.course?.trim()) parts.push(decision.course.trim());
  if (decision.teachingMode === 'نظري' || decision.teachingMode === 'عملي') {
    parts.push(decision.teachingMode);
  }
  if (decision.instructor?.trim()) {
    let inst = decision.instructor.trim();
    if (!/^(د\.|د\/|د\s|Dr)/i.test(inst)) inst = `د. ${inst}`;
    parts.push(inst);
  }

  const hasAnchor = Boolean(
    decision.course?.trim() ||
      decision.block?.trim() ||
      decision.level?.trim() ||
      decision.instructor?.trim()
  );
  if (!hasAnchor || parts.length === 0) return null;

  const catLabel = CATEGORY_LABELS[decision.category];
  if (catLabel) parts.push(catLabel);
  return '#سياق ' + parts.join(' | ');
}

export async function analyzeStudyContent(params: {
  keys: AiKeys;
  channelId: string;
  channelTitle: string;
  messageId: number;
  text: string;
  messageDateIso?: string | null;
  fileBytes?: Buffer | null;
  mimeType?: string | null;
  fileName?: string | null;
}): Promise<Array<Omit<StudyEvent, 'id' | 'createdAt'>>> {
  const hasText = Boolean(params.text?.trim());
  const hasMedia = Boolean(params.fileBytes && params.mimeType);
  if (!hasText && !hasMedia) return [];

  const nowYemen = new Date(Date.now() + 3 * 3600 * 1000);
  const todayYemen = nowYemen.toISOString().slice(0, 10);
  const in5DaysYemen = new Date(nowYemen.getTime() + 5 * 86400 * 1000).toISOString().slice(0, 10);
  const weekMap = Array.from({ length: 7 }, (_, i) => {
    const dt = new Date(nowYemen.getTime() + i * 86400 * 1000);
    return `${ARABIC_WEEKDAYS[dt.getUTCDay()]} ${dt.toISOString().slice(0, 10)}`;
  }).join(' | ');

  const refDate = params.messageDateIso || nowYemen.toISOString().slice(0, 16).replace('T', ' ');
  let prompt =
    `أنت مساعد أكاديمي فائق الدقة. حلّل المحتوى الوارد من قناة تليجرام الدراسية '${params.channelTitle}' واستخرج المواعيد والمهام بدقة تامة دون تخمين.\n` +
    `الوقت الحالي (بتوقيت اليمن UTC+3): ${nowYemen.toISOString().slice(0, 16).replace('T', ' ')} (${ARABIC_WEEKDAYS[nowYemen.getUTCDay()]})\n` +
    `مرجع أيام الأسبوع السبعة القادمة: ${weekMap}\n` +
    `نطاق الأولوية العاجلة (3 إلى 5 أيام): من ${todayYemen} إلى ${in5DaysYemen}\n` +
    `تاريخ إرسال الرسالة المرجعي: ${refDate}\n\n` +
    `القواعد:\n` +
    `1) أدرج كل اختبار أو محاضرة أو تكليف كعنصر مستقل في items.\n` +
    `2) استخرج: course، title، date (YYYY-MM-DD)، start_time و end_time (24h HH:MM)، location_or_link، notes، و is_urgent (true فقط بين ${todayYemen} و ${in5DaysYemen} أو لتغيير قاعة/اختبار عاجل).\n` +
    `3) إذا كان المحتوى دردشة عادية لا تحتوي مواعيد دراسية اجعل is_study_related = false و items = [].\n\n` +
    `أعد JSON فقط يطابق:\n` +
    `{"is_study_related": bool, "items": [{"event_type": "lecture|exam|assignment|cancellation|announcement", "course": "المادة", "title": "عنوان مختصر", "date": "YYYY-MM-DD|null", "start_time": "HH:MM|null", "end_time": "HH:MM|null", "location_or_link": "المكان|null", "notes": "ملخص دقيق", "is_urgent": bool}]}\n`;

  if (params.fileName) prompt += `اسم الملف المرفق: ${params.fileName}\n`;
  if (hasText) prompt += `\nنص الرسالة:\n${params.text.slice(0, 18000)}`;

  const { data } = await runWithProviderCascade(
    params.keys,
    prompt,
    params.fileBytes,
    params.mimeType
  );
  if (!data?.is_study_related || !Array.isArray(data.items) || data.items.length === 0) {
    return [];
  }

  const rawSummary = hasText
    ? params.text.trim().slice(0, 1500)
    : `[مرفق: ${params.fileName || params.mimeType || 'media'}]`;
  const allowedTypes: StudyEventType[] = [
    'lecture',
    'exam',
    'assignment',
    'cancellation',
    'announcement',
  ];

  return data.items.map((item: any, idx: number) => {
    const evTypeRaw = String(item?.event_type || 'announcement').trim().toLowerCase();
    const evType: StudyEventType = allowedTypes.includes(evTypeRaw as StudyEventType)
      ? (evTypeRaw as StudyEventType)
      : 'announcement';
    const msgId = data.items.length > 1 ? params.messageId * 100 + idx : params.messageId;
    return {
      channelId: params.channelId,
      channelTitle: params.channelTitle,
      messageId: msgId,
      eventType: evType,
      course: String(item?.course || 'عام').trim(),
      title: String(item?.title || 'إشعار دراسي').trim(),
      date: normalizeDate(item?.date),
      startTime: normalizeTime(item?.start_time),
      endTime: normalizeTime(item?.end_time),
      locationOrLink: item?.location_or_link ? String(item.location_or_link).trim() : null,
      notes: String(item?.notes || '').trim(),
      rawText: rawSummary,
      isUrgent: Boolean(item?.is_urgent),
    };
  });
}

export async function evaluateMessageForForward(params: {
  keys: AiKeys;
  channelTitle: string;
  text: string;
  messageDateIso?: string | null;
  mediaKind: string;
  fileName?: string | null;
  mimeType?: string | null;
  fileSizeBytes?: number;
  durationSeconds?: number | null;
  contextBefore?: string[];
  contextAfter?: string[];
  excludeRules?: string;
  fileBytes?: Buffer | null;
}): Promise<{ decision: ForwardDecision; provider: string; model: string }> {
  const sizeMb = params.fileSizeBytes
    ? (params.fileSizeBytes / (1024 * 1024)).toFixed(2)
    : '0';
  const beforeTxt =
    (params.contextBefore || [])
      .filter((s) => s && s.trim())
      .slice(-3)
      .map((s) => `- ${s.slice(0, 300)}`)
      .join('\n') || 'لا يوجد';
  const afterTxt =
    (params.contextAfter || [])
      .filter((s) => s && s.trim())
      .slice(0, 2)
      .map((s) => `- ${s.slice(0, 300)}`)
      .join('\n') || 'لا يوجد';
  const rulesBlock =
    (params.excludeRules || '').trim() ||
    'استبعد الدردشة الجانبية، التحيات، التهاني، الميمز، الإعلانات الترويجية، والرسائل التي لا تخص الدراسة.';

  let prompt =
    'أنت نظام فلترة وتصنيف أكاديمي فائق الدقة لطلاب الطب، مهمتك تحديد هل تستحق هذه الرسالة/الملف ' +
    'التحويل إلى بوت أرشيف السنة الدراسية (MEDBOT) أم يجب استبعادها أم إحالتها للمراجعة.\n' +
    `القناة المصدر: ${params.channelTitle}\n` +
    `تاريخ الرسالة: ${params.messageDateIso || new Date().toISOString()}\n` +
    `نوع المحتوى: ${params.mediaKind}\n` +
    `اسم الملف: ${params.fileName || 'غير متاح'}\n` +
    `صيغة MIME: ${params.mimeType || 'غير متاح'}\n` +
    `الحجم التقريبي: ${sizeMb} MB\n` +
    `المدة (إن وجدت): ${params.durationSeconds ? `${params.durationSeconds} ثانية` : 'غير متاح'}\n\n` +
    `سياق الرسائل التي سبقتها في القناة:\n${beforeTxt}\n\n` +
    `سياق الرسائل التي تلتها في القناة:\n${afterTxt}\n\n` +
    `قواعد الاستبعاد (ما لا يجب إضافته):\n${rulesBlock}\n\n` +
    `قواعد القرار الصارم:\n` +
    `1) decision = 'forward' فقط إذا كان واضحًا ومؤكدًا أن المحتوى تعليمي/طبي/أكاديمي يستحق الأرشفة (محاضرة، فيديو شرح، تسجيل صوتي لدكتور/شرح، ملازم/سلايدات/PDF/Word/PowerPoint، صور سبورة/جدول/حالة سريرية، ملخص، اختبار/نموذج، تكليف، أو رابط تعليمي موثوق).\n` +
    `2) decision = 'skip' إذا انطبق عليه أي شرط استبعاد أو كان دردشة أو تهنئة أو إعلان أو غير دراسي.\n` +
    `3) decision = 'review' إذا كان الملف يبدو مهمًا لكنه مبهم أو بدون وصف وسياق كافٍ (مثل فيديو باسم VID_123.mp4 بلا نص يوضح المادة).\n` +
    `4) لا تخمّن أي حقل غير مؤكد؛ اتركه null.\n` +
    `5) اكتب reason بالعربية باختصار يوضح سبب القرار.\n\n` +
    `أعد JSON فقط يطابق:\n` +
    `{"decision":"forward|skip|review","confidence":0.0,"reason":"سبب مختصر","category":"lecture|video|audio|slides|pdf_book|summary|exam|assignment|announcement|link|other","level":null,"term":null,"block":null,"course":null,"teachingMode":null,"instructor":null,"tags":[]}\n`;

  if (params.text?.trim()) {
    prompt += `\nنص الرسالة / الوصف:\n${params.text.slice(0, 18000)}`;
  }

  const { data, provider, model } = await runWithProviderCascade(
    params.keys,
    prompt,
    params.fileBytes,
    params.mimeType
  );

  const rawDec = String(data?.decision || 'skip').trim().toLowerCase();
  const dec: ForwardDecision['decision'] =
    rawDec === 'forward' || rawDec === 'review' ? rawDec : 'skip';
  const conf = Math.max(0, Math.min(1, Number(data?.confidence ?? 0) || 0));

  let teachingMode: 'نظري' | 'عملي' | null = null;
  const rawTm = String(data?.teachingMode || data?.teaching_mode || '').toLowerCase();
  if (rawTm.includes('عملي') || rawTm.includes('practical') || rawTm.includes('lab')) {
    teachingMode = 'عملي';
  } else if (rawTm.includes('نظري') || rawTm.includes('theory')) {
    teachingMode = 'نظري';
  }

  const allowedCats = Object.keys(CATEGORY_LABELS);
  const rawCat = String(data?.category || 'other').trim().toLowerCase();
  const category = (allowedCats.includes(rawCat) ? rawCat : 'other') as ForwardDecision['category'];

  const decision: ForwardDecision = {
    decision: dec,
    confidence: conf,
    reason: String(data?.reason || '').trim(),
    category,
    level: data?.level ? String(data.level).trim() : null,
    term: data?.term ? String(data.term).trim() : null,
    block: data?.block ? String(data.block).trim() : null,
    course: data?.course ? String(data.course).trim() : null,
    teachingMode,
    instructor: data?.instructor ? String(data.instructor).trim() : null,
    tags: Array.isArray(data?.tags) ? data.tags.map((t: unknown) => String(t).trim()).slice(0, 4) : [],
  };

  return { decision, provider, model };
}
