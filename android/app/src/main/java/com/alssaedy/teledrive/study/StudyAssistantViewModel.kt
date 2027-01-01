package com.alssaedy.teledrive.study

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alssaedy.teledrive.data.ApiException
import com.alssaedy.teledrive.data.EngineApiClient
import com.alssaedy.teledrive.studio.PdfAiSummaryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream

data class StudyAssistantUiState(
    val studyBusy: Boolean = false,
    val studyStepLabel: String? = null,
    val healthChecking: Boolean = false,
    val gatewayLatencyMs: Long? = null,
    val gatewayReachable: Boolean? = null,
    val studyHealth: StudyHealth = StudyHealth(),
    val studyEvents: List<StudyEvent> = emptyList(),
    val studyChannels: List<StudyChannel> = emptyList(),
    val studyForwardConfig: StudyForwardConfig = StudyForwardConfig(),
    val studyForwardLogs: List<StudyForwardLog> = emptyList(),
    val studyForwardTestResult: StudyForwardTestResult? = null,
    val studyAlarmSettings: StudyAlarmSettings = StudyAlarmSettings(),
    val studyTasks: List<StudyTaskItem> = emptyList(),
    val tgAuthStatusAr: String? = null,
    val tgAuthError: Boolean = false,
    val tgCodeSent: Boolean = false,
    val messageAr: String? = null
)

class StudyAssistantViewModel(application: Application) : AndroidViewModel(application) {
    private val api = EngineApiClient(application)
    private val studyAlarmStore = StudyAlarmStore(application)

    private val _state = MutableStateFlow(StudyAssistantUiState())
    val state: StateFlow<StudyAssistantUiState> = _state.asStateFlow()

    fun showMessage(msg: String) {
        _state.update { it.copy(messageAr = msg) }
    }

    fun clearMessage() {
        _state.update { it.copy(messageAr = null) }
    }

