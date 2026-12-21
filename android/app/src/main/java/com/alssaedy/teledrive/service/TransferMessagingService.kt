package com.alssaedy.teledrive.service

import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import com.alssaedy.teledrive.TeleDriveApp
import com.alssaedy.teledrive.data.EngineApiClient
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class TransferMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        val ready = runCatching { FirebaseApp.getApps(this).isNotEmpty() }.getOrDefault(false)
        if (ready && runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull() != null) {
            CoroutineScope(Dispatchers.IO).launch {
                EngineApiClient().registerFcmToken(token)
            }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title ?: message.data["title"] ?: "حالة النقل"
        val body = message.notification?.body ?: message.data["body"] ?: return

        val notification = NotificationCompat.Builder(this, TeleDriveApp.CHANNEL_TRANSFERS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()

        val manager = getSystemService(NotificationManager::class.java)
        manager.notify((System.currentTimeMillis() and 0xFFFFFF).toInt(), notification)
    }
}
