package com.alssaedy.teledrive.ui

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alssaedy.teledrive.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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

private val browserProbeClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
}

internal const val MOBILE_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

private val QUICK_SITES = listOf(
    "Google Flow" to "https://labs.google/fx/tools/flow",
    "فيسبوك" to "https://m.facebook.com",
    "إنستغرام" to "https://www.instagram.com",
    "تيك توك" to "https://www.tiktok.com",
    "يوتيوب" to "https://m.youtube.com",
    "إكس" to "https://x.com"
)

private fun normalizeInputToUrl(raw: String): String {
    val t = raw.trim()
    if (t.isBlank()) return "https://www.google.com"
    if (t.startsWith("http://", true) || t.startsWith("https://", true)) return t
    if (!t.contains(" ") && t.contains(".") && t.length >= 4) return "https://$t"
    return "https://www.google.com/search?q=${URLEncoder.encode(t, "UTF-8")}"
}

private fun looksLikeMediaOrFileUrl(url: String): Pair<String, String>? {
    val low = url.lowercase(Locale.US)
    if (!low.startsWith("http://") && !low.startsWith("https://")) return null
    if (low.contains(".js?") || low.endsWith(".js") || low.endsWith(".css") || low.contains(".css?")) return null
    if (low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp") || low.endsWith(".svg") || low.endsWith(".ico") || low.endsWith(".woff2")) return null
    if (low.contains("google-analytics") || low.contains("doubleclick") || low.contains("favicon")) return null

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
        low.contains("storage.googleapis.com") && (low.contains("video") || low.contains("veo") || low.contains("flow") || low.contains(".mp4") || low.contains("signature=")) ->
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
        cleanPage.isNotBlank() -> "$cleanPage.$ext"
        urlName.isNotBlank() -> urlName
        else -> "media_${System.currentTimeMillis() % 100000}.$ext"
    }
}

