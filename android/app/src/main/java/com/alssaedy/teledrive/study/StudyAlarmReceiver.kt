package com.alssaedy.teledrive.study

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.LocalDate

class StudyAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == StudyNotificationHelper.ACTION_DAILY_DIGEST) {
            runCatching {
                val store = StudyAlarmStore(context)
                val settings = store.loadSettings()
                if (!settings.notificationsEnabled || !settings.morningDigestEnabled) return
                val today = LocalDate.now().toString()
                val horizon = LocalDate.now().plusDays(5).toString()
                val events = store.loadCachedEvents()
                val todayItems = events.filter { it.date == today }
                val urgentNear = events.filter {
                    it.isUrgent && (it.date == null || (it.date >= today && it.date <= horizon))
                }

                if (todayItems.isNotEmpty() || urgentNear.isNotEmpty()) {
                    val summary = buildString {
                        if (todayItems.isNotEmpty()) {
                            append("مواعيد اليوم (${todayItems.size}): ")
                            append(todayItems.take(3).joinToString(" • ") { it.title })
                        }
                        if (urgentNear.isNotEmpty()) {
                            if (isNotEmpty()) append("\n")
                            append("عاجل خلال 5 أيام (${urgentNear.size}): ")
                            append(urgentNear.take(3).joinToString(" • ") { "${it.title} (${it.date ?: "قريباً"})" })
                        }
                    }
                    StudyNotificationHelper.showNotification(
                        context = context,
                        id = 70910,
                        title = "☀️ ملخصك الدراسي اليومي — ناقل",
                        body = summary,
                        channelId = StudyNotificationHelper.CHANNEL_DIGEST
                    )
                }
                StudyNotificationHelper.scheduleDailyDigest(context)
            }
            return
        }

        val id = intent.getIntExtra("event_id", 2001)
        val title = intent.getStringExtra("title") ?: "موعد دراسي قريب"
        val body = intent.getStringExtra("body") ?: "افتح ناقل للاطلاع على تفاصيل المحاضرة"
        val channelId = intent.getStringExtra("channel_id") ?: StudyNotificationHelper.CHANNEL_LECTURE
        StudyNotificationHelper.showNotification(context, id, title, body, channelId)
    }
}
