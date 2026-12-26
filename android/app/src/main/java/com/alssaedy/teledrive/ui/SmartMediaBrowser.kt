package com.alssaedy.teledrive.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.alssaedy.teledrive.ui.theme.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

data class DetectedMediaItem(
    val url: String,
    val title: String,
    val mimeType: String,
    val ext: String,
    val sizeBytes: Long = 0L,
    val referer: String = "",
    val cookies: String = "",
    val isAudio: Boolean = false
)

internal const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

private const val PREFS_BROWSER = "naqel_browser_state_v2"
private const val KEY_LAST_URL = "last_url"
private const val KEY_LAST_TITLE = "last_title"
private const val KEY_DESKTOP_MODE = "desktop_mode"
private const val KEY_DETECTED_JSON = "detected_json"

private val browserProbeClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

private data class QuickSite(
    val label: String,
    val subtitle: String,
    val url: String,
    val icon: ImageVector,
    val accent: Color
)

private val QUICK_SITES = listOf(
    QuickSite("Google Flow", "فيديوهاتك المصممة", "https://labs.google/fx/tools/flow", Icons.Rounded.AutoAwesome, Color(0xFF38BDF8)),
    QuickSite("فيسبوك", "فيديوهات وريلز", "https://m.facebook.com", Icons.Rounded.PlayCircle, Color(0xFF60A5FA)),
    QuickSite("إنستغرام", "ريلز ومنشورات", "https://www.instagram.com", Icons.Rounded.CameraAlt, Color(0xFFF472B6)),
    QuickSite("تيك توك", "مقاطع قصيرة", "https://www.tiktok.com", Icons.Rounded.MusicVideo, Color(0xFF2DD4BF)),
    QuickSite("يوتيوب", "فيديو وصوت", "https://m.youtube.com", Icons.Rounded.SmartDisplay, Color(0xFFF87171)),
    QuickSite("إكس (تويتر)", "فيديوهات ومنشورات", "https://x.com", Icons.Rounded.Tag, Color(0xFF94A3B8)),
    QuickSite("بحث جوجل", "ابحث في أي موقع", "https://www.google.com", Icons.Rounded.Search, Color(0xFF34D399))
)

// Fast ad & tracker host blocklist for ultra-fast browsing and data saving
private val BLOCKED_TRACKER_HOSTS = arrayOf(
    "doubleclick.net",
    "googlesyndication.com",
    "googleadservices.com",
    "adservice.google.",
    "google-analytics.com",
    "googletagmanager.com",
    "taboola.com",
    "outbrain.com",
    "scorecardresearch.com",
    "criteo.com",
    "pubmatic.com",
    "rubiconproject.com",
    "adnxs.com",
    "amazon-adsystem.com"
)

private fun isBlockedTracker(lowUrl: String): Boolean {
    for (host in BLOCKED_TRACKER_HOSTS) {
        if (lowUrl.contains(host)) return true
    }
    if (lowUrl.contains("facebook.com/tr") || lowUrl.contains("connect.facebook.net/signals")) return true
    return false
}

private fun emptyBlockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

private fun normalizeInputToUrl(raw: String): String {
    val t = raw.trim()
    if (t.isBlank()) return ""
    if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
    if (!t.contains(" ") && t.contains(".") && t.length >= 4) return "https://$t"
    return "https://www.google.com/search?q=${URLEncoder.encode(t, "UTF-8")}"
}

