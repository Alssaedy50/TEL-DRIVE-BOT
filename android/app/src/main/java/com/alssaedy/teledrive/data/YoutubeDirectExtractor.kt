package com.alssaedy.teledrive.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class ExtractedYoutubeStream(
    val title: String,
    val directUrl: String,
    val fileName: String,
    val mimeType: String,
    val estimatedBytes: Long,
    val userAgent: String,
    val audioUrl: String? = null,
    val fallbackUrl: String? = null
)

private class OkHttpNewPipeDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: NpRequest): NpResponse {
        val method = request.httpMethod()
        val url = request.url()
        val dataToSend = request.dataToSend()

        val body = when {
            dataToSend != null -> dataToSend.toRequestBody(null)
            method.equals("POST", ignoreCase = true) || method.equals("PUT", ignoreCase = true) ->
                ByteArray(0).toRequestBody(null)
            else -> null
        }

        val reqBuilder = Request.Builder()
            .method(method, body)
            .url(url)
            .header("User-Agent", USER_AGENT)

        for ((headerName, headerValues) in request.headers()) {
            reqBuilder.removeHeader(headerName)
            for (v in headerValues) {
                reqBuilder.addHeader(headerName, v)
            }
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.code == 429) {
                throw ReCaptchaException("reCaptcha Challenge requested", url)
            }
            val respBody = resp.body?.string()
            val latestUrl = resp.request.url.toString()
            return NpResponse(
                resp.code,
                resp.message,
                resp.headers.toMultimap(),
                respBody,
                latestUrl
            )
        }
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0"
    }
}

/**
 * On-device YouTube extractor powered by NewPipeExtractor (with InnerTube fallback) + Direct File inspector.
 * Runs directly on the user's phone using their residential IP for "الهاتف" downloads & real format inspection.
 */
class YoutubeDirectExtractor {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    init {
        ensureNewPipeInitialized(client)
    }

    fun extractVideoId(url: String): String? {
        val regex = Regex(
            "(?:youtube\\.com/watch\\?[^#]*v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([A-Za-z0-9_-]{11})"
        )
        return regex.find(url)?.groupValues?.getOrNull(1)
    }

    fun extractPlaylistId(url: String): String? {
        val low = url.lowercase()
        if (!low.contains("youtube.com") && !low.contains("youtu.be")) return null
        val listId = Regex("[?&]list=([A-Za-z0-9_-]{10,})").find(url)?.groupValues?.getOrNull(1) ?: return null
        // Skip auto-generated YouTube Radio mixes (RD...) when a single watch video is also specified
        val isPurePlaylist = low.contains("/playlist")
        if (!isPurePlaylist && listId.startsWith("RD")) return null
        return listId
    }

    suspend fun inspectPlaylist(url: String): MediaInspectResult? = withContext(Dispatchers.IO) {
        val listId = extractPlaylistId(url) ?: return@withContext null
        val playlistUrl = "https://www.youtube.com/playlist?list=$listId"
        runCatching {
            val extractor = ServiceList.YouTube.getPlaylistExtractor(playlistUrl)
            extractor.fetchPage()
            val title = extractor.name.orEmpty().trim().ifBlank { "قائمة تشغيل يوتيوب" }
            val uploader = runCatching { extractor.uploaderName.orEmpty().trim() }.getOrDefault("")
            val items = mutableListOf<PlaylistVideoItem>()
            val seen = mutableSetOf<String>()

            fun collect(list: List<StreamInfoItem>?) {
                list?.forEach { item ->
                    val itemUrl = item.url.orEmpty().trim()
                    if (itemUrl.isNotBlank() && seen.add(itemUrl) && items.size < 200) {
                        items.add(
                            PlaylistVideoItem(
                                url = itemUrl,
                                title = item.name.orEmpty().trim().ifBlank { "فيديو ${items.size + 1}" },
                                durationSec = item.duration.toInt().coerceAtLeast(0),
                                author = item.uploaderName.orEmpty().trim()
                            )
                        )
                    }
                }
            }

            var page = extractor.initialPage
            collect(page.items)
            var hops = 0
            while (page.hasNextPage() && items.size < 200 && hops < 4) {
                hops++
                val next = page.nextPage ?: break
                page = extractor.getPage(next)
                collect(page.items)
            }
            if (items.isEmpty()) return@runCatching null

            val totalDur = items.sumOf { it.durationSec }
            val formats = listOf(
                MediaFormatOption("best", "أفضل جودة", "best", "mp4", estimateMediaBytes(totalDur, "best"), false),
                MediaFormatOption("1080", "1080p", "1080", "mp4", estimateMediaBytes(totalDur, "1080"), false),
                MediaFormatOption("720", "720p", "720", "mp4", estimateMediaBytes(totalDur, "720"), false),
                MediaFormatOption("480", "480p", "480", "mp4", estimateMediaBytes(totalDur, "480"), false),
                MediaFormatOption("360", "360p", "360", "mp4", estimateMediaBytes(totalDur, "360"), false),
                MediaFormatOption("audio_mp3", "MP3 عالي", "audio_mp3", "mp3", estimateMediaBytes(totalDur, "audio_mp3"), true),
                MediaFormatOption("audio", "M4A أصلي", "audio", "m4a", estimateMediaBytes(totalDur, "audio"), true),
                MediaFormatOption("audio_low", "MP3 خفيف", "audio_low", "mp3", estimateMediaBytes(totalDur, "audio_low"), true)
            )
            MediaInspectResult(
                title = title,
                platformAr = "قائمة يوتيوب",
                durationSec = totalDur,
                formats = formats,
                author = uploader,
                isDirectFile = false,
                isPlaylist = true,
                playlistItems = items
            )
        }.getOrNull()
    }

