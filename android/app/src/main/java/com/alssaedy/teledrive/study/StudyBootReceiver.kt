package com.alssaedy.teledrive.study

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class StudyBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == "android.intent.action.QUICKBOOT_POWERON") {
            runCatching {
                val store = StudyAlarmStore(context)
                val settings = store.loadSettings()
                val events = store.loadCachedEvents()
                StudyNotificationHelper.ensureChannels(context)
                StudyNotificationHelper.scheduleAllAlarms(context, events, settings)
            }
        }
    }
}