private fun looksLikeMediaOrFileUrl(url: String): Pair<String, String>? {
    val low = url.lowercase(Locale.US)
    if (!low.startsWith("http://") && !low.startsWith("https://")) return null
    if (low.contains(".js?") || low.endsWith(".js") || low.endsWith(".css") || low.contains(".css?")) return null
    if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp") ||
        low.endsWith(".svg") || low.endsWith(".ico") || low.endsWith(".woff2") || low.endsWith(".gif")) return null
    if (low.contains("favicon")) return null

    val path = runCatching { Uri.parse(url).path.orEmpty().lowercase(Locale.US) }.getOrDefault("")
    return when {
        path.endsWith(".mp4") || low.contains("mime=video%2fmp4") || low.contains("mime=video/mp4") -> "mp4" to "video/mp4"
        path.endsWith(".m4v") -> "mp4" to "video/mp4"
        path.endsWith(".webm") || low.contains("mime=video%2fwebm") -> "webm" to "video/webm"
        path.endsWith(".mov") -> "mov" to "video/quicktime"
        path.endsWith(".m3u8") -> "m3u8" to "application/vnd.apple.mpegurl"
        path.endsWith(".mp3") -> "mp3" to "audio/mpeg"
        path.endsWith(".m4a") || low.contains("mime=audio%2fmp4") -> "m4a" to "audio/mp4"
        path.endsWith(".ogg") || path.endsWith(".opus") -> "ogg" to "audio/ogg"
        path.endsWith(".wav") -> "wav" to "audio/wav"
        path.endsWith(".pdf") -> "pdf" to "application/pdf"
        path.endsWith(".zip") -> "zip" to "application/zip"
        path.endsWith(".apk") -> "apk" to "application/vnd.android.package-archive"
        path.endsWith(".rar") -> "rar" to "application/x-rar-compressed"
        // Google Flow / GCS signed video blobs
        low.contains("storage.googleapis.com") &&
            (low.contains("video") || low.contains("veo") || low.contains("flow") || low.contains(".mp4") || low.contains("signature=")) ->
            "mp4" to "video/mp4"
        // Facebook / Instagram / TikTok / X CDN video streams
        (low.contains("fbcdn.net") || low.contains("cdninstagram.com") || low.contains("tiktokcdn") || low.contains("video.twimg.com")) &&
            (low.contains(".mp4") || low.contains("video") || low.contains("bytestart=") || low.contains("efg=")) ->
            "mp4" to "video/mp4"
        else -> null
    }
}

private fun guessFileName(url: String, pageTitle: String, ext: String): String {
    val urlName = runCatching {
        val seg = Uri.parse(url).lastPathSegment.orEmpty()
        if (seg.contains('.') && seg.length in 5..80 && !seg.startsWith("videoplayback")) seg else ""
    }.getOrDefault("")
    val cleanPage = pageTitle
        .replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "")
        .trim()
        .take(55)
    return when {
        cleanPage.isNotBlank() && cleanPage != "المتصفح الذكي" -> "$cleanPage.$ext"
        urlName.isNotBlank() -> urlName
        else -> "media_${System.currentTimeMillis() % 100000}.$ext"
    }
}

private suspend fun probeMediaMeta(url: String, cookies: String, referer: String, ua: String): Pair<Long, String> =
    withContext(Dispatchers.IO) {
        runCatching {
            val b = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", ua)
            if (cookies.isNotBlank()) b.header("Cookie", cookies)
            if (referer.isNotBlank()) b.header("Referer", referer)
            browserProbeClient.newCall(b.build()).execute().use { res ->
                val len = res.header("Content-Length")?.toLongOrNull() ?: 0L
                val mime = res.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
                Pair(len, mime)
            }
        }.getOrDefault(Pair(0L, ""))
    }

private fun formatBrowserBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f ج.ب", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.1f م.ب", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f ك.ب", kb)
        else -> "$bytes ب"
    }
}

/**
 * Persistent, hardware-accelerated WebView controller that survives tab switches
 * and saves URL, cookies, desktop mode, and detected media across app restarts.
 */
