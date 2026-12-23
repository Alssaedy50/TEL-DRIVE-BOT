package com.alssaedy.teledrive.worker

import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.alssaedy.teledrive.TeleDriveApp
import com.alssaedy.teledrive.ui.ArabicText
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Handles direct phone downloads ("الهاتف") saved cleanly via MediaStore Downloads/ناقل
 * with real-time KB/MB + 0..100% progress reporting to JobsScreen.
 */
class LocalDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val notificationId: Int = (id.hashCode() and 0x7FFFFFFF).coerceAtLeast(1001)

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return failWith("رابط التحميل غير صالح.")
        val fileName = inputData.getString(KEY_FILE_NAME) ?: "media_${System.currentTimeMillis()}.mp4"
        val mimeType = inputData.getString(KEY_MIME_TYPE) ?: "application/octet-stream"
        val expectedBytes = inputData.getLong(KEY_TOTAL_BYTES, 0L)
        val authToken = inputData.getString(KEY_AUTH_TOKEN)
        val userAgent = inputData.getString(KEY_USER_AGENT)
            ?: "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        emitProgress(fileName, 0L, expectedBytes, 0L, 0)
        runCatching { setForeground(createForegroundInfo(fileName, 0, 0L, expectedBytes)) }

        var createdUri: Uri? = null
        val resolver = applicationContext.contentResolver

        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
                .get()
            if (!authToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $authToken")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("HTTP_${response.code}")
                }
                val body = response.body ?: throw IOException("EMPTY_BODY")
                val headerLen = body.contentLength()
                val total = if (headerLen > 0L) headerLen else expectedBytes

                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ناقل")
                        put(MediaStore.Downloads.IS_PENDING, 1)
                    }
                }

                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("CANNOT_CREATE_FILE")
                createdUri = uri

                val startTime = System.currentTimeMillis()
                var lastReportMs = 0L
                var lastNotifPct = -1
                var copied = 0L

                resolver.openOutputStream(uri)?.use { out ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (isStopped) {
                                throw IOException("CANCELLED_BY_USER")
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            copied += read

                            val now = System.currentTimeMillis()
                            val pct = if (total > 0L) {
                                ((copied * 100L) / total).toInt().coerceIn(0, 100)
                            } else {
                                0
                            }
                            if (now - lastReportMs >= 350L || pct >= 100) {
                                lastReportMs = now
                                val elapsedSec = ((now - startTime).coerceAtLeast(200L)) / 1000.0
                                val speed = (copied / elapsedSec).toLong()
                                emitProgress(fileName, copied, total, speed, pct)
                                if (pct != lastNotifPct && (pct % 3 == 0 || pct == 100)) {
                                    lastNotifPct = pct
                                    runCatching { setForeground(createForegroundInfo(fileName, pct, copied, total)) }
                                }
                            }
                        }
                        out.flush()
                    }
                } ?: throw IOException("CANNOT_OPEN_STREAM")

                val finalTotal = if (total > 0L) total else copied
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }

                emitProgress(fileName, copied, finalTotal, 0L, 100)
                Result.success(
                    Data.Builder()
                        .putString(KEY_FILE_NAME, fileName)
                        .putLong(KEY_PROG_BYTES, copied)
                        .putLong(KEY_PROG_TOTAL, finalTotal)
                        .putInt(KEY_PROG_PERCENT, 100)
                        .build()
                )
            }
        } catch (err: Exception) {
            createdUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            val msg = err.message.orEmpty()
            val friendly = when {
                msg.contains("CANCELLED_BY_USER") -> "تم إلغاء التحميل."
                msg.contains("HTTP_403") -> "رفض المصدر التحميل المباشر (403)، جرّب جودة أخرى."
                msg.contains("HTTP_404") -> "الملف غير موجود أو انتهت صلاحية الرابط."
                msg.contains("HTTP_401") -> "انتهت الجلسة، أعد المحاولة."
                else -> "تعذّر حفظ الملف على الهاتف، تحقق من الاتصال وحاول مجدداً."
            }
            failWith(friendly, fileName)
        }
    }

    private suspend fun emitProgress(
        fileName: String,
        bytes: Long,
        total: Long,
        speedBps: Long,
        percent: Int
    ) {
        setProgress(
            Data.Builder()
                .putString(KEY_FILE_NAME, fileName)
                .putLong(KEY_PROG_BYTES, bytes)
                .putLong(KEY_PROG_TOTAL, total)
                .putLong(KEY_PROG_SPEED, speedBps)
                .putInt(KEY_PROG_PERCENT, percent.coerceIn(0, 100))
                .build()
        )
    }

    private fun failWith(errorAr: String, fileName: String = ""): Result {
        return Result.failure(
            Data.Builder()
                .putString(KEY_FILE_NAME, fileName)
                .putString(KEY_ERROR, errorAr)
                .build()
        )
    }

    private fun createForegroundInfo(fileName: String, progress: Int, copied: Long, total: Long): ForegroundInfo {
        val sub = if (total > 0L) {
            "${ArabicText.formatBytes(copied)} / ${ArabicText.formatBytes(total)} ($progress%)"
        } else if (copied > 0L) {
            ArabicText.formatBytes(copied)
        } else {
            fileName
        }
        val notification = NotificationCompat.Builder(applicationContext, TeleDriveApp.CHANNEL_TRANSFERS)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(fileName)
            .setContentText(sub)
            .setProgress(100, progress, total <= 0L)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        const val TAG_LOCAL_DOWNLOAD = "naqel_local_dl"
        const val KEY_URL = "url"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_MIME_TYPE = "mime_type"
        const val KEY_AUTH_TOKEN = "auth_token"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_PROG_BYTES = "prog_bytes"
        const val KEY_PROG_TOTAL = "prog_total"
        const val KEY_PROG_SPEED = "prog_speed"
        const val KEY_PROG_PERCENT = "prog_percent"
        const val KEY_ERROR = "error_ar"
    }
}
