package com.alssaedy.teledrive.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.alssaedy.teledrive.data.NaqelLocalProxy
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.verticalScroll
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
import java.util.UUID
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

data class BrowserBookmark(
    val url: String,
    val title: String
)

data class BrowserTabSummary(
    val id: String,
    val url: String,
    val title: String
)

internal const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private const val DESKTOP_CHROME_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

private const val PREFS_BROWSER = "naqel_browser_state_v2"
private const val KEY_LAST_URL = "last_url"
private const val KEY_LAST_TITLE = "last_title"
private const val KEY_DESKTOP_MODE = "desktop_mode"
private const val KEY_SMART_BYPASS = "smart_bypass_enabled"
private const val KEY_PROXY_MODE = "proxy_mode"
private const val KEY_PROXY_HOST = "proxy_host"
private const val KEY_PROXY_PORT = "proxy_port"
private const val KEY_PROXY_USER = "proxy_user"
private const val KEY_PROXY_PASS = "proxy_pass"
private const val KEY_PAGE_ZOOM = "page_zoom_percent"
private const val KEY_DATA_SAVER = "data_saver_enabled"
private const val KEY_DETECTED_JSON = "detected_json"
private const val KEY_TABS_JSON = "tabs_json"
private const val KEY_ACTIVE_TAB_ID = "active_tab_id"
private const val KEY_BOOKMARKS_JSON = "bookmarks_json"
private const val MAX_TABS = 8

private val browserProbeClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .dns(com.alssaedy.teledrive.data.NaqelDns)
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
    QuickSite("Google Flow", "فيديوهاتك المصممة", "https://flow.google.com/", Icons.Rounded.AutoAwesome, Color(0xFF38BDF8)),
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
    "amazon-adsystem.com",
    "hotjar.com",
    "sentry.io",
    "mixpanel.com",
    "amplitude.com",
    "segment.io",
    "branch.io",
    "appsflyer.com",
    "adjust.com",
    "mon.tiktokv.com",
    "log.tiktokv.com",
    "analytics.tiktok.com",
    "pixel.facebook.com",
    "graph.facebook.com/logging"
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
    if (low.startsWith("blob:")) return "mp4" to "video/mp4"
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
        cleanPage.isNotBlank() && cleanPage != "المتصفح الذكي" && cleanPage != "تبويب جديد" -> "$cleanPage.$ext"
        urlName.isNotBlank() -> urlName
        else -> "media_${System.currentTimeMillis() % 100000}.$ext"
    }
}