private suspend fun probeMediaMeta(url: String, cookies: String, referer: String): Pair<Long, String> = withContext(Dispatchers.IO) {
    runCatching {
        val b = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", MOBILE_CHROME_UA)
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SmartMediaBrowserDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onTransferDetected: (DetectedMediaItem, String) -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var addressInput by remember { mutableStateOf(initialUrl.ifBlank { "https://labs.google/fx/tools/flow" }) }
    var currentUrl by remember { mutableStateOf(normalizeInputToUrl(addressInput)) }
    var currentTitle by remember { mutableStateOf("المتصفح الذكي") }
    var loadProgress by remember { mutableStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    var detectedItems by remember { mutableStateOf<List<DetectedMediaItem>>(emptyList()) }
    val seenKeys = remember { mutableSetOf<String>() }
    var showDetectedSheet by remember { mutableStateOf(false) }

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
        detectedItems = listOf(item) + detectedItems.take(39)

        if (sizeHint <= 0L && extHint != "m3u8") {
            scope.launch {
                val (probedLen, probedMime) = probeMediaMeta(rawUrl, cookies, referer)
                if (probedLen > 0L || probedMime.isNotBlank()) {
                    // Skip tiny tracking/thumbnail segments (< 40 KB)
                    if (probedLen in 1L..39_999L && (probedMime.startsWith("image/") || probedMime.startsWith("text/"))) {
                        detectedItems = detectedItems.filterNot { it.url == rawUrl }
                        return@launch
                    }
                    detectedItems = detectedItems.map { existing ->
                        if (existing.url == rawUrl) {
                            existing.copy(
                                sizeBytes = if (probedLen > 0L) probedLen else existing.sizeBytes,
                                mimeType = if (probedMime.isNotBlank() && !probedMime.contains("octet-stream")) probedMime else existing.mimeType
                            )
                        } else existing
                    }
                }
            }
        }
    }

    fun scanPageDom() {
        val wv = webViewRef ?: return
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

    BackHandler {
        when {
            showDetectedSheet -> showDetectedSheet = false
            webViewRef?.canGoBack() == true -> webViewRef?.goBack()
            else -> onDismiss()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false)
    ) {
        Scaffold(
            containerColor = SurfaceDark,
            topBar = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(CardDark)
                        .statusBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    // Address & Search bar
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(20.dp))
                        }
                        OutlinedTextField(
                            value = addressInput,
                            onValueChange = { addressInput = it },
                            placeholder = { Text("ابحث أو الصق رابط أي موقع...", fontSize = 12.sp, color = TextMuted) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(color = TextPrimary),
                            shape = RoundedCornerShape(10.dp),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    val target = normalizeInputToUrl(addressInput)
                                    currentUrl = target
                                    addressInput = target
                                    webViewRef?.loadUrl(target)
                                }
                            ),
                            trailingIcon = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    IconButton(
                                        onClick = {
                                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty().trim()
                                            if (clip.isNotBlank()) {
                                                val target = normalizeInputToUrl(clip)
                                                addressInput = target
                                                currentUrl = target
                                                webViewRef?.loadUrl(target)
                                            }
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.ContentPaste, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            val target = normalizeInputToUrl(addressInput)
                                            currentUrl = target
                                            addressInput = target
                                            webViewRef?.loadUrl(target)
                                        },
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Icon(Icons.Rounded.Search, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    // Quick site shortcuts + nav controls
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(onClick = { webViewRef?.goBack() }, enabled = canGoBack, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.ArrowForward, contentDescription = null, tint = if (canGoBack) TextPrimary else TextMuted, modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { webViewRef?.goForward() }, enabled = canGoForward, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = null, tint = if (canGoForward) TextPrimary else TextMuted, modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { webViewRef?.reload() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { scanPageDom() }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.TravelExplore, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(17.dp))
                        }

                        QUICK_SITES.forEach { (label, siteUrl) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SurfaceDark,
                                border = BorderStroke(1.dp, CardBorder),
                                modifier = Modifier.clickable {
                                    addressInput = siteUrl
                                    currentUrl = siteUrl
                                    webViewRef?.loadUrl(siteUrl)
                                }
                            ) {
                                Text(
                                    label,
                                    fontSize = 11.sp,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    if (loadProgress in 1..99) {
                        Spacer(Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { loadProgress / 100f },
                            modifier = Modifier.fillMaxWidth().height(2.dp),
                            color = BrandBlue,
                            trackColor = CardBorder
                        )
                    }
                }
            }
        ) { pad ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(pad)
            ) {
                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            webViewRef = this
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = MOBILE_CHROME_UA
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    loadProgress = newProgress
                                }

                                override fun onReceivedTitle(view: WebView?, title: String?) {
                                    if (!title.isNullOrBlank()) currentTitle = title
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    if (!url.isNullOrBlank()) {
                                        currentUrl = url
                                        addressInput = url
                                    }
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    scanPageDom()
                                }

                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): WebResourceResponse? {
                                    val reqUrl = request?.url?.toString().orEmpty()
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

                            loadUrl(currentUrl)
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Floating Detected Media Tray Pill
                Surface(
                    shape = CircleShape,
                    color = if (detectedItems.isNotEmpty()) BrandBlue else CardDark.copy(alpha = 0.92f),
                    border = if (detectedItems.isEmpty()) BorderStroke(1.dp, CardBorder) else null,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp)
                        .clickable {
                            scanPageDom()
                            showDetectedSheet = true
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (detectedItems.isNotEmpty()) Icons.Rounded.Download else Icons.Rounded.TravelExplore,
                            contentDescription = null,
                            tint = if (detectedItems.isNotEmpty()) Color.Black else BrandBlue,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (detectedItems.isNotEmpty())
                                "تم اكتشاف ${detectedItems.size} ملفات — عرض وتحميل"
                            else
                                "فحص الوسائط في هذه الصفحة",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (detectedItems.isNotEmpty()) Color.Black else TextPrimary
                        )
                    }
                }
            }
        }

        // Detected Media Picker Bottom Sheet
        if (showDetectedSheet) {
            AlertDialog(
                onDismissRequest = { showDetectedSheet = false },
                containerColor = CardDark,
                title = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("الملفات المكتشفة (${detectedItems.size})", style = MaterialTheme.typography.titleMedium)
                        if (detectedItems.isNotEmpty()) {
                            TextButton(onClick = {
                                detectedItems = emptyList()
                                seenKeys.clear()
                            }) {
                                Text("مسح", color = StatusRed, fontSize = 12.sp)
                            }
                        }
                    }
                },
                text = {
                    if (detectedItems.isEmpty()) {
                        Text(
                            "شغّل الفيديو أو اضغط زر التنزيل داخل الموقع ليتم التقاط الملف تلقائياً هنا، ويمكنك بعدها إرساله إلى الهاتف أو درايف أو تليجرام.",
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
                            items(detectedItems, key = { it.url }) { item ->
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
                                                    showDetectedSheet = false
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
                                                    showDetectedSheet = false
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
                                                    showDetectedSheet = false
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
                    TextButton(onClick = { showDetectedSheet = false }) {
                        Text("إغلاق", color = TextSecondary)
                    }
                }
            )
        }
    }
}