class SmartBrowserStateHolder(appContext: Context) {
    private val context = appContext.applicationContext
    private val prefs = context.getSharedPreferences(PREFS_BROWSER, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var addressInput by mutableStateOf(prefs.getString(KEY_LAST_URL, "").orEmpty())
    var currentUrl by mutableStateOf(prefs.getString(KEY_LAST_URL, "").orEmpty())
    var currentTitle by mutableStateOf(prefs.getString(KEY_LAST_TITLE, "المتصفح الذكي").orEmpty())
    var loadProgress by mutableIntStateOf(0)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktopMode by mutableStateOf(prefs.getBoolean(KEY_DESKTOP_MODE, false))
    var detectedItems by mutableStateOf<List<DetectedMediaItem>>(loadSavedDetected())
    var showDetectedSheet by mutableStateOf(false)

    private val seenKeys = mutableSetOf<String>().apply {
        detectedItems.forEach { add(it.url.substringBefore("&bytestart=").substringBefore("&range=")) }
    }

    private var webView: WebView? = null
    private var initialLoadDone = false

    @SuppressLint("SetJavaScriptEnabled")
    fun obtainWebView(activityContext: Context): WebView {
        val existing = webView
        if (existing != null) {
            (existing.parent as? ViewGroup)?.removeView(existing)
            return existing
        }

        val wv = WebView(activityContext).apply {
            setBackgroundColor(AndroidColor.parseColor("#0B1120"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)

            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                cacheMode = WebSettings.LOAD_DEFAULT
                loadsImagesAutomatically = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                userAgentString = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
            }

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loadProgress = newProgress
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        currentTitle = title
                        prefs.edit().putString(KEY_LAST_TITLE, title).apply()
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank() && url != "about:blank") {
                        currentUrl = url
                        addressInput = url
                        prefs.edit().putString(KEY_LAST_URL, url).apply()
                    }
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    canGoBack = view?.canGoBack() == true
                    canGoForward = view?.canGoForward() == true
                    runCatching { CookieManager.getInstance().flush() }
                    scanPageDom()
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString().orEmpty()
                    if (reqUrl.isEmpty()) return super.shouldInterceptRequest(view, request)
                    val low = reqUrl.lowercase(Locale.US)
                    if (isBlockedTracker(low)) {
                        return emptyBlockedResponse()
                    }
                    val hit = looksLikeMediaOrFileUrl(reqUrl)
                    if (hit != null) {
                        view?.post { registerCandidate(reqUrl, hit.first, hit.second) }
                    }
                    return super.shouldInterceptRequest(view, request)
                }
            }