private suspend fun probeMediaMeta(url: String, cookies: String, referer: String, ua: String): Pair<Long, String> =
    withContext(Dispatchers.IO) {
        if (url.startsWith("blob:", true)) return@withContext Pair(0L, "video/mp4")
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

private fun hostOf(url: String): String =
    runCatching { Uri.parse(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")

/**
 * Persistent, hardware-accelerated multi-tab WebView controller with Bookmarks,
 * ad/tracker blocking, and JavaScript blob: capture bridge for Google Flow & SPAs.
 */
class SmartBrowserStateHolder(appContext: Context) {
    private val context = appContext.applicationContext
    private val prefs = context.getSharedPreferences(PREFS_BROWSER, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private class TabRecord(
        val id: String,
        var url: String,
        var title: String,
        var webView: WebView? = null,
        var loadedOnce: Boolean = false
    )

    private val tabRecords = mutableListOf<TabRecord>()
    var activeTabId by mutableStateOf("")
    var tabs by mutableStateOf<List<BrowserTabSummary>>(emptyList())

    var addressInput by mutableStateOf("")
    var currentUrl by mutableStateOf("")
    var currentTitle by mutableStateOf("تبويب جديد")
    var loadProgress by mutableIntStateOf(0)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var desktopMode by mutableStateOf(prefs.getBoolean(KEY_DESKTOP_MODE, false))
    var smartBypassEnabled by mutableStateOf(prefs.getBoolean(KEY_SMART_BYPASS, true))
    var proxyMode by mutableStateOf(prefs.getString(KEY_PROXY_MODE, "direct").orEmpty().ifBlank { "direct" })
    var proxyHost by mutableStateOf(prefs.getString(KEY_PROXY_HOST, "").orEmpty())
    var proxyPort by mutableStateOf(prefs.getString(KEY_PROXY_PORT, "").orEmpty())
    var proxyUser by mutableStateOf(prefs.getString(KEY_PROXY_USER, "").orEmpty())
    var proxyPass by mutableStateOf(prefs.getString(KEY_PROXY_PASS, "").orEmpty())
    var showProxyDialog by mutableStateOf(false)
    var pageZoom by mutableIntStateOf(prefs.getInt(KEY_PAGE_ZOOM, 100).coerceIn(50, 150))
    var dataSaverEnabled by mutableStateOf(prefs.getBoolean(KEY_DATA_SAVER, true))

    var detectedItems by mutableStateOf<List<DetectedMediaItem>>(loadSavedDetected())
    var bookmarks by mutableStateOf<List<BrowserBookmark>>(loadSavedBookmarks())
    var showDetectedSheet by mutableStateOf(false)
    var showTabsSheet by mutableStateOf(false)
    var isCapturingBlob by mutableStateOf(false)
    var activeDirectImageUrl by mutableStateOf("")
    var longPressedImage by mutableStateOf<DetectedMediaItem?>(null)
    var longPressedImageUpgraded by mutableStateOf(false)
    var resolvingImage by mutableStateOf(false)
    var pageError by mutableStateOf<Pair<String, String>?>(null)

    var onBlobFileSavedCallback: ((savedUri: String, fileName: String, mimeType: String, sizeBytes: Long, destination: String) -> Unit)? = null
    var onStatusMessageCallback: ((String) -> Unit)? = null

    private val seenKeys = mutableSetOf<String>().apply {
        detectedItems.forEach { add(it.url.substringBefore("&bytestart=").substringBefore("&range=")) }
    }

    init {
        restoreSavedTabs()
        applyProxyState()
    }

    fun isCustomProxyActive(): Boolean =
        smartBypassEnabled && proxyMode in setOf("http", "socks5") && proxyHost.isNotBlank() && (proxyPort.toIntOrNull() ?: 0) in 1..65535

    fun proxyBadgeLabel(): String = when {
        !smartBypassEnabled -> "عبور ذكي"
        isCustomProxyActive() -> "وكيل ${proxyMode.uppercase(Locale.US)}"
        else -> "عبور ذكي"
    }

    fun applyProxyState(onApplied: (() -> Unit)? = null) {
        val invoked = java.util.concurrent.atomic.AtomicBoolean(false)
        val done = {
            if (invoked.compareAndSet(false, true)) {
                onApplied?.invoke()
            }
        }
        runCatching {
            NaqelLocalProxy.configureUpstream(
                mode = proxyMode,
                host = proxyHost,
                port = proxyPort.toIntOrNull() ?: 0,
                user = proxyUser,
                pass = proxyPass
            )
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
                done()
                return
            }
            if (smartBypassEnabled) {
                val port = NaqelLocalProxy.ensureStarted()
                if (port > 0) {
                    val cfg = ProxyConfig.Builder()
                        .addProxyRule("127.0.0.1:$port")
                        .addBypassRule("127.0.0.1")
                        .addBypassRule("localhost")
                        .build()
                    ProxyController.getInstance().setProxyOverride(cfg, { it.run() }, { done() })
                    return
                }
            } else {
                ProxyController.getInstance().clearProxyOverride({ it.run() }, { done() })
                return
            }
        }
        done()
    }

    fun saveProxySettings(mode: String, host: String, portStr: String, user: String, pass: String) {
        val cleanMode = mode.trim().lowercase(Locale.US)
        val cleanHost = host.trim()
        val cleanPortStr = portStr.trim()
        val parsedPort = cleanPortStr.toIntOrNull() ?: 0
        if (cleanMode in setOf("http", "socks5")) {
            if (cleanHost.isBlank() || parsedPort !in 1..65535) {
                onStatusMessageCallback?.invoke("أدخل عنوان المضيف والمنفذ الصحيح (1 إلى 65535).")
                return
            }
        }
        proxyMode = if (cleanMode in setOf("http", "socks5")) cleanMode else "direct"
        proxyHost = cleanHost
        proxyPort = if (parsedPort in 1..65535) parsedPort.toString() else ""
        proxyUser = user.trim()
        proxyPass = pass
        smartBypassEnabled = true
        prefs.edit()
            .putBoolean(KEY_SMART_BYPASS, true)
            .putString(KEY_PROXY_MODE, proxyMode)
            .putString(KEY_PROXY_HOST, proxyHost)
            .putString(KEY_PROXY_PORT, proxyPort)
            .putString(KEY_PROXY_USER, proxyUser)
            .putString(KEY_PROXY_PASS, proxyPass)
            .apply()
        applyProxyState()
        showProxyDialog = false
        onStatusMessageCallback?.invoke(
            if (proxyMode == "direct") "تم تفعيل العبور الذكي المدمج (DoH + تجزئة TLS)."
            else "تم تفعيل وكيل ${proxyMode.uppercase(Locale.US)} داخل المتصفح فقط."
        )
        val active = activeRecord()
        if (active.url.isNotBlank()) {
            pageError = null
            active.webView?.reload()
        }
    }

    fun toggleSmartBypass() {
        smartBypassEnabled = !smartBypassEnabled
        prefs.edit().putBoolean(KEY_SMART_BYPASS, smartBypassEnabled).apply()
        applyProxyState()
        onStatusMessageCallback?.invoke(
            when {
                !smartBypassEnabled -> "تم إيقاف العبور الذكي والوكيل."
                isCustomProxyActive() -> "تم تفعيل وكيل ${proxyMode.uppercase(Locale.US)} داخل المتصفح فقط."
                else -> "تم تفعيل العبور الذكي (DoH + تجزئة TLS)."
            }
        )
        val active = activeRecord()
        if (active.url.isNotBlank()) {
            pageError = null
            active.webView?.reload()
        }
    }

    private fun restoreSavedTabs() {
        val loaded = runCatching {
            val raw = prefs.getString(KEY_TABS_JSON, "").orEmpty()
            if (raw.isBlank()) emptyList()
            else {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    TabRecord(
                        id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                        url = o.optString("url", ""),
                        title = o.optString("title", "تبويب جديد").ifBlank { "تبويب جديد" }
                    )
                }
            }
        }.getOrDefault(emptyList())

        if (loaded.isNotEmpty()) {
            tabRecords.addAll(loaded.take(MAX_TABS))
            val savedActive = prefs.getString(KEY_ACTIVE_TAB_ID, "").orEmpty()
            val target = tabRecords.firstOrNull { it.id == savedActive } ?: tabRecords.first()
            activateRecord(target)
        } else {
            val legacyUrl = prefs.getString(KEY_LAST_URL, "").orEmpty()
            val legacyTitle = prefs.getString(KEY_LAST_TITLE, "تبويب جديد").orEmpty().ifBlank { "تبويب جديد" }
            val first = TabRecord(UUID.randomUUID().toString(), legacyUrl, legacyTitle)
            tabRecords.add(first)
            activateRecord(first)
        }
        publishTabs()
    }

    private fun activeRecord(): TabRecord {
        return tabRecords.firstOrNull { it.id == activeTabId } ?: run {
            val created = TabRecord(UUID.randomUUID().toString(), "", "تبويب جديد")
            tabRecords.add(created)
            activeTabId = created.id
            created
        }
    }

    private fun activateRecord(rec: TabRecord) {
        activeTabId = rec.id
        currentUrl = rec.url
        addressInput = rec.url
        currentTitle = rec.title
        canGoBack = rec.webView?.canGoBack() == true
        canGoForward = rec.webView?.canGoForward() == true
        loadProgress = 0
        pageError = null
        publishTabs()
    }

    private fun publishTabs() {
        tabs = tabRecords.map { BrowserTabSummary(it.id, it.url, it.title) }
    }

    fun openNewTab(initialUrl: String = "") {
        if (tabRecords.size >= MAX_TABS) {
            val oldest = tabRecords.firstOrNull { it.id != activeTabId }
            if (oldest != null) closeTab(oldest.id)
        }
        val normalized = if (initialUrl.isNotBlank()) normalizeInputToUrl(initialUrl) else ""
        val rec = TabRecord(
            id = UUID.randomUUID().toString(),
            url = normalized,
            title = if (normalized.isBlank()) "تبويب جديد" else hostOf(normalized).ifBlank { "تبويب جديد" }
        )
        tabRecords.add(rec)
        activateRecord(rec)
        showTabsSheet = false
        persistTabs()
    }

    fun switchTab(tabId: String) {
        val rec = tabRecords.firstOrNull { it.id == tabId } ?: return
        activateRecord(rec)
        showTabsSheet = false
        persistTabs()
    }

    fun closeTab(tabId: String) {
        val idx = tabRecords.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val removed = tabRecords.removeAt(idx)
        removed.webView?.let { wv ->
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        if (tabRecords.isEmpty()) {
            val fresh = TabRecord(UUID.randomUUID().toString(), "", "تبويب جديد")
            tabRecords.add(fresh)
            activateRecord(fresh)
        } else if (removed.id == activeTabId) {
            val next = tabRecords[idx.coerceAtMost(tabRecords.lastIndex)]
            activateRecord(next)
        } else {
            publishTabs()
        }
        persistTabs()
    }

    fun isCurrentBookmarked(): Boolean {
        val u = currentUrl.trim()
        return u.startsWith("http") && bookmarks.any { it.url == u }
    }

    fun toggleBookmarkCurrent() {
        val u = currentUrl.trim()
        if (!u.startsWith("http")) return
        val exists = bookmarks.any { it.url == u }
        val updated = if (exists) {
            bookmarks.filterNot { it.url == u }
        } else {
            val label = currentTitle.ifBlank { hostOf(u).ifBlank { u } }.take(45)
            listOf(BrowserBookmark(u, label)) + bookmarks.take(29)
        }
        bookmarks = updated
        saveBookmarks(updated)
        onStatusMessageCallback?.invoke(if (exists) "تمت إزالة الصفحة من المفضلة." else "تمت إضافة الصفحة إلى المفضلة.")
    }

    fun removeBookmark(url: String) {
        val updated = bookmarks.filterNot { it.url == url }
        bookmarks = updated
        saveBookmarks(updated)
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    fun obtainWebView(activityContext: Context, tabId: String): WebView {
        val rec = tabRecords.firstOrNull { it.id == tabId } ?: activeRecord()
        val existing = rec.webView
        if (existing != null) {
            (existing.parent as? ViewGroup)?.removeView(existing)
            if (!rec.loadedOnce && rec.url.startsWith("http")) {
                rec.loadedOnce = true
                existing.loadUrl(rec.url)
            }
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
                mediaPlaybackRequiresUserGesture = true
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = true
                displayZoomControls = false
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                userAgentString = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
            }

            addJavascriptInterface(NaqelBlobJsBridge(), "NaqelBridge")

            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    if (activeTabId == rec.id) loadProgress = newProgress
                }

                override fun onReceivedTitle(view: WebView?, title: String?) {
                    if (!title.isNullOrBlank()) {
                        rec.title = title
                        if (activeTabId == rec.id) currentTitle = title
                        publishTabs()
                        persistTabs()
                    }
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
                    if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "blob" || scheme == "data") {
                        return false
                    }
                    // Handle Android intent:// redirects by extracting browser_fallback_url instead of failing
                    if (scheme == "intent") {
                        val raw = uri.toString()
                        val fallbackMatch = Regex("S\\.browser_fallback_url=([^;]+)").find(raw)?.groupValues?.getOrNull(1)
                        if (!fallbackMatch.isNullOrBlank()) {
                            val decoded = runCatching { java.net.URLDecoder.decode(fallbackMatch, "UTF-8") }.getOrDefault("")
                            if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true)) {
                                view?.loadUrl(decoded)
                            }
                        }
                        return true
                    }
                    // Block forced native app redirects (fbapp://, fb://, instagram://, tiktok://, market://, etc.)
                    // so Facebook and other platforms stay open cleanly inside Naqel's browser
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank() && url != "about:blank") {
                        rec.url = url
                        if (activeTabId == rec.id) {
                            pageError = null
                            currentUrl = url
                            addressInput = url
                            canGoBack = view?.canGoBack() == true
                            canGoForward = view?.canGoForward() == true
                        }
                        publishTabs()
                        persistTabs()
                    }
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true && activeTabId == rec.id) {
                        val failedUrl = request.url?.toString().orEmpty().ifBlank { currentUrl }
                        val desc = error?.description?.toString().orEmpty().ifBlank { "ERR_CONNECTION_TIMED_OUT" }
                        pageError = desc to failedUrl
                    }
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    if (activeTabId == rec.id) {
                        canGoBack = view?.canGoBack() == true
                        canGoForward = view?.canGoForward() == true
                    }
                    runCatching { CookieManager.getInstance().flush() }
                    if (view != null && pageZoom != 100) {
                        applyZoomToWebView(view, pageZoom)
                        view.postDelayed({ applyZoomToWebView(view, pageZoom) }, 700L)
                    }
                    if (view != null && activeTabId == rec.id) {
                        enhanceDirectImagePageIfNeeded(view, url.orEmpty())
                    }
                    scanPageDom(view)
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
                    if (dataSaverEnabled && (
                        low.endsWith(".woff") || low.endsWith(".woff2") || low.contains(".woff2?") ||
                        low.contains("/ajax/bz") || low.contains("/logging_client_events") ||
                        low.contains("youtubei/v1/log_event") || low.contains("play.google.com/log")
                    )) {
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
                val mime = mimetype.orEmpty().ifBlank { "video/mp4" }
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

            setOnLongClickListener { v ->
                val webView = v as? WebView ?: return@setOnLongClickListener false
                val hit = webView.hitTestResult
                val t = hit.type
                if (t == WebView.HitTestResult.IMAGE_TYPE || t == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) {
                    val rawHitUrl = hit.extra.orEmpty().trim()
                    if (rawHitUrl.startsWith("http") || rawHitUrl.startsWith("data:image/")) {
                        resolveBestImageFromDomAndOpen(webView, rawHitUrl)
                        return@setOnLongClickListener true
                    }
                }
                false
            }
        }

        rec.webView = wv
        if (!rec.loadedOnce && rec.url.startsWith("http")) {
            rec.loadedOnce = true
            val targetUrl = rec.url
            applyProxyState { wv.post { wv.loadUrl(targetUrl) } }
        }
        return wv
    }

    fun captureBlobUrl(blobUrl: String, fileName: String, mimeType: String, targetDest: String) {
        val wv = activeRecord().webView ?: return
        isCapturingBlob = true
        val safeUrl = JSONObject.quote(blobUrl)
        val safeName = JSONObject.quote(fileName.ifBlank { "flow_video_${System.currentTimeMillis() % 100000}.mp4" })
        val safeMime = JSONObject.quote(mimeType.ifBlank { "video/mp4" })
        val safeDest = JSONObject.quote(targetDest)
        val js = """
            (function(){
              fetch($safeUrl).then(function(r){ return r.blob(); }).then(function(b){
                var reader = new FileReader();
                reader.onloadend = function(){
                  if (window.NaqelBridge && reader.result) {
                    window.NaqelBridge.onBlobCaptured(reader.result, $safeName, b.type || $safeMime, $safeDest);
                  }
                };
                reader.onerror = function(){
                  if (window.NaqelBridge) window.NaqelBridge.onBlobError("تعذّر قراءة بيانات الملف من المتصفح.");
                };
                reader.readAsDataURL(b);
              }).catch(function(e){
                if (window.NaqelBridge) window.NaqelBridge.onBlobError("تعذّر التقاط رابط blob: " + (e && e.message ? e.message : ""));
              });
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    private inner class NaqelBlobJsBridge {
        @JavascriptInterface
        fun onBlobCaptured(dataUrl: String, rawFileName: String, rawMime: String, targetDest: String) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val b64 = dataUrl.substringAfter("base64,", "")
                        if (b64.isBlank()) return@runCatching null
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        if (bytes.isEmpty()) return@runCatching null

                        val mime = rawMime.substringBefore(';').trim().ifBlank { "video/mp4" }
                        val ext = when {
                            mime.contains("webm") -> "webm"
                            mime.contains("mp4") -> "mp4"
                            mime.contains("mpeg") -> "mp3"
                            mime.contains("audio") -> "m4a"
                            mime.contains("pdf") -> "pdf"
                            mime.contains("zip") -> "zip"
                            else -> rawFileName.substringAfterLast('.', "mp4").lowercase(Locale.US)
                        }
                        val cleanBase = rawFileName
                            .substringBeforeLast('.')
                            .replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "")
                            .trim()
                            .ifBlank { "naqel_video_${System.currentTimeMillis() % 100000}" }
                        val finalName = "$cleanBase.$ext"

                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, finalName)
                            put(MediaStore.Downloads.MIME_TYPE, mime)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/ناقل")
                                put(MediaStore.Downloads.IS_PENDING, 1)
                            }
                        }
                        val resolver = context.contentResolver
                        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
                        resolver.openOutputStream(uri)?.use { out ->
                            out.write(bytes)
                            out.flush()
                        } ?: return@runCatching null
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            values.clear()
                            values.put(MediaStore.Downloads.IS_PENDING, 0)
                            resolver.update(uri, values, null, null)
                        }
                        Triple(uri.toString(), finalName, Pair(mime, bytes.size.toLong()))
                    }.getOrNull()
                }
                isCapturingBlob = false
                if (saved != null) {
                    val (uriStr, finalName, meta) = saved
                    onBlobFileSavedCallback?.invoke(uriStr, finalName, meta.first, meta.second, targetDest)
                } else {
                    onStatusMessageCallback?.invoke("تعذّر حفظ ملف المتصفح المؤقت (blob).")
                }
            }
        }

        @JavascriptInterface
        fun onBlobError(msg: String) {
            scope.launch {
                isCapturingBlob = false
                onStatusMessageCallback?.invoke(msg.ifBlank { "تعذّر التقاط الملف من المتصفح." })
            }
        }
    }

    fun navigate(rawInput: String) {
        val target = normalizeInputToUrl(rawInput)
        if (target.isBlank()) return
        val rec = activeRecord()
        rec.url = target
        if (rec.title == "تبويب جديد") rec.title = hostOf(target).ifBlank { target }
        currentUrl = target
        addressInput = target
        currentTitle = rec.title
        pageError = null
        if (smartBypassEnabled) applyProxyState()
        rec.loadedOnce = true
        rec.webView?.loadUrl(target)
        publishTabs()
        persistTabs()
    }

    fun goHomeSpeedDial() {
        val rec = activeRecord()
        rec.url = ""
        rec.title = "تبويب جديد"
        rec.loadedOnce = false
        currentUrl = ""
        addressInput = ""
        currentTitle = "تبويب جديد"
        loadProgress = 0
        publishTabs()
        persistTabs()
    }

    fun goBack(): Boolean {
        val rec = activeRecord()
        val wv = rec.webView
        if (wv != null && rec.url.isNotBlank() && wv.canGoBack()) {
            wv.goBack()
            return true
        }
        if (rec.url.isNotBlank()) {
            goHomeSpeedDial()
            return true
        }
        return false
    }

    fun goForward() {
        activeRecord().webView?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload() {
        val rec = activeRecord()
        pageError = null
        if (rec.url.isNotBlank()) rec.webView?.reload()
    }

    fun toggleDesktopMode() {
        desktopMode = !desktopMode
        prefs.edit().putBoolean(KEY_DESKTOP_MODE, desktopMode).apply()
        val ua = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
        tabRecords.forEach { rec ->
            rec.webView?.settings?.userAgentString = ua
        }
        val active = activeRecord()
        if (active.url.isNotBlank()) active.webView?.reload()
    }

    fun setPageZoomPercent(newZoom: Int) {
        val clamped = newZoom.coerceIn(50, 150)
        pageZoom = clamped
        prefs.edit().putInt(KEY_PAGE_ZOOM, clamped).apply()
        tabRecords.forEach { rec ->
            rec.webView?.let { applyZoomToWebView(it, clamped) }
        }
    }

    fun zoomOut() = setPageZoomPercent(pageZoom - 10)
    fun zoomIn() = setPageZoomPercent(pageZoom + 10)
    fun resetZoom() = setPageZoomPercent(100)

    fun toggleDataSaver() {
        dataSaverEnabled = !dataSaverEnabled
        prefs.edit().putBoolean(KEY_DATA_SAVER, dataSaverEnabled).apply()
        onStatusMessageCallback?.invoke(
            if (dataSaverEnabled) "تم تفعيل وضع توفير البيانات وتسريع التصفح." else "تم إيقاف وضع توفير البيانات."
        )
        val active = activeRecord()
        if (active.url.isNotBlank()) active.webView?.reload()
    }

    fun pauseActiveWebViews() {
        tabRecords.forEach { rec ->
            runCatching { rec.webView?.onPause() }
        }
    }

    fun resumeActiveWebView() {
        runCatching { activeRecord().webView?.onResume() }
    }

    fun applyZoomToWebView(wv: WebView, zoomPercent: Int = pageZoom) {
        runCatching {
            val z = zoomPercent.coerceIn(50, 150)
            wv.settings.textZoom = 100
            val js = "(function(){ if(document && document.documentElement){ document.documentElement.style.zoom = '${z}%'; } })();"
            wv.evaluateJavascript(js, null)
        }
    }

    fun clearDetected() {
        detectedItems = emptyList()
        seenKeys.clear()
        saveDetected(emptyList())
    }

    private fun isDirectImageUrl(url: String): Boolean {
        val clean = url.substringBefore('?').substringBefore('#').lowercase(Locale.US)
        return clean.endsWith(".jpg") || clean.endsWith(".jpeg") || clean.endsWith(".png") ||
            clean.endsWith(".webp") || clean.endsWith(".gif") || clean.endsWith(".bmp") ||
            clean.endsWith(".svg") || clean.endsWith(".avif")
    }

    fun upgradeImageUrlToMaxResolution(rawUrl: String): String {
        if (!rawUrl.startsWith("http", ignoreCase = true)) return rawUrl
        var u = rawUrl.trim()
        // 1. Unwrap WordPress Jetpack Photon CDN (i0.wp.com .. i3.wp.com)
        val wpPhoton = Regex("^https?://i[0-3]\\.wp\\.com/(.+?)(?:\\?.*)?$", RegexOption.IGNORE_CASE).find(u)
        if (wpPhoton != null) {
            u = "https://" + wpPhoton.groupValues[1]
        }
        // 2. WordPress /wp-content/uploads/ thumbnail suffix (-300x200, -1024x680, -scaled)
        if (u.contains("/wp-content/uploads/", ignoreCase = true)) {
            val basePart = u.substringBefore('?')
            u = basePart
                .replace(Regex("-\\d{2,4}x\\d{2,4}(?=\\.(jpe?g|png|webp|gif)$)", RegexOption.IGNORE_CASE), "")
                .replace(Regex("-scaled(?=\\.(jpe?g|png|webp|gif)$)", RegexOption.IGNORE_CASE), "")
        }
        // 3. Google / Blogger / GoogleUserContent (=s400, =w800-h600, /s640/) -> =s0 (original unscaled!)
        if (u.contains("googleusercontent.com", ignoreCase = true) ||
            u.contains("bp.blogspot.com", ignoreCase = true) ||
            u.contains("ggpht.com", ignoreCase = true)
        ) {
            u = u.replace(Regex("=[swh]\\d+[^&/?]*$", RegexOption.IGNORE_CASE), "=s0")
            u = u.replace(Regex("/[swh]\\d+(?:-[a-z0-9]+)*/", RegexOption.IGNORE_CASE), "/s0/")
        }
        // 4. Wikimedia / Wikipedia /thumb/.../800px-Name.ext -> original
        if (u.contains("upload.wikimedia.org", ignoreCase = true) && u.contains("/thumb/", ignoreCase = true)) {
            val wiki = Regex("^(https?://upload\\.wikimedia\\.org/wikipedia/[^/]+)/thumb/([^/]+/[^/]+/[^/]+)/\\d+px-[^/]+$", RegexOption.IGNORE_CASE).find(u)
            if (wiki != null) {
                u = "${wiki.groupValues[1]}/${wiki.groupValues[2]}"
            }
        }
        // 5. Twitter / X pbs.twimg.com -> name=orig
        if (u.contains("pbs.twimg.com/media/", ignoreCase = true)) {
            u = if (u.contains("name=", ignoreCase = true)) {
                u.replace(Regex("name=[a-z0-9_]+", RegexOption.IGNORE_CASE), "name=orig")
            } else if (u.contains('?')) {
                "$u&name=orig"
            } else {
                "$u?name=orig"
            }
        }
        return u
    }

    private fun enhanceDirectImagePageIfNeeded(view: WebView, pageUrl: String) {
        val js = """
            (function(){
              var isImgDoc = (document.contentType && document.contentType.indexOf('image/') === 0) ||
                (document.body && document.body.children && document.body.children.length === 1 && document.body.children[0].tagName === 'IMG');
              if (!isImgDoc) return '';
              var img = document.querySelector('img');
              if (!img) return '';
              var meta = document.querySelector('meta[name="viewport"]');
              if (!meta) {
                meta = document.createElement('meta');
                meta.name = 'viewport';
                if (document.head) document.head.appendChild(meta);
              }
              meta.content = 'width=device-width, initial-scale=1.0, minimum-scale=0.5, maximum-scale=8.0, user-scalable=yes';
              img.removeAttribute('width');
              img.removeAttribute('height');
              function fitStage() {
                var h = Math.max(window.innerHeight || 0, document.documentElement.clientHeight || 0);
                document.documentElement.style.cssText = 'margin:0;padding:0;width:100%;height:100%;background:#0C1016;';
                document.body.style.cssText = 'margin:0;padding:12px 0 92px 0;width:100%;min-height:' + (h > 100 ? h + 'px' : '100vh') + ';box-sizing:border-box;display:flex;align-items:center;justify-content:center;background:#0C1016;';
                img.style.cssText = 'display:block;max-width:100%;max-height:' + (h > 140 ? (h - 108) + 'px' : '82vh') + ';width:auto;height:auto;object-fit:contain;margin:auto;box-shadow:0 6px 24px rgba(0,0,0,0.45);';
              }
              fitStage();
              if (!window.__naqelImgFitBound) {
                window.__naqelImgFitBound = true;
                window.addEventListener('resize', fitStage);
                img.addEventListener('load', fitStage);
              }
              setTimeout(fitStage, 120);
              setTimeout(fitStage, 350);
              return img.currentSrc || img.src || window.location.href || '';
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { raw ->
            val cleaned = raw?.trim()?.removeSurrounding("\"")
                ?.replace("\\/", "/")
                ?.replace("\\u0026", "&")
                .orEmpty()
            activeDirectImageUrl = when {
                cleaned.startsWith("http") -> cleaned
                isDirectImageUrl(pageUrl) -> pageUrl
                else -> ""
            }
        }
    }

    private fun resolveBestImageFromDomAndOpen(webView: WebView, rawHitUrl: String) {
        val safeHit = JSONObject.quote(rawHitUrl)
        val js = """
            (function(){
              var target = $safeHit;
              function pickBestSrcset(ss) {
                if (!ss) return '';
                var best = ''; var bestW = 0;
                ss.split(',').forEach(function(part){
                  var segs = part.trim().split(/\s+/);
                  if (!segs[0]) return;
                  var score = 1;
                  if (segs[1]) {
                    var n = parseFloat(segs[1]);
                    if (!isNaN(n)) score = segs[1].indexOf('w') >= 0 ? n : n * 1000;
                  }
                  if (score >= bestW) { bestW = score; best = segs[0]; }
                });
                return best;
              }
              var imgs = document.querySelectorAll('img');
              for (var i = 0; i < imgs.length; i++) {
                var el = imgs[i];
                var s1 = el.currentSrc || '';
                var s2 = el.src || '';
                if (s1 === target || s2 === target || (target && (s1.indexOf(target) >= 0 || (s2.length > 12 && target.indexOf(s2) >= 0)))) {
                  var cands = [
                    el.getAttribute('data-orig-file'),
                    el.getAttribute('data-full-url'),
                    el.getAttribute('data-large-file'),
                    el.getAttribute('data-original'),
                    el.getAttribute('data-src'),
                    pickBestSrcset(el.getAttribute('srcset') || el.srcset || '')
                  ];
                  var pic = el.closest && el.closest('picture');
                  if (pic) {
                    pic.querySelectorAll('source[srcset]').forEach(function(srcEl){
                      cands.push(pickBestSrcset(srcEl.getAttribute('srcset') || ''));
                    });
                  }
                  var a = el.closest && el.closest('a[href]');
                  if (a && a.href && /\.(jpe?g|png|webp|gif|bmp)(\?|$)/i.test(a.href)) {
                    cands.unshift(a.href);
                  }
                  for (var j = 0; j < cands.length; j++) {
                    if (cands[j] && cands[j].indexOf('http') === 0) return cands[j];
                  }
                }
              }
              return target;
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            val domBest = raw?.trim()?.removeSurrounding("\"")
                ?.replace("\\/", "/")
                ?.replace("\\u0026", "&")
                .orEmpty()
                .ifBlank { rawHitUrl }
            openHighResImageSheet(rawHitUrl, domBest)
        }
    }

    fun openHighResImageSheet(rawUrl: String, domBestUrl: String = rawUrl) {
        val baseUrl = domBestUrl.ifBlank { rawUrl }
        val upgradedUrl = upgradeImageUrlToMaxResolution(baseUrl)
        val ext = baseUrl.substringBefore('?').substringAfterLast('.', "jpg").lowercase(Locale.US)
            .takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "avif") } ?: "jpg"
        val mime = when (ext) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "svg" -> "image/svg+xml"
            else -> "image/jpeg"
        }
        val cookies = runCatching { CookieManager.getInstance().getCookie(baseUrl).orEmpty() }.getOrDefault("")
        val referer = currentUrl
        val initialItem = DetectedMediaItem(
            url = baseUrl,
            title = guessFileName(upgradedUrl, currentTitle, ext),
            mimeType = mime,
            ext = ext,
            sizeBytes = 0L,
            referer = referer,
            cookies = cookies,
            isAudio = false
        )
        longPressedImage = initialItem
        longPressedImageUpgraded = (domBestUrl != rawUrl && domBestUrl.isNotBlank())
        resolvingImage = true

        val ua = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
        scope.launch {
            var chosenUrl = baseUrl
            var chosenSize = 0L
            var chosenMime = mime
            var upgradedOk = (domBestUrl != rawUrl && domBestUrl.isNotBlank())

            if (upgradedUrl != baseUrl) {
                val (upLen, upMime) = probeMediaMeta(upgradedUrl, cookies, referer, ua)
                if (upLen > 0L || upMime.startsWith("image/", ignoreCase = true)) {
                    chosenUrl = upgradedUrl
                    chosenSize = upLen
                    if (upMime.startsWith("image/", ignoreCase = true)) chosenMime = upMime
                    upgradedOk = true
                }
            }
            if (chosenSize <= 0L) {
                val (baseLen, baseMime) = probeMediaMeta(chosenUrl, cookies, referer, ua)
                if (baseLen > 0L) chosenSize = baseLen
                if (baseMime.startsWith("image/", ignoreCase = true)) chosenMime = baseMime
            }
            val finalExt = chosenUrl.substringBefore('?').substringAfterLast('.', ext).lowercase(Locale.US)
                .takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "svg", "avif") } ?: ext
            val finalCookies = runCatching { CookieManager.getInstance().getCookie(chosenUrl).orEmpty() }.getOrDefault(cookies)
            longPressedImage = initialItem.copy(
                url = chosenUrl,
                title = guessFileName(chosenUrl, currentTitle, finalExt),
                mimeType = chosenMime,
                ext = finalExt,
                sizeBytes = chosenSize,
                cookies = finalCookies
            )
            longPressedImageUpgraded = upgradedOk
            resolvingImage = false
        }
    }

    fun scanPageDom(targetView: WebView? = activeRecord().webView) {
        val wv = targetView ?: return
        if (currentUrl.isBlank()) return
        val js = """
            (function(){
              var out = [];
              document.querySelectorAll('video, audio, source, a[download]').forEach(function(el){
                var s = el.currentSrc || el.src || el.href || el.getAttribute('src') || el.getAttribute('href');
                if (s && (s.indexOf('http') === 0 || s.indexOf('blob:') === 0)) out.push(s);
              });
              document.querySelectorAll('img').forEach(function(img){
                var nw = img.naturalWidth || img.width || 0;
                var nh = img.naturalHeight || img.height || 0;
                if (nw >= 300 && nh >= 200) {
                  var a = img.closest && img.closest('a[href]');
                  var best = (a && a.href && /\.(jpe?g|png|webp|gif)(\?|$)/i.test(a.href)) ? a.href :
                    (img.getAttribute('data-orig-file') || img.getAttribute('data-full-url') || img.getAttribute('data-large-file') || img.currentSrc || img.src || '');
                  if (best && best.indexOf('http') === 0) out.push('IMG::' + best);
                }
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
            cleaned.lines().map { it.trim() }
                .filter { it.startsWith("http") || it.startsWith("blob:") || it.startsWith("IMG::http") }
                .forEach { rawLine ->
                    if (rawLine.startsWith("IMG::")) {
                        val imgUrl = upgradeImageUrlToMaxResolution(rawLine.removePrefix("IMG::"))
                        val ext = imgUrl.substringBefore('?').substringAfterLast('.', "jpg").lowercase(Locale.US)
                            .takeIf { it in setOf("jpg", "jpeg", "png", "webp", "gif") } ?: "jpg"
                        val mime = if (ext == "png") "image/png" else if (ext == "webp") "image/webp" else "image/jpeg"
                        registerCandidate(imgUrl, ext, mime)
                    } else {
                        val hit = looksLikeMediaOrFileUrl(rawLine) ?: ("mp4" to "video/mp4")
                        registerCandidate(rawLine, hit.first, hit.second)
                    }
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
        val cookies = if (rawUrl.startsWith("http")) {
            runCatching { CookieManager.getInstance().getCookie(rawUrl).orEmpty() }.getOrDefault("")
        } else ""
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

        if (!dataSaverEnabled && sizeHint <= 0L && extHint != "m3u8" && rawUrl.startsWith("http")) {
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
        persistTabs()
        prefs.edit()
            .putString(KEY_LAST_URL, currentUrl)
            .putString(KEY_LAST_TITLE, currentTitle)
            .putBoolean(KEY_DESKTOP_MODE, desktopMode)
            .apply()
        saveDetected(detectedItems)
        saveBookmarks(bookmarks)
    }

    fun destroyWebView() {
        persistOnPause()
        NaqelLocalProxy.stop()
        tabRecords.forEach { rec ->
            rec.webView?.let { wv ->
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            }
            rec.webView = null
        }
    }

    private fun persistTabs() {
        runCatching {
            val arr = JSONArray()
            tabRecords.forEach { rec ->
                arr.put(JSONObject().put("id", rec.id).put("url", rec.url).put("title", rec.title))
            }
            prefs.edit()
                .putString(KEY_TABS_JSON, arr.toString())
                .putString(KEY_ACTIVE_TAB_ID, activeTabId)
                .apply()
        }
    }

    private fun saveBookmarks(items: List<BrowserBookmark>) {
        runCatching {
            val arr = JSONArray()
            items.forEach { b -> arr.put(JSONObject().put("url", b.url).put("title", b.title)) }
            prefs.edit().putString(KEY_BOOKMARKS_JSON, arr.toString()).apply()
        }
    }

    private fun loadSavedBookmarks(): List<BrowserBookmark> = runCatching {
        val raw = prefs.getString(KEY_BOOKMARKS_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val u = o.optString("url")
            if (u.startsWith("http")) BrowserBookmark(u, o.optString("title", u)) else null
        }
    }.getOrDefault(emptyList())

    private fun saveDetected(items: List<DetectedMediaItem>) {
        runCatching {
            val arr = JSONArray()
            items.filter { it.url.startsWith("http") }.take(25).forEach { item ->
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
    onTransferDetected: (DetectedMediaItem, String) -> Unit,
    onBlobFileSaved: (savedUri: String, fileName: String, mimeType: String, sizeBytes: Long, destination: String) -> Unit,
    onStatusMessage: (String) -> Unit,
    onSendPageToCloud: (String) -> Unit = {},
    onSendImageToStudio: (imageUrl: String, referer: String, cookies: String, title: String) -> Unit = { _, _, _, _ -> }
) {
    val ctx = LocalContext.current

    DisposableEffect(controller) {
        controller.onBlobFileSavedCallback = onBlobFileSaved
        controller.onStatusMessageCallback = onStatusMessage
        controller.resumeActiveWebView()
        onDispose {
            controller.pauseActiveWebViews()
        }
    }

    BackHandler(enabled = controller.showProxyDialog || controller.showDetectedSheet || controller.showTabsSheet || controller.currentUrl.isNotBlank()) {
        when {
            controller.showProxyDialog -> controller.showProxyDialog = false
            controller.showDetectedSheet -> controller.showDetectedSheet = false
            controller.showTabsSheet -> controller.showTabsSheet = false
            else -> controller.goBack()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
    ) {
        // Single-Row Compact Chrome-Style Top Bar (Search + Tabs + Media Badge + Popup Menu)
        val browserCtx = LocalContext.current
    var showOptionsMenu by remember { mutableStateOf(false) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(CardDark)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Home Speed Dial button
                IconButton(
                    onClick = { controller.goHomeSpeedDial() },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = if (controller.currentUrl.isBlank()) BrandBlue else TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }

                // Unclipped Address / Search Field
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SurfaceDark,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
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
                                        fontSize = 12.sp,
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
                                        fontSize = 12.5.sp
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
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(14.dp))
                            }
                        } else {
                            IconButton(
                                onClick = {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().trim()
                                    if (clip.isNotBlank()) controller.navigate(clip)
                                },
                                modifier = Modifier.size(26.dp)
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(14.dp))
                            }
                        }

                        IconButton(
                            onClick = { controller.navigate(controller.addressInput) },
                            modifier = Modifier.size(26.dp)
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                // Compact Detected Media / Scan Icon (never covers webpage content)
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (controller.detectedItems.isNotEmpty()) BrandBlue else SurfaceDark,
                    border = BorderStroke(1.dp, if (controller.detectedItems.isNotEmpty()) BrandBlue else CardBorder),
                    modifier = Modifier
                        .height(30.dp)
                        .clickable {
                            controller.scanPageDom()
                            controller.showDetectedSheet = true
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            if (controller.detectedItems.isNotEmpty()) Icons.Rounded.Download else Icons.Rounded.TravelExplore,
                            contentDescription = null,
                            tint = if (controller.detectedItems.isNotEmpty()) Color.Black else BrandBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        if (controller.detectedItems.isNotEmpty()) {
                            Text(
                                "${controller.detectedItems.size}",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.Black
                            )
                        }
                    }
                }

                // Multi-Tab Switcher Badge
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = SurfaceDark,
                    border = BorderStroke(1.2.dp, BrandBlue.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .size(28.dp)
                        .clickable { controller.showTabsSheet = true }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            "${controller.tabs.size}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = BrandBlue
                        )
                    }
                }

                // All-in-One Popup Menu Button on the same search bar line
                Box {
                    IconButton(
                        onClick = { showOptionsMenu = true },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            Icons.Rounded.MoreVert,
                            contentDescription = null,
                            tint = if (controller.smartBypassEnabled) StatusGreen else TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showOptionsMenu,
                        onDismissRequest = { showOptionsMenu = false },
                        containerColor = CardDark,
                        modifier = Modifier.width(282.dp)
                    ) {
                        // Top Quick Navigation Row (Back / Forward / Reload / Bookmark / Chrome)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { showOptionsMenu = false; controller.goBack() },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { showOptionsMenu = false; controller.goForward() },
                                enabled = controller.canGoForward,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.ArrowBack,
                                    contentDescription = null,
                                    tint = if (controller.canGoForward) TextPrimary else TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = { showOptionsMenu = false; controller.reload() },
                                enabled = controller.currentUrl.isNotBlank(),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = if (controller.currentUrl.isNotBlank()) TextPrimary else TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            val bookmarked = controller.isCurrentBookmarked()
                            IconButton(
                                onClick = { showOptionsMenu = false; controller.toggleBookmarkCurrent() },
                                enabled = controller.currentUrl.startsWith("http"),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    if (bookmarked) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                    contentDescription = null,
                                    tint = if (bookmarked) Color(0xFFFBBF24) else TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    showOptionsMenu = false
                                    val target = controller.currentUrl
                                    if (target.startsWith("http")) {
                                        runCatching {
                                            val i = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                                                setPackage("com.android.chrome")
                                            }
                                            ctx.startActivity(i)
                                        }.onFailure {
                                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                                        }
                                    }
                                },
                                enabled = controller.currentUrl.startsWith("http"),
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.OpenInBrowser,
                                    contentDescription = null,
                                    tint = if (controller.currentUrl.startsWith("http")) BrandBlue else TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        HorizontalDivider(color = CardBorder)

                        // Page & Font Zoom Row (50% .. 150%)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.FormatSize, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(17.dp))
                            Text(
                                "حجم الصفحة",
                                fontSize = 12.sp,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = SurfaceDark,
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clickable { controller.zoomOut() }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Remove, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Text(
                                    "${controller.pageZoom}%",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (controller.pageZoom == 100) TextSecondary else BrandBlue,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .clickable { controller.resetZoom() }
                                        .padding(horizontal = 2.dp)
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = SurfaceDark,
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clickable { controller.zoomIn() }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(Icons.Rounded.Add, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = CardBorder)



                        // Send Current Page to Cloud
                        if (controller.currentUrl.startsWith("http")) {
                            DropdownMenuItem(
                                text = { Text("نقل سحابي", fontSize = 12.5.sp, color = BrandBlue) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showOptionsMenu = false
                                    onSendPageToCloud(controller.currentUrl)
                                }
                            )
                        }

                        // Desktop Mode Toggle
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (controller.desktopMode) "سطح المكتب ✓" else "سطح المكتب",
                                    fontSize = 12.5.sp,
                                    color = if (controller.desktopMode) BrandBlue else TextPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.DesktopWindows,
                                    contentDescription = null,
                                    tint = if (controller.desktopMode) BrandBlue else TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                controller.toggleDesktopMode()
                            }
                        )

                        // Data Saver Toggle
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (controller.dataSaverEnabled) "توفير البيانات ✓" else "توفير البيانات",
                                    fontSize = 12.5.sp,
                                    color = if (controller.dataSaverEnabled) StatusGreen else TextPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = if (controller.dataSaverEnabled) StatusGreen else TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                controller.toggleDataSaver()
                            }
                        )

                        // Smart Bypass Toggle
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (controller.smartBypassEnabled) "عبور ذكي ✓" else "عبور ذكي",
                                    fontSize = 12.5.sp,
                                    color = if (controller.smartBypassEnabled) StatusGreen else TextPrimary
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Shield,
                                    contentDescription = null,
                                    tint = if (controller.smartBypassEnabled) StatusGreen else TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                controller.toggleSmartBypass()
                            }
                        )

                        // Custom Proxy Settings (HTTP / SOCKS5)
                        DropdownMenuItem(
                            text = { Text("وكيل مخصص", fontSize = 12.5.sp, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = if (controller.isCustomProxyActive()) StatusGreen else TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showOptionsMenu = false
                                controller.showProxyDialog = true
                            }
                        )


                    }
                }
            }

            if ((controller.loadProgress in 1..99 && controller.currentUrl.isNotBlank()) || controller.isCapturingBlob) {
                Spacer(Modifier.height(4.dp))
                if (controller.isCapturingBlob) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = StatusGreen,
                        trackColor = CardBorder
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { controller.loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = BrandBlue,
                        trackColor = CardBorder
                    )
                }
            }
        }

        // Main Browser Content Area (Instant Speed Dial OR Live Hardware-Accelerated WebView per activeTabId)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (controller.currentUrl.isBlank()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "المتصفح الذكي الشامل",
                                style = MaterialTheme.typography.titleMedium,
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (controller.smartBypassEnabled) StatusGreen.copy(alpha = 0.16f) else CardDark,
                                    border = BorderStroke(1.dp, if (controller.smartBypassEnabled) StatusGreen.copy(alpha = 0.65f) else CardBorder),
                                    modifier = Modifier.clickable { controller.toggleSmartBypass() }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Shield,
                                            contentDescription = null,
                                            tint = if (controller.smartBypassEnabled) StatusGreen else TextMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            if (!controller.smartBypassEnabled) "عبور ذكي: متوقف"
                                            else if (controller.isCustomProxyActive()) "وكيل ${controller.proxyMode.uppercase(Locale.US)}: مفعّل"
                                            else "عبور ذكي: مفعّل",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (controller.smartBypassEnabled) StatusGreen else TextSecondary
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = CardDark,
                                    border = BorderStroke(1.dp, if (controller.isCustomProxyActive()) StatusGreen.copy(alpha = 0.65f) else CardBorder),
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clickable { controller.showProxyDialog = true }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.Tune,
                                            contentDescription = null,
                                            tint = if (controller.isCustomProxyActive()) StatusGreen else TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            "تصفح أي منصة بتعدد التبويبات والمفضلة، وسيلتقط التطبيق الفيديوهات وروابط blob تلقائياً بحجمها الحقيقي مع حفظ جلسة الدخول.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }

                    // Saved Bookmarks section
                    if (controller.bookmarks.isNotEmpty()) {
                        item {
                            Text(
                                "المفضلة المحفوظة",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFFBBF24),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                controller.bookmarks.forEach { bm ->
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = CardDark,
                                        border = BorderStroke(1.dp, CardBorder),
                                        modifier = Modifier.clickable { controller.navigate(bm.url) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(Icons.Rounded.Star, contentDescription = null, tint = Color(0xFFFBBF24), modifier = Modifier.size(14.dp))
                                            Text(
                                                bm.title,
                                                fontSize = 12.sp,
                                                color = TextPrimary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.widthIn(max = 140.dp)
                                            )
                                            Icon(
                                                Icons.Rounded.Close,
                                                contentDescription = null,
                                                tint = TextMuted,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable { controller.removeBookmark(bm.url) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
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
                key(controller.activeTabId) {
                    AndroidView(
                        factory = { viewCtx -> controller.obtainWebView(viewCtx, controller.activeTabId) },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if (controller.activeDirectImageUrl.isNotBlank() && controller.pageError == null) {
                    Surface(
                        shape = RoundedCornerShape(28.dp),
                        color = Color(0xEB0F172A),
                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.6f)),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 14.dp, start = 14.dp, end = 14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { controller.openHighResImageSheet(controller.activeDirectImageUrl) },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.HighQuality, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("تحميل HQ", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    val imgUrl = controller.activeDirectImageUrl
                                    val ck = runCatching { CookieManager.getInstance().getCookie(imgUrl).orEmpty() }.getOrDefault("")
                                    onSendImageToStudio(imgUrl, controller.currentUrl, ck, controller.currentTitle.ifBlank { "صورة" })
                                },
                                shape = RoundedCornerShape(20.dp),
                                border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.65f)),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("استوديو", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Color(0xFF34D399))
                            }
                        }
                    }
                }
                val errPair = controller.pageError
                if (errPair != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(SurfaceDark)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = CardDark,
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.WifiOff,
                                    contentDescription = null,
                                    tint = StatusAmber,
                                    modifier = Modifier.size(34.dp)
                                )
                                Text(
                                    "تعذّر فتح الصفحة عبر المتصفح المدمج",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary
                                )
                                Text(
                                    "بعض شبكات الإنترنت تتعثر مع DNS الافتراضي في WebView (${errPair.first}). يمكنك فتح الموقع عبر Chrome (يستخدم DoH عبر المنفذ 443 وحسابك المسجّل)، ثم مشاركة الفيديو مباشرة إلى ناقل.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            val target = errPair.second
                                            runCatching {
                                                val i = Intent(Intent.ACTION_VIEW, Uri.parse(target)).apply {
                                                    setPackage("com.android.chrome")
                                                }
                                                ctx.startActivity(i)
                                            }.onFailure {
                                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(target))) }
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color.Black),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.weight(1f).height(40.dp)
                                    ) {
                                        Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("فتح في Chrome", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { controller.reload() },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, CardBorder),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.weight(1f).height(40.dp)
                                    ) {
                                        Text("إعادة المحاولة", fontSize = 11.5.sp, color = TextPrimary, maxLines = 1)
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            val target = errPair.second
                                            if (target.startsWith("http")) onSendPageToCloud(target)
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.55f)),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.weight(1f).height(40.dp)
                                    ) {
                                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("نقل سحابي", fontSize = 11.5.sp, color = BrandBlue, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = { controller.showProxyDialog = true },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, StatusGreen.copy(alpha = 0.55f)),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                        modifier = Modifier.weight(1f).height(40.dp)
                                    ) {
                                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = StatusGreen, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("وكيل مخصص", fontSize = 11.5.sp, color = StatusGreen, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }
            }

        }
    }

    // Open Tabs Switcher Dialog
    if (controller.showTabsSheet) {
        AlertDialog(
            onDismissRequest = { controller.showTabsSheet = false },
            containerColor = CardDark,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("التبويبات المفتوحة (${controller.tabs.size})", style = MaterialTheme.typography.titleMedium)
                    Button(
                        onClick = { controller.openNewTab() },
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color.Black),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تبويب جديد", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
            },
            text = {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(controller.tabs, key = { it.id }) { tab ->
                        val isActive = tab.id == controller.activeTabId
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isActive) AccentPillBg else SurfaceDark,
                            border = BorderStroke(1.dp, if (isActive) BrandBlue else CardBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { controller.switchTab(tab.id) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.Public,
                                    contentDescription = null,
                                    tint = if (isActive) BrandBlue else TextMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        tab.title.ifBlank { "تبويب جديد" },
                                        fontSize = 12.5.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (tab.url.isNotBlank()) {
                                        Text(
                                            hostOf(tab.url).ifBlank { tab.url },
                                            fontSize = 10.5.sp,
                                            color = TextMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { controller.closeTab(tab.id) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { controller.showTabsSheet = false }) {
                    Text("إغلاق", color = TextSecondary)
                }
            }
        )
    }

    // Long-Press / Direct High-Res Image Action Dialog
    val imgClipboardCtx = LocalContext.current
    controller.longPressedImage?.let { imgItem ->
        AlertDialog(
            onDismissRequest = { controller.longPressedImage = null },
            containerColor = CardDark,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.HighQuality, contentDescription = null, tint = BrandBlue)
                    Text("حفظ الصورة بأعلى دقة", style = MaterialTheme.typography.titleMedium)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = imgItem.title,
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (controller.resolvingImage) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandBlue)
                            Text("جارٍ البحث عن النسخة الأصلية بأعلى دقة...", color = TextSecondary, fontSize = 11.5.sp)
                        }
                    } else {
                        val sizePart = if (imgItem.sizeBytes > 0L) "الحجم الأصلي: ${ArabicText.formatBytes(imgItem.sizeBytes)}" else "جاهزة للتحميل المباشر"
                        Text(
                            text = if (controller.longPressedImageUpgraded) "✨ تم استخراج النسخة الأصلية غير المصغّرة • $sizePart" else sizePart,
                            color = if (controller.longPressedImageUpgraded) StatusGreen else TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    Button(
                        onClick = {
                            controller.longPressedImage = null
                            onTransferDetected(imgItem, "phone")
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = StatusGreen),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("تحميل بأعلى دقة للهاتف", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                controller.longPressedImage = null
                                onTransferDetected(imgItem, "drive")
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("درايف", fontSize = 12.sp, color = TextPrimary)
                        }
                        OutlinedButton(
                            onClick = {
                                controller.longPressedImage = null
                                onTransferDetected(imgItem, "telegram")
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Rounded.Send, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تليجرام", fontSize = 12.sp, color = TextPrimary)
                        }
                        OutlinedButton(
                            onClick = {
                                controller.longPressedImage = null
                                onSendImageToStudio(imgItem.url, imgItem.referer, imgItem.cookies, imgItem.title)
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFF34D399).copy(alpha = 0.6f))
                        ) {
                            Icon(Icons.Rounded.Description, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("استوديو", fontSize = 12.sp, color = Color(0xFF34D399))
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = {
                                controller.longPressedImage = null
                                controller.openNewTab(imgItem.url)
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("فتح بتبويب مستقل", fontSize = 11.5.sp, color = BrandBlue) }
                        TextButton(
                            onClick = {
                                val cm = imgClipboardCtx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("Image URL", imgItem.url))
                                controller.longPressedImage = null
                                onStatusMessage("تم نسخ رابط الصورة بأعلى دقة.")
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("نسخ الرابط الأصلي", fontSize = 11.5.sp, color = TextSecondary) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { controller.longPressedImage = null }) {
                    Text("إغلاق", color = TextMuted)
                }
            }
        )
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
                            val isBlob = item.url.startsWith("blob:", ignoreCase = true)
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
                                            val badge = when {
                                                isBlob -> "BLOB • ${item.ext.uppercase()}"
                                                sz.isNotBlank() -> "${item.ext.uppercase()} • $sz"
                                                else -> item.ext.uppercase()
                                            }
                                            Text(
                                                badge,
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
                                                if (isBlob) controller.captureBlobUrl(item.url, item.title, item.mimeType, "phone")
                                                else onTransferDetected(item, "phone")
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
                                                if (isBlob) controller.captureBlobUrl(item.url, item.title, item.mimeType, "drive")
                                                else onTransferDetected(item, "drive")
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
                                                if (isBlob) controller.captureBlobUrl(item.url, item.title, item.mimeType, "telegram")
                                                else onTransferDetected(item, "telegram")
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

    // Browser-Only Smart Bypass & Custom Proxy (HTTP / SOCKS5) Dialog
    if (controller.showProxyDialog) {
        var modeDraft by remember(controller.showProxyDialog) { mutableStateOf(controller.proxyMode) }
        var hostDraft by remember(controller.showProxyDialog) { mutableStateOf(controller.proxyHost) }
        var portDraft by remember(controller.showProxyDialog) { mutableStateOf(controller.proxyPort) }
        var userDraft by remember(controller.showProxyDialog) { mutableStateOf(controller.proxyUser) }
        var passDraft by remember(controller.showProxyDialog) { mutableStateOf(controller.proxyPass) }

        AlertDialog(
            onDismissRequest = { controller.showProxyDialog = false },
            containerColor = CardDark,
            title = {
                Text(
                    "إعدادات العبور والوكيل (للمتصفح فقط)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "يعمل هذا الاتصال داخل متصفح ناقل فقط ولا يؤثر على بقية تطبيقات الهاتف. استخدم العبور المدمج لتجاوز حجب DNS/SNI، أو أدخل وكيل SOCKS5/HTTP لتجاوز حجب العناوين (IP).",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val modes = listOf(
                            "direct" to "مدمج (DoH)",
                            "socks5" to "SOCKS5",
                            "http" to "HTTP"
                        )
                        modes.forEach { (key, label) ->
                            val selected = modeDraft == key
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) StatusGreen.copy(alpha = 0.18f) else SurfaceDark,
                                border = BorderStroke(1.dp, if (selected) StatusGreen else CardBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { modeDraft = key }
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        label,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) StatusGreen else TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    if (modeDraft != "direct") {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            OutlinedTextField(
                                value = hostDraft,
                                onValueChange = { hostDraft = it },
                                label = { Text("عنوان الخادم (Host / IP)", fontSize = 12.sp) },
                                placeholder = { Text("1.2.3.4 أو proxy.example.com", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(2.dp))
                            OutlinedTextField(
                                value = portDraft,
                                onValueChange = { portDraft = it.filter { ch -> ch.isDigit() }.take(5) },
                                label = { Text("المنفذ (Port)", fontSize = 12.sp) },
                                placeholder = { Text("1080", fontSize = 12.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(2.dp))
                            OutlinedTextField(
                                value = userDraft,
                                onValueChange = { userDraft = it },
                                label = { Text("اسم المستخدم (اختياري)", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(2.dp))
                            OutlinedTextField(
                                value = passDraft,
                                onValueChange = { passDraft = it },
                                label = { Text("كلمة المرور (اختياري)", fontSize = 12.sp) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        controller.saveProxySettings(modeDraft, hostDraft, portDraft, userDraft, passDraft)
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color.Black)
                ) {
                    Text("حفظ وتفعيل", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { controller.showProxyDialog = false }) {
                    Text("إلغاء", color = TextSecondary)
                }
            }
        )
    }
}
