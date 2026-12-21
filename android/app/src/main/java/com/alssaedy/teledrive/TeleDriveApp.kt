package com.alssaedy.teledrive

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class TeleDriveApp : Application() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_TRANSFERS,
                getString(R.string.notification_channel_transfers),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "إشعارات اكتمال النقل والتنبيهات"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_TRANSFERS = "transfers_channel"
    }
}