            setDownloadListener { dlUrl, _, contentDisposition, mimetype, contentLength ->
                val guessed = URLUtil.guessFileName(dlUrl, contentDisposition, mimetype)
                val ext = guessed.substringAfterLast('.', "mp4").lowercase(Locale.US)
                val mime = mimetype.orEmpty().ifBlank { "application/octet-stream" }
                post {
                    registerCandidate(
                        rawUrl = dlUrl,
                        extHint = ext,
                        mimeHint = mime,
                        sizeHint = contentLength.coerceAtLeast(0L),
                        explicitName = guessed
                    )
                    showDetectedSheet = true
                }
            }
        }

        webView = wv
        if (!initialLoadDone && currentUrl.startsWith("http")) {
            initialLoadDone = true
            wv.loadUrl(currentUrl)
        }
        return wv
    }

    fun navigate(rawInput: String) {
        val target = normalizeInputToUrl(rawInput)
        if (target.isBlank()) return
        currentUrl = target
        addressInput = target
        prefs.edit().putString(KEY_LAST_URL, target).apply()
        initialLoadDone = true
        webView?.loadUrl(target)
    }

    fun goHomeSpeedDial() {
        currentUrl = ""
        addressInput = ""
        currentTitle = "المتصفح الذكي"
        loadProgress = 0
        prefs.edit().remove(KEY_LAST_URL).putString(KEY_LAST_TITLE, "المتصفح الذكي").apply()
    }

    fun goBack(): Boolean {
        val wv = webView
        if (wv != null && currentUrl.isNotBlank() && wv.canGoBack()) {
            wv.goBack()
            return true
        }
        if (currentUrl.isNotBlank()) {
            goHomeSpeedDial()
            return true
        }
        return false
    }

    fun goForward() {
        webView?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload() {
        if (currentUrl.isNotBlank()) webView?.reload()
    }

    fun toggleDesktopMode() {
        desktopMode = !desktopMode
        prefs.edit().putBoolean(KEY_DESKTOP_MODE, desktopMode).apply()
        webView?.let { wv ->
            wv.settings.userAgentString = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
            if (currentUrl.isNotBlank()) wv.reload()
        }
    }

    fun clearDetected() {
        detectedItems = emptyList()
        seenKeys.clear()
        saveDetected(emptyList())
    }

    fun scanPageDom() {
        val wv = webView ?: return
        if (currentUrl.isBlank()) return
        val js = """
            (function(){
              var out = [];
              document.querySelectorAll('video, audio, source').forEach(function(el){
                var s = el.currentSrc || el.src || el.getAttribute('src');
                if (s && s.indexOf('http') === 0) out.push(s);
              });
              return out.join('\n');
            })();
        """.trimIndent()
        wv.evaluateJavascript(js) { raw ->
            val cleaned = raw?.trim()?.removeSurrounding("\"")
                ?.replace("\\n", "\n")
                ?.replace("\\/", "/")
                ?.replace("\\u0026", "&")
                .orEmpty()
            cleaned.lines().map { it.trim() }.filter { it.startsWith("http") }.forEach { foundUrl ->
                val hit = looksLikeMediaOrFileUrl(foundUrl) ?: ("mp4" to "video/mp4")
                registerCandidate(foundUrl, hit.first, hit.second)
            }
        }
    }

    fun registerCandidate(
        rawUrl: String,
        extHint: String,
        mimeHint: String,
        sizeHint: Long = 0L,
        explicitName: String = ""
    ) {
        val cleanKey = rawUrl.substringBefore("&bytestart=").substringBefore("&range=")
        if (!seenKeys.add(cleanKey)) return
        val cookies = runCatching { CookieManager.getInstance().getCookie(rawUrl).orEmpty() }.getOrDefault("")
        val referer = currentUrl
        val isAudio = mimeHint.startsWith("audio/") || extHint in setOf("mp3", "m4a", "ogg", "wav")
        val title = explicitName.ifBlank { guessFileName(rawUrl, currentTitle, extHint) }
        val item = DetectedMediaItem(
            url = rawUrl,
            title = title,
            mimeType = mimeHint,
            ext = extHint,
            sizeBytes = sizeHint,
            referer = referer,
            cookies = cookies,
            isAudio = isAudio
        )
        val updated = listOf(item) + detectedItems.take(39)
        detectedItems = updated
        saveDetected(updated)

        if (sizeHint <= 0L && extHint != "m3u8") {
            val ua = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
            scope.launch {
                val (probedLen, probedMime) = probeMediaMeta(rawUrl, cookies, referer, ua)
                if (probedLen > 0L || probedMime.isNotBlank()) {
                    if (probedLen in 1L..39_999L && (probedMime.startsWith("image/") || probedMime.startsWith("text/"))) {
                        val filtered = detectedItems.filterNot { it.url == rawUrl }
                        detectedItems = filtered
                        saveDetected(filtered)
                        return@launch
                    }
                    val patched = detectedItems.map { existing ->
                        if (existing.url == rawUrl) {
                            existing.copy(
                                sizeBytes = if (probedLen > 0L) probedLen else existing.sizeBytes,
                                mimeType = if (probedMime.isNotBlank() && !probedMime.contains("octet-stream")) probedMime else existing.mimeType
                            )
                        } else existing
                    }
                    detectedItems = patched
                    saveDetected(patched)
                }
            }
        }
    }

    fun persistOnPause() {
        runCatching { CookieManager.getInstance().flush() }
        prefs.edit()
            .putString(KEY_LAST_URL, currentUrl)
            .putString(KEY_LAST_TITLE, currentTitle)
            .putBoolean(KEY_DESKTOP_MODE, desktopMode)
            .apply()
        saveDetected(detectedItems)
    }

    fun destroyWebView() {
        persistOnPause()
        webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
    }

    private fun saveDetected(items: List<DetectedMediaItem>) {
        runCatching {
            val arr = JSONArray()
            items.take(25).forEach { item ->
                arr.put(
                    JSONObject()
                        .put("url", item.url)
                        .put("title", item.title)
                        .put("mime", item.mimeType)
                        .put("ext", item.ext)
                        .put("size", item.sizeBytes)
                        .put("ref", item.referer)
                        .put("audio", item.isAudio)
                )
            }
            prefs.edit().putString(KEY_DETECTED_JSON, arr.toString()).apply()
        }
    }

    private fun loadSavedDetected(): List<DetectedMediaItem> = runCatching {
        val raw = prefs.getString(KEY_DETECTED_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        val out = ArrayList<DetectedMediaItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("url")
            if (u.startsWith("http")) {
                out.add(
                    DetectedMediaItem(
                        url = u,
                        title = o.optString("title", "ملف وسائط"),
                        mimeType = o.optString("mime", "video/mp4"),
                        ext = o.optString("ext", "mp4"),
                        sizeBytes = o.optLong("size", 0L),
                        referer = o.optString("ref", ""),
                        cookies = runCatching { CookieManager.getInstance().getCookie(u).orEmpty() }.getOrDefault(""),
                        isAudio = o.optBoolean("audio", false)
                    )
                )
            }
        }
        out
    }.getOrDefault(emptyList())
}

