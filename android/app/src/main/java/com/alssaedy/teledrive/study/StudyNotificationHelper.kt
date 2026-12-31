package com.alssaedy.teledrive.study

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.alssaedy.teledrive.MainActivity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs

object StudyNotificationHelper {
    const val CHANNEL_URGENT = "naqel_study_urgent"
    const val CHANNEL_LECTURE = "naqel_study_lecture"
    const val CHANNEL_DIGEST = "naqel_study_digest"

    const val ACTION_EVENT_REMINDER = "com.alssaedy.teledrive.STUDY_EVENT_REMINDER"
    const val ACTION_DAILY_DIGEST = "com.alssaedy.teledrive.STUDY_DAILY_DIGEST"
    private const val DAILY_DIGEST_REQ_CODE = 70909

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val urgentChannel = NotificationChannel(
            CHANNEL_URGENT,
            "تنبيهات دراسية عاجلة واختبارات",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "إشعارات الاختبارات والتأجيلات والمهام القريبة خلال 3–5 أيام"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 300, 150, 300)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val lectureChannel = NotificationChannel(
            CHANNEL_LECTURE,
            "تذكير المحاضرات والتكليفات",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "منبه قبل موعد المحاضرة أو التسليم"
            enableVibration(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        val digestChannel = NotificationChannel(
            CHANNEL_DIGEST,
            "الملخص الدراسي الصباحي",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "ملخص يومي الساعة 7:00 صباحاً بمواعيد اليوم والأيام القريبة"
        }

        manager.createNotificationChannel(urgentChannel)
        manager.createNotificationChannel(lectureChannel)
        manager.createNotificationChannel(digestChannel)
    }

    private fun toAsciiDigits(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            sb.append(
                when (ch) {
                    in '٠'..'٩' -> ('0' + (ch - '٠'))
                    in '۰'..'۹' -> ('0' + (ch - '۰'))
                    else -> ch
                }
            )
        }
        return sb.toString()
    }

    private fun parseDateSafe(raw: String?): LocalDate? {
        if (raw.isNullOrBlank()) return null
        val cleaned = toAsciiDigits(raw.trim()).replace('/', '-')
        return runCatching { LocalDate.parse(cleaned) }.getOrElse {
            runCatching { LocalDate.parse(cleaned, DateTimeFormatter.ofPattern("yyyy-M-d")) }.getOrNull()
        }
    }

    private fun parseTimeSafe(raw: String?): LocalTime? {
        if (raw.isNullOrBlank()) return null
        val cleaned = toAsciiDigits(raw.trim()).lowercase()
        val isPm = cleaned.contains("pm") || cleaned.contains("مساء") || cleaned.endsWith("م")
        val isAm = cleaned.contains("am") || cleaned.contains("صباح") || cleaned.endsWith("ص")
        val match = Regex("(\\d{1,2}):(\\d{2})").find(cleaned) ?: return null
        var hh = match.groupValues[1].toIntOrNull() ?: return null
        val mm = match.groupValues[2].toIntOrNull() ?: return null
        if (isPm && hh in 1..11) hh += 12
        else if (isAm && hh == 12) hh = 0
        if (hh !in 0..23 || mm !in 0..59) return null
        return LocalTime.of(hh, mm)
    }

    fun dayCountdownLabel(dateStr: String?): String {
        val parsed = parseDateSafe(dateStr) ?: return ""
        val diff = ChronoUnit.DAYS.between(LocalDate.now(), parsed)
        return when {
            diff < 0L -> "منتهي"
            diff == 0L -> "اليوم"
            diff == 1L -> "غداً"
            diff == 2L -> "بعد يومين"
            diff in 3L..5L -> "بعد $diff أيام"
            else -> dateStr.orEmpty()
        }
    }

