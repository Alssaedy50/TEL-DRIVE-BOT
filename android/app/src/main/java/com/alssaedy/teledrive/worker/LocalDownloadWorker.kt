package com.alssaedy.teledrive.worker

import android.content.ContentValues
import android.content.Context
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.alssaedy.teledrive.TeleDriveApp
import com.alssaedy.teledrive.data.EngineApiClient
import com.alssaedy.teledrive.ui.ArabicText
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

/**
 * Handles direct phone downloads ("الهاتف") saved cleanly via MediaStore Downloads/ناقل
 * with real-time KB/MB + 0..100% progress reporting to JobsScreen.
 * Supports both single-stream downloads and adaptive Video+Audio muxing via native MediaMuxer.
 */
class LocalDownloadWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    private val client = OkHttpClient.Builder()
        .dns(com.alssaedy.teledrive.data.NaqelDns)
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val notificationId: Int = (id.hashCode() and 0x7FFFFFFF).coerceAtLeast(1001)

    override suspend fun doWork(): Result {
        val url = inputData.getString(KEY_URL) ?: return failWith("رابط التحميل غير صالح.")
        val audioUrl = inputData.getString(KEY_AUDIO_URL)?.takeIf { it.isNotBlank() }
        val fallbackUrl = inputData.getString(KEY_FALLBACK_URL)?.takeIf { it.isNotBlank() }
        val fileName = inputData.getString(KEY_FILE_NAME) ?: "media_${System.currentTimeMillis()}.mp4"
        val mimeType = inputData.getString(KEY_MIME_TYPE) ?: "application/octet-stream"
        val expectedBytes = inputData.getLong(KEY_TOTAL_BYTES, 0L)
        val authToken = inputData.getString(KEY_AUTH_TOKEN)
        val cookie = inputData.getString(KEY_COOKIE)
        val referer = inputData.getString(KEY_REFERER)
        val userAgent = inputData.getString(KEY_USER_AGENT)
            ?: "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        emitProgress(fileName, 0L, expectedBytes, 0L, 0)
        runCatching { setForeground(createForegroundInfo(fileName, 0, 0L, expectedBytes)) }

        return if (audioUrl != null) {
            val res = downloadAndMuxVideoAudio(url, audioUrl, fileName, expectedBytes, userAgent)
            if (res is Result.Failure && !fallbackUrl.isNullOrBlank() && !isStopped) {
                downloadSingleStream(fallbackUrl, fileName, "video/mp4", expectedBytes, null, userAgent)
            } else {
                res
            }
        } else {
            val res = downloadSingleStream(url, fileName, mimeType, expectedBytes, authToken, userAgent, cookie, referer)
            if (res is Result.Failure && !fallbackUrl.isNullOrBlank() && !isStopped) {
                downloadSingleStream(fallbackUrl, fileName, mimeType, expectedBytes, null, userAgent, cookie, referer)
            } else {
                res
            }
        }
    }

    private suspend fun downloadAndMuxVideoAudio(
        videoUrl: String,
        audioUrl: String,
        fileName: String,
        expectedBytes: Long,
        userAgent: String
    ): Result {
        val partialDir = File(applicationContext.cacheDir, "naqel_partial").apply { mkdirs() }
        val videoTmp = File(partialDir, "${id}_v.mp4")
        val audioTmp = File(partialDir, "${id}_a.m4a")
        val muxedTmp = File(partialDir, "${id}_m.mp4")
        var createdUri: Uri? = null
        val resolver = applicationContext.contentResolver

        return try {
            val startTime = System.currentTimeMillis()
            // 1. Download video track (0% -> 72%)
            val vBytes = downloadUrlToFile(videoUrl, videoTmp, userAgent, fileName, expectedBytes, 0L, 0, 72, startTime)
            // 2. Download audio track (72% -> 92%)
            val aBytes = downloadUrlToFile(audioUrl, audioTmp, userAgent, fileName, maxOf(expectedBytes, vBytes + 200_000L), vBytes, 72, 92, startTime)

            emitProgress(fileName, vBytes + aBytes, vBytes + aBytes, 0L, 94)
            runCatching { setForeground(createForegroundInfo(fileName, 94, vBytes + aBytes, vBytes + aBytes)) }

            // 3. Mux video + audio using native Android MediaMuxer
            muxMp4Files(videoTmp, audioTmp, muxedTmp)

            emitProgress(fileName, muxedTmp.length(), muxedTmp.length(), 0L, 98)

            // 4. Save final MP4 into MediaStore Downloads/ناقل
            val finalFileName = if (fileName.endsWith(".mp4", ignoreCase = true)) fileName else "${fileName.substringBeforeLast('.')}.mp4"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, finalFileName)
                put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ناقل")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("CANNOT_CREATE_FILE")
            createdUri = uri

            val finalSize = muxedTmp.length()
            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(muxedTmp).use { input ->
                    input.copyTo(out, 64 * 1024)
                    out.flush()
                }
            } ?: throw IOException("CANNOT_OPEN_STREAM")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }

            runCatching { videoTmp.delete() }
            runCatching { audioTmp.delete() }
            runCatching { muxedTmp.delete() }
            emitProgress(finalFileName, finalSize, finalSize, 0L, 100)
            val autoPushed = enqueueFollowUpUpload(uri.toString(), finalFileName, "video/mp4", finalSize)
            Result.success(
                Data.Builder()
                    .putString(KEY_FILE_NAME, finalFileName)
                    .putString(KEY_SAVED_URI, uri.toString())
                    .putString(KEY_MIME_TYPE, "video/mp4")
                    .putLong(KEY_PROG_BYTES, finalSize)
                    .putLong(KEY_PROG_TOTAL, finalSize)
                    .putInt(KEY_PROG_PERCENT, 100)
                    .putString(KEY_CLEANUP_CLOUD_JOB_ID, inputData.getString(KEY_CLEANUP_CLOUD_JOB_ID).orEmpty())
                    .putString(KEY_AUTO_PUSH_DEST, inputData.getString(KEY_AUTO_PUSH_DEST).orEmpty())
                    .putBoolean(KEY_AUTO_PUSH_HANDLED, autoPushed)
                    .build()
            )
        } catch (err: Exception) {
            createdUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            if (isRetryableNetworkError(err) && runAttemptCount < MAX_RETRIES && !isStopped) {
                return Result.retry()
            }
            runCatching { videoTmp.delete() }
            runCatching { audioTmp.delete() }
            runCatching { muxedTmp.delete() }
            failWith(friendlyError(err), fileName)
        }
    }

    private suspend fun downloadUrlToFile(
        url: String,
        dest: File,
        userAgent: String,
        fileName: String,
        overallExpected: Long,
        baseCopied: Long,
        pctStart: Int,
        pctEnd: Int,
        startTime: Long
    ): Long {
        val existingBytes = if (dest.exists()) dest.length() else 0L
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .get()
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            // 416 means the partial file is already complete
            if (resp.code == 416 && existingBytes > 0L) {
                return existingBytes
            }
            if (!resp.isSuccessful) throw IOException("HTTP_${resp.code}")
            val body = resp.body ?: throw IOException("EMPTY_BODY")
            val isPartialResume = resp.code == 206 && existingBytes > 0L
            val resumeOffset = if (isPartialResume) existingBytes else 0L
            val remainingLen = body.contentLength()
            val streamTotal = if (remainingLen > 0L) resumeOffset + remainingLen else -1L
            var copied = resumeOffset
            var sessionCopied = 0L
            var lastReportMs = 0L
            var lastNotifPct = -1

            FileOutputStream(dest, isPartialResume).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (isStopped) throw IOException("CANCELLED_BY_USER")
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        copied += read
                        sessionCopied += read

                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 350L) {
                            lastReportMs = now
                            val frac = if (streamTotal > 0L) (copied.toDouble() / streamTotal.toDouble()).coerceIn(0.0, 1.0) else 0.5
                            val pct = (pctStart + ((pctEnd - pctStart) * frac)).toInt().coerceIn(pctStart, pctEnd)
                            val elapsedSec = ((now - startTime).coerceAtLeast(200L)) / 1000.0
                            val totalCopied = baseCopied + copied
                            val speed = (sessionCopied / elapsedSec).toLong()
                            val displayTotal = maxOf(overallExpected, totalCopied)
                            emitProgress(fileName, totalCopied, displayTotal, speed, pct)
                            if (pct != lastNotifPct && pct % 4 == 0) {
                                lastNotifPct = pct
                                runCatching { setForeground(createForegroundInfo(fileName, pct, totalCopied, displayTotal)) }
                            }
                        }
                    }
                    out.flush()
                }
            }
            return copied
        }
    }

    private fun muxMp4Files(videoFile: File, audioFile: File, outFile: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            var videoTrackSrc = -1
            var videoFormat: MediaFormat? = null
            for (i in 0 until videoExtractor.trackCount) {
                val fmt = videoExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) {
                    videoTrackSrc = i
                    videoFormat = fmt
                    break
                }
            }
            if (videoTrackSrc < 0 || videoFormat == null) throw IOException("NO_VIDEO_TRACK")

            var audioTrackSrc = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until audioExtractor.trackCount) {
                val fmt = audioExtractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackSrc = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackSrc < 0 || audioFormat == null) throw IOException("NO_AUDIO_TRACK")

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstVideoTrack = muxer.addTrack(videoFormat)
            val dstAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val maxBuf = maxOf(
                runCatching { videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0),
                runCatching { audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0),
                2 * 1024 * 1024
            )
            val buffer = ByteBuffer.allocate(maxBuf)
            val info = MediaCodec.BufferInfo()

            videoExtractor.selectTrack(videoTrackSrc)
            var lastVideoPts = -1L
            while (true) {
                if (isStopped) throw IOException("CANCELLED_BY_USER")
                buffer.clear()
                info.offset = 0
                info.size = videoExtractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                val rawPts = videoExtractor.sampleTime.coerceAtLeast(0L)
                val pts = if (rawPts < lastVideoPts) lastVideoPts else rawPts
                lastVideoPts = pts
                info.presentationTimeUs = pts
                info.flags = if ((videoExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                muxer.writeSampleData(dstVideoTrack, buffer, info)
                videoExtractor.advance()
            }

            audioExtractor.selectTrack(audioTrackSrc)
            var lastAudioPts = -1L
            while (true) {
                if (isStopped) throw IOException("CANCELLED_BY_USER")
                buffer.clear()
                info.offset = 0
                info.size = audioExtractor.readSampleData(buffer, 0)
                if (info.size < 0) break
                val rawPts = audioExtractor.sampleTime.coerceAtLeast(0L)
                val pts = if (rawPts < lastAudioPts) lastAudioPts else rawPts
                lastAudioPts = pts
                info.presentationTimeUs = pts
                info.flags = if ((audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                    MediaCodec.BUFFER_FLAG_KEY_FRAME
                } else 0
                muxer.writeSampleData(dstAudioTrack, buffer, info)
                audioExtractor.advance()
            }
        } finally {
            runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private suspend fun downloadSingleStream(
        url: String,
        fileName: String,
        mimeType: String,
        expectedBytes: Long,
        authToken: String?,
        userAgent: String,
        cookie: String? = null,
        referer: String? = null
    ): Result {
        var createdUri: Uri? = null
        val resolver = applicationContext.contentResolver

        return try {
            val partialDir = File(applicationContext.cacheDir, "naqel_partial").apply { mkdirs() }
            val partialFile = File(partialDir, "${id}.part")
            val existingBytes = if (partialFile.exists()) partialFile.length() else 0L

            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "*/*")
                .get()
            if (existingBytes > 0L) {
                reqBuilder.header("Range", "bytes=$existingBytes-")
            }
            if (!authToken.isNullOrBlank()) {
                reqBuilder.header("Authorization", "Bearer $authToken")
            }
            if (!cookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookie)
            }
            if (!referer.isNullOrBlank()) {
                reqBuilder.header("Referer", referer)
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (response.code == 416 && existingBytes > 0L) {
                    // Range already satisfied — file download is complete!
                } else if (!response.isSuccessful) {
                    throw IOException("HTTP_${response.code}")
                }
                val isResumed = response.code == 206 && existingBytes > 0L
                val startOffset = if (isResumed || response.code == 416) existingBytes else 0L
                val body = response.body
                val headerLen = body?.contentLength() ?: 0L
                val total = when {
                    response.code == 416 -> existingBytes
                    headerLen > 0L -> startOffset + headerLen
                    expectedBytes > 0L -> expectedBytes
                    else -> 0L
                }

                val startTime = System.currentTimeMillis()
                var lastReportMs = 0L
                var lastNotifPct = -1
                var copied = startOffset

                if (response.code != 416 && body != null) {
                    FileOutputStream(partialFile, isResumed).use { out ->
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
                                    val speed = ((copied - startOffset).coerceAtLeast(0L) / elapsedSec).toLong()
                                    emitProgress(fileName, copied, total, speed, pct)
                                    if (pct != lastNotifPct && (pct % 3 == 0 || pct == 100)) {
                                        lastNotifPct = pct
                                        runCatching { setForeground(createForegroundInfo(fileName, pct, copied, total)) }
                                    }
                                }
                            }
                            out.flush()
                        }
                    }
                }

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

                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(partialFile).use { input ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                    }
                } ?: throw IOException("CANNOT_OPEN_STREAM")

                val finalTotal = if (total > 0L) total else partialFile.length()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
                runCatching { partialFile.delete() }

                emitProgress(fileName, copied, finalTotal, 0L, 100)
                val autoPushed = enqueueFollowUpUpload(uri.toString(), fileName, mimeType, finalTotal)
                Result.success(
                    Data.Builder()
                        .putString(KEY_FILE_NAME, fileName)
                        .putString(KEY_SAVED_URI, uri.toString())
                        .putString(KEY_MIME_TYPE, mimeType)
                        .putLong(KEY_PROG_BYTES, copied)
                        .putLong(KEY_PROG_TOTAL, finalTotal)
                        .putInt(KEY_PROG_PERCENT, 100)
                        .putString(KEY_CLEANUP_CLOUD_JOB_ID, inputData.getString(KEY_CLEANUP_CLOUD_JOB_ID).orEmpty())
                        .putString(KEY_AUTO_PUSH_DEST, inputData.getString(KEY_AUTO_PUSH_DEST).orEmpty())
                        .putBoolean(KEY_AUTO_PUSH_HANDLED, autoPushed)
                        .build()
                )
            }
        } catch (err: Exception) {
            createdUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
            if (isRetryableNetworkError(err) && runAttemptCount < MAX_RETRIES && !isStopped) {
                return Result.retry()
            }
            failWith(friendlyError(err), fileName)
        }
    }

    private fun isRetryableNetworkError(err: Exception): Boolean {
        val msg = err.message.orEmpty()
        if (msg.contains("CANCELLED_BY_USER")) return false
        if (msg.contains("HTTP_403") || msg.contains("HTTP_404") || msg.contains("HTTP_401")) return false
        return err is UnknownHostException ||
            err is SocketTimeoutException ||
            err is ConnectException ||
            err is SSLException ||
            err is EOFException ||
            msg.contains("HTTP_429") ||
            msg.contains("HTTP_5") ||
            (err is IOException && !msg.contains("CANNOT_CREATE_FILE") && !msg.contains("CANNOT_OPEN_STREAM"))
    }

    private fun friendlyError(err: Exception): String {
        val msg = err.message.orEmpty()
        return when {
            msg.contains("CANCELLED_BY_USER") -> "تم إلغاء التحميل."
            msg.contains("HTTP_403") -> "رفض المصدر التحميل المباشر (403)، جرّب جودة أخرى."
            msg.contains("HTTP_404") -> "الملف غير موجود أو انتهت صلاحية الرابط."
            msg.contains("HTTP_401") -> "انتهت الجلسة، أعد المحاولة."
            else -> "تعذّر حفظ الملف على الهاتف (${err.javaClass.simpleName}: ${msg.take(45)})."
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

    private fun enqueueFollowUpUpload(
        savedUri: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long
    ): Boolean {
        val dest = inputData.getString(KEY_AUTO_PUSH_DEST).orEmpty()
        if (dest != "drive" && dest != "telegram") return false
        val folderId = inputData.getString(KEY_AUTO_PUSH_FOLDER_ID)
        val dataBuilder = Data.Builder()
            .putString(LocalUploadWorker.KEY_URI, savedUri)
            .putString(LocalUploadWorker.KEY_FILE_NAME, fileName)
            .putString(LocalUploadWorker.KEY_MIME_TYPE, mimeType)
            .putString(LocalUploadWorker.KEY_TARGET, dest)
            .putLong(LocalUploadWorker.KEY_TOTAL_BYTES, totalBytes)
        if (!folderId.isNullOrBlank()) {
            dataBuilder.putString(LocalUploadWorker.KEY_FOLDER_ID, folderId)
        }
        val req = OneTimeWorkRequestBuilder<LocalUploadWorker>()
            .addTag(LocalUploadWorker.TAG_LOCAL_UPLOAD)
            .addTag(TAG_LOCAL_DOWNLOAD)
            .addTag("naqel_target_$dest")
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
            .setInputData(dataBuilder.build())
            .build()
        val api = EngineApiClient(applicationContext)
        api.saveLocalJobMeta(req.id.toString(), fileName, System.currentTimeMillis())
        api.markAutoPushedJobId(id.toString())
        val uniqueKey = "naqel_up_${savedUri.hashCode()}_$dest"
        WorkManager.getInstance(applicationContext)
            .enqueueUniqueWork(uniqueKey, ExistingWorkPolicy.KEEP, req)
        return true
    }

    companion object {
        const val TAG_LOCAL_DOWNLOAD = "naqel_local_dl"
        private const val MAX_RETRIES = 8
        const val KEY_URL = "url"
        const val KEY_AUDIO_URL = "audio_url"
        const val KEY_FALLBACK_URL = "fallback_url"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_SAVED_URI = "saved_uri"
        const val KEY_MIME_TYPE = "mime_type"
        const val KEY_AUTH_TOKEN = "auth_token"
        const val KEY_COOKIE = "cookie"
        const val KEY_REFERER = "referer"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_CLEANUP_CLOUD_JOB_ID = "cleanup_cloud_job_id"
        const val KEY_AUTO_PUSH_DEST = "auto_push_dest"
        const val KEY_AUTO_PUSH_FOLDER_ID = "auto_push_folder_id"
        const val KEY_AUTO_PUSH_HANDLED = "auto_push_handled"
        const val KEY_PROG_BYTES = "prog_bytes"
        const val KEY_PROG_TOTAL = "prog_total"
        const val KEY_PROG_SPEED = "prog_speed"
        const val KEY_PROG_PERCENT = "prog_percent"
        const val KEY_ERROR = "error_ar"
    }
}
