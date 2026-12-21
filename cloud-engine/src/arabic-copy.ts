import { JobStatus } from './types.js';

/**
 * Unified 100% Arabic, zero-jargon copy dictionary shared with the Kotlin App & Telegram Bot.
 * Every action and status has exactly ONE consistent Arabic term.
 */
export const AR = {
  destinations: {
    drive: 'درايف',
    telegram: 'تليجرام',
    phone: 'الهاتف',
  },
  buttons: {
    start: 'بدء',
    pause: 'إيقاف',
    resume: 'استكمال',
    cancel: 'إلغاء',
    delete: 'حذف',
  },
  status: {
    queued: 'في الانتظار',
    running: 'جاري النقل',
    paused: 'متوقف مؤقتاً',
    completed: 'مكتمل',
    failed: 'تعذّر النقل',
    cancelled: 'ملغى',
  } satisfies Record<JobStatus, string>,
  bot: {
    welcomeNotLinked:
      'مرحباً بك. اربط حسابك من داخل التطبيق عبر قسم الإعدادات ثم أرسل أي ملف أو رابط هنا ليتم نقله تلقائياً.',
    welcomeLinked:
      'تم ربط حسابك بنجاح. أرسل أو حوّل أي ملف هنا ليُحفظ مباشرة في درايف حسب إعداداتك في التطبيق.',
    linkExpired:
      'انتهت صلاحية رابط الربط. افتح التطبيق واضغط ربط تليجرام من جديد.',
    driveNotLinked:
      'حساب درايف غير مربوط بعد. افتح التطبيق واربط حساب جوجل من الإعدادات ثم أعد المحاولة.',
    queuedNotice: (fileName: string, pos: number) =>
      `تمت إضافة الملف إلى قائمة الانتظار.\nالملف: ${fileName}${pos > 0 ? `\nالترتيب: ${pos}` : ''}`,
    progressNotice: (fileName: string, pct: number, done: string, total: string, speed: string, folder: string) =>
      `جاري النقل إلى درايف (${pct}%)\nالملف: ${fileName}\nالمنقول: ${done}${total ? ` من ${total}` : ''}\nالسرعة: ${speed}\nالمجلد: ${folder}`,
    completedNotice: (fileName: string, folder: string) =>
      `اكتمل النقل بنجاح.\nالملف: ${fileName}\nالمجلد: ${folder}`,
    duplicateNotice: (fileName: string, folder: string) =>
      `الملف موجود مسبقاً في درايف.\nالملف: ${fileName}\nالمجلد: ${folder}`,
    cancelledNotice: (fileName: string) => `تم إلغاء النقل.\nالملف: ${fileName}`,
    pausedNotice: (fileName: string) => `تم إيقاف النقل مؤقتاً. يمكنك الاستكمال من التطبيق.\nالملف: ${fileName}`,
    failedNotice: (fileName: string, reasonAr: string) =>
      `تعذّر نقل الملف.\nالملف: ${fileName}\nالسبب: ${reasonAr}`,
  },
  categories: {
    video: 'فيديوهات',
    audio: 'صوتيات',
    image: 'صور',
    document: 'مستندات',
    archive: 'ملفات مضغوطة',
    other: 'ملفات أخرى',
  },
} as const;

export function formatBytesAr(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes <= 0) return '0 ب';
  const units = ['ب', 'ك.ب', 'م.ب', 'ج.ب'];
  let idx = 0;
  let val = bytes;
  while (val >= 1024 && idx < units.length - 1) {
    val /= 1024;
    idx++;
  }
  return `${val >= 100 ? Math.round(val) : val.toFixed(1)} ${units[idx]}`;
}

export function mapErrorToArabic(err: unknown): string {
  const msg = String((err as any)?.message || err || '').toLowerCase();
  if (msg.includes('cancelled_by_user')) return 'تم إلغاء العملية بطلبك.';
  if (msg.includes('paused_by_user')) return 'تم إيقاف العملية مؤقتاً.';
  if (msg.includes('drive_auth_required') || msg.includes('invalid_grant') || msg.includes('401')) {
    return 'انتهت جلسة جوجل. افتح التطبيق وأعد ربط درايف.';
  }
  if (msg.includes('storagequotaexceeded') || msg.includes('quota')) {
    return 'المساحة التخزينية في درايف ممتلئة.';
  }
  if (msg.includes('flood') || msg.includes('429')) {
    return 'يوجد ضغط مؤقت، سيتم استكمال النقل تلقائياً بعد قليل.';
  }
  if (msg.includes('unsupported url') || msg.includes('video unavailable')) {
    return 'تعذّر قراءة هذا الرابط أو أنه غير متاح حالياً.';
  }
  if (msg.includes('sign in to confirm') || msg.includes('bot')) {
    return 'الموقع يقيّد النقل السحابي لهذا الرابط، جرّب الحفظ على الهاتف من التطبيق.';
  }
  if (msg.includes('timeout') || msg.includes('econnreset') || msg.includes('network')) {
    return 'انقطع الاتصال مؤقتاً، اضغط استكمال لمتابعة النقل من نفس النقطة.';
  }
  return 'حدث خلل مؤقت أثناء النقل، يمكنك المحاولة مرة أخرى.';
}
