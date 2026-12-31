package com.alssaedy.teledrive.study

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class StudyAlarmStore(context: Context) {
    private val prefs = context.getSharedPreferences("naqel_study_alarms_v1", Context.MODE_PRIVATE)

    fun loadSettings(): StudyAlarmSettings {
        return StudyAlarmSettings(
            notificationsEnabled = prefs.getBoolean("notif_enabled", true),
            alertMinutesBefore = prefs.getInt("alert_minutes_before", 30).coerceIn(10, 120),
            eveningExamReminder = prefs.getBoolean("evening_exam_reminder", true),
            morningDigestEnabled = prefs.getBoolean("morning_digest_enabled", true)
        )
    }

    fun saveSettings(settings: StudyAlarmSettings) {
        prefs.edit()
            .putBoolean("notif_enabled", settings.notificationsEnabled)
            .putInt("alert_minutes_before", settings.alertMinutesBefore.coerceIn(10, 120))
            .putBoolean("evening_exam_reminder", settings.eveningExamReminder)
            .putBoolean("morning_digest_enabled", settings.morningDigestEnabled)
            .apply()
    }

    fun saveCachedEvents(events: List<StudyEvent>) {
        val arr = JSONArray()
        events.take(200).forEach { ev ->
            arr.put(
                JSONObject()
                    .put("id", ev.id)
                    .put("channelId", ev.channelId)
                    .put("channelTitle", ev.channelTitle)
                    .put("messageId", ev.messageId)
                    .put("eventType", ev.eventType)
                    .put("course", ev.course)
                    .put("title", ev.title)
                    .put("date", ev.date ?: JSONObject.NULL)
                    .put("startTime", ev.startTime ?: JSONObject.NULL)
                    .put("endTime", ev.endTime ?: JSONObject.NULL)
                    .put("locationOrLink", ev.locationOrLink ?: JSONObject.NULL)
                    .put("notes", ev.notes)
                    .put("rawText", ev.rawText)
                    .put("isUrgent", ev.isUrgent)
            )
        }
        prefs.edit().putString("cached_events_json", arr.toString()).apply()
    }

    fun loadCachedEvents(): List<StudyEvent> {
        val raw = prefs.getString("cached_events_json", null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        StudyEvent(
                            id = o.optString("id"),
                            channelId = o.optString("channelId"),
                            channelTitle = o.optString("channelTitle", "قناة دراسية"),
                            messageId = o.optLong("messageId", 0L),
                            eventType = o.optString("eventType", "announcement"),
                            course = o.optString("course", "عام"),
                            title = o.optString("title"),
                            date = o.optString("date").takeIf { it.isNotBlank() && it != "null" },
                            startTime = o.optString("startTime").takeIf { it.isNotBlank() && it != "null" },
                            endTime = o.optString("endTime").takeIf { it.isNotBlank() && it != "null" },
                            locationOrLink = o.optString("locationOrLink").takeIf { it.isNotBlank() && it != "null" },
                            notes = o.optString("notes"),
                            rawText = o.optString("rawText"),
                            isUrgent = o.optBoolean("isUrgent", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
