package com.alssaedy.teledrive.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alssaedy.teledrive.data.TransferJob
import com.alssaedy.teledrive.ui.theme.*

@Composable
fun SignInScreen(
    isBusy: Boolean,
    messageAr: String?,
    onSignInClick: () -> Unit,
    onPreviewClick: () -> Unit = {}
) {
    Surface(modifier = Modifier.fillMaxSize(), color = SurfaceDark) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudSync,
                contentDescription = null,
                tint = BrandBlue,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.height(14.dp))
            Text("ناقل", style = MaterialTheme.typography.titleLarge.copy(fontSize = 24.sp))
            Spacer(Modifier.height(6.dp))
            Text(
                "نقل ملفات تليجرام والوسائط إلى درايف أو تليجرام أو الهاتف",
                style = MaterialTheme.typography.bodySmall
            )
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = onSignInClick,
                enabled = !isBusy,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(44.dp)
            ) {
                Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(ArabicText.BTN_SIGN_IN, fontSize = 14.sp)
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onPreviewClick) {
                Text("الدخول بوضع التجربة", fontSize = 12.sp, color = TextMuted)
            }
            if (!messageAr.isNullOrBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(messageAr, color = StatusAmber, style = MaterialTheme.typography.bodySmall)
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
    onInspect: () -> Unit,
    onStart: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            CompactCard {
                Text("رابط جديد", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = state.inputUrl,
                    onValueChange = onUrlChange,
                    placeholder = { Text("الصق الرابط هنا", fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        if (state.inputUrl.isNotBlank()) {
                            IconButton(
                                onClick = { onUrlChange("") },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                )
                Spacer(Modifier.height(10.dp))

                // Compact 3-destination row: درايف | تليجرام | الهاتف
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactChoiceButton(
                        label = ArabicText.DEST_DRIVE,
                        icon = Icons.Rounded.CloudUpload,
                        selected = state.selectedDestination == "drive",
                        onClick = { onDestinationChange("drive") },
                        modifier = Modifier.weight(1f)
                    )
                    CompactChoiceButton(
                        label = ArabicText.DEST_TELEGRAM,
                        icon = Icons.Rounded.Send,
                        selected = state.selectedDestination == "telegram",
                        onClick = { onDestinationChange("telegram") },
                        modifier = Modifier.weight(1f)
                    )
                    CompactChoiceButton(
                        label = ArabicText.DEST_PHONE,
                        icon = Icons.Rounded.Smartphone,
                        selected = state.selectedDestination == "phone",
                        onClick = { onDestinationChange("phone") },
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Compact quality chips
                val qualities = listOf("best", "1080", "720", "480", "360", "audio")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(qualities) { q ->
                        FilterChip(
                            selected = state.selectedQuality == q,
                            onClick = { onQualityChange(q) },
                            label = { Text(ArabicText.qualityLabel(q), fontSize = 11.sp) },
                            modifier = Modifier.height(30.dp)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onInspect,
                        enabled = !state.isBusy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(ArabicText.BTN_INSPECT, fontSize = 12.sp)
                    }
                    Button(
                        onClick = onStart,
                        enabled = !state.isBusy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(ArabicText.BTN_START, fontSize = 12.sp)
                    }
                }
            }
        }

        state.inspectResult?.let { info ->
            item {
                CompactCard {
                    Text(info.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(info.platformAr, style = MaterialTheme.typography.bodySmall, color = BrandTeal)
                }
            }
        }

        item {
            CompactCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusDotLabel("درايف", state.profile.driveLinked)
                    StatusDotLabel("تليجرام", state.profile.telegramLinked)
                    Text(
                        state.profile.settings.defaultFolderName,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun JobsScreen(
    jobs: List<TransferJob>,
    onAction: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    if (jobs.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Inbox, contentDescription = null, tint = TextMuted, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(8.dp))
                Text("لا توجد عمليات حالياً", style = MaterialTheme.typography.bodySmall)
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(jobs, key = { it.id }) { job ->
            JobRowCard(job = job, onAction = onAction, onDelete = onDelete)
        }
    }
}

@Composable
private fun JobRowCard(
    job: TransferJob,
    onAction: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    val statusColor = when (job.status) {
        "completed" -> StatusGreen
        "running" -> BrandBlue
        "paused", "queued" -> StatusAmber
        "failed" -> StatusRed
        else -> TextMuted
    }

    CompactCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                job.fileName,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Text(ArabicText.statusLabel(job.status), color = statusColor, fontSize = 11.sp)
        }

        if (job.status == "running" || job.status == "paused") {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { job.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp),
                color = statusColor,
                trackColor = CardBorder
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "${ArabicText.formatBytes(job.bytesTransferred)} / ${ArabicText.formatBytes(job.totalBytes)} (${job.progressPercent}%)",
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp
                )
                if (job.speedBps > 0 && job.status == "running") {
                    Text("${ArabicText.formatBytes(job.speedBps)}/ث", style = MaterialTheme.typography.bodySmall, fontSize = 11.sp)
                }
            }
        }

        if (!job.errorMessageAr.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(job.errorMessageAr, color = StatusRed, fontSize = 11.sp)
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (job.status == "running" || job.status == "queued") {
                MiniActionButton(ArabicText.BTN_PAUSE, Icons.Rounded.Pause) {
                    onAction(job.id, "pause")
                }
                Spacer(Modifier.width(4.dp))
                MiniActionButton(ArabicText.BTN_CANCEL, Icons.Rounded.Close, StatusRed) {
                    onAction(job.id, "cancel")
                }
            } else if (job.status == "paused" || job.status == "failed") {
                MiniActionButton(ArabicText.BTN_RESUME, Icons.Rounded.PlayArrow, BrandTeal) {
                    onAction(job.id, "resume")
                }
                Spacer(Modifier.width(4.dp))
                MiniActionButton(ArabicText.BTN_DELETE, Icons.Rounded.DeleteOutline, StatusRed) {
                    onDelete(job.id)
                }
            } else {
                MiniActionButton(ArabicText.BTN_DELETE, Icons.Rounded.DeleteOutline, TextMuted) {
                    onDelete(job.id)
                }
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
    onLinkDrive: () -> Unit
) {
    var newFolderName by remember { mutableStateOf("") }

    if (!state.profile.driveLinked) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.CloudOff, contentDescription = null, tint = TextMuted, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(8.dp))
                Text("حساب درايف غير مربوط", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onLinkDrive, shape = RoundedCornerShape(10.dp), modifier = Modifier.height(38.dp)) {
                    Text(ArabicText.BTN_LINK, fontSize = 12.sp)
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            CompactCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = newFolderName,
                        onValueChange = { newFolderName = it },
                        placeholder = { Text(ArabicText.BTN_NEW_FOLDER, fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            onCreateFolder(newFolderName)
                            newFolderName = ""
                        },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(42.dp)
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onRefresh, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        items(state.folders, key = { it.id }) { folder ->
            val selected = state.profile.settings.defaultFolderId == folder.id
            CompactCard(
                borderColor = if (selected) BrandBlue else CardBorder,
                onClick = { onSelectDefault(folder.id, folder.name) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = if (selected) BrandBlue else TextMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(folder.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    if (selected) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                    }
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
    onToggleAutoCategorize: (Boolean) -> Unit,
    onToggleSkipDuplicates: (Boolean) -> Unit,
    onAddMember: (String, String) -> Unit,
    onRemoveMember: (String) -> Unit,
    onSignOut: () -> Unit
) {
    var memberEmail by remember { mutableStateOf("") }
    var serverUrlInput by remember(state.serverUrl) { mutableStateOf(state.serverUrl) }
    val settings = state.profile.settings

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            CompactCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("الخدمة السحابية", style = MaterialTheme.typography.titleMedium)
                    StatusDotLabel(if (state.serverOnline) "متصل" else "غير متصل", state.serverOnline)
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = serverUrlInput,
                        onValueChange = { serverUrlInput = it },
                        placeholder = { Text("رابط الخدمة السحابية", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = { onSaveServerUrl(serverUrlInput) },
                        enabled = !state.isBusy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.height(42.dp)
                    ) {
                        Text("حفظ", fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            CompactCard {
                Text("الحسابات", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotLabel("درايف", state.profile.driveLinked)
                        if (state.profile.driveLinked && state.profile.email.isNotBlank()) {
                            Text(
                                text = state.profile.email,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    TextButton(
                        onClick = if (state.profile.driveLinked) onUnlinkDrive else onLinkDrive,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (state.profile.driveLinked) ArabicText.BTN_CHANGE else ArabicText.BTN_LINK, fontSize = 12.sp)
                    }
                }
                HorizontalDivider(color = CardBorder, modifier = Modifier.padding(vertical = 4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusDotLabel("تليجرام", state.profile.telegramLinked)
                        val tgHandle = state.profile.telegramUsername?.takeIf { it.isNotBlank() }
                        if (state.profile.telegramLinked && tgHandle != null) {
                            Text(
                                text = "@$tgHandle",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                    }
                    TextButton(
                        onClick = onLinkTelegram,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (state.profile.telegramLinked) ArabicText.BTN_CHANGE else ArabicText.BTN_LINK, fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            CompactCard {
                Text("التفضيلات", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("ترتيب تلقائي حسب النوع", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = settings.autoCategorize, onCheckedChange = onToggleAutoCategorize)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("تجنب التكرار", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = settings.skipDuplicates, onCheckedChange = onToggleSkipDuplicates)
                }
            }
        }

        if (state.profile.isAdmin) {
            item {
                CompactCard {
                    Text("إدارة الأصدقاء (${state.members.size}/${state.maxMembers})", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = memberEmail,
                            onValueChange = { memberEmail = it },
                            placeholder = { Text("بريد الصديق", fontSize = 12.sp) },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (memberEmail.contains("@")) {
                                    onAddMember(memberEmail.trim(), "")
                                    memberEmail = ""
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp),
                            modifier = Modifier.height(42.dp)
                        ) {
                            Text(ArabicText.BTN_ADD, fontSize = 12.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    state.members.forEach { m ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(m.email, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            IconButton(onClick = { onRemoveMember(m.email) }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = null, tint = StatusRed, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            ) {
                Icon(Icons.Rounded.Logout, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(ArabicText.BTN_SIGN_OUT, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun CompactCard(
    borderColor: Color = CardBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val modifier = Modifier.fillMaxWidth()
    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = CardDark,
            border = BorderStroke(1.dp, borderColor),
            modifier = modifier
        ) {
            Column(modifier = Modifier.padding(12.dp), content = content)
        }
    } else {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = CardDark,
            border = BorderStroke(1.dp, borderColor),
            modifier = modifier
        ) {
            Column(modifier = Modifier.padding(12.dp), content = content)
        }
    }
}

@Composable
private fun CompactChoiceButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) BrandBlue else SurfaceDark
    val fg = if (selected) Color.White else TextMuted
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(1.dp, if (selected) BrandBlue else CardBorder),
        modifier = modifier.height(36.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 6.dp)
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text(label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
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
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.height(28.dp)
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(3.dp))
        Text(label, color = tint, fontSize = 11.sp)
    }
}

@Composable
private fun StatusDotLabel(label: String, connected: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            imageVector = if (connected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (connected) StatusGreen else TextMuted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
