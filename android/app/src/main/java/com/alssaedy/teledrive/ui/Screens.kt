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
fun SignInScreen(
    isFirebaseConfigured: Boolean,
    isBusy: Boolean,
    onGoogleSignIn: () -> Unit,
    onPreviewMode: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = CardDark,
            border = BorderStroke(1.dp, CardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(AccentPillBg),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CloudSync,
                        contentDescription = null,
                        tint = BrandBlue,
                        modifier = Modifier.size(34.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
                Text("ناقل", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                Text(
                    "نقل سحابي ومباشر بين تليجرام وجوجل درايف والهاتف",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = onGoogleSignIn,
                    enabled = !isBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentPillBg,
                        contentColor = BrandBlue
                    ),
                    border = BorderStroke(1.dp, AccentPillBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = BrandBlue,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(ArabicText.BTN_SIGN_IN, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (!isFirebaseConfigured) {
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = onPreviewMode) {
                        Text("معاينة الواجهة", fontSize = 12.sp, color = TextMuted)
                    }
                }
            }
        }
    }
}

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
                        Text("ناقل", style = MaterialTheme.typography.titleLarge)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JobsScreen(
    jobs: List<TransferJob>,
    onAction: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onBatchAction: (Set<String>, String) -> Unit = { ids, act -> ids.forEach { onAction(it, act) } },
    onBatchDelete: (Set<String>) -> Unit = { ids -> ids.forEach { onDelete(it) } },
    onWakeCloudWorker: () -> Unit = {},
    onPushToDrive: (TransferJob) -> Unit = {},
    onPushToTelegram: (TransferJob) -> Unit = {}
) {
    var playingJob by remember { mutableStateOf<TransferJob?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val cloudJobs = remember(jobs) { jobs.filter { it.destination != "phone" } }
    val phoneJobs = remember(jobs) { jobs.filter { it.destination == "phone" } }
    var activeScope by remember {
        mutableStateOf(if (cloudJobs.isEmpty() && phoneJobs.isNotEmpty()) "phone" else "cloud")
    }
    var statusFilter by remember { mutableStateOf("all") }

    val scopedJobs = if (activeScope == "phone") phoneJobs else cloudJobs
    val visibleJobs = remember(scopedJobs, statusFilter) {
        when (statusFilter) {
            "active" -> scopedJobs.filter { it.status == "running" || it.status == "queued" || it.status == "paused" }
            "completed" -> scopedJobs.filter { it.status == "completed" }
            "failed" -> scopedJobs.filter { it.status == "failed" || it.status == "cancelled" }
            else -> scopedJobs
        }
    }

    LaunchedEffect(visibleJobs) {
        val valid = visibleJobs.map { it.id }.toSet()
        selectedIds = selectedIds.intersect(valid)
        if (selectedIds.isEmpty() && selectionMode && visibleJobs.isEmpty()) selectionMode = false
    }

    BackHandler(enabled = playingJob != null || selectionMode) {
        if (playingJob != null) {
            playingJob = null
        } else {
            selectionMode = false
            selectedIds = emptySet()
        }
    }

    playingJob?.let { job ->
        InAppMediaPlayerDialog(
            title = job.fileName,
            mediaUri = job.localUri,
            mimeType = job.mimeType,
            onDismiss = { playingJob = null }
        )
    }
    if (jobs.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceDark),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardDark),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Inbox, contentDescription = null, tint = TextMuted, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text("لا توجد عمليات حالياً", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                Spacer(Modifier.height(4.dp))
                Text("أي ملف من تليجرام أو رابط أو تنزيل سيظهر هنا مباشرة", style = MaterialTheme.typography.bodySmall)
            }
        }
        return
    }

    val completedInScopeIds = remember(scopedJobs) {
        scopedJobs.filter { it.status == "completed" }.map { it.id }.toSet()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (selectionMode) "محدد: ${selectedIds.size} من ${visibleJobs.size}" else "العمليات (${scopedJobs.size})",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (selectionMode) BrandBlue else TextPrimary
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (selectionMode) {
                        TextButton(
                            onClick = {
                                selectedIds = if (selectedIds.size == visibleJobs.size) emptySet() else visibleJobs.map { it.id }.toSet()
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text(
                                if (selectedIds.size == visibleJobs.size) "إلغاء الكل" else "تحديد الكل",
                                fontSize = 11.5.sp,
                                color = BrandTeal
                            )
                        }
                        TextButton(
                            onClick = { selectionMode = false; selectedIds = emptySet() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("إنهاء", fontSize = 11.5.sp, color = TextMuted)
                        }
                    } else {
                        if (completedInScopeIds.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { onBatchDelete(completedInScopeIds) },
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(1.dp, CardBorder),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, contentDescription = null, tint = BrandTeal, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("مسح المكتمل", fontSize = 11.sp, color = TextSecondary)
                            }
                        }
                        if (visibleJobs.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { selectionMode = true },
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(1.dp, CardBorder),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Icon(Icons.Rounded.Checklist, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("تحديد متعدد", fontSize = 11.sp, color = TextPrimary)
                            }
                        }
                    }
                }
            }
        }

        // Separate Drive & Telegram transfers from Phone downloads
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CardDark,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val cloudActive = cloudJobs.any { it.status == "running" || it.status == "queued" }
                    val phoneActive = phoneJobs.any { it.status == "running" || it.status == "queued" }
                    val scopes = listOf(
                        Triple("cloud", "درايف وتليجرام (${cloudJobs.size})", Icons.Rounded.CloudSync to cloudActive),
                        Triple("phone", "الهاتف (${phoneJobs.size})", Icons.Rounded.PhoneAndroid to phoneActive)
                    )
                    scopes.forEach { (key, label, meta) ->
                        val (icon, hasLive) = meta
                        val selected = activeScope == key
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(36.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) AccentPillBg else Color.Transparent)
                                .clickable {
                                    if (activeScope != key) {
                                        activeScope = key
                                        statusFilter = "all"
                                        selectionMode = false
                                        selectedIds = emptySet()
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    icon,
                                    contentDescription = null,
                                    tint = if (selected) BrandBlue else TextMuted,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) BrandBlue else TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (hasLive) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(StatusGreen)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Status filter chips scoped to the active tab
        if (scopedJobs.isNotEmpty()) {
            item {
                val activeCount = scopedJobs.count { it.status == "running" || it.status == "queued" || it.status == "paused" }
                val completedCount = scopedJobs.count { it.status == "completed" }
                val failedCount = scopedJobs.count { it.status == "failed" || it.status == "cancelled" }
                val filters = listOf(
                    "all" to "الكل (${scopedJobs.size})",
                    "active" to "جارية ($activeCount)",
                    "completed" to "مكتملة ($completedCount)",
                    "failed" to "فاشلة ($failedCount)"
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filters.forEach { (key, label) ->
                        val active = statusFilter == key
                        Surface(
                            shape = RoundedCornerShape(9.dp),
                            color = if (active) AccentPillBg else CardDark,
                            border = BorderStroke(1.dp, if (active) AccentPillBorder else CardBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .clickable {
                                    statusFilter = key
                                    selectionMode = false
                                    selectedIds = emptySet()
                                }
                        ) {
                            Text(
                                label,
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) BrandBlue else TextSecondary,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }

        if (selectionMode && selectedIds.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardElevated,
                    border = BorderStroke(1.dp, AccentPillBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val selJobs = visibleJobs.filter { it.id in selectedIds }
                        val hasActiveCloud = selJobs.any { !it.isLocal && (it.status == "running" || it.status == "queued") }
                        val hasActiveAny = selJobs.any { it.status == "running" || it.status == "queued" }
                        val hasResumable = selJobs.any { !it.isLocal && (it.status == "paused" || it.status == "failed") }

                        if (hasActiveCloud) {
                            FilledTonalButton(
                                onClick = {
                                    val targets = selJobs.filter { !it.isLocal && (it.status == "running" || it.status == "queued") }.map { it.id }.toSet()
                                    onBatchAction(targets, "pause")
                                    selectionMode = false; selectedIds = emptySet()
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = StatusAmber.copy(alpha = 0.16f), contentColor = StatusAmber),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Rounded.Pause, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("إيقاف مؤقت", fontSize = 11.5.sp)
                            }
                        }
                        if (hasResumable) {
                            FilledTonalButton(
                                onClick = {
                                    val targets = selJobs.filter { !it.isLocal && (it.status == "paused" || it.status == "failed") }.map { it.id }.toSet()
                                    onBatchAction(targets, "resume")
                                    selectionMode = false; selectedIds = emptySet()
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = BrandTeal.copy(alpha = 0.16f), contentColor = BrandTeal),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("استئناف", fontSize = 11.5.sp)
                            }
                        }
                        if (hasActiveAny) {
                            FilledTonalButton(
                                onClick = {
                                    val targets = selJobs.filter { it.status == "running" || it.status == "queued" }.map { it.id }.toSet()
                                    onBatchAction(targets, "cancel")
                                    selectionMode = false; selectedIds = emptySet()
                                },
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = StatusRed.copy(alpha = 0.14f), contentColor = StatusRed),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Icon(Icons.Rounded.Close, null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("إلغاء", fontSize = 11.5.sp)
                            }
                        }
                        FilledTonalButton(
                            onClick = {
                                onBatchDelete(selectedIds)
                                selectionMode = false; selectedIds = emptySet()
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = StatusRed.copy(alpha = 0.2f), contentColor = StatusRed),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("حذف (${selectedIds.size})", fontSize = 11.5.sp)
                        }
                    }
                }
            }
        }

        val queuedCloudCount = cloudJobs.count { it.status == "queued" && !it.isLocal }
        val runningCloudCount = cloudJobs.count { it.status == "running" && !it.isLocal }
        if (activeScope == "cloud" && queuedCloudCount > 0 && runningCloudCount == 0 && !selectionMode) {
            item(key = "cloud_wake_bar") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BrandBlue.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Rounded.CloudSync,
                                contentDescription = null,
                                tint = BrandBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "$queuedCloudCount عملية بانتظار بدء السحابة",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Surface(
                            color = BrandBlue,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.clickable { onWakeCloudWorker() }
                        ) {
                            Text(
                                "تشغيل السحابة الآن",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.Black,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }

        if (visibleJobs.isEmpty()) {
            item(key = "scoped_empty") {
                RefinedCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            if (activeScope == "phone") Icons.Rounded.PhoneAndroid else Icons.Rounded.CloudQueue,
                            contentDescription = null,
                            tint = TextMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            when {
                                scopedJobs.isEmpty() && activeScope == "phone" -> "لا توجد تنزيلات إلى الهاتف حالياً"
                                scopedJobs.isEmpty() -> "لا توجد عمليات درايف أو تليجرام حالياً"
                                else -> "لا توجد عمليات مطابقة لهذا الفلتر"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }
            }
        } else {
            items(visibleJobs, key = { it.id }) { job ->
                val isSelected = job.id in selectedIds
                JobRowCard(
                    job = job,
                    selectionMode = selectionMode,
                    selected = isSelected,
                    onToggleSelect = {
                        if (!selectionMode) selectionMode = true
                        selectedIds = if (isSelected) selectedIds - job.id else selectedIds + job.id
                    },
                    onAction = onAction,
                    onDelete = onDelete,
                    onPlay = { playingJob = job },
                    onPushToDrive = { onPushToDrive(job) },
                    onPushToTelegram = { onPushToTelegram(job) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JobRowCard(
    job: TransferJob,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: () -> Unit = {},
    onAction: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onPlay: () -> Unit = {},
    onPushToDrive: () -> Unit = {},
    onPushToTelegram: () -> Unit = {}
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val statusColor = when (job.status) {
        "completed" -> StatusGreen
        "running" -> BrandBlue
        "paused", "queued" -> StatusAmber
        "failed" -> StatusRed
        else -> TextMuted
    }
    val pct = job.progressPercent
    val kind = remember(job.fileName, job.mimeType) { com.alssaedy.teledrive.data.detectMediaKind(job.fileName, job.mimeType) }
    val canOpenLocal = job.isLocal && job.status == "completed" && job.localUri.isNotBlank()
    val cloudOpenUrl = when {
        job.isLocal || job.status != "completed" -> null
        job.destination == "drive" -> job.driveWebViewLink?.takeIf { it.isNotBlank() }
            ?: job.driveFileId?.takeIf { it.isNotBlank() }?.let { "https://drive.google.com/file/d/$it/view" }
        job.destination == "telegram" -> "https://t.me/UMED_TD_bot"
        else -> null
    }
    val openCloudTarget: () -> Unit = {
        cloudOpenUrl?.let { url ->
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(11.dp),
        color = if (selected) AccentPillBg.copy(alpha = 0.5f) else CardDark,
        border = BorderStroke(if (selected) 1.2.dp else 0.8.dp, if (selected) BrandBlue else CardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (selectionMode) {
                        onToggleSelect()
                    } else if (canOpenLocal) {
                        onPlay()
                    } else if (cloudOpenUrl != null) {
                        openCloudTarget()
                    }
                },
                onLongClick = { onToggleSelect() }
            )
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selectionMode) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = { onToggleSelect() },
                        modifier = Modifier.size(22.dp),
                        colors = CheckboxDefaults.colors(checkedColor = BrandBlue, uncheckedColor = TextMuted)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(mediaKindColor(kind).copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(mediaKindIcon(kind), contentDescription = null, tint = mediaKindColor(kind), modifier = Modifier.size(17.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        job.fileName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = TextPrimary
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        val extBadge = job.fileName.substringAfterLast('.', "").uppercase().takeIf { it.length in 2..5 }
                        val qualityBadge = when (job.quality?.lowercase()) {
                            "1080", "720", "480", "360" -> "${job.quality}p"
                            "audio" -> "صوت"
                            "best" -> "أفضل جودة"
                            else -> null
                        }
                        Text(
                            if (extBadge != null) "${kind.labelAr} $extBadge" else kind.labelAr,
                            fontSize = 10.sp,
                            color = mediaKindColor(kind),
                            fontWeight = FontWeight.SemiBold
                        )
                        if (qualityBadge != null) {
                            Text("•", fontSize = 10.sp, color = TextMuted)
                            Text(
                                qualityBadge,
                                fontSize = 10.sp,
                                color = BrandBlue,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        val displayBytes = if (job.totalBytes > 0L) job.totalBytes else job.bytesTransferred
                        if (displayBytes > 0L && job.status != "running" && job.status != "paused") {
                            Text("•", fontSize = 10.sp, color = TextMuted)
                            Text(
                                ArabicText.formatBytes(displayBytes),
                                fontSize = 10.sp,
                                color = TextSecondary
                            )
                        }
                        Text("•", fontSize = 10.sp, color = TextMuted)
                        Text(
                            buildString {
                                append(ArabicText.destinationLabel(job.destination))
                                if (job.destination == "drive" && !job.driveFolderName.isNullOrBlank()) {
                                    append(" / ")
                                    append(job.driveFolderName)
                                }
                            },
                            fontSize = 10.5.sp,
                            color = TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = statusColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        if (job.status == "running") "\u200E$pct%" else ArabicText.statusLabel(job.status, job.destination),
                        color = statusColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Box {
                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        containerColor = CardElevated
                    ) {
                        if (canOpenLocal) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, tint = BrandBlue, modifier = Modifier.size(18.dp)) },
                                text = { Text("تشغيل داخل التطبيق", color = TextPrimary, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; onPlay() }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.OpenInNew, null, tint = BrandTeal, modifier = Modifier.size(18.dp)) },
                                text = { Text("فتح في مشغّل خارجي", color = TextPrimary, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; openInExternalPlayer(context, job.localUri, job.mimeType, job.fileName) }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.CloudUpload, null, tint = BrandBlue, modifier = Modifier.size(18.dp)) },
                                text = { Text("رفع إلى درايف", color = TextPrimary, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; onPushToDrive() }
                            )
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Send, null, tint = BrandTeal, modifier = Modifier.size(18.dp)) },
                                text = { Text("إرسال إلى تليجرام", color = TextPrimary, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; onPushToTelegram() }
                            )
                        }
                        if (cloudOpenUrl != null) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.OpenInNew, null, tint = BrandBlue, modifier = Modifier.size(18.dp)) },
                                text = {
                                    Text(
                                        if (job.destination == "telegram") "فتح في تليجرام" else "فتح في درايف",
                                        color = TextPrimary,
                                        fontSize = 12.5.sp
                                    )
                                },
                                onClick = { menuOpen = false; openCloudTarget() }
                            )
                        }
                        if (job.status == "running" || job.status == "queued") {
                            if (!job.isLocal) {
                                DropdownMenuItem(
                                    leadingIcon = { Icon(Icons.Rounded.Pause, null, tint = StatusAmber, modifier = Modifier.size(18.dp)) },
                                    text = { Text(ArabicText.BTN_PAUSE, color = TextPrimary, fontSize = 12.5.sp) },
                                    onClick = { menuOpen = false; onAction(job.id, "pause") }
                                )
                            }
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.Close, null, tint = StatusRed, modifier = Modifier.size(18.dp)) },
                                text = { Text(ArabicText.BTN_CANCEL, color = StatusRed, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; onAction(job.id, "cancel") }
                            )
                        } else if ((job.status == "paused" || job.status == "failed") && !job.isLocal) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, tint = BrandTeal, modifier = Modifier.size(18.dp)) },
                                text = { Text(ArabicText.BTN_RESUME, color = TextPrimary, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; onAction(job.id, "resume") }
                            )
                        } else if (job.isLocal && (job.status == "failed" || job.status == "cancelled")) {
                            DropdownMenuItem(
                                leadingIcon = { Icon(Icons.Rounded.Refresh, null, tint = BrandTeal, modifier = Modifier.size(18.dp)) },
                                text = { Text("إعادة المحاولة", color = TextPrimary, fontSize = 12.5.sp) },
                                onClick = { menuOpen = false; onAction(job.id, "retry") }
                            )
                        }
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = StatusRed, modifier = Modifier.size(18.dp)) },
                            text = { Text(ArabicText.BTN_DELETE, color = StatusRed, fontSize = 12.5.sp) },
                            onClick = { menuOpen = false; onDelete(job.id) }
                        )
                    }
                }
            }

            if (job.status == "running" || job.status == "paused") {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { job.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = statusColor,
                    trackColor = CardBorder
                )
                Spacer(Modifier.height(3.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val sizeLabel = when {
                        job.totalBytes > 0L -> "${ArabicText.formatBytes(job.bytesTransferred)} / ${ArabicText.formatBytes(job.totalBytes)}"
                        job.bytesTransferred > 0L -> ArabicText.formatBytes(job.bytesTransferred)
                        else -> "0 ك.ب"
                    }
                    Text("$sizeLabel (\u200E$pct%)", fontSize = 10.5.sp, color = TextSecondary)
                    if (job.speedBps > 0L && job.status == "running") {
                        Text("${ArabicText.formatBytes(job.speedBps)}/ث", fontSize = 10.5.sp, color = BrandTeal, fontWeight = FontWeight.Medium)
                    }
                }
            }

            if (!job.errorMessageAr.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(job.errorMessageAr, color = StatusRed, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun DriveFoldersScreen(
    state: MainUiState,
    onRefresh: () -> Unit,
    onCreateFolder: (String) -> Unit,
    onSelectDefault: (String, String) -> Unit,
    onOpenFolder: (DriveFolder) -> Unit,
    onCloseFolder: () -> Unit,
    onNavigateRoot: () -> Unit = {},
    onBuildStreamRequest: suspend (String) -> Pair<String, Map<String, String>>? = { null },
    onSortChange: (String) -> Unit,
    onDownloadFile: (DriveFileItem) -> Unit,
    onSendFileToTelegram: (DriveFileItem) -> Unit,
    onRenameItem: (String, String) -> Unit,
    onMoveItem: (String, String) -> Unit,
    onListSubfolders: suspend (String) -> List<DriveFolder> = { emptyList() },
    onDeleteItem: (String) -> Unit,
    onLinkDrive: () -> Unit
) {
    var newFolderName by remember { mutableStateOf("") }
    var searchQuery by remember(state.currentDriveFolder?.id) { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var moveTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deleteTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var previewFile by remember { mutableStateOf<DriveFileItem?>(null) }
    var previewStream by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }

    LaunchedEffect(previewFile?.id) {
        val f = previewFile
        previewStream = if (f != null) onBuildStreamRequest(f.id) else null
    }

    // Hierarchical BackHandler: close file preview first (stays in current folder), else pop one folder level!
    BackHandler(enabled = previewFile != null || state.driveFolderStack.isNotEmpty()) {
        if (previewFile != null) {
            previewFile = null
        } else {
            onCloseFolder()
        }
    }

    previewFile?.let { f ->
        val stream = previewStream
        if (stream != null) {
            InAppMediaPlayerDialog(
                title = f.name,
                mediaUri = stream.first,
                mimeType = f.mimeType,
                authHeaders = stream.second,
                externalOpenUri = "https://drive.google.com/file/d/${f.id}/view",
                onDismiss = { previewFile = null }
            )
        }
    }

    // Rename Dialog
    renameTarget?.let { (id, _) ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = CardDark,
            title = { Text("تغيير الاسم", style = MaterialTheme.typography.titleMedium, color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AccentPillBorder,
                        unfocusedBorderColor = CardBorder,
                        focusedContainerColor = CardElevated,
                        unfocusedContainerColor = CardElevated,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = renameInput.trim()
                    if (trimmed.isNotEmpty()) onRenameItem(id, trimmed)
                    renameTarget = null
                }) {
                    Text("حفظ", color = BrandBlue, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("إلغاء", color = TextMuted)
                }
            }
        )
    }

    // Move Dialog (with nested subfolder browsing)
    moveTarget?.let { (id, name) ->
        var moveStack by remember(id) { mutableStateOf<List<DriveFolder>>(emptyList()) }
        var moveChildren by remember(id) { mutableStateOf<List<DriveFolder>>(state.folders) }
        var isLoadingMoveDir by remember(id) { mutableStateOf(false) }

        LaunchedEffect(id, moveStack) {
            val current = moveStack.lastOrNull()
            if (current == null) {
                moveChildren = state.folders
                isLoadingMoveDir = false
            } else {
                isLoadingMoveDir = true
                moveChildren = onListSubfolders(current.id)
                isLoadingMoveDir = false
            }
        }

        val currentDest = moveStack.lastOrNull()
        val destinations = moveChildren.filter { it.id != id }
        val pathLabel = if (moveStack.isEmpty()) "درايف" else moveStack.joinToString(" / ") { it.name }

        AlertDialog(
            onDismissRequest = { moveTarget = null },
            containerColor = CardDark,
            title = {
                Column {
                    Text("نقل «$name» إلى مجلد", style = MaterialTheme.typography.titleMedium, color = TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(2.dp))
                    Text(pathLabel, fontSize = 11.sp, color = BrandBlue, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (moveStack.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { moveStack = moveStack.dropLast(1) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("رجوع", fontSize = 12.sp, color = BrandBlue)
                            }
                            if (currentDest != null && currentDest.id != state.currentDriveFolder?.id) {
                                Button(
                                    onClick = {
                                        onMoveItem(id, currentDest.id)
                                        moveTarget = null
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.height(32.dp)
                                ) {
                                    Text("نقل هنا", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }

                    if (isLoadingMoveDir) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                        }
                    } else if (destinations.isEmpty()) {
                        Text(
                            if (moveStack.isEmpty()) "لا توجد مجلدات أخرى متاحة للنقل إليها." else "لا توجد مجلدات فرعية هنا. اضغط «نقل هنا» للحفظ داخل هذا المجلد.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(destinations, key = { it.id }) { folder ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = CardElevated,
                                    border = BorderStroke(1.dp, CardBorder),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { moveStack = moveStack + folder }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(folder.name, color = TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        if (folder.id != state.currentDriveFolder?.id) {
                                            TextButton(
                                                onClick = {
                                                    onMoveItem(id, folder.id)
                                                    moveTarget = null
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                modifier = Modifier.height(28.dp)
                                            ) {
                                                Text("نقل", fontSize = 11.5.sp, color = BrandTeal, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { moveTarget = null }) {
                    Text("إلغاء", color = TextMuted)
                }
            }
        )
    }

    // Delete Confirm Dialog
    deleteTarget?.let { (id, name) ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = CardDark,
            title = { Text("حذف من درايف", style = MaterialTheme.typography.titleMedium, color = TextPrimary) },
            text = { Text("هل تريد نقل «$name» إلى سلة المهملات في جوجل درايف؟", style = MaterialTheme.typography.bodySmall, color = TextSecondary) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteItem(id)
                    deleteTarget = null
                }) {
                    Text("حذف", color = StatusRed, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("إلغاء", color = TextMuted)
                }
            }
        )
    }

    if (!state.profile.driveLinked) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(SurfaceDark),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(CardDark),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = TextMuted, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.height(10.dp))
                Text("حساب درايف غير مربوط", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onLinkDrive,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentPillBg, contentColor = BrandBlue),
                    border = BorderStroke(1.dp, AccentPillBorder)
                ) {
                    Text(ArabicText.BTN_LINK, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        return
    }

    val openFolder = state.currentDriveFolder

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(SurfaceDark)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Folder header when inside a folder
        if (openFolder != null) {
            item {
                val isDefault = state.profile.settings.defaultFolderId == openFolder.id
                RefinedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onCloseFolder, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = BrandBlue)
                        }
                        Spacer(Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                openFolder.name,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                if (isDefault) "المجلد الافتراضي للحفظ" else "إدارة ملفات المجلد",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isDefault) BrandTeal else TextMuted
                            )
                        }
                        if (!isDefault) {
                            TextButton(onClick = { onSelectDefault(openFolder.id, openFolder.name) }) {
                                Text("تعيين افتراضي", fontSize = 11.5.sp, color = BrandBlue)
                            }
                        }
                        IconButton(onClick = onRefresh, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp))
                        }
                    }
                    if (state.driveFolderStack.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TextButton(
                                onClick = onNavigateRoot,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text("درايف", fontSize = 11.5.sp, color = BrandBlue)
                            }
                            state.driveFolderStack.forEachIndexed { idx, crumb ->
                                Text("‹", color = TextMuted, fontSize = 12.sp)
                                val isLast = idx == state.driveFolderStack.lastIndex
                                TextButton(
                                    onClick = { if (!isLast) onOpenFolder(crumb) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                    modifier = Modifier.height(26.dp)
                                ) {
                                    Text(
                                        crumb.name,
                                        fontSize = 11.5.sp,
                                        color = if (isLast) TextPrimary else BrandBlue,
                                        fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Create folder / subfolder bar
        item {
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        placeholder = {
                            Text(
                                if (openFolder != null) "مجلد فرعي جديد..." else ArabicText.BTN_NEW_FOLDER,
                                fontSize = 12.5.sp,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentPillBorder,
                            unfocusedBorderColor = CardBorder,
                            focusedContainerColor = CardElevated,
                            unfocusedContainerColor = CardElevated,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onCreateFolder(newFolderName)
                            newFolderName = ""
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPillBg, contentColor = BrandBlue),
                        border = BorderStroke(1.dp, AccentPillBorder),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                        modifier = Modifier.height(52.dp)
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(19.dp))
                    }
                    if (openFolder == null) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = CardElevated,
                            border = BorderStroke(1.dp, CardBorder),
                            modifier = Modifier
                                .size(52.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onRefresh() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                }
            }
        }

        // Quick in-folder search bar
        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        if (openFolder != null) "بحث داخل المجلد..." else "بحث في المجلدات...",
                        fontSize = 12.sp,
                        color = TextMuted
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(onClick = { searchQuery = "" }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AccentPillBorder,
                    unfocusedBorderColor = CardBorder,
                    focusedContainerColor = CardDark,
                    unfocusedContainerColor = CardDark,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        // Sort segmented pill bar
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CardDark,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val sorts = if (openFolder != null) {
                        listOf(
                            "date_desc" to "الأحدث",
                            "name_asc" to "الاسم",
                            "size_desc" to "الحجم"
                        )
                    } else {
                        listOf(
                            "date_desc" to "الأحدث",
                            "name_asc" to "الاسم"
                        )
                    }
                    val effectiveSort = if (openFolder == null && state.driveSort == "size_desc") "date_desc" else state.driveSort
                    sorts.forEach { (key, label) ->
                        val active = effectiveSort == key
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) AccentPillBg else Color.Transparent)
                                .clickable { onSortChange(key) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                label,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) BrandBlue else TextMuted
                            )
                        }
                    }
                }
            }
        }

        if (openFolder != null && !state.isLoadingDriveFiles && state.driveFiles.isNotEmpty()) {
            item {
                val counts = remember(state.driveFiles) {
                    var folders = 0; var videos = 0; var audios = 0; var images = 0; var pdfs = 0; var others = 0; var totalSize = 0L
                    state.driveFiles.forEach { f ->
                        totalSize += f.size
                        when (com.alssaedy.teledrive.data.detectMediaKind(f.name, f.mimeType, f.isFolder)) {
                            com.alssaedy.teledrive.data.MediaKind.FOLDER -> folders++
                            com.alssaedy.teledrive.data.MediaKind.VIDEO -> videos++
                            com.alssaedy.teledrive.data.MediaKind.AUDIO -> audios++
                            com.alssaedy.teledrive.data.MediaKind.IMAGE -> images++
                            com.alssaedy.teledrive.data.MediaKind.PDF -> pdfs++
                            else -> others++
                        }
                    }
                    buildList {
                        add("الكل: ${state.driveFiles.size}")
                        if (totalSize > 0L) add(ArabicText.formatBytes(totalSize))
                        if (folders > 0) add("مجلدات: $folders")
                        if (videos > 0) add("فيديو: $videos")
                        if (audios > 0) add("صوت: $audios")
                        if (images > 0) add("صور: $images")
                        if (pdfs > 0) add("PDF: $pdfs")
                        if (others > 0) add("أخرى: $others")
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    counts.forEach { label ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CardElevated,
                            border = BorderStroke(0.8.dp, CardBorder)
                        ) {
                            Text(
                                label,
                                fontSize = 10.5.sp,
                                color = TextSecondary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        if (openFolder != null) {
            if (state.isLoadingDriveFiles) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = BrandBlue, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                    }
                }
            } else if (state.driveFiles.isEmpty()) {
                item {
                    RefinedCard {
                        Text(
                            "هذا المجلد فارغ حالياً.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            } else {
                val q = searchQuery.trim()
                val visibleFiles = if (q.isBlank()) state.driveFiles else state.driveFiles.filter { it.name.contains(q, ignoreCase = true) }
                if (visibleFiles.isEmpty()) {
                    item {
                        RefinedCard {
                            Text(
                                "لا توجد نتائج مطابقة لـ «$q».",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }
                    }
                }
                items(visibleFiles, key = { it.id }) { file ->
                    if (file.isFolder) {
                        DriveFolderManageRow(
                            name = file.name,
                            isDefault = state.profile.settings.defaultFolderId == file.id,
                            onOpen = { onOpenFolder(DriveFolder(file.id, file.name)) },
                            onSelectDefault = { onSelectDefault(file.id, file.name) },
                            onRename = {
                                renameInput = file.name
                                renameTarget = file.id to file.name
                            },
                            onMove = { moveTarget = file.id to file.name },
                            onDelete = { deleteTarget = file.id to file.name }
                        )
                    } else {
                        DriveFileRowCard(
                            file = file,
                            telegramLinked = state.profile.telegramLinked,
                            onPlay = { previewFile = file },
                            onDownload = { onDownloadFile(file) },
                            onSendTelegram = { onSendFileToTelegram(file) },
                            onRename = {
                                renameInput = file.name
                                renameTarget = file.id to file.name
                            },
                            onMove = { moveTarget = file.id to file.name },
                            onDelete = { deleteTarget = file.id to file.name }
                        )
                    }
                }
            }
        } else {
            val q = searchQuery.trim()
            val visibleFolders = if (q.isBlank()) state.folders else state.folders.filter { it.name.contains(q, ignoreCase = true) }
            items(visibleFolders, key = { it.id }) { folder ->
                DriveFolderManageRow(
                    name = folder.name,
                    isDefault = state.profile.settings.defaultFolderId == folder.id,
                    onOpen = { onOpenFolder(folder) },
                    onSelectDefault = { onSelectDefault(folder.id, folder.name) },
                    onRename = {
                        renameInput = folder.name
                        renameTarget = folder.id to folder.name
                    },
                    onMove = { moveTarget = folder.id to folder.name },
                    onDelete = { deleteTarget = folder.id to folder.name }
                )
            }
        }
    }
}

@Composable
private fun DriveFolderManageRow(
    name: String,
    isDefault: Boolean,
    onOpen: () -> Unit,
    onSelectDefault: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    RefinedCard(
        borderColor = if (isDefault) AccentPillBorder else CardBorder,
        onClick = onOpen
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (isDefault) AccentPillBg else CardElevated),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = if (isDefault) BrandBlue else TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (isDefault) {
                    Text("المجلد الافتراضي", fontSize = 11.sp, color = BrandTeal)
                }
            }
            IconButton(onClick = onSelectDefault, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (isDefault) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = null,
                    tint = if (isDefault) StatusAmber else TextMuted,
                    modifier = Modifier.size(19.dp)
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = TextMuted, modifier = Modifier.size(19.dp))
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = CardElevated
                ) {
                    DropdownMenuItem(
                        text = { Text("تغيير الاسم", color = TextPrimary, fontSize = 13.sp) },
                        onClick = { menuOpen = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("نقل إلى مجلد آخر", color = TextPrimary, fontSize = 13.sp) },
                        onClick = { menuOpen = false; onMove() }
                    )
                    DropdownMenuItem(
                        text = { Text("حذف", color = StatusRed, fontSize = 13.sp) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun DriveFileRowCard(
    file: DriveFileItem,
    telegramLinked: Boolean,
    onPlay: () -> Unit = {},
    onDownload: () -> Unit,
    onSendTelegram: () -> Unit,
    onRename: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    val kind = remember(file.name, file.mimeType) { com.alssaedy.teledrive.data.detectMediaKind(file.name, file.mimeType) }
    val icon = mediaKindIcon(kind)
    val iconTint = mediaKindColor(kind)
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = CardDark,
        border = BorderStroke(1.dp, CardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPlay() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    file.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = TextPrimary
                )
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(kind.labelAr, fontSize = 10.sp, color = iconTint, fontWeight = FontWeight.SemiBold)
                    if (file.size > 0L) {
                        Text("•", fontSize = 10.sp, color = TextMuted)
                        Text(ArabicText.formatBytes(file.size), fontSize = 10.5.sp, color = TextMuted)
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = CardElevated
                ) {
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.PlayArrow, null, tint = BrandBlue, modifier = Modifier.size(18.dp)) },
                        text = { Text("تشغيل / معاينة", color = TextPrimary, fontSize = 12.5.sp) },
                        onClick = { menuOpen = false; onPlay() }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.OpenInNew, null, tint = BrandTeal, modifier = Modifier.size(18.dp)) },
                        text = { Text("فتح في مشغّل خارجي", color = TextPrimary, fontSize = 12.5.sp) },
                        onClick = {
                            menuOpen = false
                            openInExternalPlayer(context, "https://drive.google.com/file/d/${file.id}/view", file.mimeType, file.name)
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.Download, null, tint = BrandBlue, modifier = Modifier.size(18.dp)) },
                        text = { Text("تنزيل للهاتف", color = TextPrimary, fontSize = 12.5.sp) },
                        onClick = { menuOpen = false; onDownload() }
                    )
                    if (telegramLinked) {
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Send, null, tint = BrandTeal, modifier = Modifier.size(18.dp)) },
                            text = { Text("إرسال لتليجرام", color = TextPrimary, fontSize = 12.5.sp) },
                            onClick = { menuOpen = false; onSendTelegram() }
                        )
                    }
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = TextSecondary, modifier = Modifier.size(18.dp)) },
                        text = { Text("تغيير الاسم", color = TextPrimary, fontSize = 12.5.sp) },
                        onClick = { menuOpen = false; onRename() }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.DriveFileMove, null, tint = TextSecondary, modifier = Modifier.size(18.dp)) },
                        text = { Text("نقل إلى مجلد آخر", color = TextPrimary, fontSize = 12.5.sp) },
                        onClick = { menuOpen = false; onMove() }
                    )
                    DropdownMenuItem(
                        leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = StatusRed, modifier = Modifier.size(18.dp)) },
                        text = { Text("حذف", color = StatusRed, fontSize = 12.5.sp) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(
    state: MainUiState,
    onSaveServerUrl: (String) -> Unit,
    onLinkDrive: () -> Unit,
    onUnlinkDrive: () -> Unit,
    onLinkTelegram: () -> Unit,
    onSaveSettings: (UserSettings) -> Unit,
    onAddMember: (String, String) -> Unit,
    onRemoveMember: (String) -> Unit,
    onSaveYoutubeCookies: (String) -> Unit,
    onClearYoutubeCookies: () -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit = {},
    onCheckUpdatesNow: () -> Unit = {},
    onDownloadUpdate: (String) -> Unit = {},
    onPauseUpdateDownload: () -> Unit = {},
    onResumeUpdateDownload: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onSignOut: () -> Unit
) {
    var memberEmail by remember { mutableStateOf("") }
    var serverUrlInput by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
    var showAdvancedServer by remember { mutableStateOf(state.serverUrl.isBlank()) }
    var showYoutubeSetup by remember { mutableStateOf(false) }
    var showWebLogin by remember { mutableStateOf(false) }
    var webLoginUrl by remember { mutableStateOf("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F") }
    var cookieCaptureError by remember { mutableStateOf<String?>(null) }
    var manualCookiesInput by remember { mutableStateOf("") }
    val settings = state.profile.settings

    if (showYoutubeSetup && showWebLogin) {
        Dialog(
            onDismissRequest = {
                showYoutubeSetup = false
                showWebLogin = false
                cookieCaptureError = null
            },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = CardDark,
                border = BorderStroke(1.dp, CardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "تسجيل الدخول في يوتيوب (للمشرف)",
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                        TextButton(onClick = {
                            showWebLogin = false
                            cookieCaptureError = null
                        }) {
                            Text("رجوع", color = TextMuted, fontSize = 12.sp)
                        }
                    }
                    Text(
                        "سجّل الدخول بحساب جوجل ثانوي داخل الصفحة بالأسفل حتى تظهر صورتك في يوتيوب، ثم اضغط «التقاط الكوكيز».",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        fontSize = 11.5.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                cookieCaptureError = null
                                webLoginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, AccentPillBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = BrandBlue),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Text("صفحة تسجيل الدخول", fontSize = 11.5.sp)
                        }
                        OutlinedButton(
                            onClick = {
                                cookieCaptureError = null
                                webLoginUrl = "https://m.youtube.com/"
                            },
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, CardBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.weight(1f).height(34.dp)
                        ) {
                            Text("الرئيسية في يوتيوب", fontSize = 11.5.sp)
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(430.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White)
                        ) {
                            YoutubeCookieWebView(targetUrl = webLoginUrl)
                        }
                    }
                    if (!cookieCaptureError.isNullOrBlank()) {
                        Text(
                            cookieCaptureError!!,
                            color = StatusRed,
                            fontSize = 11.5.sp
                        )
                    }
                    Button(
                        onClick = {
                            val cm = CookieManager.getInstance()
                            cm.flush()
                            val raw = cm.getCookie("https://www.youtube.com").orEmpty()
                            val mRaw = cm.getCookie("https://m.youtube.com").orEmpty()
                            val map = linkedMapOf<String, String>()
                            listOf(raw, mRaw).filter { it.isNotBlank() }.forEach { chunk ->
                                chunk.split(";").map { it.trim() }.filter { it.contains("=") }.forEach { kv ->
                                    val k = kv.substringBefore("=").trim()
                                    val v = kv.substringAfter("=").trim()
                                    if (k.isNotEmpty() && v.isNotEmpty()) map[k] = v
                                }
                            }
                            val authKeys = setOf("LOGIN_INFO", "SAPISID", "__Secure-3PAPISID", "SID")
                            val isLoggedIn = map.keys.any { it in authKeys }
                            if (!isLoggedIn) {
                                cookieCaptureError = "لم يتم تسجيل الدخول بعد! سجّل الدخول بحساب جوجل داخل الصفحة أعلاه أولاً ثم أعد المحاولة."
                            } else {
                                val netscape = buildString {
                                    appendLine("# Netscape HTTP Cookie File")
                                    map.forEach { (k, v) ->
                                        appendLine(".youtube.com	TRUE	/	TRUE	2147483647	$k	$v")
                                    }
                                }
                                cookieCaptureError = null
                                onSaveYoutubeCookies(netscape)
                                showYoutubeSetup = false
                                showWebLogin = false
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text("التقاط الكوكيز وحفظها الآن", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    } else if (showYoutubeSetup) {
        AlertDialog(
            onDismissRequest = { showYoutubeSetup = false; showWebLogin = false; cookieCaptureError = null },
            containerColor = CardDark,
            title = { Text("تفعيل يوتيوب السحابي (احتياطي)", style = MaterialTheme.typography.titleMedium, color = TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "المحرك السحابي يعمل تلقائياً بدون كوكيز. يمكنك هنا إضافة كوكيز حساب جوجل ثانوي كطبقة احتياطية للملفات المقيدة.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedButton(
                        onClick = {
                            cookieCaptureError = null
                            webLoginUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
                            showWebLogin = true
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AccentPillBorder),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = AccentPillBg.copy(alpha = 0.5f), contentColor = BrandBlue),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("فتح صفحة تسجيل الدخول في يوتيوب", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(
                        value = manualCookiesInput,
                        onValueChange = { manualCookiesInput = it },
                        placeholder = { Text("أو الصق محتوى cookies.txt هنا...", fontSize = 11.5.sp, color = TextMuted) },
                        maxLines = 4,
                        shape = RoundedCornerShape(10.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = AccentPillBorder,
                            unfocusedBorderColor = CardBorder,
                            focusedContainerColor = CardElevated,
                            unfocusedContainerColor = CardElevated,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (manualCookiesInput.trim().contains("youtube.com")) {
                        Button(
                            onClick = {
                                onSaveYoutubeCookies(manualCookiesInput.trim())
                                manualCookiesInput = ""
                                showYoutubeSetup = false
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("حفظ النص", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showYoutubeSetup = false; showWebLogin = false }) {
                    Text("إغلاق", color = TextMuted)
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
        item {
            Text("الخدمة السحابية", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusDotLabel(if (state.serverOnline) "البوابة متصلة" else "البوابة غير متصلة", state.serverOnline)
                    TextButton(
                        onClick = { showAdvancedServer = !showAdvancedServer },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text(
                            if (showAdvancedServer) "إخفاء" else "تعديل الرابط",
                            fontSize = 11.5.sp,
                            color = BrandBlue
                        )
                    }
                }
                if (showAdvancedServer) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = serverUrlInput,
                            onValueChange = { serverUrlInput = it },
                            placeholder = { Text("https://tel-drive-botapp.vercel.app", fontSize = 11.5.sp, color = TextMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentPillBorder,
                                unfocusedBorderColor = CardBorder,
                                focusedContainerColor = CardElevated,
                                unfocusedContainerColor = CardElevated,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { onSaveServerUrl(serverUrlInput) },
                            enabled = !state.isBusy,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPillBg, contentColor = BrandBlue),
                            border = BorderStroke(1.dp, AccentPillBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text("حفظ", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        item {
            Text("الحسابات", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotLabel("درايف", state.profile.driveLinked)
                        val driveDisplayEmail = state.profile.driveEmail.ifBlank { state.profile.email }
                        if (state.profile.driveLinked && driveDisplayEmail.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                driveDisplayEmail,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Row {
                        if (state.profile.driveLinked) {
                            TextButton(onClick = onUnlinkDrive) {
                                Text("فصل", color = StatusRed, fontSize = 12.sp)
                            }
                        }
                        TextButton(onClick = onLinkDrive) {
                            Text(
                                if (state.profile.driveLinked) ArabicText.BTN_CHANGE else ArabicText.BTN_LINK,
                                fontSize = 12.sp,
                                color = BrandBlue
                            )
                        }
                    }
                }
                HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotLabel("تليجرام", state.profile.telegramLinked)
                        if (!state.profile.telegramUsername.isNullOrBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "@${state.profile.telegramUsername}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    TextButton(onClick = onLinkTelegram) {
                        Text(
                            if (state.profile.telegramLinked) ArabicText.BTN_CHANGE else ArabicText.BTN_LINK,
                            fontSize = 12.sp,
                            color = BrandBlue
                        )
                    }
                }
            }
        }

        item {
            Text("التفضيلات", style = MaterialTheme.typography.bodySmall, color = TextMuted)
            Spacer(Modifier.height(6.dp))
            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ترتيب تلقائي حسب النوع", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.autoCategorize,
                        onCheckedChange = { onSaveSettings(settings.copy(autoCategorize = it)) }
                    )
                }
                HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تجنب التكرار", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.skipDuplicates,
                        onCheckedChange = { onSaveSettings(settings.copy(skipDuplicates = it)) }
                    )
                }
            }
        }

        if (state.profile.isAdmin) {
            item {
                Text("يوتيوب السحابي (للمشرف)", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                RefinedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            StatusDotLabel(
                                if (state.youtubeCookiesConfigured) "الكوكيز الاحتياطية مفعّلة" else "الوضع التلقائي (بدون كوكيز)",
                                state.youtubeCookiesConfigured
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "يعمل تلقائياً بدون كوكيز، ويمكن إضافة كوكيز احتياطية لجميع الأصدقاء",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        Row {
                            if (state.youtubeCookiesConfigured) {
                                TextButton(onClick = onClearYoutubeCookies) {
                                    Text("مسح", color = StatusRed, fontSize = 12.sp)
                                }
                            }
                            TextButton(onClick = { showYoutubeSetup = true }) {
                                Text(if (state.youtubeCookiesConfigured) "تجديد" else "إعداد", color = BrandBlue, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            item {
                Text("إدارة الأصدقاء (${state.members.size}/${state.maxMembers})", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                Spacer(Modifier.height(6.dp))
                RefinedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = memberEmail,
                            onValueChange = { memberEmail = it },
                            placeholder = { Text("بريد الصديق", fontSize = 12.sp, color = TextMuted) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentPillBorder,
                                unfocusedBorderColor = CardBorder,
                                focusedContainerColor = CardElevated,
                                unfocusedContainerColor = CardElevated,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val email = memberEmail.trim()
                                if (email.contains("@")) {
                                    onAddMember(email, "")
                                    memberEmail = ""
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AccentPillBg, contentColor = BrandBlue),
                            border = BorderStroke(1.dp, AccentPillBorder),
                            contentPadding = PaddingValues(horizontal = 14.dp),
                            modifier = Modifier.height(52.dp)
                        ) {
                            Text(ArabicText.BTN_ADD, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    state.members.forEach { member ->
                        HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                member.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            IconButton(
                                onClick = { onRemoveMember(member.email) },
                                modifier = Modifier.size(30.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = StatusRed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            val ctx = LocalContext.current
            val upd = state.appUpdateInfo
            val dl = state.updateDownload
            val currentVerTag = "v${BuildConfig.VERSION_NAME}"
            val showDownloadBox = dl.status != "idle" &&
                dl.status != "cancelled" &&
                !(dl.status == "completed" && dl.versionTag.equals(currentVerTag, ignoreCase = true))

            RefinedCard {
                // Header row: clean spacing, no crowding or truncated button text
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(BrandBlue.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = BrandBlue,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "تحديثات التطبيق",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "الإصدار الحالي $currentVerTag • GitHub",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onCheckUpdatesNow,
                        enabled = !state.isCheckingUpdates,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.45f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp)
                    ) {
                        if (state.isCheckingUpdates) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = BrandBlue
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            "فحص الآن",
                            style = MaterialTheme.typography.labelSmall,
                            color = BrandBlue,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "فحص التحديثات تلقائياً عند فتح التطبيق",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = state.autoCheckUpdates,
                        onCheckedChange = onToggleAutoCheckUpdates
                    )
                }

                if (!state.appUpdateErrorAr.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(state.appUpdateErrorAr, style = MaterialTheme.typography.bodySmall, color = StatusRed)
                }

                if (upd != null) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (upd.hasNewerVersion) StatusGreen.copy(alpha = 0.10f) else SurfaceDark,
                        border = BorderStroke(
                            1.dp,
                            if (upd.hasNewerVersion) StatusGreen.copy(alpha = 0.35f) else CardBorder
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (upd.hasNewerVersion) "يتوفر إصدار جديد ${upd.tagName}" else "أنت على أحدث إصدار (${upd.tagName})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (upd.hasNewerVersion) StatusGreen else TextPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                if (upd.publishedAt.isNotBlank()) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(upd.publishedAt, style = MaterialTheme.typography.labelSmall, color = TextMuted)
                                }
                            }
                            if (upd.releaseNotes.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    upd.releaseNotes.replace("**", "").take(220),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            // Two-line spacious download tiles showing FULL real file sizes with zero truncation
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (upd.apkUrl.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (dl.status != "downloading") BrandBlue else BrandBlue.copy(alpha = 0.45f),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable(enabled = dl.status != "downloading") { onDownloadUpdate("apk") }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                "تحميل APK",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = Color.Black,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                            if (upd.apkSizeBytes > 0L) {
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    formatBytesAr(upd.apkSizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.Black.copy(alpha = 0.78f),
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                                if (upd.zipUrl.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = BrandBlue.copy(alpha = 0.08f),
                                        border = BorderStroke(1.dp, BrandBlue.copy(alpha = 0.45f)),
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable(enabled = dl.status != "downloading") { onDownloadUpdate("zip") }
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally
                                        ) {
                                            Text(
                                                "تحميل ZIP",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = BrandBlue,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                            if (upd.zipSizeBytes > 0L) {
                                                Spacer(Modifier.height(2.dp))
                                                Text(
                                                    formatBytesAr(upd.zipSizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = TextSecondary,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showDownloadBox) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = SurfaceDark,
                        border = BorderStroke(1.dp, CardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    dl.fileName.ifBlank { "تحديث ناقل" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                val statusLabel = when (dl.status) {
                                    "downloading" -> "جاري التحميل ${dl.percent}%"
                                    "paused" -> "متوقف مؤقتاً ${dl.percent}%"
                                    "interrupted" -> "بانتظار عودة الإنترنت ${dl.percent}%"
                                    "completed" -> "اكتمل التحميل"
                                    else -> "تعذّر التحميل"
                                }
                                Text(
                                    statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (dl.status) {
                                        "completed" -> StatusGreen
                                        "interrupted", "failed" -> StatusAmber
                                        else -> BrandBlue
                                    }
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            LinearProgressIndicator(
                                progress = {
                                    if (dl.status == "completed") 1f else (dl.percent / 100f).coerceIn(0f, 1f)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = if (dl.status == "completed") StatusGreen else BrandBlue,
                                trackColor = CardBorder
                            )
                            Spacer(Modifier.height(4.dp))
                            val sizeLine = buildString {
                                append(formatBytesAr(dl.bytesDownloaded))
                                if (dl.totalBytes > 0L) {
                                    append(" / ")
                                    append(formatBytesAr(dl.totalBytes))
                                }
                                if (dl.status == "downloading" && dl.speedBps > 0L) {
                                    append(" • ")
                                    append(formatBytesAr(dl.speedBps))
                                    append("/ث")
                                }
                            }
                            Text(sizeLine, style = MaterialTheme.typography.labelSmall, color = TextMuted)

                            if (!dl.errorAr.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(dl.errorAr, style = MaterialTheme.typography.labelSmall, color = StatusAmber)
                            }

                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                when (dl.status) {
                                    "downloading" -> {
                                        OutlinedButton(
                                            onClick = onPauseUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text("إيقاف مؤقت", style = MaterialTheme.typography.labelSmall)
                                        }
                                        OutlinedButton(
                                            onClick = onCancelUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.4f)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                                            modifier = Modifier.height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp)
                                        ) {
                                            Text("إلغاء", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    "paused", "interrupted", "failed" -> {
                                        Button(
                                            onClick = onResumeUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color.Black),
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text("استئناف التحميل", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                        OutlinedButton(
                                            onClick = onCancelUpdateDownload,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.4f)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                                            modifier = Modifier.height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp)
                                        ) {
                                            Text("إلغاء", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    "completed" -> {
                                        Button(
                                            onClick = {
                                                runCatching {
                                                    val file = File(dl.savedPath)
                                                    if (!file.exists()) return@runCatching
                                                    val uri = FileProvider.getUriForFile(
                                                        ctx,
                                                        "${ctx.packageName}.fileprovider",
                                                        file
                                                    )
                                                    val mime = if (dl.format == "zip") "application/zip" else "application/vnd.android.package-archive"
                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(uri, mime)
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                    ctx.startActivity(intent)
                                                }
                                            },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color.Black),
                                            modifier = Modifier.weight(1f).height(36.dp),
                                            contentPadding = PaddingValues(horizontal = 8.dp)
                                        ) {
                                            Text(
                                                if (dl.format == "zip") "فتح ملف ZIP" else "تثبيت التحديث الآن",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, StatusRed.copy(alpha = 0.4f)),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StatusRed),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
            ) {
                Icon(Icons.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(ArabicText.BTN_SIGN_OUT, fontSize = 13.sp)
            }
        }

        item {
            Text(
                text = "ناقل • الإصدار ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MaterialTheme.typography.bodySmall,
                color = TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun RefinedCard(
    borderColor: Color = CardBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val modifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
    } else {
        Modifier.fillMaxWidth()
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CardDark,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
private fun MiniActionButton(
    label: String,
    icon: ImageVector,
    tint: Color = BrandBlue,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
        modifier = Modifier.height(30.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 11.5.sp, color = tint)
    }
}

@Composable
private fun StatusDotLabel(label: String, connected: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (connected) StatusGreen else TextMuted.copy(alpha = 0.5f))
        )
        Spacer(Modifier.width(7.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun YoutubeCookieWebView(targetUrl: String) {
    var lastLoaded by remember { mutableStateOf("") }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.userAgentString =
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = WebViewClient()
                lastLoaded = targetUrl
                loadUrl(targetUrl)
            }
        },
        update = { wv ->
            if (lastLoaded != targetUrl) {
                lastLoaded = targetUrl
                wv.loadUrl(targetUrl)
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

private fun formatBytesAr(bytes: Long): String {
    if (bytes <= 0L) return "0 ب"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(java.util.Locale.US, "%.2f ج.ب", gb)
        mb >= 1.0 -> String.format(java.util.Locale.US, "%.1f م.ب", mb)
        kb >= 1.0 -> String.format(java.util.Locale.US, "%.0f ك.ب", kb)
        else -> "$bytes ب"
    }
}
