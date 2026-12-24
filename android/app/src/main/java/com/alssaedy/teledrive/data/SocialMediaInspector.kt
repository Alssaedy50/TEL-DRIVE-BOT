package com.alssaedy.teledrive.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * On-device social media inspector (runs from the user's residential IP,
 * avoiding datacenter login walls on Facebook/Instagram/TikTok) to extract
 * exact stream Content-Length and duration for accurate file sizes.
 */
object SocialMediaInspector {

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(18, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    fun isFacebookUrl(url: String): Boolean {
        val low = url.lowercase()
        return low.contains("facebook.com") || low.contains("fb.watch") || low.contains("fb.com")
    }

    suspend fun inspectFacebook(url: String): MediaInspectResult? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
                .header("Accept-Language", "ar,en-US;q=0.9,en;q=0.8")
                .header("Sec-Fetch-Dest", "document")
                .header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none")
                .header("Sec-Fetch-User", "?1")
                .header("Upgrade-Insecure-Requests", "1")
                .build()

            val html = client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext null
                val body = res.body ?: return@withContext null
                val stream = body.byteStream()
                val out = StringBuilder()
                val buf = ByteArray(16384)
                var totalRead = 0
                val maxRead = 1_500_000
                while (totalRead < maxRead) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    out.append(String(buf, 0, n, Charsets.UTF_8))
                    totalRead += n
                }
                out.toString()
            }

            if (html.length < 500) return@withContext null

            val rawTitle = extractMeta(html, "og:title")
                ?: extractMeta(html, "twitter:title")
                ?: Regex("<title[^>]*>([^<]+)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)
                ?: ""
            val title = cleanFacebookTitle(decodeHtml(rawTitle)).ifBlank { "فيديو من فيسبوك" }.take(120)

            var durationSec = 0
            Regex("\"(?:playable_duration_in_ms|duration_in_ms)\"\\s*:\\s*(\\d+)", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { ms ->
                    if (ms > 0L) durationSec = (ms / 1000L).toInt().coerceAtLeast(1)
                }
            if (durationSec <= 0) {
                Regex("\"(?:length_in_second|video_duration)\"\\s*:\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { sec ->
                        if (sec > 0.0 && sec < 86400.0) durationSec = sec.toInt().coerceAtLeast(1)
                    }
            }

            val hdUrl = extractJsonUrl(html, listOf("browser_native_hd_url", "playable_url_quality_hd", "hd_src_no_ratelimit", "hd_src"))
            val sdUrl = extractJsonUrl(html, listOf("browser_native_sd_url", "playable_url", "sd_src_no_ratelimit", "sd_src"))
            val ogVideo = extractMeta(html, "og:video:secure_url")
                ?: extractMeta(html, "og:video:url")
                ?: extractMeta(html, "og:video")

            val hdBytes = (hdUrl ?: ogVideo)?.let { probeContentLength(it) } ?: 0L
            val sdBytes = sdUrl?.let { probeContentLength(it) } ?: 0L
            val bestBytes = if (hdBytes > 0L) hdBytes else sdBytes

            // If neither exact size nor duration was found, let server fallback handle it
            if (bestBytes <= 0L && durationSec <= 0) return@withContext null

            fun estVideo(quality: String): Long {
                return when {
                    quality == "best" || quality == "1080" ->
                        if (bestBytes > 0L) bestBytes else estimateMediaBytes(durationSec, quality)
                    quality == "720" ->
                        when {
                            sdBytes > 0L && hdBytes > 0L -> ((hdBytes + sdBytes) / 2L)
                            bestBytes > 0L -> (bestBytes * 0.62).roundToLong()
                            else -> estimateMediaBytes(durationSec, "720")
                        }
                    quality == "480" ->
                        when {
                            sdBytes > 0L -> sdBytes
                            bestBytes > 0L -> (bestBytes * 0.36).roundToLong()
                            else -> estimateMediaBytes(durationSec, "480")
                        }
                    else -> estimateMediaBytes(durationSec, quality)
                }
            }

            fun estAudio(quality: String): Long {
                if (durationSec > 0) return estimateMediaBytes(durationSec, quality)
                val ratio = when (quality) {
                    "audio_mp3" -> 0.10
                    "audio" -> 0.07
                    else -> 0.04
                }
                return (bestBytes * ratio).roundToLong().coerceAtLeast(64_000L)
            }

            val formats = listOf(
                MediaFormatOption("best", "أفضل جودة", "best", "mp4", estVideo("best"), false),
                MediaFormatOption("1080", "1080p", "1080", "mp4", estVideo("1080"), false),
                MediaFormatOption("720", "720p", "720", "mp4", estVideo("720"), false),
                MediaFormatOption("480", "480p", "480", "mp4", estVideo("480"), false),
                MediaFormatOption("audio_mp3", "MP3 عالي", "audio_mp3", "mp3", estAudio("audio_mp3"), true),
                MediaFormatOption("audio", "M4A أصلي", "audio", "m4a", estAudio("audio"), true),
                MediaFormatOption("audio_low", "MP3 خفيف", "audio_low", "mp3", estAudio("audio_low"), true)
            )

            MediaInspectResult(
                title = title,
                platformAr = "فيسبوك",
                durationSec = durationSec,
                formats = formats,
                author = "فيسبوك",
                isDirectFile = false
            )
        }.getOrNull()
    }

    private fun extractMeta(html: String, property: String): String? {
        val r1 = Regex(
            "<meta[^>]+(?:property|name)=[\"']${Regex.escape(property)}[\"'][^>]+content=[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        )
        r1.find(html)?.groupValues?.getOrNull(1)?.let { return decodeHtml(it) }
        val r2 = Regex(
            "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']${Regex.escape(property)}[\"']",
            RegexOption.IGNORE_CASE
        )
        return r2.find(html)?.groupValues?.getOrNull(1)?.let { decodeHtml(it) }
    }

    private fun extractJsonUrl(html: String, keys: List<String>): String? {
        for (k in keys) {
            val m = Regex("\"$k\"\\s*:\\s*\"(https?:\\\\?/\\\\?/[^\"]+)\"", RegexOption.IGNORE_CASE).find(html)
            if (m != null) {
                val raw = m.groupValues[1]
                    .replace("\\u0025", "%")
                    .replace("\\u0026", "&")
                    .replace("\\/", "/")
                if (raw.startsWith("http://") || raw.startsWith("https://")) return raw
            }
        }
        return null
    }

    private fun probeContentLength(mediaUrl: String): Long {
        return runCatching {
            val req = Request.Builder()
                .url(mediaUrl)
                .head()
                .header("User-Agent", DESKTOP_UA)
                .build()
            client.newCall(req).execute().use { res ->
                val len = res.header("Content-Length")?.toLongOrNull() ?: 0L
                if (len > 30_000L) len else 0L
            }
        }.getOrDefault(0L)
    }

    private fun decodeHtml(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
                runCatching { String(Character.toChars(m.groupValues[1].toInt(16))) }.getOrDefault("")
            }
            .replace(Regex("&#(\\d+);")) { m ->
                runCatching { String(Character.toChars(m.groupValues[1].toInt())) }.getOrDefault("")
            }
            .trim()
    }

    private fun cleanFacebookTitle(raw: String): String {
        var s = raw.trim()
        s = s.replace(Regex("^[^|]{0,90}(?:مشاهدة|مشاهدات|تفاعلاً|تفاعلات|views?|reactions?|likes?)[^|]{0,60}\\|\\s*", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("\\s*\\|\\s*Facebook\\s*$", RegexOption.IGNORE_CASE), "")
        return s.trim()
    }
}
