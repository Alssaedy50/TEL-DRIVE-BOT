package com.alssaedy.teledrive.study

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.alssaedy.teledrive.ui.MainUiState
import com.alssaedy.teledrive.ui.RefinedCard
import com.alssaedy.teledrive.ui.theme.*
import kotlin.math.roundToInt

@Composable
fun StudyAssistantDialog(
    state: MainUiState,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSyncEvents: () -> Unit,
    onDeleteEvent: (String) -> Unit,
    onSaveAlarmSettings: (StudyAlarmSettings) -> Unit,
    onTestAlarm: () -> Unit,
    onSaveKeys: (apiId: Int?, apiHash: String, gemini: String, groq: String, openrouter: String) -> Unit,
    onSendTgCode: (String) -> Unit,
    onVerifyTgCode: (phone: String, code: String, password: String?) -> Unit,
    onRefreshChannels: () -> Unit,
    onSaveChannels: (List<String>) -> Unit,
    onSaveForwardConfig: (StudyForwardConfig) -> Unit,
    onRunForwardNow: (Boolean) -> Unit,
    onTestForwardFilter: (channel: String, kind: String, fileName: String, text: String, ctxBefore: String, excludeRules: String) -> Unit,
    onClearForwardLogs: () -> Unit
) {
    var activeSubTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        onRefresh()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = true)
    ) {
        Surface(
            color = SurfaceDark,
            modifier = Modifier.fillMaxSize()
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Surface(color = CardDark, tonalElevation = 0.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(AccentPillBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.School, contentDescription = null, tint = BrandBlue, modifier = Modifier.size(20.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text("المساعد الدراسي و MEDBOT", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
                                    val sub = if (state.studyBusy) "جارٍ التنفيذ..." else if (state.studyHealth.telegramAuthorized) "حسابك متصل • للمشرف فقط" else "خاص بالمشرف • بانتظار ربط تليجرام"
                                    Text(sub, color = if (state.studyHealth.telegramAuthorized) StatusGreen else TextMuted, fontSize = 11.5.sp)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                IconButton(onClick = onRefresh, enabled = !state.studyBusy) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "تحديث", tint = BrandBlue)
                                }
                                IconButton(onClick = onDismiss) {
                                    Icon(Icons.Rounded.Close, contentDescription = "إغلاق", tint = TextSecondary)
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SubTabPill("الجدول والعاجل", activeSubTab == 0, Modifier.weight(1f)) { activeSubTab = 0 }
                            SubTabPill("ربط MEDBOT", activeSubTab == 1, Modifier.weight(1f)) { activeSubTab = 1 }
                            SubTabPill("القنوات والمفاتيح", activeSubTab == 2, Modifier.weight(1f)) { activeSubTab = 2 }
                        }
                    }
                }

                if (state.studyBusy) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.5.dp),
                        color = BrandBlue,
                        trackColor = CardBorder
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    when (activeSubTab) {
                        0 -> StudyScheduleTab(
                            state = state,
                            onSyncEvents = onSyncEvents,
                            onDeleteEvent = onDeleteEvent,
                            onSaveAlarmSettings = onSaveAlarmSettings,
                            onTestAlarm = onTestAlarm
                        )
                        1 -> MedbotBridgeTab(
                            state = state,
                            onSaveConfig = onSaveForwardConfig,
                            onRunForward = onRunForwardNow,
                            onTestFilter = onTestForwardFilter,
                            onClearLogs = onClearForwardLogs
                        )
                        2 -> StudySetupTab(
                            state = state,
                            onSaveKeys = onSaveKeys,
                            onSendCode = onSendTgCode,
                            onVerifyCode = onVerifyTgCode,
                            onRefreshChannels = onRefreshChannels,
                            onSaveChannels = onSaveChannels
                        )
                    }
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
    state: MainUiState,
    onSyncEvents: () -> Unit,
    onDeleteEvent: (String) -> Unit,
    onSaveAlarmSettings: (StudyAlarmSettings) -> Unit,
    onTestAlarm: () -> Unit
) {
    var filter by remember { mutableStateOf("all") }
    var showAlarmCard by remember { mutableStateOf(false) }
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
                        "لا توجد مواعيد حالياً في هذا التصنيف. اربط حسابك الشخصي واختر القنوات من تبويب «القنوات والمفاتيح» ثم اضغط «مزامنة القنوات».",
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
    state: MainUiState,
    onSaveConfig: (StudyForwardConfig) -> Unit,
    onRunForward: (Boolean) -> Unit,
    onTestFilter: (String, String, String, String, String, String) -> Unit,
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

    var testFileName by remember { mutableStateOf("") }
    var testText by remember { mutableStateOf("") }
    var testCtx by remember { mutableStateOf("") }
    var testKind by remember { mutableStateOf("video") }

    val stats = state.studyHealth.stats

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
            RefinedCard {
                Text("⚙️ إعدادات التحويل الذكي إلى MEDBOT-JS", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "يحوّل الفيديوهات والملفات الضخمة (حتى 2 GB) مباشرةً بدون تحميل، ويرسل ترويسة #سياق قبل كل ملف مؤكد.",
                    color = TextMuted,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(8.dp))
                SwitchRow("تفعيل التحويل الذكي", enabled) { enabled = it }
                SwitchRow("وضع المعاينة الآمن (Dry Run)", dryRun) { dryRun = it }
                SwitchRow("إرسال ترويسة #سياق لـ MEDBOT", sendContext) { sendContext = it }

                StudyTextField(target, { target = it }, "وجهة التحويل (@Bot أو -100... لقناة /connect_input)")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    StudyTextField(minConf, { minConf = it }, "حد الثقة (0.85)", Modifier.weight(1f), KeyboardType.Decimal)
                    StudyTextField(delaySec, { delaySec = it }, "المهلة (ثانية)", Modifier.weight(1f), KeyboardType.Number)
                }

                Spacer(Modifier.height(8.dp))
                Text("الوسائط المسموحة:", color = TextSecondary, fontSize = 12.sp)
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(incVideo, { incVideo = !incVideo }, { Text("فيديو", fontSize = 11.sp) })
                    FilterChip(incAudio, { incAudio = !incAudio }, { Text("صوت", fontSize = 11.sp) })
                    FilterChip(incPhoto, { incPhoto = !incPhoto }, { Text("صور", fontSize = 11.sp) })
                    FilterChip(incDoc, { incDoc = !incDoc }, { Text("ملفات", fontSize = 11.sp) })
                    FilterChip(incLink, { incLink = !incLink }, { Text("روابط", fontSize = 11.sp) })
                }

                Spacer(Modifier.height(8.dp))
                StudyTextField(excludeRules, { excludeRules = it }, "قواعد الاستبعاد (ما لا يجب إضافته)", maxLines = 4)
                Spacer(Modifier.height(8.dp))
                StudyTextField(blockedKw, { blockedKw = it }, "كلمات محظورة للاستبعاد الفوري (بفاصلة)")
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
                                includeLinks = incLink
                            )
                        )
                    },
                    enabled = !state.studyBusy,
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
            }
        }

        item {
            RefinedCard {
                Text("🧪 اختبار فلترة رسالة قبل التفعيل", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("video" to "فيديو", "document" to "ملف", "audio" to "صوت", "photo" to "صورة", "link" to "رابط", "text" to "نص").forEach { (k, lbl) ->
                        FilterChip(selected = testKind == k, onClick = { testKind = k }, label = { Text(lbl, fontSize = 11.sp) })
                    }
                }
                StudyTextField(testFileName, { testFileName = it }, "اسم الملف (مثال: Renal_Lec4.mp4)")
                Spacer(Modifier.height(6.dp))
                StudyTextField(testText, { testText = it }, "وصف أو نص الرسالة", maxLines = 3)
                Spacer(Modifier.height(6.dp))
                StudyTextField(testCtx, { testCtx = it }, "سياق رسالة سابقة (اختياري)")
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { onTestFilter("قناة طبية", testKind, testFileName, testText, testCtx, excludeRules) },
                    enabled = !state.studyBusy && (testText.isNotBlank() || testFileName.isNotBlank()),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("اختبار قرار الذكاء الاصطناعي", color = BrandBlue, fontSize = 12.sp)
                }
                state.studyForwardTestResult?.let { res ->
                    Spacer(Modifier.height(8.dp))
                    Surface(shape = RoundedCornerShape(10.dp), color = SurfaceDark, border = BorderStroke(1.dp, CardBorder), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                BadgePill(forwardStatusLabel(res.effectiveAction), forwardStatusColor(res.effectiveAction))
                                BadgePill("${(res.confidence * 100).roundToInt()}%", BrandBlue)
                                BadgePill(res.category, TextSecondary)
                            }
                            if (res.reason.isNotBlank()) Text(res.reason, color = TextPrimary, fontSize = 12.sp)
                            if (!res.contextHeader.isNullOrBlank()) Text(res.contextHeader, color = BrandBlue, fontSize = 11.5.sp)
                            Text("المزوّد: ${res.provider} / ${res.model}", color = TextMuted, fontSize = 10.5.sp)
                        }
                    }
                }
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
                }
            }
        }
    }
}

