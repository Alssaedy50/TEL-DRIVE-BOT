package com.alssaedy.teledrive

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.google.firebase.FirebaseApp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.google.firebase.FirebaseOptions

class TeleDriveApp : Application() {
    override fun onCreate() {
        super.onCreate()
        initFirebaseIfNeeded()
        createNotificationChannel()
        runCatching { PDFBoxResourceLoader.init(applicationContext) }
    }

    private fun initFirebaseIfNeeded() {
        runCatching {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.Builder()
                    .setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                    .setApplicationId(BuildConfig.FIREBASE_APP_ID)
                    .setApiKey(BuildConfig.FIREBASE_API_KEY)
                    .setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID)
                    .setStorageBucket(BuildConfig.FIREBASE_STORAGE_BUCKET)
                    .build()
                FirebaseApp.initializeApp(this, options)
            }
        }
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
