package com.alssaedy.teledrive.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class ExtractedYoutubeStream(
    val title: String,
    val directUrl: String,
    val fileName: String,
    val mimeType: String,
    val estimatedBytes: Long,
    val userAgent: String
)

/**
 * Zero-dependency YouTube InnerTube + Direct File inspector/extractor running on the user's phone
 * using their residential IP (bypasses datacenter blocks for "الهاتف" downloads & real format inspection).
 */
class YoutubeDirectExtractor {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun extractVideoId(url: String): String? {
        val regex = Regex(
            "(?:youtube\\.com/watch\\?[^#]*v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([A-Za-z0-9_-]{11})"
        )
        return regex.find(url)?.groupValues?.getOrNull(1)
    }

    private fun fetchPlayerJson(videoId: String): Pair<JSONObject, String>? {
        val clients = listOf(
            Triple(
                "ANDROID_VR",
                "1.60.19",
                "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ),
            Triple(
                "IOS",
                "19.45.4",
                "com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X;)"
            ),
            Triple(
                "ANDROID",
                "19.44.38",
                "com.google.android.youtube/19.44.38 (Linux; U; Android 14) gzip"
            )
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
                    if (hasFormats) obj to userAgent else null
                }
            }.getOrNull()
            if (result != null) return result
        }
        return null
    }

    private fun estimateBytes(obj: JSONObject, durationSec: Int): Long {
        val len = obj.optString("contentLength").toLongOrNull() ?: 0L
        if (len > 0L) return len
        val bitrate = obj.optLong("averageBitrate", 0L).takeIf { it > 0L }
            ?: obj.optLong("bitrate", 0L)
        if (bitrate > 0L && durationSec > 0) {
            return (bitrate * durationSec.toLong()) / 8L
        }
        return 0L
    }

    suspend fun inspectDirectFile(url: String): MediaInspectResult? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
                .head()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val ctype = (resp.header("Content-Type") ?: "").lowercase()
                if (ctype.contains("text/html")) return@use null
                val contentLength = resp.header("Content-Length")?.toLongOrNull() ?: 0L
                val pathPart = url.substringBefore("?").substringAfterLast("/")
                val decoded = runCatching { URLDecoder.decode(pathPart, "UTF-8") }.getOrDefault(pathPart)
                val fileName = decoded.ifBlank { "ملف مباشر" }
                val ext = fileName.substringAfterLast(".", "").lowercase().takeIf { it.length in 2..5 } ?: "bin"
                val host = url.substringAfter("://").substringBefore("/")
                MediaInspectResult(
                    title = fileName,
                    platformAr = "رابط مباشر",
                    durationSec = 0,
                    author = host,
                    isDirectFile = true,
                    formats = listOf(
                        MediaFormatOption(
                            id = "direct",
                            labelAr = "ملف مباشر (${ext.uppercase()})",
                            quality = "best",
                            ext = ext,
                            estimatedBytes = contentLength,
                            isAudioOnly = ctype.startsWith("audio/")
                        )
                    )
                )
            }
        }.getOrNull()
    }

    suspend fun inspect(url: String): MediaInspectResult? = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(url) ?: return@withContext null
        val (player, _) = fetchPlayerJson(videoId) ?: return@withContext null
        val details = player.optJSONObject("videoDetails")
        val title = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "فيديو من يوتيوب"
        val author = details?.optString("author")?.takeIf { it.isNotBlank() } ?: ""
        val durationSec = details?.optString("lengthSeconds")?.toIntOrNull() ?: 0
        val sd = player.optJSONObject("streamingData") ?: return@withContext null

        val formatsArr = sd.optJSONArray("formats") ?: JSONArray()
        val adaptiveArr = sd.optJSONArray("adaptiveFormats") ?: JSONArray()

        val options = mutableListOf<MediaFormatOption>()
        val seenQualities = mutableSetOf<String>()

        // 1. Progressive muxed video+audio formats (directly downloadable to phone!)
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
                        labelAr = "فيديو ${if (h > 0) "${h}p" else "${q}p"}",
                        quality = q,
                        ext = "mp4",
                        estimatedBytes = estimateBytes(f, durationSec),
                        isAudioOnly = false
                    )
                )
            }
        }

        // 2. Real audio-only M4A stream size from adaptiveFormats
        var bestAudioBytes = 0L
        var bestAudioBitrate = -1
        for (i in 0 until adaptiveArr.length()) {
            val f = adaptiveArr.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (mime.startsWith("audio/mp4") && f.optString("url").isNotBlank()) {
                val br = f.optInt("bitrate", 0)
                if (br > bestAudioBitrate) {
                    bestAudioBitrate = br
                    bestAudioBytes = estimateBytes(f, durationSec)
                }
            }
        }

        // 3. Also show adaptive higher resolutions (e.g. 1080p / 720p / 480p) with real combined size (video + audio)
        val adaptiveByQuality = linkedMapOf<String, Pair<Int, Long>>()
        for (i in 0 until adaptiveArr.length()) {
            val f = adaptiveArr.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("video/mp4")) continue
            val h = f.optInt("height", 0)
            if (h <= 0) continue
            val q = when {
                h >= 1080 -> "1080"
                h >= 720 -> "720"
                h >= 480 -> "480"
                h >= 360 -> "360"
                else -> continue
            }
            if (seenQualities.contains(q)) continue
            val est = estimateBytes(f, durationSec) + bestAudioBytes
            val existing = adaptiveByQuality[q]
            if (existing == null || est > existing.second) {
                adaptiveByQuality[q] = h to est
            }
        }
        for ((q, pair) in adaptiveByQuality) {
            if (seenQualities.add(q)) {
                options.add(
                    MediaFormatOption(
                        id = "adaptive_$q",
                        labelAr = "فيديو ${pair.first}p",
                        quality = q,
                        ext = "mp4",
                        estimatedBytes = pair.second,
                        isAudioOnly = false
                    )
                )
            }
        }

        // Sort video formats descending by resolution
        val qualityOrder = mapOf("1080" to 4, "720" to 3, "480" to 2, "360" to 1, "best" to 5)
        options.sortByDescending { qualityOrder[it.quality] ?: 0 }

        if (bestAudioBitrate >= 0) {
            options.add(
                MediaFormatOption("audio", "صوت فقط (M4A)", "audio", "m4a", bestAudioBytes, true)
            )
        }

        if (options.isEmpty()) return@withContext null

        MediaInspectResult(
            title = title,
            platformAr = "يوتيوب",
            durationSec = durationSec,
            formats = options,
            author = author,
            isDirectFile = false
        )
    }

    suspend fun extractDirectStream(url: String, quality: String): ExtractedYoutubeStream? = withContext(Dispatchers.IO) {
        val videoId = extractVideoId(url) ?: return@withContext null
        val (player, matchedUa) = fetchPlayerJson(videoId) ?: return@withContext null
        val details = player.optJSONObject("videoDetails")
        val rawTitle = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "youtube_$videoId"
        val durationSec = details?.optString("lengthSeconds")?.toIntOrNull() ?: 0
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
                        bestBytes = estimateBytes(f, durationSec)
                    }
                }
            }
            if (bestUrl.isNotBlank()) {
                return@withContext ExtractedYoutubeStream(
                    title = rawTitle,
                    directUrl = bestUrl,
                    fileName = "$cleanTitle.m4a",
                    mimeType = "audio/mp4",
                    estimatedBytes = bestBytes,
                    userAgent = matchedUa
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
            val bytes = estimateBytes(f, durationSec)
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
                estimatedBytes = pick.third,
                userAgent = matchedUa
            )
        }
        null
    }
}