    fun runHealthCheck() {
        _state.update { it.copy(healthChecking = true) }
        viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            runCatching {
                val health = api.getStudyHealth()
                val latency = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                _state.update {
                    it.copy(
                        healthChecking = false,
                        gatewayReachable = true,
                        gatewayLatencyMs = latency,
                        studyHealth = health,
                        messageAr = "البوابة متصلة (${latency} ms) ✓"
                    )
                }
            }.onFailure { err ->
                val msg = (err as? ApiException)?.messageAr ?: "تعذّر الوصول للبوابة السحابية."
                _state.update {
                    it.copy(
                        healthChecking = false,
                        gatewayReachable = false,
                        gatewayLatencyMs = null,
                        messageAr = msg
                    )
                }
            }
        }
    }

    fun refreshStudyAssistant() {
        val localSettings = studyAlarmStore.loadSettings()
        val cachedEvents = studyAlarmStore.loadCachedEvents()
        _state.update {
            it.copy(
                studyAlarmSettings = localSettings,
                studyEvents = it.studyEvents.ifEmpty { cachedEvents },
                studyBusy = true
            )
        }
        viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            runCatching {
                val health = api.getStudyHealth()
                val latency = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
                val events = api.getStudyEvents()
                val channels = api.getStudyChannels()
                val fwdCfg = api.getStudyForwardConfig()
                val logs = api.getStudyForwardLogs()
                val tasks = runCatching { api.getStudyTasks() }.getOrDefault(emptyList())
                studyAlarmStore.saveCachedEvents(events)
                val scheduled = StudyNotificationHelper.scheduleAllAlarms(getApplication(), events, localSettings)
                _state.update {
                    it.copy(
                        gatewayReachable = true,
                        gatewayLatencyMs = latency,
                        studyHealth = health,
                        studyEvents = events,
                        studyChannels = channels,
                        studyForwardConfig = fwdCfg,
                        studyForwardLogs = logs,
                        studyTasks = tasks,
                        studyBusy = false
                    )
                }
                if (scheduled < 0) Unit
            }.onFailure { err ->
                val msg = (err as? ApiException)?.messageAr ?: "تعذّر تحميل بيانات المساعد الدراسي."
                _state.update {
                    it.copy(
                        gatewayReachable = false,
                        studyBusy = false, studyStepLabel = null,
                        messageAr = msg
                    )
                }
            }
        }
    }

    fun saveStudyAlarmSettings(settings: StudyAlarmSettings) {
        studyAlarmStore.saveSettings(settings)
        val count = StudyNotificationHelper.scheduleAllAlarms(getApplication(), _state.value.studyEvents, settings)
        _state.update {
            it.copy(
                studyAlarmSettings = settings,
                messageAr = if (settings.notificationsEnabled) "تم حفظ المنبهات وجدولة $count تنبيه." else "تم إيقاف المنبهات الدراسية."
            )
        }
    }

    fun sendStudyTestAlarm() {
        StudyNotificationHelper.sendTestNotification(getApplication())
        _state.update { it.copy(messageAr = "تم إرسال التنبيه التجريبي ✓") }
    }

    fun deleteStudyEvent(id: String) {
        viewModelScope.launch {
            runCatching {
                api.deleteStudyEvent(id)
                val updated = _state.value.studyEvents.filterNot { it.id == id }
                studyAlarmStore.saveCachedEvents(updated)
                StudyNotificationHelper.scheduleAllAlarms(getApplication(), updated, _state.value.studyAlarmSettings)
                _state.update { it.copy(studyEvents = updated, messageAr = "تم حذف الموعد ✓") }
            }.onFailure { err ->
                showMessage((err as? ApiException)?.messageAr ?: "تعذّر حذف الموعد.")
            }
        }
    }

    fun saveStudyKeys(apiId: Int?, apiHash: String, gemini: String, groq: String, openrouter: String) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.saveStudyConfig(apiId, apiHash, gemini, groq, openrouter)
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, studyHealth = health, messageAr = "تم حفظ وتشفير المفاتيح في السحابة ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حفظ المفاتيح.") }
            }
        }
    }

    private suspend fun awaitStudyTaskIfQueued(resp: JSONObject, successLabel: String): String {
        val queued = resp.optBoolean("queued", false)
        val taskId = resp.optString("taskId", "")
        if (!queued || taskId.isBlank()) return successLabel

        repeat(40) {
            delay(3000)
            val tResp = runCatching { api.getStudyTask(taskId) }.getOrNull() ?: return@repeat
            val task = tResp.optJSONObject("task") ?: return@repeat
            when (task.optString("status")) {
                "completed" -> {
                    val res = task.optJSONObject("result")
                    if (res != null) {
                        val st = res.optString("status")
                        if (st == "2fa_required") return "أدخل كلمة مرور التحقق بخطوتين (2FA) ثم اضغط تأكيد."
                        if (res.has("extracted")) {
                            return "تم فحص ${res.optInt("processed")} رسالة واستخراج ${res.optInt("extracted")} موعد."
                        }
                        if (res.has("forwarded")) {
                            return "فُحصت ${res.optInt("processed")} • حُوِّلت ${res.optInt("forwarded")} • معاينة ${res.optInt("dry_run")} • مراجعة ${res.optInt("review")}."
                        }
                        if (st == "forwarded" && res.has("count")) {
                            return "تم تحويل ${res.optInt("count")} رسالة يدوياً إلى ${res.optString("target")} ✓"
                        }
                    }
                    return successLabel
                }
                "failed" -> {
                    val err = task.optString("errorAr").ifBlank { "تعذّر تنفيذ المهمة السحابية." }
                    throw ApiException(err)
                }
            }
        }
        return "أُرسلت المهمة للعامل السحابي وتعمل في الخلفية الآن — حدّث بعد لحظات."
    }

    fun addStudyEvent(
        eventType: String,
        course: String,
        title: String,
        date: String?,
        startTime: String?,
        endTime: String?,
        locationOrLink: String?,
        notes: String,
        isUrgent: Boolean
    ) {
        if (title.isBlank()) {
            showMessage("أدخل عنوان الموعد أولاً.")
            return
        }
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.addStudyEvent(eventType, course, title, date, startTime, endTime, locationOrLink, notes, isUrgent)
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = "تمت إضافة الموعد وتحديث المنبهات ✓") }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت إضافة الموعد.") }
            }
        }
    }

    fun analyzeStudyDirect(channelTitle: String, text: String, fileUri: Uri?) {
        if (text.isBlank() && fileUri == null) {
            showMessage("أدخل نصاً أو اختر صورة جدول/ملف PDF أولاً.")
            return
        }
        _state.update { it.copy(studyBusy = true, studyStepLabel = "جارٍ التحليل بالذكاء الاصطناعي...") }
        viewModelScope.launch {
            runCatching {
                var b64: String? = null
                var mime: String? = null
                var fName: String? = null
                if (fileUri != null) {
                    val resolver = getApplication<Application>().contentResolver
                    val tuple = withContext(Dispatchers.IO) {
                        val detectedMime = resolver.getType(fileUri) ?: "image/jpeg"
                        var displayName = "attachment"
                        resolver.query(fileUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) displayName = c.getString(0) ?: displayName
                        }
                        val rawBytes = resolver.openInputStream(fileUri)?.use { it.readBytes() }
                            ?: throw ApiException("تعذّر قراءة الملف المختار.")
                        var finalBytes = rawBytes
                        var finalMime = detectedMime
                        if (detectedMime.startsWith("image/") && rawBytes.size > 900_000) {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
                            var sample = 1
                            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
                            while (maxDim / sample > 1920) sample *= 2
                            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                            if (bmp != null) {
                                try {
                                    var quality = 86
                                    var compressed = rawBytes
                                    while (quality >= 54) {
                                        val baos = ByteArrayOutputStream()
                                        bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                                        compressed = baos.toByteArray()
                                        if (compressed.size <= 950_000) break
                                        quality -= 8
                                    }
                                    if (compressed.size < rawBytes.size) {
                                        finalBytes = compressed
                                        finalMime = "image/jpeg"
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                        if (finalBytes.size > 2_800_000) {
                            throw ApiException("حجم الملف يتجاوز 2.8 ميجابايت للتحليل المباشر. اختر ملف PDF أصغر.")
                        }
                        Triple(
                            android.util.Base64.encodeToString(finalBytes, android.util.Base64.NO_WRAP),
                            finalMime,
                            displayName
                        )
                    }
                    b64 = tuple.first
                    mime = tuple.second
                    fName = tuple.third
                }
                val resp = api.analyzeStudyDirect(channelTitle, text, b64, mime, fName)
                val count = resp.optInt("count", 0)
                val prov = resp.optString("provider", "")
                val msg = if (count > 0) {
                    "تم استخراج وحفظ $count موعد دراسي عبر $prov ✓"
                } else {
                    "لم يُكتشف موعد دراسي جديد في المحتوى ($prov)."
                }
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر تحليل المحتوى.") }
            }
        }
    }

    fun deleteStudyKey(keyName: String, labelAr: String) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.deleteStudyKey(keyName)
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, studyHealth = health, messageAr = "تم حذف $labelAr ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حذف المفتاح.") }
            }
        }
    }

    fun clearStudyCooldown() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.clearStudyCooldown()
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, studyHealth = health, messageAr = "تمت إزالة التهدئة ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت إزالة التهدئة.") }
            }
        }
    }

    fun logoutStudyTg() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.logoutStudyTg()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = "تم فصل حساب تليجرام الشخصي وحذف الجلسة ✓") }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر فصل الحساب.") }
            }
        }
    }

    fun resetStudyForwardDedup() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.resetStudyForwardDedup()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = "تمت إعادة ضبط ذاكرة الفحص ✓ يمكنك إعادة فحص القنوات الآن.") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت إعادة الضبط.") }
            }
        }
    }

    fun approveStudyForwardLog(logId: String, contextHeader: String?) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.approveStudyForwardLog(logId, contextHeader)
                val msg = awaitStudyTaskIfQueued(resp, "تم التحويل اليدوي إلى MEDBOT ✓")
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر التحويل اليدوي.") }
            }
        }
    }

    fun dismissStudyForwardLog(logId: String) {
        viewModelScope.launch {
            runCatching {
                api.dismissStudyForwardLog(logId)
                refreshStudyAssistant()
                showMessage("تم تجاهل العنصر ✓")
            }.onFailure { err ->
                showMessage((err as? ApiException)?.messageAr ?: "تعذّر تحديث السجل.")
            }
        }
    }

    fun cancelPendingStudyTasks() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val cancelled = api.cancelPendingStudyTasks()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = "تم إلغاء $cancelled مهمة معلّقة ✓") }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر إلغاء المهام.") }
            }
        }
    }

    private fun normalizePhone(raw: String): String {
        val cleaned = raw.replace(Regex("[\\s\\-()]+"), "").trim()
        if (cleaned.isEmpty()) return ""
        if (cleaned.startsWith("00")) return "+" + cleaned.drop(2)
        return if (cleaned.startsWith("+")) cleaned else "+$cleaned"
    }

    fun sendStudyTgCode(phone: String) {
        val normalized = normalizePhone(phone)
        if (normalized.length < 8) {
            val errMsg = "أدخل رقم الهاتف مع رمز الدولة (مثل +967...)."
            _state.update { it.copy(tgAuthStatusAr = errMsg, tgAuthError = true, messageAr = errMsg) }
            return
        }
        _state.update {
            it.copy(
                studyBusy = true, studyStepLabel = "جارٍ إرسال رمز تليجرام...",
                tgAuthStatusAr = "جارٍ إرسال رمز التحقق إلى $normalized...",
                tgAuthError = false
            )
        }
        viewModelScope.launch {
            runCatching {
                val resp = api.sendStudyTgCode(normalized)
                val msg = awaitStudyTaskIfQueued(resp, "تم إرسال رمز التحقق إلى حسابك في تليجرام ✓")
                val tasks = runCatching { api.getStudyTasks() }.getOrDefault(_state.value.studyTasks)
                _state.update {
                    it.copy(
                        studyBusy = false, studyStepLabel = null,
                        studyTasks = tasks,
                        tgCodeSent = true,
                        tgAuthStatusAr = msg,
                        tgAuthError = false,
                        messageAr = msg
                    )
                }
            }.onFailure { err ->
                val msg = (err as? ApiException)?.messageAr ?: "تعذّر إرسال الرمز."
                val tasks = runCatching { api.getStudyTasks() }.getOrDefault(_state.value.studyTasks)
                _state.update {
                    it.copy(
                        studyBusy = false, studyStepLabel = null,
                        studyTasks = tasks,
                        tgAuthStatusAr = msg,
                        tgAuthError = true,
                        messageAr = msg
                    )
                }
            }
        }
    }

    fun verifyStudyTgCode(phone: String, code: String, password: String?) {
        val normalized = normalizePhone(phone)
        val cleanCode = code.replace(Regex("\\s+"), "").trim()
        if (normalized.length < 8 || cleanCode.isEmpty()) {
            val errMsg = "أدخل رقم الهاتف ورمز التحقق."
            _state.update { it.copy(tgAuthStatusAr = errMsg, tgAuthError = true, messageAr = errMsg) }
            return
        }
        _state.update {
            it.copy(
                studyBusy = true, studyStepLabel = "جارٍ التحقق من الجلسة...",
                tgAuthStatusAr = "جارٍ التحقق من الرمز وتأمين الجلسة...",
                tgAuthError = false
            )
        }
        viewModelScope.launch {
            runCatching {
                val resp = api.verifyStudyTgCode(normalized, cleanCode, password)
                val msg = awaitStudyTaskIfQueued(resp, "تم تسجيل الدخول وحفظ الجلسة مشفرة ✓")
                val needs2fa = msg.contains("2FA")
                _state.update {
                    it.copy(
                        studyBusy = false, studyStepLabel = null,
                        tgCodeSent = needs2fa,
                        tgAuthStatusAr = msg,
                        tgAuthError = false,
                        messageAr = msg
                    )
                }
                refreshStudyAssistant()
            }.onFailure { err ->
                val msg = (err as? ApiException)?.messageAr ?: "تعذّر التحقق من الرمز."
                _state.update {
                    it.copy(
                        studyBusy = false, studyStepLabel = null,
                        tgAuthStatusAr = msg,
                        tgAuthError = true,
                        messageAr = msg
                    )
                }
            }
        }
    }

    fun refreshStudyChannels() {
        _state.update { it.copy(studyBusy = true, studyStepLabel = "جارٍ جلب قنوات تليجرام...") }
        viewModelScope.launch {
            runCatching {
                val resp = api.refreshStudyChannels()
                val msg = awaitStudyTaskIfQueued(resp, "تم تحديث قائمة قنواتك ✓")
                val channels = api.getStudyChannels()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, studyChannels = channels, messageAr = msg) }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر جلب القنوات.") }
            }
        }
    }

    fun saveStudyChannels(ids: List<String>) {
        _state.update { it.copy(studyBusy = true, studyStepLabel = "جارٍ حفظ القنوات...") }
        viewModelScope.launch {
            runCatching {
                api.selectStudyChannels(ids)
                val channels = api.getStudyChannels()
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, studyChannels = channels, studyHealth = health, messageAr = "تم تفعيل مراقبة ${ids.size} قناة ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حفظ القنوات.") }
            }
        }
    }

    fun syncStudyEventsNow() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.triggerStudySync()
                val msg = awaitStudyTaskIfQueued(resp, "اكتملت مزامنة المواعيد ✓")
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت المزامنة.") }
            }
        }
    }

    fun saveStudyForwardConfig(cfg: StudyForwardConfig) {
        _state.update { it.copy(studyBusy = true, studyStepLabel = "جارٍ حفظ إعدادات MEDBOT...") }
        viewModelScope.launch {
            runCatching {
                api.saveStudyForwardConfig(cfg)
                val health = api.getStudyHealth()
                _state.update {
                    it.copy(
                        studyBusy = false, studyStepLabel = null,
                        studyForwardConfig = cfg,
                        studyHealth = health,
                        messageAr = if (cfg.dryRun) "تم الحفظ في وضع المعاينة الآمن (Dry Run) ✓" else "تم حفظ وتفعيل التحويل الذكي إلى MEDBOT ✓"
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حفظ الإعدادات.") }
            }
        }
    }

    fun runStudyForwardNow(force: Boolean) {
        _state.update { it.copy(studyBusy = true, studyStepLabel = "جارٍ فحص الداتا لـ MEDBOT...") }
        viewModelScope.launch {
            runCatching {
                val resp = api.triggerStudyForwardRun(force)
                val msg = awaitStudyTaskIfQueued(resp, "اكتمل فحص التحويل إلى MEDBOT ✓")
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر تشغيل التحويل.") }
            }
        }
    }

    fun testStudyForwardFilter(channel: String, kind: String, fileName: String, text: String, ctxBefore: String, excludeRules: String) {
        _state.update { it.copy(studyBusy = true, studyStepLabel = "جارٍ اختبار الفلتر...", studyForwardTestResult = null) }
        viewModelScope.launch {
            runCatching {
                val res = api.testStudyForwardFilter(channel, kind, fileName, text, ctxBefore, excludeRules)
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, studyForwardTestResult = res) }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, studyStepLabel = null, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر اختبار الفلتر.") }
            }
        }
    }

    fun clearStudyForwardLogs() {
        viewModelScope.launch {
            runCatching {
                api.clearStudyForwardLogs()
                val health = api.getStudyHealth()
                _state.update { it.copy(studyForwardLogs = emptyList(), studyHealth = health, messageAr = "تم مسح سجل التحويل ✓") }
            }.onFailure { err ->
                showMessage((err as? ApiException)?.messageAr ?: "تعذّر مسح السجل.")
            }
        }
    }

    suspend fun summarizePdfPage(
        pageText: String,
        pageNumber: Int,
        fileName: String,
        mode: String = "summary"
    ): Result<PdfAiSummaryResult> = withContext(Dispatchers.IO) {
        runCatching {
            val j = api.summarizePdfPage(
                text = pageText,
                pageNumber = pageNumber,
                fileName = fileName,
                mode = mode
            )
            val pointsArr = j.optJSONArray("keyPoints")
            val keyPoints = buildList {
                if (pointsArr != null) {
                    for (i in 0 until pointsArr.length()) {
                        val s = pointsArr.optString(i, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            val termsArr = j.optJSONArray("terms")
            val terms = buildList {
                if (termsArr != null) {
                    for (i in 0 until termsArr.length()) {
                        val s = termsArr.optString(i, "").trim()
                        if (s.isNotBlank()) add(s)
                    }
                }
            }
            PdfAiSummaryResult(
                title = j.optString("title", "ملخص صفحة $pageNumber"),
                summary = j.optString("summary", ""),
                keyPoints = keyPoints,
                terms = terms,
                provider = j.optString("provider", ""),
                model = j.optString("model", "")
            )
        }
    }
}
