package com.alssaedy.teledrive.worker

import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.alssaedy.teledrive.R
import com.alssaedy.teledrive.TeleDriveApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

class UpdateDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val url = inputData.getString(KEY_URL).orEmpty().trim()
        val fileName = inputData.getString(KEY_FILE_NAME).orEmpty().ifBlank { "Naqel-update.apk" }
        val format = inputData.getString(KEY_FORMAT).orEmpty().ifBlank { "apk" }
        val versionTag = inputData.getString(KEY_VERSION).orEmpty()
        val expectedBytes = inputData.getLong(KEY_EXPECTED_BYTES, 0L)

        if (url.isBlank()) return@withContext Result.failure()

        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val updatesDir = File(
            applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
            "updates"
        ).apply { mkdirs() }

        val finalFile = File(updatesDir, fileName)
        val partFile = File(updatesDir, "$fileName.part")

        var existingBytes = if (partFile.exists()) partFile.length() else 0L
        val notifId = 88421

        try {
            setForeground(buildForegroundInfo(notifId, fileName, 0, existingBytes, expectedBytes))
        } catch (_: Exception) {
        }

        // If final file already exists and matches expected size, finish immediately
        if (finalFile.exists() && expectedBytes > 0L && finalFile.length() == expectedBytes) {
            savePrefsState(
                prefs = prefs,
                status = "completed",
                url = url,
                fileName = fileName,
                format = format,
                versionTag = versionTag,
                downloaded = expectedBytes,
                total = expectedBytes,
                speedBps = 0L,
                savedPath = finalFile.absolutePath,
                errorAr = null
            )
            return@withContext Result.success(
                workDataOf(
                    KEY_SAVED_PATH to finalFile.absolutePath,
                    KEY_FILE_NAME to fileName,
                    KEY_FORMAT to format
                )
            )
        }

        try {
            savePrefsState(
                prefs = prefs,
                status = "downloading",
                url = url,
                fileName = fileName,
                format = format,
                versionTag = versionTag,
                downloaded = existingBytes,
                total = expectedBytes,
                speedBps = 0L,
                savedPath = "",
                errorAr = null
            )

            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", "Naqel-Android-Updater/1.0")
                .header("Accept", "application/octet-stream, */*")

            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }

            client.newCall(reqBuilder.build()).execute().use { res ->
                if (res.code == 416 && partFile.exists() && expectedBytes > 0L && existingBytes >= expectedBytes) {
                    // Already fully downloaded in .part
                    if (finalFile.exists()) finalFile.delete()
                    partFile.renameTo(finalFile)
                    copyToPublicDownloads(finalFile, fileName, format)
                    savePrefsState(
                        prefs, "completed", url, fileName, format, versionTag,
                        finalFile.length(), finalFile.length(), 0L, finalFile.absolutePath, null
                    )
                    return@withContext Result.success(
                        workDataOf(KEY_SAVED_PATH to finalFile.absolutePath, KEY_FILE_NAME to fileName, KEY_FORMAT to format)
                    )
                }

                if (!res.isSuccessful && res.code != 206) {
                    throw java.io.IOException("HTTP ${res.code}")
                }

                val isPartial = res.code == 206
                if (!isPartial && existingBytes > 0L) {
                    // Server ignored Range header; restart cleanly from 0
                    existingBytes = 0L
                }

                val body = res.body ?: throw java.io.IOException("Empty response body")
                val bodyLen = body.contentLength().coerceAtLeast(0L)
                val totalBytes = when {
                    isPartial && bodyLen > 0L -> existingBytes + bodyLen
                    !isPartial && bodyLen > 0L -> bodyLen
                    expectedBytes > 0L -> expectedBytes
                    else -> 0L
                }

                var downloaded = existingBytes
                var lastEmitAt = 0L
                var lastBytesAtEmit = downloaded
                val buffer = ByteArray(32 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(partFile, isPartial).use { output ->
                        while (true) {
                            if (isStopped) {
                                output.flush()
                                val currentStatus = prefs.getString("dl_status", "paused") ?: "paused"
                                if (currentStatus != "cancelled") {
                                    savePrefsState(
                                        prefs, "paused", url, fileName, format, versionTag,
                                        downloaded, totalBytes, 0L, "", null
                                    )
                                }
                                return@withContext Result.failure()
                            }
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitAt >= 650L) {
                                val dtSec = ((now - lastEmitAt).coerceAtLeast(1L)) / 1000.0
                                val speed = if (lastEmitAt > 0L) {
                                    ((downloaded - lastBytesAtEmit) / dtSec).toLong().coerceAtLeast(0L)
                                } else 0L
                                lastEmitAt = now
                                lastBytesAtEmit = downloaded

                                val pct = if (totalBytes > 0L) {
                                    ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else 0

                                savePrefsState(
                                    prefs, "downloading", url, fileName, format, versionTag,
                                    downloaded, totalBytes, speed, "", null
                                )
                                setProgress(
                                    workDataOf(
                                        KEY_BYTES_DOWNLOADED to downloaded,
                                        KEY_TOTAL_BYTES to totalBytes,
                                        KEY_SPEED_BPS to speed,
                                        KEY_PERCENT to pct,
                                        KEY_FILE_NAME to fileName,
                                        KEY_FORMAT to format
                                    )
                                )
                                try {
                                    setForeground(buildForegroundInfo(notifId, fileName, pct, downloaded, totalBytes))
                                } catch (_: Exception) {
                                }
                            }
                        }
                        output.flush()
                    }
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }
                val finalSize = finalFile.length()
                copyToPublicDownloads(finalFile, fileName, format)

                savePrefsState(
                    prefs = prefs,
                    status = "completed",
                    url = url,
                    fileName = fileName,
                    format = format,
                    versionTag = versionTag,
                    downloaded = finalSize,
                    total = finalSize,
                    speedBps = 0L,
                    savedPath = finalFile.absolutePath,
                    errorAr = null
                )

                return@withContext Result.success(
                    workDataOf(
                        KEY_SAVED_PATH to finalFile.absolutePath,
                        KEY_FILE_NAME to fileName,
                        KEY_FORMAT to format,
                        KEY_BYTES_DOWNLOADED to finalSize,
                        KEY_TOTAL_BYTES to finalSize
                    )
                )
            }
        } catch (e: Exception) {
            if (isStopped) {
                return@withContext Result.failure()
            }
            val savedSoFar = if (partFile.exists()) partFile.length() else existingBytes
            savePrefsState(
                prefs = prefs,
                status = "interrupted",
                url = url,
                fileName = fileName,
                format = format,
                versionTag = versionTag,
                downloaded = savedSoFar,
                total = expectedBytes,
                speedBps = 0L,
                savedPath = "",
                errorAr = "توقف الاتصال مؤقتاً — سيكمل التحميل تلقائياً عند عودة الإنترنت أو اضغط استئناف."
            )
            return@withContext Result.retry()
        }
    }

    private fun copyToPublicDownloads(source: File, fileName: String, format: String) {
        runCatching {
            val mime = if (format == "zip") "application/zip" else "application/vnd.android.package-archive"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = applicationContext.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ناقل")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { inp -> inp.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "ناقل"
                ).apply { mkdirs() }
                source.copyTo(File(dir, fileName), overwrite = true)
            }
        }
    }

    private fun buildForegroundInfo(
        notifId: Int,
        fileName: String,
        percent: Int,
        downloaded: Long,
        total: Long
    ): ForegroundInfo {
        val text = if (total > 0L) {
            "$fileName • $percent%"
        } else {
            "جاري تحميل $fileName..."
        }
        val notif = NotificationCompat.Builder(applicationContext, TeleDriveApp.CHANNEL_TRANSFERS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("تحميل تحديث ناقل")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, percent, total <= 0L)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(notifId, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notifId, notif)
        }
    }

    private fun savePrefsState(
        prefs: android.content.SharedPreferences,
        status: String,
        url: String,
        fileName: String,
        format: String,
        versionTag: String,
        downloaded: Long,
        total: Long,
        speedBps: Long,
        savedPath: String,
        errorAr: String?
    ) {
        prefs.edit()
            .putString("dl_status", status)
            .putString("dl_url", url)
            .putString("dl_file_name", fileName)
            .putString("dl_format", format)
            .putString("dl_version", versionTag)
            .putLong("dl_bytes", downloaded)
            .putLong("dl_total", total)
            .putLong("dl_speed", speedBps)
            .putString("dl_saved_path", savedPath)
            .putString("dl_error", errorAr ?: "")
            .apply()
    }

    companion object {
        const val UNIQUE_WORK_NAME = "naqel_app_update_download"
        const val PREFS_NAME = "naqel_update_prefs"
        const val KEY_URL = "url"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_FORMAT = "format"
        const val KEY_VERSION = "version"
        const val KEY_EXPECTED_BYTES = "expected_bytes"
        const val KEY_BYTES_DOWNLOADED = "bytes_downloaded"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_SPEED_BPS = "speed_bps"
        const val KEY_PERCENT = "percent"
        const val KEY_SAVED_PATH = "saved_path"
    }
}