    private fun parseHeightFromResolution(res: String?): Int {
        if (res.isNullOrBlank()) return 0
        val digits = Regex("(\\d{3,4})").find(res)?.groupValues?.getOrNull(1)
        return digits?.toIntOrNull() ?: 0
    }

    private fun bucketQuality(height: Int): String = when {
        height >= 1080 -> "1080"
        height >= 720 -> "720"
        height >= 480 -> "480"
        else -> "360"
    }

    private fun inspectWithNewPipe(url: String): MediaInspectResult? {
        return runCatching {
            val extractor = ServiceList.YouTube.getStreamExtractor(url)
            extractor.fetchPage()

            val title = extractor.name?.takeIf { it.isNotBlank() } ?: "فيديو من يوتيوب"
            val author = extractor.uploaderName?.takeIf { it.isNotBlank() } ?: ""
            val durationSec = extractor.length.coerceAtLeast(0L).toInt()

            val options = mutableListOf<MediaFormatOption>()
            val seenQualities = mutableSetOf<String>()

            // 1. Progressive muxed video+audio streams (direct single-file phone download)
            for (vs in extractor.videoStreams.orEmpty()) {
                val contentUrl = vs.content.orEmpty()
                if (!vs.isUrl || contentUrl.isBlank()) continue
                val h = parseHeightFromResolution(vs.resolution)
                val q = bucketQuality(h)
                if (seenQualities.add(q)) {
                    val est = vs.itagItem?.contentLength?.takeIf { it > 0L }
                        ?: ((vs.itagItem?.bitrate?.toLong() ?: 0L) * durationSec / 8L).coerceAtLeast(0L)
                    options.add(
                        MediaFormatOption(
                            id = "np_mux_$q",
                            labelAr = "فيديو ${if (h > 0) "${h}p" else "${q}p"}",
                            quality = q,
                            ext = vs.format?.suffix ?: "mp4",
                            estimatedBytes = est,
                            isAudioOnly = false
                        )
                    )
                }
            }

            // 2. Best audio-only stream
            val bestAudio = extractor.audioStreams.orEmpty()
                .filter { it.isUrl && !it.content.isNullOrBlank() }
                .sortedWith(
                    compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> {
                        (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true)
                    }.thenByDescending { it.averageBitrate }
                )
                .firstOrNull()

            val bestAudioBytes = if (bestAudio != null) {
                bestAudio.itagItem?.contentLength?.takeIf { it > 0L }
                    ?: ((bestAudio.averageBitrate.toLong() * 1000L * durationSec) / 8L).coerceAtLeast(0L)
            } else 0L

            // 3. Adaptive higher resolutions (for Cloud / Drive / Telegram)
            val adaptiveByQuality = linkedMapOf<String, Pair<Int, Long>>()
            for (vs in extractor.videoOnlyStreams.orEmpty()) {
                val h = parseHeightFromResolution(vs.resolution)
                if (h < 360) continue
                val q = bucketQuality(h)
                if (seenQualities.contains(q)) continue
                val vBytes = vs.itagItem?.contentLength?.takeIf { it > 0L }
                    ?: ((vs.itagItem?.bitrate?.toLong() ?: 0L) * durationSec / 8L).coerceAtLeast(0L)
                val est = if (vBytes > 0L) vBytes + bestAudioBytes else 0L
                val existing = adaptiveByQuality[q]
                if (existing == null || est > existing.second) {
                    adaptiveByQuality[q] = h to est
                }
            }
            for ((q, pair) in adaptiveByQuality) {
                if (seenQualities.add(q)) {
                    options.add(
                        MediaFormatOption(
                            id = "np_adapt_$q",
                            labelAr = "فيديو ${pair.first}p",
                            quality = q,
                            ext = "mp4",
                            estimatedBytes = pair.second,
                            isAudioOnly = false
                        )
                    )
                }
            }

            val qualityOrder = mapOf("1080" to 4, "720" to 3, "480" to 2, "360" to 1, "best" to 5)
            options.sortByDescending { qualityOrder[it.quality] ?: 0 }

            if (bestAudio != null) {
                val ext = bestAudio.format?.suffix?.takeIf { it.isNotBlank() } ?: "m4a"
                options.add(
                    MediaFormatOption(
                        id = "audio",
                        labelAr = "صوت فقط (${ext.uppercase()})",
                        quality = "audio",
                        ext = ext,
                        estimatedBytes = bestAudioBytes,
                        isAudioOnly = true
                    )
                )
            }

            if (options.isEmpty()) return@runCatching null

            MediaInspectResult(
                title = title,
                platformAr = "يوتيوب",
                durationSec = durationSec,
                formats = options,
                author = author,
                isDirectFile = false
            )
        }.getOrNull()
    }