    fun showNotification(
        context: Context,
        id: Int,
        title: String,
        body: String,
        channelId: String = CHANNEL_LECTURE
    ) {
        runCatching {
            ensureChannels(context)
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra("open_study_assistant", true)
            }
            val pi = PendingIntent.getActivity(
                context,
                id,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val isUrgent = channelId == CHANNEL_URGENT
            val notification = NotificationCompat.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(
                    when (channelId) {
                        CHANNEL_URGENT -> NotificationCompat.PRIORITY_MAX
                        CHANNEL_DIGEST -> NotificationCompat.PRIORITY_DEFAULT
                        else -> NotificationCompat.PRIORITY_HIGH
                    }
                )
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .apply {
                    if (isUrgent) {
                        setDefaults(NotificationCompat.DEFAULT_ALL)
                        setCategory(NotificationCompat.CATEGORY_ALARM)
                    } else {
                        setCategory(NotificationCompat.CATEGORY_REMINDER)
                    }
                }
                .setAutoCancel(true)
                .setContentIntent(pi)
                .build()

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(id, notification)
        }
    }

    fun sendTestNotification(context: Context) {
        showNotification(
            context = context,
            id = 77777,
            title = "🚨 اختبار منبهات ناقل الدراسية",
            body = "نظام التنبيهات ذو الـ 3 مراحل يعمل بنجاح (ليلة الاختبار 8:00 م، صباح الاختبار 6:45 ص، وقبل المحاضرة).",
            channelId = CHANNEL_URGENT
        )
    }

    fun scheduleAllAlarms(
        context: Context,
        events: List<StudyEvent>,
        settings: StudyAlarmSettings
    ): Int {
        ensureChannels(context)
        if (!settings.notificationsEnabled) {
            cancelDailyDigest(context)
            events.forEach { cancelEventAlarms(context, it) }
            return 0
        }

        var scheduledCount = 0
        val today = LocalDate.now()
        val nowMillis = System.currentTimeMillis()

        events.forEach { event ->
            val date = parseDateSafe(event.date) ?: return@forEach
            if (date.isBefore(today)) return@forEach

            val baseId = abs((event.id.ifBlank { "${event.channelId}_${event.messageId}" }).hashCode()) % 900000 + 1000
            val isUrgentChannel = event.isUrgent || event.eventType == "exam" || event.eventType == "cancellation"
            val channel = if (isUrgentChannel) CHANNEL_URGENT else CHANNEL_LECTURE
            val dayTag = dayCountdownLabel(event.date)

            // Stage 1: Pre-event countdown alarm
            val parsedTime = parseTimeSafe(event.startTime)
            val stage1Time = parsedTime ?: if (isUrgentChannel) LocalTime.of(8, 0) else null
            if (stage1Time != null) {
                val triggerAt = LocalDateTime.of(date, stage1Time)
                    .minusMinutes(if (parsedTime != null) settings.alertMinutesBefore.toLong() else 0L)
                val millis = triggerAt.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (millis > nowMillis) {
                    val title = when {
                        event.eventType == "exam" -> "📝 اختبار ($dayTag): ${event.title}"
                        isUrgentChannel -> "🚨 عاجل ($dayTag): ${event.title}"
                        else -> "⏰ محاضرة بعد ${settings.alertMinutesBefore} د: ${event.title}"
                    }
                    val body = buildString {
                        append(event.course)
                        if (!event.startTime.isNullOrBlank()) append(" • الساعة ${event.startTime}")
                        if (!event.locationOrLink.isNullOrBlank()) append(" • ${event.locationOrLink}")
                        if (event.notes.isNotBlank()) append("\n${event.notes}")
                    }
                    if (scheduleExactOrIdle(context, baseId * 10 + 1, millis, title, body, channel)) {
                        scheduledCount++
                    }
                }
            }

            // Stage 2: Night-before reminder at 20:00
            if (settings.eveningExamReminder && (event.eventType == "exam" || event.isUrgent)) {
                val nightBefore = LocalDateTime.of(date.minusDays(1), LocalTime.of(20, 0))
                val millisNight = nightBefore.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                if (millisNight > nowMillis) {
                    val title = if (event.eventType == "exam") {
                        "🌙 تذكير ليلة الاختبار: ${event.title}"
                    } else {
                        "🌙 تذكير لغداً: ${event.title}"
                    }
                    val body = buildString {
                        append("${event.course} غداً (${event.date})")
                        if (!event.startTime.isNullOrBlank()) append(" الساعة ${event.startTime}")
                        if (!event.locationOrLink.isNullOrBlank()) append(" | ${event.locationOrLink}")
                    }
                    if (scheduleExactOrIdle(context, baseId * 10 + 2, millisNight, title, body, CHANNEL_URGENT)) {
                        scheduledCount++
                    }
                }
            }

            // Stage 3: Same-day morning exam readiness alert at 06:45 AM
            if (event.eventType == "exam") {
                val examStart = parsedTime ?: LocalTime.of(9, 0)
                if (!examStart.isBefore(LocalTime.of(8, 30))) {
                    val morningPrep = LocalDateTime.of(date, LocalTime.of(6, 45))
                    val millisMorning = morningPrep.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    if (millisMorning > nowMillis) {
                        val title = "☀️ صباح الاختبار اليوم: ${event.title}"
                        val body = "${event.course} اليوم الساعة ${event.startTime ?: "المحددة"}${if (!event.locationOrLink.isNullOrBlank()) " — القاعة: ${event.locationOrLink}" else ""}"
                        if (scheduleExactOrIdle(context, baseId * 10 + 3, millisMorning, title, body, CHANNEL_URGENT)) {
                            scheduledCount++
                        }
                    }
                }
            }
        }

        if (settings.morningDigestEnabled) {
            scheduleDailyDigest(context)
        } else {
            cancelDailyDigest(context)
        }
        return scheduledCount
    }

