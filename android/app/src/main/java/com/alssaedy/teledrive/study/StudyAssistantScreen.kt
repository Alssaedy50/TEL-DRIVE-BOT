package com.alssaedy.teledrive.study

import androidx.activity.compose.BackHandler
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alssaedy.teledrive.ui.RefinedCard
import com.alssaedy.teledrive.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun StudyAssistantDialog(
    state: StudyAssistantUiState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onRunHealthCheck: () -> Unit,
    onSyncEvents: () -> Unit,
    onAddEvent: (
        eventType: String,
        course: String,
        title: String,
        date: String?,
        startTime: String?,
        endTime: String?,
        locationOrLink: String?,
        notes: String,
        isUrgent: Boolean
    ) -> Unit,
    onAnalyzeDirect: (channelTitle: String, text: String, fileUri: Uri?) -> Unit,
    onDeleteEvent: (String) -> Unit,
    onSaveAlarmSettings: (StudyAlarmSettings) -> Unit,
    onTestAlarm: () -> Unit,
    onSaveKeys: (apiId: Int?, apiHash: String, gemini: String, groq: String, openrouter: String) -> Unit,
    onDeleteKey: (keyName: String, labelAr: String) -> Unit,
    onClearCooldown: () -> Unit,
    onSendTgCode: (String) -> Unit,
    onVerifyTgCode: (phone: String, code: String, password: String?) -> Unit,
    onLogoutTg: () -> Unit,
    onRefreshChannels: () -> Unit,
    onSaveChannels: (List<String>) -> Unit,
    onSaveForwardConfig: (StudyForwardConfig) -> Unit,
    onResetForwardDedup: () -> Unit,
    onRunForwardNow: (Boolean) -> Unit,
    onTestForwardFilter: (channel: String, kind: String, fileName: String, text: String, ctxBefore: String, excludeRules: String) -> Unit,
    onApproveForwardLog: (logId: String, contextHeader: String?) -> Unit,
    onDismissForwardLog: (logId: String) -> Unit,
    onClearForwardLogs: () -> Unit,
    onCancelPendingTasks: () -> Unit
) {
    var activeSubTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    BackHandler(onBack = onDismiss)
    var showIsolationInfo by remember { mutableStateOf(false) }

    if (showIsolationInfo) {
        val h = state.studyHealth
        val medTarget = state.studyForwardConfig.target.trim().ifBlank { "غير محدد" }
        val activeAiLabel = when {
            h.aiProvider.isNotBlank() && h.aiModel.isNotBlank() -> "${h.aiProvider} (${h.aiModel})"
            h.aiProvider.isNotBlank() -> h.aiProvider
            h.hasGemini -> "Gemini"
            h.hasGroq -> "Groq"
            h.hasOpenrouter -> "OpenRouter"
            else -> "غير مضبوط"
        }
        val gwLabel = when (state.gatewayReachable) {
            true -> "متصل" + (state.gatewayLatencyMs?.let { " • ${it} ms" } ?: "")
            false -> "غير متصل"
            null -> "بانتظار الفحص"
        }
        val gwColor = when (state.gatewayReachable) {
            true -> StatusGreen
            false -> StatusRed
            null -> StatusAmber
        }
        AlertDialog(
            onDismissRequest = { showIsolationInfo = false },
            containerColor = CardDark,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = StatusGreen, modifier = Modifier.size(20.dp))
                        Text("صحة النظام والذكاء", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    if (state.healthChecking) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = BrandBlue)
                    } else {
                        TextButton(onClick = onRunHealthCheck, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("فحص الآن", color = BrandBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("البوابة السحابية: $gwLabel", color = gwColor, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    Text("مزوّد الذكاء النشط: $activeAiLabel", color = if (h.hasAi) BrandBlue else StatusAmber, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Gemini" to h.hasGemini, "Groq" to h.hasGroq, "OpenRouter" to h.hasOpenrouter).forEach { (name, ok) ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (ok) StatusGreen.copy(alpha = 0.16f) else CardElevated,
                                border = BorderStroke(1.dp, if (ok) StatusGreen.copy(alpha = 0.5f) else CardBorder)
                            ) {
                                Text(
                                    text = if (ok) "$name ✓" else "$name ✗",
                                    color = if (ok) StatusGreen else TextMuted,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    Text("بوت النقل (محمي): @${h.transferBotUsername}", color = StatusGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("وجهة MEDBOT: $medTarget", color = TextSecondary, fontSize = 12.sp)
                    Text(
                        if (h.telegramAuthorized) "تليجرام الشخصي: متصل (${h.monitoredCount} قناة)" else "تليجرام الشخصي: غير متصل",
                        color = if (h.telegramAuthorized) StatusGreen else TextMuted,
                        fontSize = 12.sp
                    )
                    if (h.floodWaitSeconds > 0) {
                        Text("تهدئة تليجرام نشطة: ${h.floodWaitSeconds} ثانية", color = StatusAmber, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showIsolationInfo = false }) {
                    Text("إغلاق", color = BrandBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    Surface(
        color = SurfaceDark,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Compact 1-line Header + 1-word Tabs
            Surface(color = CardDark, tonalElevation = 0.dp) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.School, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("المساعد الدراسي", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.width(6.dp))
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (state.studyHealth.telegramAuthorized) StatusGreen else StatusAmber)
                            )
                            val aiBadge = when {
                                state.studyHealth.aiProvider.isNotBlank() -> state.studyHealth.aiProvider.take(10)
                                state.studyHealth.hasGemini -> "Gemini"
                                state.studyHealth.hasGroq -> "Groq"
                                state.studyHealth.hasOpenrouter -> "OpenRouter"
                                else -> null
                            }
                            if (aiBadge != null) {
                                Spacer(Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = BrandBlue.copy(alpha = 0.16f),
                                    modifier = Modifier.clickable { showIsolationInfo = true }
                                ) {
                                    Text(
                                        text = aiBadge,
                                        color = BrandBlue,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showIsolationInfo = true }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.VerifiedUser, contentDescription = "حالة العزل", tint = StatusGreen, modifier = Modifier.size(19.dp))
                            }
                            IconButton(onClick = onRefresh, enabled = !state.studyBusy, modifier = Modifier.size(36.dp)) {
                                if (state.studyBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(17.dp),
                                        strokeWidth = 2.dp,
                                        color = BrandBlue
                                    )
                                } else {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "تحديث", tint = BrandBlue, modifier = Modifier.size(19.dp))
                                }
                            }
                            IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.Close, contentDescription = "إغلاق", tint = TextSecondary, modifier = Modifier.size(19.dp))
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SubTabPill("الجدول", activeSubTab == 0, Modifier.weight(1f)) { activeSubTab = 0 }
                        SubTabPill("MEDBOT", activeSubTab == 1, Modifier.weight(1f)) { activeSubTab = 1 }
                        SubTabPill("الإعداد", activeSubTab == 2, Modifier.weight(1f)) { activeSubTab = 2 }
                    }
                }
            }

                if (state.studyBusy && !state.studyStepLabel.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(BrandBlue.copy(alpha = 0.12f))
                            .padding(horizontal = 14.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 1.8.dp,
                            color = BrandBlue
                        )
                        Text(
                            text = state.studyStepLabel,
                            color = BrandBlue,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        0 -> StudyScheduleTab(
                            state = state,
                            onSyncEvents = onSyncEvents,
                            onAddEvent = onAddEvent,
                            onAnalyzeDirect = onAnalyzeDirect,
                            onDeleteEvent = onDeleteEvent,
                            onSaveAlarmSettings = onSaveAlarmSettings,
                            onTestAlarm = onTestAlarm
                        )
                        1 -> MedbotBridgeTab(
                            state = state,
                            onSaveConfig = onSaveForwardConfig,
                            onResetDedup = onResetForwardDedup,
                            onRunForward = onRunForwardNow,
                            onTestFilter = onTestForwardFilter,
                            onApproveLog = onApproveForwardLog,
                            onDismissLog = onDismissForwardLog,
                            onClearLogs = onClearForwardLogs
                        )
                        2 -> StudySetupTab(
                            state = state,
                            onSaveKeys = onSaveKeys,
                            onDeleteKey = onDeleteKey,
                            onClearCooldown = onClearCooldown,
                            onSendCode = onSendTgCode,
                            onVerifyCode = onVerifyTgCode,
                            onLogoutTg = onLogoutTg,
                            onRefreshChannels = onRefreshChannels,
                            onSaveChannels = onSaveChannels,
                            onCancelPendingTasks = onCancelPendingTasks
                        )
                    }
                }
            }
        }
    }

