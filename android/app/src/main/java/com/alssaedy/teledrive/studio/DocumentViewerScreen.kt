package com.alssaedy.teledrive.studio

import androidx.activity.compose.BackHandler
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alssaedy.teledrive.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DocumentViewerDialog(
    pdfUri: Uri,
    title: String,
    onDismiss: () -> Unit,
    onEditInStudio: ((Uri) -> Unit)? = null,
    onUploadToDrive: ((Uri, String) -> Unit)? = null,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pageCount by remember(pdfUri) { mutableIntStateOf(0) }
    var currentPage by remember(pdfUri) { mutableIntStateOf(0) }
    var readingMode by remember { mutableIntStateOf(0) } // 0=normal, 1=dark, 2=sepia
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isLoadingPage by remember { mutableStateOf(true) }
    var showThumbs by remember { mutableStateOf(true) }
    var isContinuousScroll by remember { mutableStateOf(false) }
    val continuousListState = rememberLazyListState()
    var scale by remember { mutableFloatStateOf(1f) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var extractedText by remember { mutableStateOf<String?>(null) }
    var extracting by remember { mutableStateOf(false) }
    var showToolsMenu by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var searchMatches by remember(pdfUri) { mutableStateOf<List<DocumentStudioEngine.PdfSearchMatch>>(emptyList()) }
    var activeMatchIdx by remember(pdfUri) { mutableIntStateOf(0) }
    var hasSearched by remember(pdfUri) { mutableStateOf(false) }

    val jumpToPage: (Int) -> Unit = { target ->
        val clamped = target.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        currentPage = clamped
        if (isContinuousScroll) {
            scope.launch { continuousListState.scrollToItem(clamped) }
        }
    }

    val executeSearch: () -> Unit = {
        val q = searchQuery.trim()
        if (q.isNotEmpty() && !isSearching) {
            isSearching = true
            hasSearched = true
            scope.launch {
                val res = runCatching { DocumentStudioEngine.searchPdfPages(context, pdfUri, q) }
                    .getOrDefault(emptyList())
                searchMatches = res
                activeMatchIdx = 0
                isSearching = false
                if (res.isNotEmpty()) {
                    jumpToPage(res[0].pageIndex)
                }
            }
        }
    }

    LaunchedEffect(pdfUri) {
        val count = withContext(Dispatchers.IO) {
            DocumentStudioEngine.getPdfPageCount(context, pdfUri)
        }
        pageCount = count
        val savedPage = RecentDocumentsStore.getLastPage(context, pdfUri)
            .coerceIn(0, (count - 1).coerceAtLeast(0))
        currentPage = savedPage
        if (count > 0) {
            RecentDocumentsStore.record(context, pdfUri, title, savedPage, count)
        }
    }

    LaunchedEffect(pdfUri, currentPage, pageCount) {
        if (pageCount > 0) {
            RecentDocumentsStore.record(context, pdfUri, title, currentPage, pageCount)
        }
    }

    LaunchedEffect(isContinuousScroll, pageCount) {
        if (isContinuousScroll && pageCount > 0) {
            continuousListState.scrollToItem(currentPage.coerceIn(0, pageCount - 1))
        }
    }

    LaunchedEffect(isContinuousScroll, continuousListState) {
        if (!isContinuousScroll) return@LaunchedEffect
        snapshotFlow { continuousListState.firstVisibleItemIndex }.collect { idx ->
            if (pageCount > 0 && idx in 0 until pageCount && idx != currentPage) {
                currentPage = idx
            }
        }
    }

    LaunchedEffect(pdfUri, currentPage, readingMode, pageCount, isContinuousScroll) {
        if (pageCount <= 0 || isContinuousScroll) return@LaunchedEffect
        isLoadingPage = true
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        val bmp = withContext(Dispatchers.IO) {
            DocumentStudioEngine.renderPdfPageBitmap(
                context = context,
                pdfUri = pdfUri,
                pageIndex = currentPage,
                targetWidthPx = 1440,
                readingMode = readingMode
            )
        }
        pageBitmap = bmp
        isLoadingPage = false
    }

    val modeLabel = when (readingMode) {
        1 -> "ليلي"
        2 -> "دافئ"
        else -> "عادي"
    }
    val viewerBg = when (readingMode) {
        1 -> Color(0xFF0A0F1A)
        2 -> Color(0xFF2B241B)
        else -> Color(0xFF111827)
    }

    BackHandler(onBack = onDismiss)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = viewerBg
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(viewerBg)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Clean 1-line Top Pro HUD Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0F172A))
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "إغلاق", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = title.ifBlank { "مستند PDF" },
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (pageCount > 0) "صفحة ${currentPage + 1} من $pageCount • $modeLabel" else "جارٍ التحميل...",
                        color = TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
                IconButton(onClick = {
                    showSearchBar = !showSearchBar
                    if (!showSearchBar) {
                        searchMatches = emptyList()
                        hasSearched = false
                    }
                }) {
                    Icon(
                        Icons.Rounded.Search,
                        contentDescription = "بحث في المستند",
                        tint = if (showSearchBar) BrandBlue else TextSecondary
                    )
                }
                IconButton(onClick = { isContinuousScroll = !isContinuousScroll }) {
                    Icon(
                        if (isContinuousScroll) Icons.Rounded.ViewCarousel else Icons.Rounded.ViewDay,
                        contentDescription = if (isContinuousScroll) "صفحة بصفحة" else "تمرير عمودي",
                        tint = if (isContinuousScroll) Color(0xFF34D399) else TextSecondary
                    )
                }
                IconButton(onClick = { readingMode = (readingMode + 1) % 3 }) {
                    Icon(
                        when (readingMode) {
                            1 -> Icons.Rounded.DarkMode
                            2 -> Icons.Rounded.WbSunny
                            else -> Icons.Rounded.BrightnessAuto
                        },
                        contentDescription = "وضع القراءة",
                        tint = Color(0xFF60A5FA)
                    )
                }
                Box {
                    IconButton(onClick = { showToolsMenu = true }) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "أدوات", tint = Color.White)
                    }
                    DropdownMenu(
                        expanded = showToolsMenu,
                        onDismissRequest = { showToolsMenu = false },
                        modifier = Modifier.background(CardDark)
                    ) {
                        DropdownMenuItem(
                            text = { Text("استخراج النص", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.TextSnippet, contentDescription = null, tint = Color(0xFF34D399)) },
                            onClick = {
                                showToolsMenu = false
                                if (extracting) return@DropdownMenuItem
                                extracting = true
                                scope.launch {
                                    val txt = runCatching { DocumentStudioEngine.extractPdfText(context, pdfUri) }.getOrDefault("")
                                    extracting = false
                                    extractedText = txt.ifBlank { "لا يوجد نص قابل للاستخراج في هذا المستند (قد يكون مصوّراً)." }
                                }
                            }
                        )
                        if (onEditInStudio != null) {
                            DropdownMenuItem(
                                text = { Text("تحرير وتقسيم في الاستوديو", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null, tint = Color(0xFFFBBF24)) },
                                onClick = {
                                    showToolsMenu = false
                                    onDismiss()
                                    onEditInStudio(pdfUri)
                                }
                            )
                        }
                        if (onUploadToDrive != null) {
                            DropdownMenuItem(
                                text = { Text("رفع إلى جوجل درايف", color = Color.White) },
                                leadingIcon = { Icon(Icons.Rounded.CloudUpload, contentDescription = null, tint = BrandBlue) },
                                onClick = {
                                    showToolsMenu = false
                                    onUploadToDrive(pdfUri, title)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("مشاركة المستند", color = Color.White) },
                            leadingIcon = { Icon(Icons.Rounded.Share, contentDescription = null, tint = Color.White) },
                            onClick = {
                                showToolsMenu = false
                                runCatching {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "application/pdf"
                                        putExtra(Intent.EXTRA_STREAM, pdfUri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "مشاركة المستند"))
                                }.onFailure { onMessage("تعذّر مشاركة الملف.") }
                            }
                        )
                    }
                }
            }

            if (showSearchBar) {
                Surface(color = Color(0xFF111C31)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("بحث في النص...", color = TextMuted, fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                textStyle = LocalTextStyle.current.copy(color = Color.White, fontSize = 13.sp),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { executeSearch() }),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = BrandBlue,
                                    unfocusedBorderColor = CardBorder,
                                    focusedContainerColor = Color(0xFF0B1220),
                                    unfocusedContainerColor = Color(0xFF0B1220)
                                )
                            )
                            if (isSearching) {
                                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = BrandBlue)
                            } else {
                                IconButton(
                                    onClick = { executeSearch() },
                                    enabled = searchQuery.isNotBlank(),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Icon(Icons.Rounded.Search, contentDescription = "ابحث", tint = BrandBlue)
                                }
                            }
                            if (searchMatches.isNotEmpty()) {
                                Text(
                                    text = "${activeMatchIdx + 1}/${searchMatches.size}",
                                    color = Color(0xFF34D399),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                IconButton(
                                    onClick = {
                                        activeMatchIdx = (activeMatchIdx - 1 + searchMatches.size) % searchMatches.size
                                        jumpToPage(searchMatches[activeMatchIdx].pageIndex)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "السابق", tint = Color.White)
                                }
                                IconButton(
                                    onClick = {
                                        activeMatchIdx = (activeMatchIdx + 1) % searchMatches.size
                                        jumpToPage(searchMatches[activeMatchIdx].pageIndex)
                                    },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "التالي", tint = Color.White)
                                }
                            } else if (hasSearched && !isSearching) {
                                Text("0", color = StatusAmber, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (searchMatches.isNotEmpty() && activeMatchIdx in searchMatches.indices) {
                            val m = searchMatches[activeMatchIdx]
                            Text(
                                text = "ص ${m.pageIndex + 1} (${m.matchCount}): ...${m.snippet}...",
                                color = TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (hasSearched && !isSearching && searchMatches.isEmpty()) {
                            Text(
                                text = "لا توجد نتائج مطابقة (أو المستند مصوّر بدون طبقة نص).",
                                color = TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // Zoomable & Pannable Main Canvas
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            scale = newScale
                            if (newScale > 1f) {
                                offsetX = (offsetX + pan.x).coerceIn(-1200f * newScale, 1200f * newScale)
                                offsetY = (offsetY + pan.y).coerceIn(-1600f * newScale, 1600f * newScale)
                            } else {
                                offsetX = 0f
                                offsetY = 0f
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.2f) {
                                    scale = 1f; offsetX = 0f; offsetY = 0f
                                } else {
                                    scale = 2.4f
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isContinuousScroll && pageCount > 0) {
                    LazyColumn(
                        state = continuousListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX
                            ),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(pageCount, key = { it }) { pIdx ->
                            ContinuousPdfPageItem(
                                pdfUri = pdfUri,
                                pageIndex = pIdx,
                                readingMode = readingMode
                            )
                        }
                    }
                } else if (isLoadingPage || pageBitmap == null) {
                    CircularProgressIndicator(color = BrandBlue)
                } else {
                    Image(
                        bitmap = pageBitmap!!.asImageBitmap(),
                        contentDescription = "صفحة ${currentPage + 1}",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp)
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offsetX,
                                translationY = offsetY
                            )
                    )
                }

                // Floating Previous / Next Controls when not zoomed
                if (pageCount > 1 && scale <= 1.05f) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 12.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0xCC0F172A))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { if (currentPage > 0) currentPage-- },
                            enabled = currentPage > 0
                        ) {
                            Icon(Icons.Rounded.ChevronRight, contentDescription = "السابقة", tint = if (currentPage > 0) Color.White else TextMuted)
                        }
                        Text(
                            text = "صفحة ${currentPage + 1} من $pageCount",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp)
                        )
                        IconButton(
                            onClick = { if (currentPage < pageCount - 1) currentPage++ },
                            enabled = currentPage < pageCount - 1
                        ) {
                            Icon(Icons.Rounded.ChevronLeft, contentDescription = "التالية", tint = if (currentPage < pageCount - 1) Color.White else TextMuted)
                        }
                        IconButton(onClick = { showThumbs = !showThumbs }) {
                            Icon(
                                if (showThumbs) Icons.Rounded.ViewCarousel else Icons.Rounded.Fullscreen,
                                contentDescription = "الشريط المصغّر",
                                tint = BrandBlue
                            )
                        }
                    }
                }
            }

            // Bottom Thumbnail Scrubber & Quick Upload Bar
            if (showThumbs && pageCount > 1) {
                Surface(color = Color(0xFF0F172A)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Slider(
                            value = currentPage.toFloat(),
                            onValueChange = { val target = it.toInt().coerceIn(0, pageCount - 1); currentPage = target; if (isContinuousScroll) scope.launch { continuousListState.scrollToItem(target) } },
                            valueRange = 0f..(pageCount - 1).coerceAtLeast(1).toFloat(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(24.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = BrandBlue,
                                activeTrackColor = BrandBlue
                            )
                        )
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed((0 until pageCount).toList()) { _, pIdx ->
                                val selected = pIdx == currentPage
                                ViewerThumbCell(
                                    pdfUri = pdfUri,
                                    pageIndex = pIdx,
                                    selected = selected,
                                    readingMode = readingMode,
                                    onClick = { currentPage = pIdx; if (isContinuousScroll) scope.launch { continuousListState.scrollToItem(pIdx) } }
                                )
                            }
                        }
                    }
                }
            } else if (onUploadToDrive != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0F172A))
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.Center
                ) {
                    Button(
                        onClick = { onUploadToDrive(pdfUri, title) },
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("رفع المستند إلى درايف")
                    }
                }
            }
        }
    }

    if (extractedText != null) {
        AlertDialog(
            onDismissRequest = { extractedText = null },
            containerColor = CardDark,
            title = { Text("النص المستخرج", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(extractedText.orEmpty(), color = Color(0xFFE2E8F0), fontSize = 13.sp, lineHeight = 20.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("PDF Text", extractedText.orEmpty()))
                    onMessage("تم نسخ النص المستخرج.")
                }) {
                    Text("نسخ الكل", color = BrandBlue)
                }
            },
            dismissButton = {
                TextButton(onClick = { extractedText = null }) {
                    Text("إغلاق", color = TextMuted)
                }
            }
        )
    }
}

