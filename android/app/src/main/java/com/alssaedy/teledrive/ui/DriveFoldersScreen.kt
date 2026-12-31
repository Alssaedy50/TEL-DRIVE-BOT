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
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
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
    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = CardDark,
            title = { Text(if (state.currentDriveFolder != null) "مجلد فرعي جديد" else "مجلد جديد", style = MaterialTheme.typography.titleMedium, color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    placeholder = { Text("اسم المجلد", fontSize = 12.sp, color = TextMuted) },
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
                    val trimmed = newFolderName.trim()
                    if (trimmed.isNotEmpty()) {
                        onCreateFolder(trimmed)
                        newFolderName = ""
                    }
                    showNewFolderDialog = false
                }) { Text("إنشاء", color = BrandBlue, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false }) { Text("إلغاء", color = TextMuted) }
            }
        )
    }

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

        // Compact 1-line Drive icon toolbar
        item {
            val sorts = if (openFolder != null) {
                listOf("date_desc" to "الأحدث", "name_asc" to "الاسم", "size_desc" to "الحجم")
            } else {
                listOf("date_desc" to "الأحدث", "name_asc" to "الاسم")
            }
            val effectiveSort = if (openFolder == null && state.driveSort == "size_desc") "date_desc" else state.driveSort
            val sortLabel = sorts.firstOrNull { it.first == effectiveSort }?.second ?: "الأحدث"

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CardDark,
                    border = BorderStroke(1.dp, CardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            openFolder?.name ?: "درايف",
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            IconButton(
                                onClick = {
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) searchQuery = ""
                                },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Rounded.Search, contentDescription = "بحث", tint = if (showSearchBar || searchQuery.isNotBlank()) BrandBlue else TextSecondary, modifier = Modifier.size(19.dp))
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Rounded.Sort, contentDescription = sortLabel, tint = BrandBlue, modifier = Modifier.size(19.dp))
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
                                    containerColor = CardDark
                                ) {
                                    sorts.forEach { (key, label) ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (effectiveSort == key) "$label ✓" else label,
                                                    fontSize = 12.5.sp,
                                                    color = if (effectiveSort == key) BrandBlue else TextPrimary
                                                )
                                            },
                                            onClick = {
                                                onSortChange(key)
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { showNewFolderDialog = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.CreateNewFolder, contentDescription = "مجلد جديد", tint = BrandBlue, modifier = Modifier.size(19.dp))
                            }
                            if (openFolder == null) {
                                IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "تحديث", tint = TextSecondary, modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                }

                if (showSearchBar) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("بحث...", fontSize = 12.sp, color = TextMuted) },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = TextMuted, modifier = Modifier.size(18.dp)) },
                        trailingIcon = {
                            IconButton(onClick = { searchQuery = ""; showSearchBar = false }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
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
