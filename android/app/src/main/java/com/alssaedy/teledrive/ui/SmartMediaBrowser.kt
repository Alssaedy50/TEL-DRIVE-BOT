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
