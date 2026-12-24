package com.alssaedy.teledrive.worker

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.alssaedy.teledrive.TeleDriveApp
import com.alssaedy.teledrive.data.ApiException
import com.alssaedy.teledrive.data.EngineApiClient
import com.alssaedy.teledrive.ui.ArabicText
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Resilient background worker for pushing local phone files to Google Drive or Telegram.
 * Survives leaving the app, screen lock, and temporary internet disconnects via WorkManager
 * NetworkType.CONNECTED constraints + foreground dataSync service + exponential retry.
 */
class LocalUploadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val api = EngineApiClient(context)
    private val notificationId: Int = (id.hashCode() and 0x7FFFFFFF).coerceAtLeast(2001)

    override suspend fun doWork(): Result {
        val uriStr = inputData.getString(KEY_URI)?.takeIf { it.isNotBlank() }
            ?: return failWith("رابط الملف المحلي غير متوفر.")
        val fileName = inputData.getString(KEY_FILE_NAME)?.takeIf { it.isNotBlank() } ?: "media"
        val mimeType = inputData.getString(KEY_MIME_TYPE) ?: "application/octet-stream"
        val target = inputData.getString(KEY_TARGET) ?: "drive"
        val folderId = inputData.getString(KEY_FOLDER_ID)?.takeIf { it.isNotBlank() }
        val totalBytes = inputData.getLong(KEY_TOTAL_BYTES, 0L)

        val destLabel = if (target == "telegram") "تليجرام" else "درايف"
        emitProgress(fileName, 0L, totalBytes, 0L, 1, target)
        runCatching { setForeground(createForegroundInfo(fileName, destLabel, 1)) }

        var lastNotifPct = -1
        var finalBytes = totalBytes
        val progressCb: (Long, Long, Long) -> Unit = { uploaded, total, speed ->
            val effectiveTotal = maxOf(total, totalBytes, uploaded)
            finalBytes = effectiveTotal
            val pct = if (effectiveTotal > 0L) ((uploaded * 100L) / effectiveTotal).toInt().coerceIn(1, 99) else 50
            setProgressAsync(
                Data.Builder()
                    .putString(LocalDownloadWorker.KEY_FILE_NAME, fileName)
                    .putString(KEY_TARGET, target)
                    .putLong(LocalDownloadWorker.KEY_PROG_BYTES, uploaded)
                    .putLong(LocalDownloadWorker.KEY_PROG_TOTAL, effectiveTotal)
                    .putLong(LocalDownloadWorker.KEY_PROG_SPEED, speed)
                    .putInt(LocalDownloadWorker.KEY_PROG_PERCENT, pct)
                    .build()
            )
            if (pct != lastNotifPct && pct % 4 == 0) {
                lastNotifPct = pct
                runCatching { setForegroundAsync(createForegroundInfo(fileName, destLabel, pct)) }
            }
        }

        return try {
            if (target == "telegram") {
                api.sendLocalUriToTelegram(applicationContext, uriStr, fileName, mimeType, progressCb)
                emitProgress(fileName, finalBytes, finalBytes, 0L, 100, target)
                Result.success(
                    Data.Builder()
                        .putString(KEY_FILE_NAME, fileName)
                        .putString(KEY_TARGET, target)
                        .putString(KEY_MIME_TYPE, mimeType)
                        .putLong(LocalDownloadWorker.KEY_PROG_BYTES, finalBytes)
                        .putLong(LocalDownloadWorker.KEY_PROG_TOTAL, finalBytes)
                        .putInt(LocalDownloadWorker.KEY_PROG_PERCENT, 100)
                        .build()
                )
            } else {
                val (_, folderName) = api.uploadLocalUriToDrive(
                    context = applicationContext,
                    uriStr = uriStr,
                    fileName = fileName,
                    mimeType = mimeType,
                    folderId = folderId,
                    onProgress = progressCb
                )
                emitProgress(fileName, finalBytes, finalBytes, 0L, 100, target)
                Result.success(
                    Data.Builder()
                        .putString(KEY_FILE_NAME, fileName)
                        .putString(KEY_TARGET, target)
                        .putString(KEY_FOLDER_NAME, folderName)
                        .putString(KEY_MIME_TYPE, mimeType)
                        .putLong(LocalDownloadWorker.KEY_PROG_BYTES, finalBytes)
                        .putLong(LocalDownloadWorker.KEY_PROG_TOTAL, finalBytes)
                        .putInt(LocalDownloadWorker.KEY_PROG_PERCENT, 100)
                        .build()
                )
            }
        } catch (err: Exception) {
            if (isRetryableNetworkError(err) && runAttemptCount < MAX_RETRIES && !isStopped) {
                emitProgress(fileName, 0L, totalBytes, 0L, 5, target)
                return Result.retry()
            }
            val msg = when (err) {
                is ApiException -> err.messageAr
                else -> "تعذّر الرفع إلى $destLabel (${err.javaClass.simpleName})."
            }
            failWith(msg, fileName, target)
        }
    }

    private fun isRetryableNetworkError(err: Exception): Boolean {
        return err is UnknownHostException ||
            err is SocketTimeoutException ||
            err is ConnectException ||
            err is SSLException ||
            err is EOFException ||
            err is IOException
    }

    private suspend fun emitProgress(
        fileName: String,
        bytes: Long,
        total: Long,
        speedBps: Long,
        percent: Int,
        target: String
    ) {
        setProgress(
            Data.Builder()
                .putString(LocalDownloadWorker.KEY_FILE_NAME, fileName)
                .putString(KEY_TARGET, target)
                .putLong(LocalDownloadWorker.KEY_PROG_BYTES, bytes)
                .putLong(LocalDownloadWorker.KEY_PROG_TOTAL, total)
                .putLong(LocalDownloadWorker.KEY_PROG_SPEED, speedBps)
                .putInt(LocalDownloadWorker.KEY_PROG_PERCENT, percent.coerceIn(0, 100))
                .build()
        )
    }

    private fun failWith(errorAr: String, fileName: String = "", target: String = "drive"): Result {
        return Result.failure(
            Data.Builder()
                .putString(LocalDownloadWorker.KEY_FILE_NAME, fileName)
                .putString(KEY_TARGET, target)
                .putString(LocalDownloadWorker.KEY_ERROR, errorAr)
                .build()
        )
    }

    private fun createForegroundInfo(fileName: String, destLabel: String, progress: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, TeleDriveApp.CHANNEL_TRANSFERS)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("جارٍ الرفع إلى $destLabel")
            .setContentText(fileName)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, progress, progress == 0)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val TAG_LOCAL_UPLOAD = "naqel_local_upload"
        const val KEY_URI = "upload_uri"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_MIME_TYPE = "mime_type"
        const val KEY_TARGET = "upload_target"
        const val KEY_FOLDER_ID = "folder_id"
        const val KEY_FOLDER_NAME = "folder_name"
        const val KEY_TOTAL_BYTES = "total_bytes"
        private const val MAX_RETRIES = 8
    }
}
