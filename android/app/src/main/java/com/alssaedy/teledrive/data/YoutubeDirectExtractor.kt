package com.alssaedy.teledrive.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ExtractedYoutubeStream(
    val title: String,
    val directUrl: String,
    val fileName: String,
    val mimeType: String,
    val estimatedBytes: Long
)

/**
 * Lightweight zero-dependency YouTube InnerTube extractor running directly on the user's phone
 * using their clean residential IP (bypasses datacenter bot blocks for "الهاتف" downloads).
 */
class YoutubeDirectExtractor {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun extractVideoId(url: String): String? {
        val regex = Regex(
            "(?:youtube\\.com/watch\\?[^#]*v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([A-Za-z0-9_-]{11})"
        )
        return regex.find(url)?.groupValues?.getOrNull(1)
    }

    private fun fetchPlayerJson(videoId: String): JSONObject? {
        val clients = listOf(
            Triple("ANDROID_VR", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"),
            Triple("IOS", "19.29.1", "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)"),
            Triple("ANDROID", "19.29.37", "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip")
        )
        for ((clientName, clientVersion, userAgent) in clients) {
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", clientName)
                        put("clientVersion", clientVersion)
                        put("hl", "ar")
                        put("gl", "YE")
                        if (clientName.startsWith("ANDROID")) {
                            put("androidSdkVersion", 32)
                        }
                    })
                })
            }
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .header("User-Agent", userAgent)
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            val result = runCatching {
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val raw = resp.body?.string().orEmpty()
                    if (raw.isBlank()) return@use null
                    val obj = JSONObject(raw)
                    val sd = obj.optJSONObject("streamingData")
                    val hasFormats = (sd?.optJSONArray("formats")?.length() ?: 0) > 0 ||
                        (sd?.optJSONArray("adaptiveFormats")?.length() ?: 0) > 0
                    if (hasFormats) obj else null
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    suspend fun inspect(url: String): MediaInspectResult? = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(url) ?: return@withContext null
        val player = fetchPlayerJson(videoId) ?: return@withContext null
        val details = player.optJSONObject("videoDetails")
        val title = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "فيديو من يوتيوب"
        val durationSec = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
        val sd = player.optJSONObject("streamingData") ?: return@withContext null

        val formatsArr = sd.optJSONArray("formats") ?: JSONArray()
        val adaptiveArr = sd.optJSONArray("adaptiveFormats") ?: JSONArray()

        val options = mutableListOf<MediaFormatOption>()
        val seenQualities = mutableSetOf<String>()

        for (i in 0 until formatsArr.length()) {
            val f = formatsArr.optJSONObject(i) ?: continue
            val direct = f.optString("url")
            if (direct.isBlank()) continue
            val h = f.optInt("height", 0)
            val q = when {
                h >= 1080 -> "1080"
                h >= 720 -> "720"
                h >= 480 -> "480"
                else -> "360"
            }
            if (seenQualities.add(q)) {
                options.add(
                    MediaFormatOption(
                        id = f.optInt("itag", 18).toString(),
                        labelAr = "فيديو ${if (h > 0) "${h}p" else q}",
                        quality = q,
                        ext = "mp4",
                        estimatedBytes = f.optString("contentLength").toLongOrNull() ?: 0L,
                        isAudioOnly = false
                    )
                )
            }
        }

        if (options.isEmpty()) {
            options.add(
                MediaFormatOption("best", "أفضل جودة متاحة", "best", "mp4", 0L, false)
            )
        }

        var bestAudioBytes = 0L
        for (i in 0 until adaptiveArr.length()) {
            val f = adaptiveArr.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (mime.startsWith("audio/mp4") && f.optString("url").isNotBlank()) {
                val len = f.optString("contentLength").toLongOrNull() ?: 0L
                if (len > bestAudioBytes) bestAudioBytes = len
            }
        }
        options.add(
            MediaFormatOption("audio", "صوت فقط (M4A)", "audio", "m4a", bestAudioBytes, true)
        )

        MediaInspectResult(
            title = title,
            platformAr = "يوتيوب",
            durationSec = durationSec,
            formats = options
        )
    }

    suspend fun extractDirectStream(url: String, quality: String): ExtractedYoutubeStream? = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(url) ?: return@withContext null
        val player = fetchPlayerJson(videoId) ?: return@withContext null
        val details = player.optJSONObject("videoDetails")
        val rawTitle = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "youtube_$videoId"
        val cleanTitle = rawTitle.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "").trim().take(70).ifBlank { "youtube_$videoId" }
        val sd = player.optJSONObject("streamingData") ?: return@withContext null

        if (quality == "audio") {
            val adaptiveArr = sd.optJSONArray("adaptiveFormats") ?: JSONArray()
            var bestUrl = ""
            var bestBitrate = -1
            var bestBytes = 0L
            for (i in 0 until adaptiveArr.length()) {
                val f = adaptiveArr.optJSONObject(i) ?: continue
                val mime = f.optString("mimeType")
                val u = f.optString("url")
                if (u.isNotBlank() && mime.startsWith("audio/mp4")) {
                    val br = f.optInt("bitrate", 0)
                    if (br > bestBitrate) {
                        bestBitrate = br
                        bestUrl = u
                        bestBytes = f.optString("contentLength").toLongOrNull() ?: 0L
                    }
                }
            }
            if (bestUrl.isNotBlank()) {
                return@withContext ExtractedYoutubeStream(
                    title = rawTitle,
                    directUrl = bestUrl,
                    fileName = "$cleanTitle.m4a",
                    mimeType = "audio/mp4",
                    estimatedBytes = bestBytes
                )
            }
        }

        val maxHeight = when (quality) {
            "best", "1080" -> 1080
            "720" -> 720
            "480" -> 480
            "360" -> 360
            else -> 720
        }

        val formatsArr = sd.optJSONArray("formats") ?: JSONArray()
        val candidates = mutableListOf<Triple<Int, String, Long>>()
        for (i in 0 until formatsArr.length()) {
            val f = formatsArr.optJSONObject(i) ?: continue
            val u = f.optString("url")
            if (u.isBlank()) continue
            val h = f.optInt("height", 360)
            val bytes = f.optString("contentLength").toLongOrNull() ?: 0L
            candidates.add(Triple(h, u, bytes))
        }
        val sorted = candidates.sortedByDescending { it.first }
        val pick = sorted.firstOrNull { it.first <= maxHeight } ?: sorted.firstOrNull()
        if (pick != null) {
            return@withContext ExtractedYoutubeStream(
                title = rawTitle,
                directUrl = pick.second,
                fileName = "$cleanTitle.mp4",
                mimeType = "video/mp4",
                estimatedBytes = pick.third
            )
        }
        null
    }
}