    fun scheduleDailyDigest(context: Context) {
        runCatching {
            val now = LocalDateTime.now()
            var target = LocalDateTime.of(now.toLocalDate(), LocalTime.of(7, 0))
            if (!target.isAfter(now)) target = target.plusDays(1)
            val millis = target.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            val intent = Intent(context, StudyAlarmReceiver::class.java).apply {
                action = ACTION_DAILY_DIGEST
            }
            val pi = PendingIntent.getBroadcast(
                context,
                DAILY_DIGEST_REQ_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            setAlarmSafe(am, millis, pi)
        }
    }

    fun cancelDailyDigest(context: Context) {
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                context,
                DAILY_DIGEST_REQ_CODE,
                Intent(context, StudyAlarmReceiver::class.java).setAction(ACTION_DAILY_DIGEST),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.cancel(pi)
        }
    }

    fun cancelEventAlarms(context: Context, event: StudyEvent) {
        runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val baseId = abs((event.id.ifBlank { "${event.channelId}_${event.messageId}" }).hashCode()) % 900000 + 1000
            listOf(baseId * 10 + 1, baseId * 10 + 2, baseId * 10 + 3).forEach { req ->
                val pi = PendingIntent.getBroadcast(
                    context,
                    req,
                    Intent(context, StudyAlarmReceiver::class.java).setAction(ACTION_EVENT_REMINDER),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.cancel(pi)
            }
        }
    }

    private fun scheduleExactOrIdle(
        context: Context,
        requestCode: Int,
        triggerMillis: Long,
        title: String,
        body: String,
        channelId: String
    ): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(context, StudyAlarmReceiver::class.java).apply {
                action = ACTION_EVENT_REMINDER
                putExtra("event_id", requestCode)
                putExtra("title", title)
                putExtra("body", body)
                putExtra("channel_id", channelId)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            setAlarmSafe(am, triggerMillis, pi)
            true
        }.getOrDefault(false)
    }

    private fun setAlarmSafe(am: AlarmManager, triggerMillis: Long, pi: PendingIntent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pi)
        }
    }
}