@Composable
private fun SubTabPill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (selected) BrandBlue else CardElevated,
        border = BorderStroke(1.dp, if (selected) BrandBlue else CardBorder),
        modifier = modifier.height(36.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                label,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) Color(0xFF06131D) else TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StudyScheduleTab(
    state: StudyAssistantUiState,
    onSyncEvents: () -> Unit,
    onAddEvent: (String, String, String, String?, String?, String?, String?, String, Boolean) -> Unit,
    onAnalyzeDirect: (String, String, Uri?) -> Unit,
    onDeleteEvent: (String) -> Unit,
    onSaveAlarmSettings: (StudyAlarmSettings) -> Unit,
    onTestAlarm: () -> Unit
) {
    var filter by remember { mutableStateOf("all") }
    var showAlarmCard by remember { mutableStateOf(false) }
    var showAnalyzeCard by remember { mutableStateOf(false) }
    var showManualCard by remember { mutableStateOf(false) }

    // Direct analysis state
    var analyzeSource by remember { mutableStateOf("تحليل مباشر") }
    var analyzeText by remember { mutableStateOf("") }
    var analyzeFileUri by remember { mutableStateOf<Uri?>(null) }
    var analyzeFileName by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            analyzeFileUri = uri
            var name = "ملف مرفق"
            runCatching {
                ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0) ?: name
                }
            }
            analyzeFileName = name
        }
    }

    // Manual event form state
    var evType by remember { mutableStateOf("lecture") }
    var evCourse by remember { mutableStateOf("") }
    var evTitle by remember { mutableStateOf("") }
    var evDate by remember { mutableStateOf("") }
    var evStart by remember { mutableStateOf("") }
    var evEnd by remember { mutableStateOf("") }
    var evLoc by remember { mutableStateOf("") }
    var evNotes by remember { mutableStateOf("") }
    var evUrgent by remember { mutableStateOf(false) }

    val alarm = state.studyAlarmSettings
    val urgentEvents = state.studyEvents.filter { it.isUrgent }
    val visibleEvents = when (filter) {
        "urgent" -> urgentEvents
        "lecture", "exam", "assignment", "cancellation" -> state.studyEvents.filter { it.eventType == filter }
        else -> state.studyEvents
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("المواعيد", "${state.studyEvents.size}", BrandBlue, Modifier.weight(1f))
                StatTile("عاجل (٣–٥ أيام)", "${urgentEvents.size}", StatusAmber, Modifier.weight(1f))
                StatTile("القنوات", "${state.studyHealth.monitoredCount}", StatusGreen, Modifier.weight(1f))
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSyncEvents,
                        enabled = !state.studyBusy,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                        modifier = Modifier.weight(1f).height(42.dp)
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("مزامنة القنوات", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                    OutlinedButton(
                        onClick = { showAlarmCard = !showAlarmCard },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AccentPillBorder),
                        modifier = Modifier.height(42.dp)
                    ) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("المنبهات", color = BrandBlue, fontSize = 12.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            showAnalyzeCard = !showAnalyzeCard
                            if (showAnalyzeCard) showManualCard = false
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (showAnalyzeCard) BrandBlue else CardBorder),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تحليل نص/صورة/PDF", color = BrandBlue, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = {
                            showManualCard = !showManualCard
                            if (showManualCard) showAnalyzeCard = false
                        },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, if (showManualCard) StatusGreen else CardBorder),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = StatusGreen, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إضافة موعد يدوي", color = StatusGreen, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (showAnalyzeCard) {
            item {
                RefinedCard {
                    Text("✨ تحليل نص أو صورة جدول أو PDF يدوياً", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("يرسل المحتوى للذكاء الاصطناعي (Gemini/Groq/OpenRouter) ويحفظ المواعيد المستخرجة مباشرة (الحد الأقصى للملف 2.8 MB).", color = TextMuted, fontSize = 11.sp)
                    Spacer(Modifier.height(8.dp))
                    StudyTextField(analyzeSource, { analyzeSource = it }, "المصدر (مثال: جدول الأسبوع الرابع)")
                    Spacer(Modifier.height(6.dp))
                    StudyTextField(analyzeText, { analyzeText = it }, "الصق نص الرسالة أو الإعلان (اختياري مع ملف)", maxLines = 4)
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            onClick = { filePicker.launch(arrayOf("image/*", "application/pdf")) },
                            enabled = !state.studyBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.AttachFile, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(analyzeFileName ?: "اختر صورة أو PDF", color = BrandBlue, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (analyzeFileUri != null) {
                            IconButton(onClick = { analyzeFileUri = null; analyzeFileName = null }) {
                                Icon(Icons.Rounded.Close, contentDescription = "إزالة الملف", tint = StatusRed)
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            onAnalyzeDirect(analyzeSource.trim(), analyzeText.trim(), analyzeFileUri)
                            analyzeText = ""
                            analyzeFileUri = null
                            analyzeFileName = null
                        },
                        enabled = !state.studyBusy && (analyzeText.isNotBlank() || analyzeFileUri != null),
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(40.dp)
                    ) {
                        Text("استخراج وحفظ المواعيد", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }
        }

        if (showManualCard) {
            item {
                RefinedCard {
                    Text("➕ إضافة موعد دراسي يدوي", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("lecture", "exam", "assignment", "cancellation", "announcement").forEach { t ->
                            FilterChip(
                                selected = evType == t,
                                onClick = { evType = t },
                                label = { Text(eventTypeLabel(t), fontSize = 11.sp) }
                            )
                        }
                    }
                    StudyTextField(evTitle, { evTitle = it }, "عنوان الموعد *")
                    Spacer(Modifier.height(6.dp))
                    StudyTextField(evCourse, { evCourse = it }, "المادة (مثال: وظائف الكلى)")
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        StudyTextField(evDate, { evDate = it }, "التاريخ (YYYY-MM-DD)", Modifier.weight(1f))
                        StudyTextField(evStart, { evStart = it }, "البداية (HH:MM)", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        StudyTextField(evEnd, { evEnd = it }, "النهاية (HH:MM)", Modifier.weight(1f))
                        StudyTextField(evLoc, { evLoc = it }, "القاعة أو الرابط", Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(6.dp))
                    StudyTextField(evNotes, { evNotes = it }, "ملاحظات (اختياري)", maxLines = 2)
                    Spacer(Modifier.height(4.dp))
                    SwitchRow("تمييز كموعد عاجل", evUrgent) { evUrgent = it }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            onAddEvent(evType, evCourse.trim(), evTitle.trim(), evDate.trim().ifBlank { null }, evStart.trim().ifBlank { null }, evEnd.trim().ifBlank { null }, evLoc.trim().ifBlank { null }, evNotes.trim(), evUrgent)
                            evTitle = ""
                            evNotes = ""
                            showManualCard = false
                        },
                        enabled = !state.studyBusy && evTitle.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color(0xFF06131D)),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().height(40.dp)
                    ) {
                        Text("حفظ الموعد وتحديث المنبهات", fontWeight = FontWeight.Bold, fontSize = 12.5.sp)
                    }
                }
            }
        }

        if (showAlarmCard) {
            item {
                RefinedCard {
                    Text("🔔 إعدادات التنبيهات (3 مراحل)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    SwitchRow("تفعيل المنبهات الدراسية", alarm.notificationsEnabled) {
                        onSaveAlarmSettings(alarm.copy(notificationsEnabled = it))
                    }
                    SwitchRow("تذكير ليلة الاختبار/المهمة (8:00 م)", alarm.eveningExamReminder) {
                        onSaveAlarmSettings(alarm.copy(eveningExamReminder = it))
                    }
                    SwitchRow("الملخص الصباحي اليومي (7:00 ص)", alarm.morningDigestEnabled) {
                        onSaveAlarmSettings(alarm.copy(morningDigestEnabled = it))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text("التنبيه قبل المحاضرة بـ ${alarm.alertMinutesBefore} دقيقة", color = TextSecondary, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        listOf(15, 30, 45, 60).forEach { mins ->
                            val sel = alarm.alertMinutesBefore == mins
                            FilterChip(
                                selected = sel,
                                onClick = { onSaveAlarmSettings(alarm.copy(alertMinutesBefore = mins)) },
                                label = { Text("$mins د", fontSize = 11.5.sp) }
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onTestAlarm, modifier = Modifier.fillMaxWidth()) {
                        Text("إرسال تنبيه تجريبي الآن", color = BrandBlue, fontSize = 12.sp)
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "all" to "الكل",
                    "urgent" to "عاجل",
                    "exam" to "اختبارات",
                    "lecture" to "محاضرات",
                    "assignment" to "تكليفات",
                    "cancellation" to "تأجيل/إلغاء"
                ).forEach { (key, label) ->
                    FilterChip(selected = filter == key, onClick = { filter = key }, label = { Text(label, fontSize = 11.5.sp) })
                }
            }
        }

        if (visibleEvents.isEmpty()) {
            item {
                RefinedCard {
                    Text(
                        "لا توجد مواعيد حالياً في هذا التصنيف. اربط حسابك الشخصي واختر القنوات من تبويب «الإعداد»، أو استخدم «تحليل نص/صورة/PDF» و«إضافة موعد يدوي».",
                        color = TextMuted,
                        fontSize = 12.5.sp
                    )
                }
            }
        } else {
            items(visibleEvents, key = { it.id.ifBlank { "${it.channelId}_${it.messageId}" } }) { ev ->
                val dayLabel = StudyNotificationHelper.dayCountdownLabel(ev.date)
                val accent = if (ev.isUrgent || ev.eventType == "exam") StatusRed else BrandBlue
                RefinedCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (dayLabel.isNotBlank()) BadgePill(dayLabel, accent)
                                BadgePill(eventTypeLabel(ev.eventType), BrandBlue)
                                if (ev.course.isNotBlank()) BadgePill(ev.course, TextSecondary)
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(ev.title, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            val meta = buildString {
                                if (!ev.date.isNullOrBlank()) append("📅 ${ev.date}  ")
                                if (!ev.startTime.isNullOrBlank()) append("⏰ ${ev.startTime}${if (!ev.endTime.isNullOrBlank()) " - ${ev.endTime}" else ""}")
                            }
                            if (meta.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(meta, color = TextSecondary, fontSize = 12.sp)
                            }
                            if (!ev.locationOrLink.isNullOrBlank()) {
                                Text("📍 ${ev.locationOrLink}", color = TextSecondary, fontSize = 12.sp)
                            }
                            if (ev.notes.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(ev.notes, color = TextMuted, fontSize = 11.5.sp)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text("المصدر: ${ev.channelTitle}", color = TextMuted, fontSize = 10.5.sp)
                        }
                        IconButton(onClick = { onDeleteEvent(ev.id) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "حذف", tint = StatusRed, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MedbotBridgeTab(
    state: StudyAssistantUiState,
    onSaveConfig: (StudyForwardConfig) -> Unit,
    onResetDedup: () -> Unit,
    onRunForward: (Boolean) -> Unit,
    onTestFilter: (String, String, String, String, String, String) -> Unit,
    onApproveLog: (String, String?) -> Unit,
    onDismissLog: (String) -> Unit,
    onClearLogs: () -> Unit
) {
    val cfg = state.studyForwardConfig
    var enabled by remember(cfg) { mutableStateOf(cfg.enabled) }
    var dryRun by remember(cfg) { mutableStateOf(cfg.dryRun) }
    var sendContext by remember(cfg) { mutableStateOf(cfg.sendContextHeader) }
    var target by remember(cfg) { mutableStateOf(cfg.target) }
    var minConf by remember(cfg) { mutableStateOf(cfg.minConfidence.toString()) }
    var delaySec by remember(cfg) { mutableStateOf(cfg.delaySeconds.toString()) }
    var excludeRules by remember(cfg) { mutableStateOf(cfg.excludeRules) }
    var blockedKw by remember(cfg) { mutableStateOf(cfg.blockedKeywords) }
    var incVideo by remember(cfg) { mutableStateOf(cfg.includeVideos) }
    var incAudio by remember(cfg) { mutableStateOf(cfg.includeAudio) }
    var incPhoto by remember(cfg) { mutableStateOf(cfg.includePhotos) }
    var incDoc by remember(cfg) { mutableStateOf(cfg.includeDocuments) }
    var incLink by remember(cfg) { mutableStateOf(cfg.includeLinks) }

    val sourceChannelIds = remember(cfg) {
        mutableStateListOf<String>().apply { addAll(cfg.sourceChannelIds) }
    }

    var testFileName by remember { mutableStateOf("") }
    var testText by remember { mutableStateOf("") }
    var testCtx by remember { mutableStateOf("") }
    var testKind by remember { mutableStateOf("video") }

    var approveTargetLog by remember { mutableStateOf<StudyForwardLog?>(null) }
    var approveHeader by remember { mutableStateOf("") }

    val transferBot = state.studyHealth.transferBotUsername.trim().removePrefix("@")
    val targetClean = target.trim().removePrefix("@")
    val isTargetConflict = transferBot.isNotBlank() && targetClean.equals(transferBot, ignoreCase = true)

    val stats = state.studyHealth.stats

    if (approveTargetLog != null) {
        val logItem = approveTargetLog!!
        AlertDialog(
            onDismissRequest = { approveTargetLog = null },
            containerColor = CardDark,
            title = { Text("تحويل يدوي إلى MEDBOT-JS", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "سيتم تحويل ${logItem.messageIds.size.coerceAtLeast(1)} رسالة من «${logItem.channelTitle}» مباشرة بدون تحميل إلى: ${cfg.target.ifBlank { "غير محدد" }}",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    StudyTextField(approveHeader, { approveHeader = it }, "ترويسة #سياق (اختياري)", maxLines = 2)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onApproveLog(logItem.id, approveHeader.trim().ifBlank { null })
                        approveTargetLog = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color(0xFF06131D))
                ) {
                    Text("تحويل الآن", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { approveTargetLog = null }) {
                    Text("إلغاء", color = TextSecondary)
                }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatTile("محوّل", "${stats.forwarded}", StatusGreen, Modifier.weight(1f))
                StatTile("معاينة", "${stats.dryRun}", BrandBlue, Modifier.weight(1f))
                StatTile("مراجعة", "${stats.review}", StatusAmber, Modifier.weight(1f))
                StatTile("مستبعد", "${stats.skipped}", TextMuted, Modifier.weight(1f))
            }
        }

        item {
            var showAdvancedFwd by remember { mutableStateOf(false) }
            if (showAdvancedFwd) {
                AlertDialog(
                    onDismissRequest = { showAdvancedFwd = false },
                    containerColor = CardDark,
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Rounded.Tune, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(19.dp))
                            Text("إعدادات التحويل المتقدمة", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                        }
                    },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                StudyTextField(minConf, { minConf = it }, "حد الثقة", Modifier.weight(1f), KeyboardType.Decimal, forceLtr = true)
                                StudyTextField(delaySec, { delaySec = it }, "المهلة (ث)", Modifier.weight(1f), KeyboardType.Number, forceLtr = true)
                            }
                            Text("الداتا المسموحة (يُستبعد النص المجرد تلقائياً):", color = TextSecondary, fontSize = 11.5.sp)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaToggleChip("فيديو", incVideo, { incVideo = !incVideo }, Modifier.weight(1f))
                                MediaToggleChip("صوت", incAudio, { incAudio = !incAudio }, Modifier.weight(1f))
                                MediaToggleChip("صور", incPhoto, { incPhoto = !incPhoto }, Modifier.weight(1f))
                            }
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaToggleChip("ملفات", incDoc, { incDoc = !incDoc }, Modifier.weight(1f))
                                MediaToggleChip("روابط", incLink, { incLink = !incLink }, Modifier.weight(1f))
                            }
                            StudyTextField(excludeRules, { excludeRules = it }, "قواعد الاستبعاد", maxLines = 4)
                            StudyTextField(blockedKw, { blockedKw = it }, "كلمات محظورة (بفاصلة)")
                            if (state.studyChannels.isNotEmpty()) {
                                Text("قنوات التحويل (${sourceChannelIds.size}):", color = TextSecondary, fontSize = 12.sp)
                                state.studyChannels.forEach { ch ->
                                    val checked = sourceChannelIds.contains(ch.id)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                if (checked) sourceChannelIds.remove(ch.id) else sourceChannelIds.add(ch.id)
                                            }
                                            .padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { on ->
                                                if (on && !sourceChannelIds.contains(ch.id)) sourceChannelIds.add(ch.id)
                                                else if (!on) sourceChannelIds.remove(ch.id)
                                            }
                                        )
                                        Text(ch.title, color = TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showAdvancedFwd = false }) {
                            Text("تم", color = BrandBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                )
            }

            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("إعدادات التحويل", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    IconButton(onClick = { showAdvancedFwd = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Tune, contentDescription = "إعدادات متقدمة", tint = BrandBlue, modifier = Modifier.size(19.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                SwitchRow("تفعيل التحويل الذكي", enabled) { enabled = it }
                SwitchRow("وضع المعاينة الآمن (Dry Run)", dryRun) { dryRun = it }
                SwitchRow("إرسال ترويسة #سياق لـ MEDBOT", sendContext) { sendContext = it }

                Spacer(Modifier.height(6.dp))
                StudyTextField(target, { target = it }, "معرف بوت MEDBOT (@...) أو قناته (-100...)", forceLtr = true)
                if (isTargetConflict) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "⚠️ تعارض محظور: لا يمكن استخدام بوت النقل (@$transferBot) كوجهة لـ MEDBOT-JS.",
                        color = StatusRed,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = {
                        onSaveConfig(
                            StudyForwardConfig(
                                enabled = enabled,
                                target = target.trim(),
                                dryRun = dryRun,
                                sendContextHeader = sendContext,
                                minConfidence = minConf.toDoubleOrNull()?.coerceIn(0.5, 0.99) ?: 0.85,
                                delaySeconds = delaySec.toDoubleOrNull()?.coerceIn(1.0, 30.0) ?: 3.0,
                                excludeRules = excludeRules.trim(),
                                blockedKeywords = blockedKw.trim(),
                                includeVideos = incVideo,
                                includeAudio = incAudio,
                                includePhotos = incPhoto,
                                includeDocuments = incDoc,
                                includeLinks = incLink,
                                sourceChannelIds = sourceChannelIds.toList()
                            )
                        )
                    },
                    enabled = !state.studyBusy && !isTargetConflict,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text("حفظ إعدادات الربط", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onRunForward(false) }, enabled = !state.studyBusy, modifier = Modifier.weight(1f)) {
                        Text("تشغيل الفحص الآن", color = StatusGreen, fontSize = 11.5.sp)
                    }
                    OutlinedButton(onClick = { onRunForward(true) }, enabled = !state.studyBusy, modifier = Modifier.weight(1f)) {
                        Text("إعادة فحص الأخيرة", color = BrandBlue, fontSize = 11.5.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onResetDedup,
                    enabled = !state.studyBusy,
                    border = BorderStroke(1.dp, StatusAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = StatusAmber, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("إعادة ضبط ذاكرة الفحص (يفعّل المعاينة الآمنة تلقائياً)", color = StatusAmber, fontSize = 11.5.sp)
                }
            }
        }

        item {
            var showFilterTestDialog by remember { mutableStateOf(false) }
            if (showFilterTestDialog) {
                AlertDialog(
                    onDismissRequest = { showFilterTestDialog = false },
                    containerColor = CardDark,
                    title = { Text("اختبار الفلتر", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("video" to "فيديو", "document" to "ملف", "audio" to "صوت", "photo" to "صورة", "link" to "رابط", "text" to "نص").forEach { (k, lbl) ->
                                    FilterChip(selected = testKind == k, onClick = { testKind = k }, label = { Text(lbl, fontSize = 11.sp) })
                                }
                            }
                            StudyTextField(testFileName, { testFileName = it }, "اسم الملف")
                            StudyTextField(testText, { testText = it }, "نص الرسالة", maxLines = 2)
                            StudyTextField(testCtx, { testCtx = it }, "سياق سابق")
                            state.studyForwardTestResult?.let { res ->
                                Surface(shape = RoundedCornerShape(10.dp), color = SurfaceDark, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                                    Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            BadgePill(forwardStatusLabel(res.effectiveAction), forwardStatusColor(res.effectiveAction))
                                            BadgePill("${(res.confidence * 100).roundToInt()}%", BrandBlue)
                                        }
                                        if (res.reason.isNotBlank()) Text(res.reason, color = TextPrimary, fontSize = 11.5.sp)
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = { onTestFilter("قناة طبية", testKind, testFileName, testText, testCtx, excludeRules) },
                            enabled = !state.studyBusy && (testText.isNotBlank() || testFileName.isNotBlank())
                        ) { Text("اختبار", color = BrandBlue, fontWeight = FontWeight.Bold) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showFilterTestDialog = false }) { Text("إغلاق", color = TextMuted) }
                    }
                )
            }
            OutlinedButton(
                onClick = { showFilterTestDialog = true },
                border = BorderStroke(1.dp, CardBorder),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Science, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("اختبار الفلتر", color = TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("📋 سجل القرارات (${state.studyForwardLogs.size})", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                if (state.studyForwardLogs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) {
                        Text("مسح السجل", color = StatusRed, fontSize = 11.5.sp)
                    }
                }
            }
        }

        if (state.studyForwardLogs.isEmpty()) {
            item {
                RefinedCard {
                    Text("لا توجد عمليات تحويل أو معاينة مسجلة بعد.", color = TextMuted, fontSize = 12.sp)
                }
            }
        } else {
            items(state.studyForwardLogs, key = { it.id.ifBlank { "${it.createdAt}_${it.snippet.hashCode()}" } }) { log ->
                RefinedCard {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BadgePill(forwardStatusLabel(log.status), forwardStatusColor(log.status))
                        BadgePill(log.mediaKind, TextSecondary)
                        BadgePill("${(log.confidence * 100).roundToInt()}%", BrandBlue)
                        Text(log.channelTitle, color = TextSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(log.snippet.ifBlank { log.fileName ?: "-" }, color = TextPrimary, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (log.reason.isNotBlank()) Text(log.reason, color = TextMuted, fontSize = 11.sp)
                    if (!log.contextHeader.isNullOrBlank()) Text(log.contextHeader, color = BrandBlue, fontSize = 11.sp)
                    val canAction = log.id.isNotBlank() && log.status in listOf("review", "dry_run", "error") && log.channelId.isNotBlank() && log.messageIds.isNotEmpty()
                    if (canAction) {
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    approveHeader = log.contextHeader.orEmpty()
                                    approveTargetLog = log
                                },
                                enabled = !state.studyBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color(0xFF06131D)),
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.weight(1f).height(34.dp)
                            ) {
                                Text("تحويل الآن لـ MEDBOT", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = { onDismissLog(log.id) },
                                enabled = !state.studyBusy,
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Text("تجاهل", color = TextSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudySetupTab(
    state: StudyAssistantUiState,
    onSaveKeys: (Int?, String, String, String, String) -> Unit,
    onDeleteKey: (String, String) -> Unit,
    onClearCooldown: () -> Unit,
    onSendCode: (String) -> Unit,
    onVerifyCode: (String, String, String?) -> Unit,
    onLogoutTg: () -> Unit,
    onRefreshChannels: () -> Unit,
    onSaveChannels: (List<String>) -> Unit,
    onCancelPendingTasks: () -> Unit
) {
    var apiId by remember(state.studyHealth.telegramApiId) { mutableStateOf(state.studyHealth.telegramApiId?.toString().orEmpty()) }
    var apiHash by remember { mutableStateOf("") }
    var geminiKey by remember { mutableStateOf("") }
    var groqKey by remember { mutableStateOf("") }
    var openrouterKey by remember { mutableStateOf("") }

    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var pwd2fa by remember { mutableStateOf("") }
    var confirmLogout by remember { mutableStateOf(false) }
    var showTgLoginDialog by remember { mutableStateOf(false) }

    val selectedIds = remember(state.studyChannels) {
        mutableStateListOf<String>().apply {
            addAll(state.studyChannels.filter { it.isMonitored }.map { it.id })
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            containerColor = CardDark,
            title = { Text("فصل حساب تليجرام الشخصي؟", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
            text = { Text("سيتم حذف جلسة القراءة الشخصية فقط. لن يتأثر بوت النقل (@${state.studyHealth.transferBotUsername}) ولا بيانات MEDBOT.", color = TextSecondary, fontSize = 12.5.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmLogout = false
                        onLogoutTg()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusRed, contentColor = Color.White)
                ) {
                    Text("فصل الجلسة")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = false }) { Text("إلغاء", color = TextSecondary) }
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.studyHealth.floodWaitSeconds > 0) {
            item {
                var remainingSec by remember(state.studyHealth.floodWaitSeconds) {
                    mutableIntStateOf(state.studyHealth.floodWaitSeconds)
                }
                LaunchedEffect(state.studyHealth.floodWaitSeconds) {
                    while (remainingSec > 0) {
                        kotlinx.coroutines.delay(1000L)
                        remainingSec = (remainingSec - 1).coerceAtLeast(0)
                    }
                }
                val canForceClear = remainingSec == 0 || remainingSec > 86400
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = StatusAmber.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, StatusAmber.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (remainingSec > 0) "حماية تلقائية لحسابك — تهدئة تليجرام ($remainingSec ث)"
                                else "انتهت مهلة التهدئة — يمكنك التحديث الآن",
                                color = StatusAmber,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (!canForceClear) {
                                Text(
                                    "يُمنع تجاوز مهلة FloodWait الفعلية لحماية حسابك الشخصي من التقييد.",
                                    color = TextMuted,
                                    fontSize = 10.5.sp
                                )
                            }
                        }
                        if (canForceClear) {
                            TextButton(onClick = onClearCooldown, enabled = !state.studyBusy) {
                                Text("تحديث الحالة", color = BrandBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item {
            var showKeysDialog by remember { mutableStateOf(false) }
            if (showKeysDialog) {
                AlertDialog(
                    onDismissRequest = { showKeysDialog = false },
                    containerColor = CardDark,
                    title = { Text("تعديل المفاتيح", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            StudyTextField(apiId, { apiId = it }, "Telegram API ID", keyboardType = KeyboardType.Number, forceLtr = true)
                            StudyTextField(apiHash, { apiHash = it }, "Telegram API Hash", isSecret = true, forceLtr = true)
                            StudyTextField(geminiKey, { geminiKey = it }, "Gemini Key", isSecret = true, forceLtr = true)
                            StudyTextField(groqKey, { groqKey = it }, "Groq Key", isSecret = true, forceLtr = true)
                            StudyTextField(openrouterKey, { openrouterKey = it }, "OpenRouter Key", isSecret = true, forceLtr = true)
                            val savedList = listOf(
                                Triple("telegram_api_hash", "TG API", state.studyHealth.hasMtproto),
                                Triple("gemini", "Gemini", state.studyHealth.hasGemini),
                                Triple("groq", "Groq", state.studyHealth.hasGroq),
                                Triple("openrouter", "OpenRouter", state.studyHealth.hasOpenrouter)
                            ).filter { it.third }
                            if (savedList.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Text("حذف مفتاح محفوظ:", color = TextMuted, fontSize = 11.sp)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    savedList.forEach { (kId, kLbl, _) ->
                                        AssistChip(
                                            onClick = { onDeleteKey(kId, kLbl) },
                                            enabled = !state.studyBusy,
                                            label = { Text("حذف $kLbl", fontSize = 10.5.sp, color = StatusRed) }
                                        )
                                    }
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                onSaveKeys(apiId.trim().toIntOrNull(), apiHash.trim(), geminiKey.trim(), groqKey.trim(), openrouterKey.trim())
                                apiHash = ""
                                geminiKey = ""
                                groqKey = ""
                                openrouterKey = ""
                                showKeysDialog = false
                            },
                            enabled = !state.studyBusy
                        ) { Text("حفظ", color = BrandBlue, fontWeight = FontWeight.Bold) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showKeysDialog = false }) { Text("إلغاء", color = TextMuted) }
                    }
                )
            }

            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Key, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(18.dp))
                        Text("المفاتيح", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    IconButton(onClick = { showKeysDialog = true }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.Edit, contentDescription = "تعديل", tint = BrandBlue, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KeyStatusPill("TG API", state.studyHealth.hasMtproto, Modifier.weight(1f))
                        KeyStatusPill("Gemini", state.studyHealth.hasGemini, Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        KeyStatusPill("Groq", state.studyHealth.hasGroq, Modifier.weight(1f))
                        KeyStatusPill("OpenRouter", state.studyHealth.hasOpenrouter, Modifier.weight(1f))
                    }
                }
            }
        }

        item {
            LaunchedEffect(state.studyHealth.telegramAuthorized) {
                if (state.studyHealth.telegramAuthorized && showTgLoginDialog) {
                    showTgLoginDialog = false
                }
            }
            if (showTgLoginDialog) {
                val hasMtproto = state.studyHealth.hasMtproto
                val canSend = !state.studyBusy && hasMtproto && phone.trim().length >= 8
                AlertDialog(
                    onDismissRequest = { if (!state.studyBusy) showTgLoginDialog = false },
                    containerColor = CardDark,
                    title = { Text("ربط تليجرام", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp) },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (!hasMtproto) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = StatusAmber.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, StatusAmber.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = "احفظ Telegram API ID و API Hash أولاً من بطاقة «المفاتيح» قبل طلب الرمز.",
                                        color = StatusAmber,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }
                            StudyTextField(phone, { phone = it }, "الهاتف (+967...)", keyboardType = KeyboardType.Phone, forceLtr = true)
                            OutlinedButton(
                                onClick = { onSendCode(phone.trim()) },
                                enabled = canSend,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (state.studyBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = BrandBlue)
                                    Spacer(Modifier.width(6.dp))
                                    Text("جارٍ الإرسال (~15 ث)...", color = TextMuted, fontSize = 12.sp)
                                } else {
                                    Text(
                                        if (state.tgCodeSent) "إعادة إرسال الرمز" else "إرسال الرمز",
                                        color = if (canSend) BrandBlue else TextMuted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            if (!state.tgAuthStatusAr.isNullOrBlank()) {
                                val stColor = if (state.tgAuthError) StatusRed else StatusGreen
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = stColor.copy(alpha = 0.14f),
                                    border = BorderStroke(1.dp, stColor.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = state.tgAuthStatusAr,
                                        color = stColor,
                                        fontSize = 11.5.sp,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }
                            StudyTextField(code, { code = it }, "رمز التحقق", keyboardType = KeyboardType.Number, forceLtr = true)
                            StudyTextField(pwd2fa, { pwd2fa = it }, "كلمة مرور التحقق بخطوتين (اختياري)", isSecret = true, forceLtr = true)
                        }
                    },
                    confirmButton = {
                        val canVerify = !state.studyBusy && hasMtproto && phone.isNotBlank() && code.isNotBlank()
                        TextButton(
                            onClick = { onVerifyCode(phone.trim(), code.trim(), pwd2fa.takeIf { it.isNotBlank() }) },
                            enabled = canVerify
                        ) { Text("تأكيد", color = if (canVerify) StatusGreen else TextMuted, fontWeight = FontWeight.Bold) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showTgLoginDialog = false }) { Text("إغلاق", color = TextMuted) }
                    }
                )
            }

            RefinedCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Rounded.PhoneAndroid,
                            contentDescription = null,
                            tint = if (state.studyHealth.telegramAuthorized) StatusGreen else TextMuted,
                            modifier = Modifier.size(19.dp)
                        )
                        Column {
                            Text("تليجرام الشخصي", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text(
                                if (state.studyHealth.telegramAuthorized) "متصل" else "غير متصل",
                                color = if (state.studyHealth.telegramAuthorized) StatusGreen else TextMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = { showTgLoginDialog = true }, modifier = Modifier.size(34.dp)) {
                            Icon(Icons.Rounded.Link, contentDescription = "ربط", tint = BrandBlue, modifier = Modifier.size(19.dp))
                        }
                        if (state.studyHealth.telegramAuthorized) {
                            IconButton(onClick = { confirmLogout = true }, enabled = !state.studyBusy, modifier = Modifier.size(34.dp)) {
                                Icon(Icons.Rounded.Logout, contentDescription = "فصل", tint = StatusRed, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        item {
            RefinedCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("📡 القنوات المراقبة (${selectedIds.size})", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    TextButton(
                        onClick = {
                            if (state.studyHealth.telegramAuthorized) onRefreshChannels()
                            else showTgLoginDialog = true
                        },
                        enabled = !state.studyBusy
                    ) {
                        Text(
                            if (state.studyHealth.telegramAuthorized) "جلب القنوات" else "ربط أولاً",
                            color = if (state.studyHealth.telegramAuthorized) BrandBlue else StatusAmber,
                            fontSize = 12.sp
                        )
                    }
                }
                if (state.studyChannels.isEmpty()) {
                    Text("اضغط «جلب القنوات» بعد تسجيل الدخول لعرض قنواتك.", color = TextMuted, fontSize = 12.sp)
                } else {
                    state.studyChannels.forEach { ch ->
                        val checked = selectedIds.contains(ch.id)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (checked) selectedIds.remove(ch.id) else selectedIds.add(ch.id)
                                }
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    if (on && !selectedIds.contains(ch.id)) selectedIds.add(ch.id)
                                    else if (!on) selectedIds.remove(ch.id)
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ch.title, color = TextPrimary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (ch.isPrivate) Text("قناة/مجموعة خاصة", color = TextMuted, fontSize = 10.5.sp)
                            }
                        }
                        HorizontalDivider(color = CardBorder)
                    }
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { onSaveChannels(selectedIds.toList()) },
                        enabled = !state.studyBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().height(42.dp)
                    ) {
                        Text("حفظ القنوات المختارة", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        item {
            RefinedCard {
                val hasQueued = state.studyTasks.any { it.status == "queued" }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("☁️ المهام السحابية الأخيرة (${state.studyTasks.size})", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    if (hasQueued) {
                        TextButton(onClick = onCancelPendingTasks, enabled = !state.studyBusy) {
                            Text("إلغاء المعلّقة", color = StatusRed, fontSize = 11.5.sp)
                        }
                    }
                }
                if (state.studyTasks.isEmpty()) {
                    Text("لا توجد مهام سحابية مسجلة حالياً.", color = TextMuted, fontSize = 12.sp)
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        state.studyTasks.forEach { t ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(taskActionLabel(t.action), color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    if (!t.errorAr.isNullOrBlank()) {
                                        Text(t.errorAr, color = StatusRed, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                BadgePill(taskStatusLabel(t.status), taskStatusColor(t.status))
                            }
                            HorizontalDivider(color = CardBorder)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyStatusPill(label: String, saved: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (saved) StatusGreen.copy(alpha = 0.14f) else CardElevated,
        border = BorderStroke(1.dp, if (saved) StatusGreen.copy(alpha = 0.45f) else CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = if (saved) StatusGreen else TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(
                if (saved) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (saved) StatusGreen else TextMuted,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun KeyChip(label: String, saved: Boolean, enabled: Boolean, onDelete: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (saved) StatusGreen.copy(alpha = 0.14f) else CardElevated,
        border = BorderStroke(1.dp, if (saved) StatusGreen.copy(alpha = 0.45f) else CardBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("$label: ${if (saved) "✓" else "✗"}", color = if (saved) StatusGreen else TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            if (saved) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = "حذف $label",
                    tint = StatusRed,
                    modifier = Modifier.size(14.dp).clickable(enabled = enabled, onClick = onDelete)
                )
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(12.dp), color = CardDark, border = BorderStroke(1.dp, CardBorder), modifier = modifier) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, color = color, fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text(label, color = TextMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BadgePill(text: String, color: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = color.copy(alpha = 0.14f), border = BorderStroke(1.dp, color.copy(alpha = 0.4f))) {
        Text(text, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = TextSecondary, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StudyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    keyboardType: KeyboardType = KeyboardType.Text,
    isSecret: Boolean = false,
    maxLines: Int = 1,
    forceLtr: Boolean = false
) {
    val content: @Composable () -> Unit = {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            maxLines = maxLines,
            singleLine = maxLines == 1,
            visualTransformation = if (isSecret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AccentPillBorder,
                unfocusedBorderColor = CardBorder,
                focusedContainerColor = CardElevated,
                unfocusedContainerColor = CardElevated,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary
            ),
            modifier = modifier
        )
    }
    if (forceLtr) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            content()
        }
    } else {
        content()
    }
}

private fun eventTypeLabel(t: String): String = when (t) {
    "exam" -> "اختبار"
    "lecture" -> "محاضرة"
    "assignment" -> "تكليف"
    "cancellation" -> "تأجيل/إلغاء"
    else -> "إعلان"
}

private fun forwardStatusLabel(s: String): String = when (s) {
    "forwarded" -> "تم التحويل"
    "dry_run" -> "معاينة"
    "review" -> "للمراجعة"
    "skipped" -> "مستبعد"
    "error" -> "خطأ"
    else -> s
}

private fun forwardStatusColor(s: String): Color = when (s) {
    "forwarded" -> StatusGreen
    "dry_run" -> BrandBlue
    "review" -> StatusAmber
    "error" -> StatusRed
    else -> TextMuted
}

private fun taskActionLabel(a: String): String = when (a) {
    "send_code" -> "إرسال رمز تليجرام"
    "verify_code" -> "تأكيد دخول تليجرام"
    "list_channels", "refresh_channels" -> "تحديث قائمة القنوات"
    "sync_events" -> "مزامنة المواعيد"
    "forward_run" -> "فحص وتحويل لـ MEDBOT"
    "forward_one" -> "تحويل يدوي لـ MEDBOT"
    else -> a
}

private fun taskStatusLabel(s: String): String = when (s) {
    "queued" -> "بالانتظار"
    "running" -> "قيد التنفيذ"
    "completed" -> "مكتملة"
    "failed" -> "فشلت/ملغاة"
    else -> s
}

private fun taskStatusColor(s: String): Color = when (s) {
    "completed" -> StatusGreen
    "running" -> BrandBlue
    "queued" -> StatusAmber
    "failed" -> StatusRed
    else -> TextMuted
}

@Composable
private fun MediaToggleChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) StatusGreen.copy(alpha = 0.20f) else Color(0xFF0F172A)
    val borderColor = if (selected) StatusGreen else Color(0xFF334155)
    val textColor = if (selected) Color.White else TextMuted
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = bg,
        border = BorderStroke(if (selected) 1.2.dp else 1.dp, borderColor),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) StatusGreen else TextMuted,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = label,
                color = textColor,
                fontSize = 11.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}