@Composable
fun SmartBrowserScreen(
    controller: SmartBrowserStateHolder,
    onTransferDetected: (DetectedMediaItem, String) -> Unit
) {
    val ctx = LocalContext.current

    BackHandler(enabled = controller.showDetectedSheet || controller.currentUrl.isNotBlank()) {
        when {
            controller.showDetectedSheet -> controller.showDetectedSheet = false
            else -> controller.goBack()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
    ) {
        // Clean, compact, unclipped Top Browser Bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardDark)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                // Home Speed Dial button
                IconButton(
                    onClick = { controller.goHomeSpeedDial() },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = if (controller.currentUrl.isBlank()) BrandBlue else TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }

                // Unclipped Address / Search Field
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SurfaceDark,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (controller.addressInput.isEmpty()) {
                                    Text(
                                        "ابحث أو الصق رابط أي موقع...",
                                        fontSize = 12.5.sp,
                                        color = TextMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                BasicTextField(
                                    value = controller.addressInput,
                                    onValueChange = { controller.addressInput = it },
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        color = TextPrimary,
                                        fontSize = 13.sp
                                    ),
                                    cursorBrush = SolidColor(BrandBlue),
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(
                                        onGo = { controller.navigate(controller.addressInput) }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        if (controller.addressInput.isNotEmpty()) {
                            IconButton(
                                onClick = { controller.addressInput = "" },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(15.dp))
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().trim()
                                    if (clip.isNotBlank()) controller.navigate(clip)
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(15.dp))
                            }
                        }

                        IconButton(
                            onClick = { controller.navigate(controller.addressInput) },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(17.dp))
                        }
                    }
                }
            }

            // Secondary Nav + Quick Bar (only when browsing a page)
            if (controller.currentUrl.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(onClick = { controller.goBack() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { controller.goForward() }, enabled = controller.canGoForward, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = null, tint = if (controller.canGoForward) TextPrimary else TextMuted, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = { controller.reload() }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                    }
                    Surface(
                        shape = RoundedCornerShape(7.dp),
                        color = if (controller.desktopMode) AccentPillBg else SurfaceDark,
                        border = BorderStroke(1.dp, if (controller.desktopMode) AccentPillBorder else CardBorder),
                        modifier = Modifier.clickable { controller.toggleDesktopMode() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Rounded.DesktopWindows,
                                contentDescription = null,
                                tint = if (controller.desktopMode) BrandBlue else TextSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                "سطح المكتب",
                                fontSize = 10.5.sp,
                                color = if (controller.desktopMode) BrandBlue else TextSecondary
                            )
                        }
                    }
                    QUICK_SITES.take(5).forEach { site ->
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = SurfaceDark,
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.clickable { controller.navigate(site.url) }
                        ) {
                            Text(
                                site.label,
                                fontSize = 10.5.sp,
                                color = TextPrimary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            if (controller.loadProgress in 1..99 && controller.currentUrl.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                LinearProgressIndicator(
                    progress = { controller.loadProgress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = BrandBlue,
                    trackColor = CardBorder
                )
            }
        }

        // Main Browser Content Area (Instant Speed Dial OR Live Hardware-Accelerated WebView)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (controller.currentUrl.isBlank()) {
                // Ultra-fast instant Speed Dial Home
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Text(
                            "المتصفح الذكي الشامل",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "تصفح أي منصة أو ابحث في جوجل، وسيلتقط التطبيق الفيديوهات والملفات تلقائياً بحجمها الحقيقي مع حفظ جلسة الدخول.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    items(QUICK_SITES.chunked(2)) { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            pair.forEach { site ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = CardDark,
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { controller.navigate(site.url) }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(site.accent.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(site.icon, contentDescription = null, tint = site.accent, modifier = Modifier.size(19.dp))
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                site.label,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                site.subtitle,
                                                fontSize = 10.5.sp,
                                                color = TextMuted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }

                    item { Spacer(Modifier.height(64.dp)) }
                }
            } else {
                AndroidView(
                    factory = { viewCtx -> controller.obtainWebView(viewCtx) },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Always-visible Floating Detected Media Pill
            Surface(
                shape = CircleShape,
                color = if (controller.detectedItems.isNotEmpty()) BrandBlue else CardDark.copy(alpha = 0.94f),
                border = if (controller.detectedItems.isEmpty()) BorderStroke(1.dp, AccentPillBorder) else null,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp)
                    .clickable {
                        controller.scanPageDom()
                        controller.showDetectedSheet = true
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (controller.detectedItems.isNotEmpty()) Icons.Rounded.Download else Icons.Rounded.TravelExplore,
                        contentDescription = null,
                        tint = if (controller.detectedItems.isNotEmpty()) Color.Black else BrandBlue,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = if (controller.detectedItems.isNotEmpty())
                            "ملفات مكتشفة (${controller.detectedItems.size}) — عرض وتحميل"
                        else
                            "فحص الوسائط في هذه الصفحة",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (controller.detectedItems.isNotEmpty()) Color.Black else TextPrimary
                    )
                }
            }
        }
    }

    // Detected Media Sheet
    if (controller.showDetectedSheet) {
        AlertDialog(
            onDismissRequest = { controller.showDetectedSheet = false },
            containerColor = CardDark,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("الملفات المكتشفة (${controller.detectedItems.size})", style = MaterialTheme.typography.titleMedium)
                    if (controller.detectedItems.isNotEmpty()) {
                        TextButton(onClick = { controller.clearDetected() }) {
                            Text("مسح", color = StatusRed, fontSize = 12.sp)
                        }
                    }
                }
            },
            text = {
                if (controller.detectedItems.isEmpty()) {
                    Text(
                        "افتح أي موقع وشغّل الفيديو أو اضغط زر التنزيل ليظهر الملف هنا فوراً بحجمه الحقيقي، ثم أرسله إلى الهاتف أو درايف أو تليجرام.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(controller.detectedItems, key = { it.url }) { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SurfaceDark,
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            item.title,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = TextPrimary,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Surface(shape = RoundedCornerShape(5.dp), color = CardDark) {
                                            val sz = formatBrowserBytes(item.sizeBytes)
                                            Text(
                                                if (sz.isNotBlank()) "${item.ext.uppercase()} • $sz" else item.ext.uppercase(),
                                                fontSize = 10.sp,
                                                color = BrandBlue,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                onTransferDetected(item, "phone")
                                                controller.showDetectedSheet = false
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color.Black),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f).height(34.dp)
                                        ) {
                                            Text("الهاتف", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                onTransferDetected(item, "drive")
                                                controller.showDetectedSheet = false
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.5f)),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f).height(34.dp)
                                        ) {
                                            Text("درايف", fontSize = 11.sp, color = BrandBlue)
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                onTransferDetected(item, "telegram")
                                                controller.showDetectedSheet = false
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, StatusGreen.copy(alpha = 0.5f)),
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                                            modifier = Modifier.weight(1f).height(34.dp)
                                        ) {
                                            Text("تليجرام", fontSize = 11.sp, color = StatusGreen)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { controller.showDetectedSheet = false }) {
                    Text("إغلاق", color = TextSecondary)
                }
            }
        )
    }
}