    private fun extractDirectStreamWithNewPipe(url: String, quality: String): ExtractedYoutubeStream? {
        return runCatching {
            val videoId = extractVideoId(url) ?: "video"
            val extractor = ServiceList.YouTube.getStreamExtractor(url)
            extractor.fetchPage()

            val rawTitle = extractor.name?.takeIf { it.isNotBlank() } ?: "youtube_$videoId"
            val durationSec = extractor.length.coerceAtLeast(0L).toInt()
            val cleanTitle = rawTitle.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "").trim().take(70).ifBlank { "youtube_$videoId" }

            if (quality == "audio" || quality == "audio_mp3" || quality == "audio_low") {
                val bestAudio = extractor.audioStreams.orEmpty()
                    .filter { it.isUrl && !it.content.isNullOrBlank() }
                    .sortedWith(
                        compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> {
                            (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true)
                        }.thenByDescending { it.averageBitrate }
                    )
                    .firstOrNull()

                val audioCandidates = extractor.audioStreams.orEmpty()
                    .filter { it.isUrl && !it.content.isNullOrBlank() }
                    .sortedWith(
                        compareByDescending<org.schabi.newpipe.extractor.stream.AudioStream> {
                            (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true)
                        }.thenByDescending { it.averageBitrate }
                    )
                if (bestAudio != null) {
                    val ext = bestAudio.format?.suffix?.takeIf { it.isNotBlank() } ?: "m4a"
                    val mime = bestAudio.format?.mimeType?.takeIf { it.isNotBlank() } ?: "audio/mp4"
                    val est = bestAudio.itagItem?.contentLength?.takeIf { it > 0L }
                        ?: ((bestAudio.averageBitrate.toLong() * 1000L * durationSec) / 8L).coerceAtLeast(0L)
                    val altAudio = audioCandidates.firstOrNull { it.content != bestAudio.content }?.content
                        ?: extractor.videoStreams.orEmpty().firstOrNull { it.isUrl && !it.content.isNullOrBlank() }?.content
                    return@runCatching ExtractedYoutubeStream(
                        title = rawTitle,
                        directUrl = bestAudio.content,
                        fileName = "$cleanTitle.$ext",
                        mimeType = mime,
                        estimatedBytes = est,
                        userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                        fallbackUrl = altAudio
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

            val bestMp4Audio = extractor.audioStreams.orEmpty()
                .filter { it.isUrl && !it.content.isNullOrBlank() && (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true) }
                .maxByOrNull { it.averageBitrate }
                ?: extractor.audioStreams.orEmpty()
                    .filter { it.isUrl && !it.content.isNullOrBlank() }
                    .maxByOrNull { it.averageBitrate }

            // 1. Prefer adaptive MP4 (H.264/AVC) video + M4A audio for exact requested quality (works for Shorts & 720p/1080p!)
            val adaptiveMp4 = extractor.videoOnlyStreams.orEmpty()
                .filter {
                    it.isUrl && !it.content.isNullOrBlank() &&
                        (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true) &&
                        !(it.codec ?: "").startsWith("av01", ignoreCase = true)
                }
                .sortedByDescending { parseHeightFromResolution(it.resolution) }

            val adaptivePick = adaptiveMp4.firstOrNull { parseHeightFromResolution(it.resolution) <= maxHeight }
                ?: adaptiveMp4.firstOrNull()

            // 2. Also check progressive muxed MP4 stream (single file, no mux needed when it matches requested quality)
            val muxed = extractor.videoStreams.orEmpty()
                .filter { it.isUrl && !it.content.isNullOrBlank() && (it.format?.mimeType ?: "").contains("mp4", ignoreCase = true) }
                .sortedByDescending { parseHeightFromResolution(it.resolution) }
            val muxedPick = muxed.firstOrNull { parseHeightFromResolution(it.resolution) == maxHeight }
                ?: if (adaptivePick == null || bestMp4Audio == null) {
                    muxed.firstOrNull { parseHeightFromResolution(it.resolution) <= maxHeight } ?: muxed.firstOrNull()
                } else null

            if (muxedPick != null) {
                val est = muxedPick.itagItem?.contentLength?.takeIf { it > 0L }
                    ?: ((muxedPick.itagItem?.bitrate?.toLong() ?: 0L) * durationSec / 8L).coerceAtLeast(0L)
                return@runCatching ExtractedYoutubeStream(
                    title = rawTitle,
                    directUrl = muxedPick.content,
                    fileName = "$cleanTitle.mp4",
                    mimeType = "video/mp4",
                    estimatedBytes = est,
                    userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    audioUrl = null
                )
            }

            if (adaptivePick != null && bestMp4Audio != null) {
                val vEst = adaptivePick.itagItem?.contentLength?.takeIf { it > 0L }
                    ?: ((adaptivePick.itagItem?.bitrate?.toLong() ?: 0L) * durationSec / 8L).coerceAtLeast(0L)
                val aEst = bestMp4Audio.itagItem?.contentLength?.takeIf { it > 0L }
                    ?: ((bestMp4Audio.averageBitrate.toLong() * 1000L * durationSec) / 8L).coerceAtLeast(0L)
                val fallbackMuxed = muxed.firstOrNull()?.content
                return@runCatching ExtractedYoutubeStream(
                    title = rawTitle,
                    directUrl = adaptivePick.content,
                    fileName = "$cleanTitle.mp4",
                    mimeType = "video/mp4",
                    estimatedBytes = vEst + aEst,
                    userAgent = OkHttpNewPipeDownloader.USER_AGENT,
                    audioUrl = bestMp4Audio.content,
                    fallbackUrl = fallbackMuxed
                )
            }
            null
        }.getOrNull()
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

        // Primary: NewPipeExtractor (handles signature descrambling & modern YouTube clients)
        inspectWithNewPipe(url)?.let { return@withContext it }

        // Secondary fallback: direct InnerTube player JSON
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

        for (i in 0 until formatsArr.length()) {
            val f = formatsArr.optJSONObject(i) ?: continue
            val direct = f.optString("url")
            if (direct.isBlank()) continue
            val h = f.optInt("height", 0)
            val q = bucketQuality(h)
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

        val adaptiveByQuality = linkedMapOf<String, Pair<Int, Long>>()
        for (i in 0 until adaptiveArr.length()) {
            val f = adaptiveArr.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("video/mp4")) continue
            val h = f.optInt("height", 0)
            if (h < 360) continue
            val q = bucketQuality(h)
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

        val qualityOrder = mapOf("1080" to 4, "720" to 3, "480" to 2, "360" to 1, "best" to 5)
        options.sortByDescending { qualityOrder[it.quality] ?: 0 }

        if (bestAudioBitrate >= 0) {
            options.addAll(
                listOf(
                    MediaFormatOption("audio_mp3", "MP3 عالي", "audio_mp3", "mp3", if (bestAudioBytes > 0L) (bestAudioBytes * 3L) / 2L else 0L, true),
                    MediaFormatOption("audio", "M4A أصلي", "audio", "m4a", bestAudioBytes, true),
                    MediaFormatOption("audio_low", "MP3 خفيف", "audio_low", "mp3", if (bestAudioBytes > 0L) bestAudioBytes / 2L else 0L, true)
                )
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

        // Primary: NewPipeExtractor (descrambling + direct residential IP stream)
        extractDirectStreamWithNewPipe(url, quality)?.let { return@withContext it }

        // Secondary fallback: InnerTube
        val (player, matchedUa) = fetchPlayerJson(videoId) ?: return@withContext null
        val details = player.optJSONObject("videoDetails")
        val rawTitle = details?.optString("title")?.takeIf { it.isNotBlank() } ?: "youtube_$videoId"
        val durationSec = details?.optString("lengthSeconds")?.toIntOrNull() ?: 0
        val cleanTitle = rawTitle.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "").trim().take(70).ifBlank { "youtube_$videoId" }
        val sd = player.optJSONObject("streamingData") ?: return@withContext null

        if (quality == "audio" || quality == "audio_mp3" || quality == "audio_low") {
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

    companion object {
        @Volatile
        private var initialized = false

        private fun ensureNewPipeInitialized(client: OkHttpClient) {
            if (!initialized) {
                synchronized(this) {
                    if (!initialized) {
                        NewPipe.init(
                            OkHttpNewPipeDownloader(client),
                            Localization("ar", "YE"),
                            ContentCountry("YE")
                        )
                        initialized = true
                    }
                }
            }
        }
    }
}
