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
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (qualityBadge != null) {
                            Text("•", fontSize = 10.sp, color = TextMuted)
                            Text(
                                qualityBadge,
                                fontSize = 10.sp,
                                color = BrandBlue,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        val displayBytes = if (job.totalBytes > 0L) job.totalBytes else job.bytesTransferred
                        if (displayBytes > 0L && job.status != "running" && job.status != "paused") {
                            Text("•", fontSize = 10.sp, color = TextMuted)
                            Text(
                                ArabicText.formatBytes(displayBytes),
                                fontSize = 10.sp,
                                color = TextSecondary,
                                maxLines = 1,
                                softWrap = false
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
