package com.alssaedy.teledrive.ui

import android.annotation.SuppressLint
import android.content.Intent
import java.io.File
import androidx.core.content.FileProvider
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alssaedy.teledrive.BuildConfig
import com.alssaedy.teledrive.data.DriveFileItem
import com.alssaedy.teledrive.data.DriveFolder
import com.alssaedy.teledrive.data.MediaFormatOption
import com.alssaedy.teledrive.data.TransferJob
import com.alssaedy.teledrive.data.UserSettings
import com.alssaedy.teledrive.ui.theme.*


@Composable
fun HomeScreen(
    state: MainUiState,
    onUrlChange: (String) -> Unit,
    onDestinationChange: (String) -> Unit,
    onQualityChange: (String) -> Unit,
    onSelectTransferFolder: (String?, String?) -> Unit,
    onListSubfolders: suspend (String) -> List<DriveFolder> = { emptyList() },
    onTogglePlaylistItem: (String) -> Unit = {},
    onSelectAllPlaylist: () -> Unit = {},
    onClearPlaylist: () -> Unit = {},
    onTogglePlaylistSubfolder: (Boolean) -> Unit = {},
    onPickLocalFile: () -> Unit = {},
    onInspect: () -> Unit,
    onStart: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val inspected = state.inspectResult
    var showFolderPicker by remember { mutableStateOf(false) }

    if (showFolderPicker) {
        var pickerStack by remember { mutableStateOf<List<DriveFolder>>(emptyList()) }
        var pickerItems by remember { mutableStateOf(state.folders) }
        var pickerLoading by remember { mutableStateOf(false) }

        LaunchedEffect(pickerStack.lastOrNull()?.id) {
            val current = pickerStack.lastOrNull()
            if (current == null) {
                pickerItems = state.folders
                pickerLoading = false
            } else {
                pickerLoading = true
                pickerItems = onListSubfolders(current.id)
                pickerLoading = false
            }
        }

        val currentParent = pickerStack.lastOrNull()
        AlertDialog(
            onDismissRequest = { showFolderPicker = false },
            containerColor = CardDark,
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            title = {
                Column {
                    Text("اختر مجلد الحفظ بدقة", style = MaterialTheme.typography.titleMedium)
                    if (currentParent != null) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            Text(
                                "درايف",
                                fontSize = 11.5.sp,
                                color = BrandBlue,
                                modifier = Modifier.clickable { pickerStack = emptyList() }
                            )
                            pickerStack.forEachIndexed { i, crumb ->
                                Text(" ‹ ", fontSize = 11.5.sp, color = TextMuted)
                                Text(
                                    crumb.name,
                                    fontSize = 11.5.sp,
                                    color = if (i == pickerStack.lastIndex) TextPrimary else BrandBlue,
                                    fontWeight = if (i == pickerStack.lastIndex) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.clickable { pickerStack = pickerStack.take(i + 1) }
                                )
                            }
                        }
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (currentParent != null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AccentPillBg,
                            border = BorderStroke(1.dp, AccentPillBorder),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val pathLabel = pickerStack.joinToString(" / ") { it.name }
                                    onSelectTransferFolder(currentParent.id, pathLabel)
                                    showFolderPicker = false
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "حفظ داخل «${currentParent.name}»",
                                    color = BrandBlue,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    when {
                        pickerLoading -> Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                        }
                        pickerItems.isEmpty() -> Text(
                            if (currentParent != null) "لا توجد مجلدات فرعية هنا. اضغط «حفظ داخل» بالأعلى." else "لا توجد مجلدات محمّلة بعد.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                        else -> LazyColumn(
                            modifier = Modifier.heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(pickerItems, key = { it.id }) { folder ->
                                val activeId = state.transferFolderId ?: state.profile.settings.defaultFolderId
                                val isSelected = activeId == folder.id
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isSelected) AccentPillBg else CardElevated,
                                    border = BorderStroke(1.dp, if (isSelected) AccentPillBorder else CardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .clickable {
                                                val pathLabel = (pickerStack + folder).joinToString(" / ") { it.name }
                                                onSelectTransferFolder(folder.id, pathLabel)
                                                showFolderPicker = false
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = if (isSelected) BrandBlue else TextMuted, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            folder.name,
                                            color = if (isSelected) BrandBlue else TextPrimary,
                                            modifier = Modifier.weight(1f),
                                            fontSize = 12.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        TextButton(
                                            onClick = { pickerStack = pickerStack + folder },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            modifier = Modifier.height(28.dp)
                                        ) {
                                            Text("فتح ‹", fontSize = 11.sp, color = BrandTeal)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                if (pickerStack.isNotEmpty()) {
                    TextButton(onClick = { pickerStack = pickerStack.dropLast(1) }) {
                        Text("رجوع", color = TextSecondary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFolderPicker = false }) {
                    Text("إغلاق", color = BrandBlue)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Refined Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CardElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CloudSync,
                            contentDescription = null,
                            tint = BrandBlue,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("إكتفاء", style = MaterialTheme.typography.titleLarge)
                        Text("نقل سحابي ومباشر", style = MaterialTheme.typography.bodySmall)
                    }
                }

                // Connection status pill
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = CardDark,
                    border = BorderStroke(1.dp, CardBorder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (state.serverOnline) StatusGreen else StatusAmber)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (state.serverOnline) "متصل" else "جاري الاتصال",
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // URL Input Card
        item {
            RefinedCard {
                Text(
                    "الرابط",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                OutlinedTextField(
                    value = state.inputUrl,
                    onValueChange = onUrlChange,
                    placeholder = {
                        Text(
                            "الصق رابط فيديو أو ملف هنا...",
                            fontSize = 13.sp,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentPillBorder,
                        unfocusedBorderColor = CardBorder,
                        focusedContainerColor = CardElevated,
                        unfocusedContainerColor = CardElevated,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (state.inputUrl.isNotEmpty()) {
                                IconButton(onClick = { onUrlChange("") }, modifier = Modifier.size(34.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(17.dp))
                                }
                            } else {
                                TextButton(
                                    onClick = {
                                        val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                        if (pasted.isNotBlank()) onUrlChange(pasted)
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                ) {
                                    Text("لصق", fontSize = 12.sp, color = BrandBlue, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(12.dp))

                // Segmented Destination Bar (Studio-inspired 3-pill bar)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardElevated,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        val dests = listOf(
                            Triple("drive", ArabicText.DEST_DRIVE, Icons.Rounded.CloudUpload),
                            Triple("telegram", ArabicText.DEST_TELEGRAM, Icons.AutoMirrored.Rounded.Send),
                            Triple("phone", ArabicText.DEST_PHONE, Icons.Rounded.PhoneAndroid)
                        )
                        dests.forEach { (key, label, icon) ->
                            val selected = state.selectedDestination == key
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(if (selected) AccentPillBg else Color.Transparent)
                                    .clickable { onDestinationChange(key) },
                                contentAlignment = Alignment.Center
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        icon,
                                        contentDescription = null,
                                        tint = if (selected) BrandBlue else TextMuted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        label,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) BrandBlue else TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }

                // Per-transfer target Drive folder selector
                if (state.selectedDestination == "drive" && state.profile.driveLinked) {
                    Spacer(Modifier.height(10.dp))
                    val activeFolderName = state.transferFolderName ?: state.profile.settings.defaultFolderName
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CardElevated,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showFolderPicker = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "مجلد الحفظ: $activeFolderName",
                                    fontSize = 12.sp,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text("تغيير", fontSize = 11.5.sp, color = BrandBlue, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Direct phone file upload shortcut when transferring to Drive or Telegram
                if (state.selectedDestination != "phone" && state.inputUrl.isBlank()) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onPickLocalFile,
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, CardBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = CardElevated,
                            contentColor = TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            if (state.selectedDestination == "telegram") "رفع ملف من الهاتف إلى تليجرام"
                            else "رفع ملف من الهاتف إلى درايف",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Inspect button when URL is typed but not inspected yet
                if (state.inputUrl.trim().startsWith("http") && inspected == null && !state.isInspecting) {
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onInspect,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AccentPillBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = AccentPillBg.copy(alpha = 0.45f),
                            contentColor = BrandBlue
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ArabicText.BTN_INSPECT, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Loading state while inspecting URL
        if (state.isInspecting) {
            item {
                RefinedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = BrandBlue,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "جارٍ التعرف على الرابط وجلب الصيغ والأحجام الحقيقية...",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // Real Metadata & Formats Card — ONLY shown AFTER inspection completes!
        if (inspected != null) {
            item {
                RefinedCard(borderColor = AccentPillBorder) {
                    // Platform + Duration row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = AccentPillBg
                        ) {
                            Text(
                                inspected.platformAr,
                                color = BrandBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        if (inspected.durationSec > 0) {
                            Text(
                                "المدة: ${ArabicText.formatDuration(inspected.durationSec)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text(
                        inspected.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (inspected.author.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            inspected.author,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Playlist videos selector
                    if (inspected.isPlaylist && inspected.playlistItems.isNotEmpty()) {
                        val selectedCount = inspected.playlistItems.count { it.url in state.selectedPlaylistUrls }
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = CardBorder)
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "الفيديوهات المختارة: $selectedCount / ${inspected.playlistItems.size}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = BrandBlue
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(
                                    onClick = onSelectAllPlaylist,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("تحديد الكل", fontSize = 11.sp, color = BrandTeal)
                                }
                                TextButton(
                                    onClick = onClearPlaylist,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text("إلغاء", fontSize = 11.sp, color = TextMuted)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CardElevated,
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 210.dp)
                            ) {
                                items(inspected.playlistItems.size, key = { inspected.playlistItems[it].url }) { idx ->
                                    val item = inspected.playlistItems[idx]
                                    val checked = item.url in state.selectedPlaylistUrls
                                    val estSize = com.alssaedy.teledrive.data.estimateMediaBytes(item.durationSec, state.selectedQuality)
                                    Column {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(if (checked) AccentPillBg.copy(alpha = 0.28f) else Color.Transparent)
                                                .clickable { onTogglePlaylistItem(item.url) }
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = checked,
                                                onCheckedChange = { onTogglePlaylistItem(item.url) },
                                                modifier = Modifier.size(18.dp),
                                                colors = CheckboxDefaults.colors(
                                                    checkedColor = BrandBlue,
                                                    uncheckedColor = TextMuted
                                                )
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "${idx + 1}. ${item.title}",
                                                    fontSize = 11.5.sp,
                                                    color = if (checked) TextPrimary else TextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (item.durationSec > 0 || estSize > 0L) {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        if (item.durationSec > 0) {
                                                            Text(ArabicText.formatDuration(item.durationSec), fontSize = 10.sp, color = TextMuted)
                                                        }
                                                        if (estSize > 0L) {
                                                            Text("• ~${ArabicText.formatBytes(estSize)}", fontSize = 10.sp, color = BrandTeal)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        if (idx < inspected.playlistItems.lastIndex) {
                                            HorizontalDivider(color = CardBorder.copy(alpha = 0.55f), thickness = 0.6.dp)
                                        }
                                    }
                                }
                            }
                        }
                        if (state.selectedDestination == "drive") {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onTogglePlaylistSubfolder(!state.createPlaylistSubfolder) },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "إنشاء مجلد فرعي باسم القائمة تلقائياً في درايف",
                                    fontSize = 11.5.sp,
                                    color = TextSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Switch(
                                    checked = state.createPlaylistSubfolder,
                                    onCheckedChange = onTogglePlaylistSubfolder
                                )
                            }
                        }
                    }

                    // Real available formats with real sizes
                    if (inspected.formats.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = CardBorder)
                        Spacer(Modifier.height(10.dp))
                        val selectedDur = if (inspected.isPlaylist) {
                            inspected.playlistItems.filter { it.url in state.selectedPlaylistUrls }.sumOf { it.durationSec }
                        } else inspected.durationSec
                        val videoFormats = inspected.formats.filter { !it.isAudioOnly }
                        val audioFormats = inspected.formats.filter { it.isAudioOnly }

                        if (videoFormats.isNotEmpty()) {
                            Text(
                                if (inspected.isDirectFile) "تفاصيل الملف" else "جودة الفيديو",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                videoFormats.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        pair.forEach { fmt ->
                                            val dynBytes = when {
                                                inspected.isPlaylist -> com.alssaedy.teledrive.data.estimateMediaBytes(selectedDur, fmt.quality)
                                                fmt.estimatedBytes > 0L -> fmt.estimatedBytes
                                                selectedDur > 0 -> com.alssaedy.teledrive.data.estimateMediaBytes(selectedDur, fmt.quality)
                                                else -> 0L
                                            }
                                            val cleanLabel = fmt.labelAr
                                                .replace("أفضل جودة متاحة", "أفضل جودة")
                                                .replace(" (MP4)", "")
                                                .replace("فيديو ", "")
                                            val displayOpt = fmt.copy(labelAr = cleanLabel, estimatedBytes = dynBytes)
                                            FormatOptionTile(
                                                option = displayOpt,
                                                isEstimate = inspected.isPlaylist || (fmt.estimatedBytes <= 0L && dynBytes > 0L),
                                                selected = state.selectedQuality == fmt.quality,
                                                onClick = { onQualityChange(fmt.quality) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }

                        if (audioFormats.isNotEmpty()) {
                            if (videoFormats.isNotEmpty()) Spacer(Modifier.height(10.dp))
                            Text(
                                "صيغ الصوت",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.padding(bottom = 6.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                audioFormats.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        pair.forEach { fmt ->
                                            val dynBytes = when {
                                                inspected.isPlaylist -> com.alssaedy.teledrive.data.estimateMediaBytes(selectedDur, fmt.quality)
                                                fmt.estimatedBytes > 0L -> fmt.estimatedBytes
                                                selectedDur > 0 -> com.alssaedy.teledrive.data.estimateMediaBytes(selectedDur, fmt.quality)
                                                else -> 0L
                                            }
                                            val displayOpt = if (dynBytes != fmt.estimatedBytes) fmt.copy(estimatedBytes = dynBytes) else fmt
                                            FormatOptionTile(
                                                option = displayOpt,
                                                isEstimate = inspected.isPlaylist || (fmt.estimatedBytes <= 0L && dynBytes > 0L),
                                                selected = state.selectedQuality == fmt.quality,
                                                onClick = { onQualityChange(fmt.quality) },
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    Button(
                        onClick = onStart,
                        enabled = !state.isBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = BrandBlue,
                            contentColor = Color(0xFF06131D)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                    ) {
                        if (state.isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = Color(0xFF06131D),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                if (state.selectedDestination == "phone") Icons.Rounded.Download else Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            val selectedPlCount = if (inspected.isPlaylist) {
                                inspected.playlistItems.count { it.url in state.selectedPlaylistUrls }
                            } else 0
                            Text(
                                when {
                                    inspected.isPlaylist && state.selectedDestination == "phone" -> "تنزيل إلى الهاتف ($selectedPlCount فيديو)"
                                    inspected.isPlaylist -> "بدء النقل ($selectedPlCount فيديو)"
                                    state.selectedDestination == "phone" -> ArabicText.BTN_DOWNLOAD_PHONE
                                    else -> ArabicText.BTN_START
                                },
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        } else if (!state.isInspecting && state.inputUrl.isBlank()) {
            // Subtle empty-state helper
            item {
                RefinedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = BrandTeal,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "يدعم يوتيوب وقوائم التشغيل والمنصات والروابط المباشرة، أو رفع ملف من الهاتف.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                }
            }
        }

        // Quick Account Status Strip (without duplicating the selected Drive folder)
        item {
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusDotLabel("درايف", state.profile.driveLinked)
                    StatusDotLabel("تليجرام", state.profile.telegramLinked)
                    val accountHint = state.profile.telegramUsername?.let { "@$it" }
                        ?: state.profile.driveEmail.takeIf { it.isNotBlank() }
                        ?: state.profile.email.takeIf { it.isNotBlank() }
                        ?: "غير مربوط"
                    Text(
                        accountHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 150.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatOptionRow(
    option: MediaFormatOption,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) AccentPillBg else CardElevated,
        border = BorderStroke(1.dp, if (selected) AccentPillBorder else CardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(
                    imageVector = if (option.isAudioOnly) Icons.Rounded.AudioFile else Icons.Rounded.VideoFile,
                    contentDescription = null,
                    tint = if (selected) BrandBlue else TextMuted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    option.labelAr,
                    fontSize = 12.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) BrandBlue else TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(5.dp),
                    color = CardDark
                ) {
                    Text(
                        option.ext.uppercase(),
                        fontSize = 9.5.sp,
                        color = TextMuted,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (option.estimatedBytes > 0L) {
                    Text(
                        ArabicText.formatBytes(option.estimatedBytes),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (selected) BrandTeal else TextSecondary
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Icon(
                    imageVector = if (selected) Icons.Rounded.RadioButtonChecked else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (selected) BrandBlue else TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun FormatOptionTile(
    option: MediaFormatOption,
    isEstimate: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) AccentPillBg else CardElevated,
        border = BorderStroke(1.dp, if (selected) BrandBlue else CardBorder),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        imageVector = if (option.isAudioOnly) Icons.Rounded.AudioFile else Icons.Rounded.VideoFile,
                        contentDescription = null,
                        tint = if (selected) BrandBlue else TextMuted,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        option.labelAr.replace("فيديو ", "").replace(" (MP4)", "").replace(" (M4A)", ""),
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) BrandBlue else TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(shape = RoundedCornerShape(4.dp), color = CardDark) {
                    Text(
                        option.ext.uppercase(),
                        fontSize = 9.sp,
                        color = TextMuted,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            if (option.estimatedBytes > 0L) {
                Spacer(Modifier.height(3.dp))
                Text(
                    (if (isEstimate) "~" else "") + ArabicText.formatBytes(option.estimatedBytes),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (selected) BrandTeal else TextSecondary
                )
            }
        }
    }
}
