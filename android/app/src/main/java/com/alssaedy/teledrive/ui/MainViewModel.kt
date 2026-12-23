package com.alssaedy.teledrive.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.alssaedy.teledrive.data.AccountProfile
import com.alssaedy.teledrive.data.AllowedMember
import com.alssaedy.teledrive.data.ApiException
import com.alssaedy.teledrive.data.DriveFolder
import com.alssaedy.teledrive.data.EngineApiClient
import com.alssaedy.teledrive.data.YoutubeDirectExtractor
import com.alssaedy.teledrive.data.MediaInspectResult
import com.alssaedy.teledrive.data.TransferJob
import com.alssaedy.teledrive.data.UserSettings
import com.alssaedy.teledrive.worker.LocalDownloadWorker
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

data class MainUiState(
    val isFirebaseConfigured: Boolean = false,
    val isSignedIn: Boolean = false,
    val isLoading: Boolean = false,
    val isBusy: Boolean = false,
    val serverUrl: String = "",
    val serverOnline: Boolean = false,
    val messageAr: String? = null,
    val profile: AccountProfile = AccountProfile(),
    val inputUrl: String = "",
    val selectedDestination: String = "drive",
    val selectedQuality: String = "720",
    val inspectResult: MediaInspectResult? = null,
    val jobs: List<TransferJob> = emptyList(),
    val folders: List<DriveFolder> = emptyList(),
    val members: List<AllowedMember> = emptyList(),
    val maxMembers: Int = 50
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val api = EngineApiClient(application)
    private val youtubeExtractor = YoutubeDirectExtractor()
    private val isFirebaseReady: Boolean = runCatching {
        FirebaseApp.getApps(application).isNotEmpty()
    }.getOrDefault(false)

    private val auth: FirebaseAuth? = if (isFirebaseReady) runCatching { FirebaseAuth.getInstance() }.getOrNull() else null
    private val firestore: FirebaseFirestore? = if (isFirebaseReady) runCatching { FirebaseFirestore.getInstance(FirebaseApp.getInstance(), "ai-studio-543979cc-8458-41d6-9f80-b26823ad9a3e") }.getOrNull() else null
    private var jobsListener: ListenerRegistration? = null
    private var jobsPollingJob: Job? = null
    private val autoDownloadedPhoneJobs = mutableSetOf<String>()

    private val _state = MutableStateFlow(
        MainUiState(
            isFirebaseConfigured = isFirebaseReady,
            isSignedIn = auth?.currentUser != null,
            serverUrl = api.getServerUrl(),
            profile = if (auth?.currentUser != null) api.getCachedProfile() ?: AccountProfile() else AccountProfile()
        )
    )
    val state: StateFlow<MainUiState> = _state.asStateFlow()

    init {
        checkServerHealth()
        if (auth?.currentUser != null) {
            refreshAccount()
            startJobsPolling()
            syncFcmToken()
        }
    }

    fun refreshOnResume() {
        checkServerHealth()
        if (auth?.currentUser != null) {
            if (!_state.value.isSignedIn) {
                _state.update { it.copy(isSignedIn = true) }
            }
            refreshAccount()
            refreshJobsOnce()
            if (jobsPollingJob?.isActive != true) {
                startJobsPolling()
            }
        }
    }

    fun saveServerUrl(url: String) = viewModelScope.launch {
        api.setServerUrl(url)
        val clean = api.getServerUrl()
        _state.update { it.copy(serverUrl = clean, isBusy = true) }
        val ok = api.checkServerHealth()
        _state.update {
            it.copy(
                isBusy = false,
                serverOnline = ok,
                messageAr = if (ok) "تم حفظ الرابط والاتصال بنجاح." else "تم حفظ الرابط، لكن الخدمة غير متاحة حالياً."
            )
        }
        if (ok && auth?.currentUser != null) {
            refreshAccount()
        }
    }

    fun checkServerHealth() = viewModelScope.launch {
        val ok = api.checkServerHealth()
        _state.update { it.copy(serverOnline = ok) }
    }

    fun enterPreviewMode() {
        _state.update {
            it.copy(
                isSignedIn = true,
                profile = AccountProfile(
                    displayName = "وضع التجربة",
                    driveLinked = false,
                    telegramLinked = false
                )
            )
        }
    }

    fun onSignedIn() {
        _state.update { it.copy(isSignedIn = true, messageAr = null) }
        refreshAccount()
        startJobsPolling()
        syncFcmToken()
    }

    fun signOut() {
        jobsListener?.remove()
        jobsListener = null
        jobsPollingJob?.cancel()
        jobsPollingJob = null
        api.clearCachedProfile()
        auth?.signOut()
        _state.value = MainUiState(
            isFirebaseConfigured = isFirebaseReady,
            isSignedIn = false,
            serverUrl = api.getServerUrl(),
            serverOnline = _state.value.serverOnline
        )
    }

    fun showMessage(msg: String) {
        _state.update { it.copy(messageAr = msg) }
    }

    fun clearMessage() {
        _state.update { it.copy(messageAr = null) }
    }

    fun setInputUrl(url: String) {
        _state.update { it.copy(inputUrl = url, inspectResult = null) }
    }

    fun setDestination(dest: String) {
        _state.update { it.copy(selectedDestination = dest) }
    }

    fun setQuality(quality: String) {
        _state.update { it.copy(selectedQuality = quality) }
    }

    fun refreshAccount() = viewModelScope.launch {
        if (!isFirebaseReady || auth?.currentUser == null) return@launch
        if (api.getServerUrl().isBlank()) return@launch
        _state.update { it.copy(isLoading = true) }
        runCatching { api.getAccountMe() }
            .onSuccess { prof ->
                _state.update {
                    it.copy(
                        isLoading = false,
                        serverOnline = true,
                        profile = prof,
                        selectedDestination = prof.settings.defaultDestination,
                        selectedQuality = prof.settings.defaultQuality
                    )
                }
                if (prof.driveLinked) loadFolders()
                if (prof.isAdmin) loadMembers()
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر الاتصال بالخدمة السحابية."
                _state.update { it.copy(isLoading = false, messageAr = msg) }
            }
    }

    fun handleDriveAuthCode(serverAuthCode: String) = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.linkDrive(serverAuthCode) }
            .onSuccess {
                _state.update { it.copy(isBusy = false, messageAr = "تم ربط درايف بنجاح.") }
                refreshAccount()
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر ربط درايف."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun unlinkDrive() = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.unlinkDrive() }
            .onSuccess {
                _state.update {
                    it.copy(
                        isBusy = false,
                        folders = emptyList(),
                        profile = it.profile.copy(driveLinked = false),
                        messageAr = "تم فصل حساب درايف."
                    )
                }
            }
            .onFailure {
                _state.update { it.copy(isBusy = false, messageAr = "تعذّر فصل الحساب.") }
            }
    }

    fun requestTelegramDeepLink(onUrlReady: (String) -> Unit) = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.requestTelegramLinkUrl() }
            .onSuccess { url ->
                _state.update { it.copy(isBusy = false) }
                onUrlReady(url)
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر إنشاء رابط البوت."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun inspectUrl() = viewModelScope.launch {
        val url = _state.value.inputUrl.trim()
        if (!url.startsWith("http")) {
            _state.update { it.copy(messageAr = "أدخل رابطاً صحيحاً أولاً.") }
            return@launch
        }
        _state.update { it.copy(isBusy = true) }
        val localYt = if (youtubeExtractor.extractVideoId(url) != null) {
            runCatching { youtubeExtractor.inspect(url) }.getOrNull()
        } else null
        if (localYt != null) {
            _state.update { it.copy(isBusy = false, inspectResult = localYt) }
            return@launch
        }
        runCatching { api.inspectMedia(url) }
            .onSuccess { res ->
                _state.update { it.copy(isBusy = false, inspectResult = res) }
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر قراءة هذا الرابط."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun startTransfer() = viewModelScope.launch {
        val s = _state.value
        val url = s.inputUrl.trim()
        if (!url.startsWith("http")) {
            _state.update { it.copy(messageAr = "أدخل رابطاً صحيحاً أولاً.") }
            return@launch
        }

        val isDirectFileUrl = Regex("\\.(mp4|mp3|m4a|pdf|zip|rar|apk|jpg|jpeg|png|webp)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(url)
        if (s.selectedDestination == "phone") {
            if (isDirectFileUrl) {
                enqueuePhoneDownload(url, s.inspectResult?.title ?: "ملف وسائط", s.selectedQuality, null)
                _state.update { it.copy(messageAr = "بدأ الحفظ على الهاتف في مجلد Downloads/ناقل.", inputUrl = "", inspectResult = null) }
                return@launch
            }
            if (youtubeExtractor.extractVideoId(url) != null) {
                _state.update { it.copy(isBusy = true) }
                val stream = runCatching { youtubeExtractor.extractDirectStream(url, s.selectedQuality) }.getOrNull()
                if (stream != null) {
                    enqueuePhoneDownload(stream.directUrl, stream.fileName, s.selectedQuality, null)
                    _state.update {
                        it.copy(
                            isBusy = false,
                            inputUrl = "",
                            inspectResult = null,
                            messageAr = "بدأ التنزيل المباشر إلى الهاتف: ${stream.fileName}"
                        )
                    }
                    return@launch
                }
                _state.update { it.copy(isBusy = false) }
            }
        }

        _state.update { it.copy(isBusy = true) }
        val fmt = s.inspectResult?.formats?.firstOrNull { it.quality == s.selectedQuality }
        runCatching {
            api.startCloudJob(
                url = url,
                destination = s.selectedDestination,
                quality = s.selectedQuality,
                title = s.inspectResult?.title ?: "ملف وسائط",
                estimatedBytes = fmt?.estimatedBytes ?: 0L,
                folderId = s.profile.settings.defaultFolderId,
                folderName = s.profile.settings.defaultFolderName
            )
        }.onSuccess {
            _state.update {
                it.copy(
                    isBusy = false,
                    inputUrl = "",
                    inspectResult = null,
                    messageAr = if (s.selectedDestination == "phone") "جاري تجهيز الملف سحابياً وسيُحفظ تلقائياً على الهاتف." else "تمت إضافة الطلب إلى قائمة العمليات."
                )
            }
            refreshJobsOnce()
        }.onFailure { err ->
            val msg = if (err is ApiException) err.messageAr else "تعذّر بدء العملية."
            _state.update { it.copy(isBusy = false, messageAr = msg) }
        }
    }

    private fun enqueuePhoneDownload(url: String, title: String, quality: String, authToken: String?) {
        val ext = if (quality == "audio") "m4a" else "mp4"
        val mime = if (quality == "audio") "audio/mp4" else "video/mp4"
        val cleanName = title.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "").trim().ifBlank { "media" }
        val finalName = if (cleanName.contains('.')) cleanName else "$cleanName.$ext"
        val builder = Data.Builder()
            .putString(LocalDownloadWorker.KEY_URL, url)
            .putString(LocalDownloadWorker.KEY_FILE_NAME, finalName)
            .putString(LocalDownloadWorker.KEY_MIME_TYPE, mime)
        if (!authToken.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_AUTH_TOKEN, authToken)
        }
        val req = OneTimeWorkRequestBuilder<LocalDownloadWorker>()
            .setInputData(builder.build())
            .build()
        WorkManager.getInstance(getApplication()).enqueue(req)
    }

    fun performJobAction(jobId: String, action: String) = viewModelScope.launch {
        runCatching { api.jobAction(jobId, action) }
            .onFailure {
                _state.update { it.copy(messageAr = "تعذّر تنفيذ الإجراء.") }
            }
    }

    fun deleteJob(jobId: String) = viewModelScope.launch {
        runCatching { api.deleteJob(jobId) }
            .onFailure {
                _state.update { it.copy(messageAr = "تعذّر حذف العملية.") }
            }
    }

    fun loadFolders() = viewModelScope.launch {
        runCatching { api.listDriveFolders() }
            .onSuccess { list -> _state.update { it.copy(folders = list) } }
    }

    fun createFolder(name: String) = viewModelScope.launch {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@launch
        _state.update { it.copy(isBusy = true) }
        runCatching { api.createDriveFolder(trimmed) }
            .onSuccess { folder ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        folders = listOf(folder) + it.folders,
                        messageAr = "تم إنشاء المجلد."
                    )
                }
            }
            .onFailure {
                _state.update { it.copy(isBusy = false, messageAr = "تعذّر إنشاء المجلد.") }
            }
    }

    fun saveSettings(updated: UserSettings) = viewModelScope.launch {
        if (!isFirebaseReady || auth?.currentUser == null || api.getServerUrl().isBlank()) {
            _state.update {
                it.copy(
                    profile = it.profile.copy(settings = updated),
                    selectedDestination = updated.defaultDestination,
                    selectedQuality = updated.defaultQuality,
                    messageAr = "تم تحديث الإعداد محلياً."
                )
            }
            return@launch
        }
        _state.update { it.copy(isBusy = true) }
        runCatching { api.updateSettings(updated) }
            .onSuccess { saved ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        profile = it.profile.copy(settings = saved),
                        selectedDestination = saved.defaultDestination,
                        selectedQuality = saved.defaultQuality,
                        messageAr = "تم حفظ الإعدادات."
                    )
                }
            }
            .onFailure {
                _state.update { it.copy(isBusy = false, messageAr = "تعذّر حفظ الإعدادات.") }
            }
    }

    fun loadMembers() = viewModelScope.launch {
        runCatching { api.listMembers() }
            .onSuccess { (list, max) ->
                _state.update { it.copy(members = list, maxMembers = max) }
            }
    }

    fun addMember(email: String, note: String) = viewModelScope.launch {
        runCatching { api.addMember(email, note) }
            .onSuccess {
                loadMembers()
                _state.update { it.copy(messageAr = "تمت إضافة الصديق.") }
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر إضافة الصديق."
                _state.update { it.copy(messageAr = msg) }
            }
    }

    fun removeMember(email: String) = viewModelScope.launch {
        runCatching { api.removeMember(email) }
            .onSuccess {
                loadMembers()
                _state.update { it.copy(messageAr = "تمت إزالة العضو.") }
            }
    }

    fun refreshJobsOnce() = viewModelScope.launch {
        if (!isFirebaseReady || auth?.currentUser == null) return@launch
        if (api.getServerUrl().isBlank()) return@launch
        runCatching { api.listJobs() }
            .onSuccess { list ->
                _state.update { it.copy(jobs = list, serverOnline = true) }
                // Auto-download completed phone jobs to Downloads/ناقل
                val base = api.getServerUrl()
                for (job in list) {
                    if (job.destination == "phone" && job.status == "completed" && autoDownloadedPhoneJobs.add(job.id)) {
                        val token = runCatching { api.getIdToken(false) }.getOrNull()
                        if (!token.isNullOrBlank()) {
                            val dlUrl = "$base/api/jobs/${job.id}/download"
                            val q = if (job.fileName.endsWith(".mp3", true) || job.fileName.endsWith(".m4a", true)) "audio" else "720"
                            enqueuePhoneDownload(dlUrl, job.fileName, q, token)
                            _state.update { it.copy(messageAr = "بدأ حفظ ${job.fileName} على الهاتف.") }
                        }
                    }
                }
            }
    }

    private fun startJobsPolling() {
        jobsPollingJob?.cancel()
        jobsPollingJob = viewModelScope.launch {
            while (isActive) {
                refreshJobsOnce()
                delay(6_000L)
            }
        }
    }

    private fun attachJobsListener() {
        val uid = auth?.currentUser?.uid ?: return
        val db = firestore ?: return
        jobsListener?.remove()
        jobsListener = db.collection("jobs")
            .whereEqualTo("uid", uid)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .addSnapshotListener { snap, _ ->
                if (snap == null) return@addSnapshotListener
                val list = snap.documents.map { doc ->
                    TransferJob(
                        id = doc.getString("id") ?: doc.id,
                        source = doc.getString("source") ?: "telegram_file",
                        destination = doc.getString("destination") ?: "drive",
                        status = doc.getString("status") ?: "queued",
                        fileName = doc.getString("fileName") ?: "ملف",
                        totalBytes = doc.getLong("totalBytes") ?: 0L,
                        bytesTransferred = doc.getLong("bytesTransferred") ?: 0L,
                        speedBps = doc.getLong("speedBps") ?: 0L,
                        queuePosition = (doc.getLong("queuePosition") ?: 0L).toInt(),
                        driveFolderName = doc.getString("driveFolderName"),
                        errorMessageAr = doc.getString("errorMessageAr"),
                        createdAt = doc.getLong("createdAt") ?: 0L
                    )
                }
                _state.update { it.copy(jobs = list) }
            }
    }

    private fun syncFcmToken() = viewModelScope.launch {
        if (!isFirebaseReady || api.getServerUrl().isBlank()) return@launch
        runCatching {
            val token = FirebaseMessaging.getInstance().token.await()
            api.registerFcmToken(token)
        }
    }

    override fun onCleared() {
        super.onCleared()
        jobsListener?.remove()
        jobsPollingJob?.cancel()
    }
}
