package com.alssaedy.teledrive.ui

import java.util.Locale

/**
 * القاموس العربي الموحد للتطبيق بالكامل (صفر مصطلحات تقنية، ومصطلح واحد ثابت لكل زر وحالة).
 */
object ArabicText {
    // شريط التنقل السفلي (4 أيقونات ثابتة)
    const val NAV_HOME = "الرئيسية"
    const val NAV_BROWSER = "المتصفح"
    const val NAV_JOBS = "العمليات"
    const val NAV_DRIVE = "درايف"
    const val NAV_STUDIO = "المستندات"
    const val NAV_SETTINGS = "الإعدادات"

    // الوجهات الثلاث (مصطلح واحد فقط)
    const val DEST_DRIVE = "درايف"
    const val DEST_TELEGRAM = "تليجرام"
    const val DEST_PHONE = "الهاتف"

    // أزرار التحكم
    const val BTN_START = "بدء النقل"
    const val BTN_DOWNLOAD_PHONE = "تنزيل إلى الهاتف"
    const val BTN_PAUSE = "إيقاف"
    const val BTN_RESUME = "استكمال"
    const val BTN_CANCEL = "إلغاء"
    const val BTN_DELETE = "حذف"
    const val BTN_INSPECT = "فحص الرابط"
    const val BTN_LINK = "ربط"
    const val BTN_CHANGE = "تغيير"
    const val BTN_ADD = "إضافة"
    const val BTN_NEW_FOLDER = "مجلد جديد"
    const val BTN_SIGN_IN = "الدخول بحساب جوجل"
    const val BTN_SIGN_OUT = "خروج"

    // حالات العمليات
    fun statusLabel(status: String, destination: String = "drive"): String = when (status) {
        "queued" -> "في الانتظار"
        "running" -> when (destination) {
            "phone" -> "جارٍ التحميل للهاتف"
            "telegram" -> "جارٍ الإرسال لتليجرام"
            else -> "جارٍ الرفع لدرايف"
        }
        "paused" -> "متوقف مؤقتاً"
        "completed" -> "مكتمل"
        "failed" -> "تعذّر النقل"
        "cancelled" -> "ملغى"
        else -> "في الانتظار"
    }

    fun destinationLabel(destination: String): String = when (destination) {
        "telegram" -> DEST_TELEGRAM
        "phone" -> DEST_PHONE
        else -> DEST_DRIVE
    }

    fun qualityLabel(quality: String): String = when (quality) {
        "best" -> "أفضل جودة"
        "1080" -> "1080p"
        "720" -> "720p"
        "480" -> "480p"
        "360" -> "360p"
        "audio" -> "صوت فقط"
        else -> quality
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 ك.ب"
        val kb = bytes / 1024.0
        if (kb < 1024.0) {
            return if (kb < 10.0) {
                String.format(Locale.US, "%.1f ك.ب", kb)
            } else {
                String.format(Locale.US, "%,.0f ك.ب", kb)
            }
        }
        val mb = kb / 1024.0
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.1f م.ب", mb)
        }
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f ج.ب", gb)
    }

    fun formatDuration(sec: Int): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }
}
