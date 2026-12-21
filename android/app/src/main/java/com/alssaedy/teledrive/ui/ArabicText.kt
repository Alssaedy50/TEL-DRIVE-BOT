package com.alssaedy.teledrive.ui

/**
 * القاموس العربي الموحد للتطبيق بالكامل (صفر مصطلحات تقنية، ومصطلح واحد ثابت لكل زر وحالة).
 * متطابق حرفياً مع ملف arabic-copy.ts في المحرك السحابي.
 */
object ArabicText {
    // شريط التنقل السفلي (4 أيقونات ثابتة)
    const val NAV_HOME = "الرئيسية"
    const val NAV_JOBS = "العمليات"
    const val NAV_DRIVE = "درايف"
    const val NAV_SETTINGS = "الإعدادات"

    // الوجهات الثلاث (مصطلح واحد فقط)
    const val DEST_DRIVE = "درايف"
    const val DEST_TELEGRAM = "تليجرام"
    const val DEST_PHONE = "الهاتف"

    // أزرار التحكم (كلمة واحدة ثابتة)
    const val BTN_START = "بدء"
    const val BTN_PAUSE = "إيقاف"
    const val BTN_RESUME = "استكمال"
    const val BTN_CANCEL = "إلغاء"
    const val BTN_DELETE = "حذف"
    const val BTN_INSPECT = "عرض الجودات"
    const val BTN_LINK = "ربط"
    const val BTN_CHANGE = "تغيير"
    const val BTN_ADD = "إضافة"
    const val BTN_NEW_FOLDER = "مجلد جديد"
    const val BTN_SIGN_IN = "الدخول بحساب جوجل"
    const val BTN_SIGN_OUT = "خروج"

    // حالات العمليات (مطابقة للمحرك السحابي)
    fun statusLabel(status: String): String = when (status) {
        "queued" -> "في الانتظار"
        "running" -> "جاري النقل"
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
        "1080" -> "1080"
        "720" -> "720"
        "480" -> "480"
        "360" -> "360"
        "audio" -> "صوت فقط"
        else -> "720"
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val units = arrayOf("ب", "ك.ب", "م.ب", "ج.ب")
        var idx = 0
        var value = bytes.toDouble()
        while (value >= 1024.0 && idx < units.lastIndex) {
            value /= 1024.0
            idx++
        }
        return if (value >= 100) "${value.toInt()} ${units[idx]}" else String.format("%.1f %s", value, units[idx])
    }
}