@Composable
private fun ViewerThumbCell(
    pdfUri: Uri,
    pageIndex: Int,
    selected: Boolean,
    readingMode: Int,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    var thumb by remember(pdfUri, pageIndex, readingMode) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pdfUri, pageIndex, readingMode) {
        thumb = withContext(Dispatchers.IO) {
            DocumentStudioEngine.renderPdfPageBitmap(context, pdfUri, pageIndex, targetWidthPx = 140, readingMode = readingMode)
        }
    }
    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 68.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF1E293B))
            .border(if (selected) 2.dp else 1.dp, if (selected) BrandBlue else Color(0xFF334155), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb!!.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Text(
            text = "${pageIndex + 1}",
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .background(Color(0xAA000000))
                .fillMaxWidth()
                .padding(vertical = 1.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}


@Composable
private fun ContinuousPdfPageItem(
    pdfUri: Uri,
    pageIndex: Int,
    readingMode: Int
) {
    val context = LocalContext.current
    var bmp by remember(pdfUri, pageIndex, readingMode) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(pdfUri, pageIndex, readingMode) {
        bmp = withContext(Dispatchers.IO) {
            DocumentStudioEngine.renderPdfPageBitmap(
                context = context,
                pdfUri = pdfUri,
                pageIndex = pageIndex,
                targetWidthPx = 1200,
                readingMode = readingMode
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 420.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF141923)),
        contentAlignment = Alignment.Center
    ) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = "صفحة ${pageIndex + 1}",
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            CircularProgressIndicator(
                color = BrandBlue,
                strokeWidth = 2.dp,
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = "${pageIndex + 1}",
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0x99000000))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