@Composable
private fun StudySetupTab(
    state: MainUiState,
    onSaveKeys: (Int?, String, String, String, String) -> Unit,
    onSendCode: (String) -> Unit,
    onVerifyCode: (String, String, String?) -> Unit,
    onRefreshChannels: () -> Unit,
    onSaveChannels: (List<String>) -> Unit
) {
    var apiId by remember(state.studyHealth.telegramApiId) { mutableStateOf(state.studyHealth.telegramApiId?.toString().orEmpty()) }
    var apiHash by remember { mutableStateOf("") }
    var geminiKey by remember { mutableStateOf("") }
    var groqKey by remember { mutableStateOf("") }
    var openrouterKey by remember { mutableStateOf("") }

    var phone by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var pwd2fa by remember { mutableStateOf("") }

    val selectedIds = remember(state.studyChannels) {
        mutableStateListOf<String>().apply {
            addAll(state.studyChannels.filter { it.isMonitored }.map { it.id })
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            RefinedCard {
                Text("🔑 مفاتيح الربط (مشفرة بـ AES-256-GCM)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                val statusLine = buildString {
                    append("Gemini: ${if (state.studyHealth.hasGemini) "✓" else "✗"}  •  ")
                    append("Groq: ${if (state.studyHealth.hasGroq) "✓" else "✗"}  •  ")
                    append("OpenRouter: ${if (state.studyHealth.hasOpenrouter) "✓" else "✗"}  •  ")
                    append("MTProto: ${if (state.studyHealth.hasMtproto) "✓" else "✗"}")
                }
                Text(statusLine, color = StatusGreen, fontSize = 11.5.sp)
                Spacer(Modifier.height(8.dp))
                StudyTextField(apiId, { apiId = it }, "Telegram API ID", keyboardType = KeyboardType.Number)
                Spacer(Modifier.height(6.dp))
                StudyTextField(apiHash, { apiHash = it }, "Telegram API Hash (اتركه فارغاً للإبقاء على الحالي)", isSecret = true)
                Spacer(Modifier.height(6.dp))
                StudyTextField(geminiKey, { geminiKey = it }, "Gemini API Key (AIza...)", isSecret = true)
                Spacer(Modifier.height(6.dp))
                StudyTextField(groqKey, { groqKey = it }, "Groq API Key (gsk_...)", isSecret = true)
                Spacer(Modifier.height(6.dp))
                StudyTextField(openrouterKey, { openrouterKey = it }, "OpenRouter API Key (sk-or-v1-...)", isSecret = true)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        onSaveKeys(apiId.trim().toIntOrNull(), apiHash.trim(), geminiKey.trim(), groqKey.trim(), openrouterKey.trim())
                        apiHash = ""
                        geminiKey = ""
                        groqKey = ""
                        openrouterKey = ""
                    },
                    enabled = !state.studyBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = BrandBlue, contentColor = Color(0xFF06131D)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text("حفظ المفاتيح بأمان", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        item {
            RefinedCard {
                Text("📱 ربط حساب تليجرام الشخصي (للمالك فقط)", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (state.studyHealth.telegramAuthorized) "✅ الحساب الشخصي متصل وجلسة القراءة محفوظة ومشفرة." else "سجّل دخولك مرة واحدة لقراءة القنوات الخاصة والعامة التي أنت مشترك فيها.",
                    color = if (state.studyHealth.telegramAuthorized) StatusGreen else TextMuted,
                    fontSize = 11.5.sp
                )
                Spacer(Modifier.height(8.dp))
                StudyTextField(phone, { phone = it }, "رقم الهاتف مع رمز الدولة (+967...)", keyboardType = KeyboardType.Phone)
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { onSendCode(phone.trim()) },
                    enabled = !state.studyBusy && phone.trim().length >= 8,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إرسال رمز التحقق (OTP)", color = BrandBlue, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                StudyTextField(code, { code = it }, "رمز التحقق (OTP)", keyboardType = KeyboardType.Number)
                Spacer(Modifier.height(6.dp))
                StudyTextField(pwd2fa, { pwd2fa = it }, "كلمة مرور التحقق بخطوتين (اختياري)", isSecret = true)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onVerifyCode(phone.trim(), code.trim(), pwd2fa.takeIf { it.isNotBlank() }) },
                    enabled = !state.studyBusy && phone.isNotBlank() && code.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = StatusGreen, contentColor = Color(0xFF06131D)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().height(42.dp)
                ) {
                    Text("تأكيد الدخول وحفظ الجلسة", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }

        item {
            RefinedCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("📡 القنوات المراقبة (${selectedIds.size})", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    TextButton(onClick = onRefreshChannels, enabled = !state.studyBusy) {
                        Text("جلب القنوات", color = BrandBlue, fontSize = 12.sp)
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
        Text(text, color = color, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), maxLines = 1)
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
    maxLines: Int = 1
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 11.5.sp) },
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
