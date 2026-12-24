package com.alssaedy.teledrive.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.Data
import androidx.work.NetworkType
import java.util.concurrent.TimeUnit
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.alssaedy.teledrive.data.AccountProfile
import com.alssaedy.teledrive.data.AllowedMember
import com.alssaedy.teledrive.data.ApiException
import com.alssaedy.teledrive.data.DriveFileItem
import com.alssaedy.teledrive.data.DriveFolder
import com.alssaedy.teledrive.data.EngineApiClient
import com.alssaedy.teledrive.data.MediaInspectResult
import com.alssaedy.teledrive.data.TransferJob
import com.alssaedy.teledrive.data.UserSettings
import com.alssaedy.teledrive.data.YoutubeDirectExtractor
import com.alssaedy.teledrive.worker.LocalDownloadWorker
import com.alssaedy.teledrive.worker.LocalUploadWorker
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.net.URLEncoder
import java.util.UUID

data class MainUiState(
    val isFirebaseConfigured: Boolean = false,
    val isSignedIn: Boolean = false,
    val isLoading: Boolean = false,
    val isBusy: Boolean = false,
    val isInspecting: Boolean = false,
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
    val currentDriveFolder: DriveFolder? = null,
    val driveFolderStack: List<DriveFolder> = emptyList(),
    val driveFiles: List<DriveFileItem> = emptyList(),
    val driveSort: String = "date_desc",
    val isLoadingDriveFiles: Boolean = false,
    val transferFolderId: String? = null,
    val transferFolderName: String? = null,
    val selectedPlaylistUrls: Set<String> = emptySet(),
    val createPlaylistSubfolder: Boolean = true,
    val youtubeCookiesConfigured: Boolean = false,
    val members: List<AllowedMember> = emptyList(),
    val maxMembers: Int = 50
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val api = EngineApiClient(application)
    private val youtubeExtractor = YoutubeDirectExtractor()
    private val workManager = WorkManager.getInstance(application)
    private val isFirebaseReady: Boolean = runCatching {
        FirebaseApp.getApps(application).isNotEmpty()
    }.getOrDefault(false)

    private val auth: FirebaseAuth? = if (isFirebaseReady) runCatching { FirebaseAuth.getInstance() }.getOrNull() else null
    private var jobsPollingJob: Job? = null
    private var autoInspectJob: Job? = null
    private val autoDownloadedPhoneJobs = api.getAutoDownloadedJobIds()
    private val hiddenLocalJobIds = api.getHiddenJobIds().toMutableSet()
    private val localJobMeta = api.getLocalJobMeta() // persisted workId -> (fileName, createdAt)

    private var cachedCloudJobs: List<TransferJob> = emptyList()
    private var cachedLocalJobs: List<TransferJob> = emptyList()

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
        observeLocalDownloads()
        if (auth?.currentUser != null) {
            refreshAccount()
            startJobsPolling()
            syncFcmToken()
        }
    }

    private fun observeLocalDownloads() {
        viewModelScope.launch {
            workManager.getWorkInfosByTagFlow(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
                .collectLatest { infos ->
                    val mapped = infos.mapNotNull { info ->
                        val idStr = info.id.toString()
                        if (hiddenLocalJobIds.contains(idStr)) return@mapNotNull null
                        val meta = localJobMeta[idStr]
                        val prog = info.progress
                        val out = info.outputData
                        val name = prog.getString(LocalDownloadWorker.KEY_FILE_NAME)
                            ?.takeIf { it.isNotBlank() }
                            ?: out.getString(LocalDownloadWorker.KEY_FILE_NAME)?.takeIf { it.isNotBlank() }
                            ?: meta?.first
                            ?: "ملف على الهاتف"
                        val created = meta?.second ?: System.currentTimeMillis()
                        val status = when (info.state) {
                            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> "queued"
                            WorkInfo.State.RUNNING -> "running"
                            WorkInfo.State.SUCCEEDED -> "completed"
                            WorkInfo.State.FAILED -> "failed"
                            WorkInfo.State.CANCELLED -> "cancelled"
                        }
                        val bytes = if (status == "completed") {
                            out.getLong(LocalDownloadWorker.KEY_PROG_BYTES, 0L)
                        } else {
                            prog.getLong(LocalDownloadWorker.KEY_PROG_BYTES, 0L)
                        }
                        val total = if (status == "completed") {
                            out.getLong(LocalDownloadWorker.KEY_PROG_TOTAL, bytes)
                        } else {
                            prog.getLong(LocalDownloadWorker.KEY_PROG_TOTAL, 0L)
                        }
                        val speed = if (status == "running") prog.getLong(LocalDownloadWorker.KEY_PROG_SPEED, 0L) else 0L
                        val pct = when (status) {
                            "completed" -> 100
                            "running" -> prog.getInt(LocalDownloadWorker.KEY_PROG_PERCENT, 0)
                            else -> 0
                        }
                        val errMsg = if (status == "failed") {
                            out.getString(LocalDownloadWorker.KEY_ERROR) ?: "تعذّر حفظ الملف على الهاتف."
                        } else null

                        val savedUri = out.getString(LocalDownloadWorker.KEY_SAVED_URI).orEmpty()
                        val savedMime = out.getString(LocalDownloadWorker.KEY_MIME_TYPE).orEmpty()
                        val uploadTarget = prog.getString(LocalUploadWorker.KEY_TARGET)
                            ?: out.getString(LocalUploadWorker.KEY_TARGET)
                        val isUpload = info.tags.contains(LocalUploadWorker.TAG_LOCAL_UPLOAD) || !uploadTarget.isNullOrBlank()
                        val effectiveDest = if (isUpload) (uploadTarget ?: "drive") else "phone"
                        val effectiveFolder = if (isUpload && effectiveDest == "drive") {
                            out.getString(LocalUploadWorker.KEY_FOLDER_NAME)
                        } else if (!isUpload) {
                            "Downloads/ناقل"
                        } else null
                        TransferJob(
                            id = idStr,
                            source = if (isUpload) "phone_upload" else "phone_local",
                            destination = effectiveDest,
                            status = status,
                            fileName = name,
                            totalBytes = total,
                            bytesTransferred = bytes,
                            speedBps = speed,
                            driveFolderName = effectiveFolder,
                            errorMessageAr = errMsg,
                            createdAt = created,
                            isLocal = true,
                            explicitPercent = pct,
                            localUri = savedUri,
                            mimeType = savedMime
                        )
                    }.sortedByDescending { it.createdAt }
                    cachedLocalJobs = mapped
                    publishMergedJobs()
                }
        }
    }

    private fun publishMergedJobs() {
        val merged = (cachedLocalJobs + cachedCloudJobs).sortedByDescending { it.createdAt }
        _state.update { it.copy(jobs = merged) }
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
        jobsPollingJob?.cancel()
        jobsPollingJob = null
        api.clearCachedProfile()
        auth?.signOut()
        cachedCloudJobs = emptyList()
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
        val trimmed = url.trim()
        _state.update { it.copy(inputUrl = url, inspectResult = null, isInspecting = false) }
        autoInspectJob?.cancel()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            autoInspectJob = viewModelScope.launch {
                delay(650L)
                if (_state.value.inputUrl.trim() == trimmed && _state.value.inspectResult == null) {
                    inspectUrl(silentOnFailure = true)
                }
            }
        }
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
                if (prof.isAdmin) {
                    loadMembers()
                    loadYoutubeCookiesStatus()
                }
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
                        currentDriveFolder = null,
                        driveFiles = emptyList(),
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

    fun inspectUrl(silentOnFailure: Boolean = false) = viewModelScope.launch {
        val url = _state.value.inputUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            if (!silentOnFailure) {
                _state.update { it.copy(messageAr = "أدخل رابطاً صحيحاً أولاً.") }
            }
            return@launch
        }
        _state.update { it.copy(isInspecting = true, inspectResult = null) }

        // 0. YouTube Playlist on-phone inspection via NewPipe PlaylistExtractor
        val playlistRes = if (youtubeExtractor.extractPlaylistId(url) != null) {
            runCatching { youtubeExtractor.inspectPlaylist(url) }.getOrNull()
        } else null
        if (playlistRes != null && playlistRes.playlistItems.isNotEmpty()) {
            val defaultQ = playlistRes.formats.firstOrNull { it.quality == _state.value.selectedQuality }?.quality
                ?: "720"
            _state.update {
                it.copy(
                    isInspecting = false,
                    inspectResult = playlistRes,
                    selectedQuality = defaultQ,
                    selectedPlaylistUrls = playlistRes.playlistItems.map { item -> item.url }.toSet()
                )
            }
            return@launch
        }

        // 1. Direct YouTube on-phone InnerTube inspection (real formats, real sizes, real duration)
        val localYt = if (youtubeExtractor.extractVideoId(url) != null) {
            runCatching { youtubeExtractor.inspect(url) }.getOrNull()
        } else null
        if (localYt != null) {
            val defaultQ = localYt.formats.firstOrNull { it.quality == _state.value.selectedQuality }?.quality
                ?: localYt.formats.firstOrNull()?.quality
                ?: "720"
            _state.update { it.copy(isInspecting = false, inspectResult = localYt, selectedQuality = defaultQ) }
            return@launch
        }

        // 2. Direct file HEAD check (PDF, ZIP, MP4, APK, etc.)
        val directRes = runCatching { youtubeExtractor.inspectDirectFile(url) }.getOrNull()
        if (directRes != null) {
            _state.update { it.copy(isInspecting = false, inspectResult = directRes, selectedQuality = "best") }
            return@launch
        }

        // 3. Fallback to cloud gateway inspection
        runCatching { api.inspectMedia(url) }
            .onSuccess { res ->
                val defaultQ = res.formats.firstOrNull { it.quality == _state.value.selectedQuality }?.quality
                    ?: res.formats.firstOrNull()?.quality
                    ?: "720"
                _state.update { it.copy(isInspecting = false, inspectResult = res, selectedQuality = defaultQ) }
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر قراءة هذا الرابط."
                _state.update {
                    it.copy(
                        isInspecting = false,
                        messageAr = if (silentOnFailure) it.messageAr else msg
                    )
                }
            }
    }

    fun startTransfer() = viewModelScope.launch {
        val s = _state.value
        if (s.isBusy) return@launch
        val url = s.inputUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            _state.update { it.copy(messageAr = "أدخل رابطاً صحيحاً أولاً.") }
            return@launch
        }

        val inspected = s.inspectResult
        if (inspected?.isPlaylist == true && inspected.playlistItems.isNotEmpty()) {
            val selectedItems = inspected.playlistItems.filter { it.url in s.selectedPlaylistUrls }
            if (selectedItems.isEmpty()) {
                _state.update { it.copy(messageAr = "اختر فيديو واحداً على الأقل من القائمة.") }
                return@launch
            }
            _state.update { it.copy(isBusy = true) }
            if (s.selectedDestination == "phone") {
                var started = 0
                var failed = 0
                for (item in selectedItems) {
                    val stream = runCatching { youtubeExtractor.extractDirectStream(item.url, s.selectedQuality) }.getOrNull()
                    if (stream != null) {
                        enqueuePhoneDownload(
                            url = stream.directUrl,
                            title = stream.fileName,
                            mimeType = stream.mimeType,
                            extHint = if (s.selectedQuality == "audio") "m4a" else "mp4",
                            expectedBytes = stream.estimatedBytes,
                            authToken = null,
                            userAgent = stream.userAgent,
                            audioUrl = stream.audioUrl,
                            fallbackUrl = stream.fallbackUrl
                        )
                        started++
                    } else {
                        failed++
                    }
                }
                _state.update {
                    it.copy(
                        isBusy = false,
                        inputUrl = "",
                        inspectResult = null,
                        selectedPlaylistUrls = emptySet(),
                        messageAr = if (started > 0) {
                            "بدأ تنزيل $started فيديو من القائمة إلى الهاتف" + if (failed > 0) " (تعذّر استخراج $failed)." else "."
                        } else {
                            "تعذّر استخراج روابط التنزيل المباشر للقائمة حالياً."
                        }
                    )
                }
                return@launch
            } else {
                runCatching {
                    var targetFolderId = s.transferFolderId ?: s.profile.settings.defaultFolderId
                    var targetFolderName = s.transferFolderName ?: s.profile.settings.defaultFolderName
                    if (s.selectedDestination == "drive" && s.createPlaylistSubfolder) {
                        val safeFolderName = inspected.title
                            .replace(Regex("[^\\p{L}\\p{N}\\s._-]"), " ")
                            .trim()
                            .take(60)
                            .ifBlank { "قائمة يوتيوب" }
                        val created = runCatching { api.createDriveFolder(safeFolderName, targetFolderId) }.getOrNull()
                        if (created != null && created.id.isNotBlank()) {
                            targetFolderId = created.id
                            targetFolderName = created.name
                        }
                    }
                    api.startCloudBatchJobs(
                        items = selectedItems,
                        destination = s.selectedDestination,
                        quality = s.selectedQuality,
                        folderId = targetFolderId,
                        folderName = targetFolderName
                    )
                }.onSuccess { (queued, skipped) ->
                    _state.update {
                        it.copy(
                            isBusy = false,
                            inputUrl = "",
                            inspectResult = null,
                            selectedPlaylistUrls = emptySet(),
                            messageAr = "تمت إضافة $queued فيديو من القائمة إلى طابور النقل السحابي" +
                                if (skipped > 0) " (تم تجاهل $skipped مكرر)." else "."
                        )
                    }
                    refreshJobsOnce()
                }.onFailure { err ->
                    val msg = if (err is ApiException) err.messageAr else "تعذّر بدء نقل قائمة التشغيل."
                    _state.update { it.copy(isBusy = false, messageAr = msg) }
                }
                return@launch
            }
        }

        val isDirectFileUrl = inspected?.isDirectFile == true ||
            Regex("\\.(mp4|mp3|m4a|pdf|zip|rar|apk|jpg|jpeg|png|webp)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(url)

        if (s.selectedDestination == "phone") {
            if (isDirectFileUrl) {
                val fmt = inspected?.formats?.firstOrNull()
                enqueuePhoneDownload(
                    url = url,
                    title = inspected?.title ?: "ملف وسائط",
                    mimeType = if (fmt?.isAudioOnly == true) "audio/mp4" else "application/octet-stream",
                    extHint = fmt?.ext ?: "mp4",
                    expectedBytes = fmt?.estimatedBytes ?: 0L,
                    authToken = null,
                    userAgent = null
                )
                _state.update {
                    it.copy(
                        messageAr = "بدأ التنزيل إلى الهاتف — تابع التقدم من تبويب العمليات.",
                        inputUrl = "",
                        inspectResult = null
                    )
                }
                return@launch
            }
            if (youtubeExtractor.extractVideoId(url) != null) {
                _state.update { it.copy(isBusy = true) }
                val stream = runCatching { youtubeExtractor.extractDirectStream(url, s.selectedQuality) }.getOrNull()
                if (stream != null) {
                    enqueuePhoneDownload(
                        url = stream.directUrl,
                        title = stream.fileName,
                        mimeType = stream.mimeType,
                        extHint = if (s.selectedQuality == "audio") "m4a" else "mp4",
                        expectedBytes = stream.estimatedBytes,
                        authToken = null,
                        userAgent = stream.userAgent,
                        audioUrl = stream.audioUrl,
                        fallbackUrl = stream.fallbackUrl
                    )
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
                _state.update {
                    it.copy(
                        isBusy = false,
                        messageAr = "تعذّر استخراج رابط التحميل المباشر من يوتيوب على الهاتف حالياً. جرّب جودة أخرى (مثل 360 أو صوت فقط) أو أعد المحاولة."
                    )
                }
                return@launch
            }
        }

        _state.update { it.copy(isBusy = true) }
        val fmt = inspected?.formats?.firstOrNull { it.quality == s.selectedQuality }
        runCatching {
            api.startCloudJob(
                url = url,
                destination = s.selectedDestination,
                quality = s.selectedQuality,
                title = inspected?.title ?: "ملف وسائط",
                estimatedBytes = fmt?.estimatedBytes ?: 0L,
                folderId = s.transferFolderId ?: s.profile.settings.defaultFolderId,
                folderName = s.transferFolderName ?: s.profile.settings.defaultFolderName
            )
        }.onSuccess {
            _state.update {
                it.copy(
                    isBusy = false,
                    inputUrl = "",
                    inspectResult = null,
                    messageAr = if (s.selectedDestination == "phone") {
                        "جاري تجهيز الملف سحابياً وسيُحفظ تلقائياً على الهاتف."
                    } else {
                        "تمت إضافة الطلب إلى قائمة العمليات."
                    }
                )
            }
            refreshJobsOnce()
        }.onFailure { err ->
            val msg = if (err is ApiException) err.messageAr else "تعذّر بدء العملية."
            _state.update { it.copy(isBusy = false, messageAr = msg) }
        }
    }

    private fun enqueuePhoneDownload(
        url: String,
        title: String,
        mimeType: String,
        extHint: String,
        expectedBytes: Long,
        authToken: String?,
        userAgent: String?,
        audioUrl: String? = null,
        fallbackUrl: String? = null
    ) {
        val cleanName = title.replace(Regex("[^\\p{L}\\p{N}\\s._-]"), "").trim().ifBlank { "media" }
        val finalName = if (cleanName.contains('.')) cleanName else "$cleanName.$extHint"
        val builder = Data.Builder()
            .putString(LocalDownloadWorker.KEY_URL, url)
            .putString(LocalDownloadWorker.KEY_FILE_NAME, finalName)
            .putString(LocalDownloadWorker.KEY_MIME_TYPE, mimeType)
            .putLong(LocalDownloadWorker.KEY_TOTAL_BYTES, expectedBytes)
        if (!authToken.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_AUTH_TOKEN, authToken)
        }
        if (!userAgent.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_USER_AGENT, userAgent)
        }
        if (!audioUrl.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_AUDIO_URL, audioUrl)
        }
        if (!fallbackUrl.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_FALLBACK_URL, fallbackUrl)
        }
        val netConstraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<LocalDownloadWorker>()
            .addTag(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
            .setConstraints(netConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
            .setInputData(builder.build())
            .build()
        val nowTs = System.currentTimeMillis()
        localJobMeta[req.id.toString()] = finalName to nowTs
        api.saveLocalJobMeta(req.id.toString(), finalName, nowTs)
        val uniqueName = "naqel_dl_${(url + "|" + finalName).hashCode()}"
        workManager.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, req)
    }

    fun performJobAction(jobId: String, action: String) = viewModelScope.launch {
        val local = cachedLocalJobs.firstOrNull { it.id == jobId }
        if (local != null) {
            if (action == "cancel") {
                runCatching { workManager.cancelWorkById(UUID.fromString(jobId)) }
            }
            return@launch
        }
        runCatching { api.jobAction(jobId, action) }
            .onFailure {
                _state.update { it.copy(messageAr = "تعذّر تنفيذ الإجراء.") }
            }
    }

    fun wakeCloudWorker() {
        viewModelScope.launch {
            _state.update { it.copy(messageAr = "جاري تنشيط العامل السحابي...") }
            val (ok, msg) = api.wakeCloudWorker()
            _state.update { it.copy(messageAr = msg) }
            if (ok) refreshJobs()
        }
    }

    fun performBatchJobAction(jobIds: Set<String>, action: String) = viewModelScope.launch {
        if (jobIds.isEmpty()) return@launch
        jobIds.forEach { id -> performJobAction(id, action) }
        val label = when (action) {
            "pause" -> "إيقاف مؤقت"
            "resume" -> "استئناف"
            "cancel" -> "إلغاء"
            else -> "تحديث"
        }
        _state.update { it.copy(messageAr = "تم تنفيذ ($label) على ${jobIds.size} عمليات.") }
    }

    fun deleteJobs(jobIds: Set<String>) = viewModelScope.launch {
        if (jobIds.isEmpty()) return@launch
        jobIds.forEach { id -> deleteJob(id) }
        _state.update { it.copy(messageAr = "تم حذف ${jobIds.size} عمليات.") }
    }

    fun deleteJob(jobId: String) = viewModelScope.launch {
        hiddenLocalJobIds.add(jobId)
        api.addHiddenJobId(jobId)
        val local = cachedLocalJobs.firstOrNull { it.id == jobId }
        if (local != null) {
            runCatching { workManager.cancelWorkById(UUID.fromString(jobId)) }
            runCatching { workManager.pruneWork() }
            cachedLocalJobs = cachedLocalJobs.filterNot { it.id == jobId }
            publishMergedJobs()
            return@launch
        }
        cachedCloudJobs = cachedCloudJobs.filterNot { it.id == jobId }
        publishMergedJobs()
        runCatching { api.deleteJob(jobId) }
            .onFailure {
                _state.update { it.copy(messageAr = "تعذّر حذف العملية من السحابة.") }
            }
    }

    fun loadFolders() = viewModelScope.launch {
        runCatching { api.listDriveFolders() }
            .onSuccess { list -> _state.update { it.copy(folders = list) } }
    }

    fun openDriveFolder(folder: DriveFolder) = viewModelScope.launch {
        val currentStack = _state.value.driveFolderStack
        val existingIdx = currentStack.indexOfFirst { it.id == folder.id }
        val nextStack = if (existingIdx >= 0) {
            currentStack.take(existingIdx + 1)
        } else {
            currentStack + folder
        }
        _state.update {
            it.copy(
                driveFolderStack = nextStack,
                currentDriveFolder = folder,
                driveFiles = emptyList(),
                isLoadingDriveFiles = true
            )
        }
        runCatching { api.listDriveFiles(folder.id, _state.value.driveSort) }
            .onSuccess { files ->
                _state.update { it.copy(driveFiles = files, isLoadingDriveFiles = false) }
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر قراءة ملفات المجلد."
                _state.update { it.copy(isLoadingDriveFiles = false, messageAr = msg) }
            }
    }

    fun closeDriveFolder() {
        val currentStack = _state.value.driveFolderStack
        if (currentStack.size > 1) {
            val parentStack = currentStack.dropLast(1)
            val parent = parentStack.last()
            viewModelScope.launch {
                _state.update {
                    it.copy(
                        driveFolderStack = parentStack,
                        currentDriveFolder = parent,
                        driveFiles = emptyList(),
                        isLoadingDriveFiles = true
                    )
                }
                runCatching { api.listDriveFiles(parent.id, _state.value.driveSort) }
                    .onSuccess { files ->
                        _state.update { it.copy(driveFiles = files, isLoadingDriveFiles = false) }
                    }
                    .onFailure {
                        _state.update { it.copy(isLoadingDriveFiles = false) }
                    }
            }
        } else {
            navigateToDriveRoot()
        }
    }

    fun navigateToDriveRoot() {
        _state.update {
            it.copy(
                driveFolderStack = emptyList(),
                currentDriveFolder = null,
                driveFiles = emptyList(),
                isLoadingDriveFiles = false
            )
        }
    }

    suspend fun listSubfolders(folderId: String): List<DriveFolder> {
        return runCatching {
            api.listDriveFiles(folderId, "name_asc")
                .filter { it.isFolder }
                .map { DriveFolder(it.id, it.name) }
        }.getOrDefault(emptyList())
    }

    suspend fun buildDriveStreamRequest(fileId: String): Pair<String, Map<String, String>>? {
        val base = api.getServerUrl()
        val token = runCatching { api.getIdToken(false) }.getOrNull()
        if (base.isBlank() || token.isNullOrBlank()) return null
        val encoded = URLEncoder.encode(fileId, "UTF-8")
        return "$base/api/drive/files/$encoded/download" to mapOf("Authorization" to "Bearer $token")
    }

    private fun enqueueLocalUpload(job: TransferJob, target: String, folderId: String? = null) {
        if (job.localUri.isBlank()) {
            _state.update { it.copy(messageAr = "رابط الملف المحلي غير متوفر لهذه العملية.") }
            return
        }
        val data = Data.Builder()
            .putString(LocalUploadWorker.KEY_URI, job.localUri)
            .putString(LocalUploadWorker.KEY_FILE_NAME, job.fileName)
            .putString(LocalUploadWorker.KEY_MIME_TYPE, job.mimeType)
            .putString(LocalUploadWorker.KEY_TARGET, target)
            .putLong(LocalUploadWorker.KEY_TOTAL_BYTES, job.totalBytes)
        if (!folderId.isNullOrBlank()) {
            data.putString(LocalUploadWorker.KEY_FOLDER_ID, folderId)
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<LocalUploadWorker>()
            .addTag(LocalUploadWorker.TAG_LOCAL_UPLOAD)
            .addTag(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
            .setInputData(data.build())
            .build()
        val nowTs = System.currentTimeMillis()
        localJobMeta[req.id.toString()] = job.fileName to nowTs
        api.saveLocalJobMeta(req.id.toString(), job.fileName, nowTs)
        val uniqueName = "naqel_up_${job.id}_$target"
        workManager.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, req)
        val label = if (target == "telegram") "تليجرام" else "درايف"
        _state.update { it.copy(messageAr = "بدأ الرفع في الخلفية إلى $label — يستمر حتى عند الخروج أو انقطاع الإنترنت.") }
    }

    fun pushLocalJobToDrive(job: TransferJob, folderId: String? = null) {
        enqueueLocalUpload(job, "drive", folderId ?: _state.value.transferFolderId)
    }

    fun pushLocalJobToTelegram(job: TransferJob) {
        enqueueLocalUpload(job, "telegram", null)
    }

    fun refreshCurrentDriveFolder() {
        val folder = _state.value.currentDriveFolder
        if (folder != null) {
            openDriveFolder(folder)
        } else {
            loadFolders()
        }
    }

    fun downloadDriveFileToPhone(file: DriveFileItem) = viewModelScope.launch {
        val base = api.getServerUrl()
        val token = runCatching { api.getIdToken(false) }.getOrNull()
        if (base.isBlank() || token.isNullOrBlank()) {
            _state.update { it.copy(messageAr = "تعذّر التحقق من الجلسة، أعد المحاولة.") }
            return@launch
        }
        val encoded = URLEncoder.encode(file.id, "UTF-8")
        val dlUrl = "$base/api/drive/files/$encoded/download"
        val ext = file.name.substringAfterLast(".", "bin")
        enqueuePhoneDownload(
            url = dlUrl,
            title = file.name,
            mimeType = file.mimeType.ifBlank { "application/octet-stream" },
            extHint = ext,
            expectedBytes = file.size,
            authToken = token,
            userAgent = null
        )
        _state.update { it.copy(messageAr = "بدأ تنزيل ${file.name} إلى الهاتف — تابع التقدم في العمليات.") }
    }

    fun sendDriveFileToTelegram(file: DriveFileItem) = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.sendDriveFileToTelegram(file) }
            .onSuccess {
                _state.update {
                    it.copy(
                        isBusy = false,
                        messageAr = "جاري إرسال ${file.name} إلى تليجرام سحابياً."
                    )
                }
                refreshJobsOnce()
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر الإرسال إلى تليجرام."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun setTransferFolder(folderId: String?, folderName: String?) {
        _state.update { it.copy(transferFolderId = folderId, transferFolderName = folderName) }
    }

    fun togglePlaylistItem(url: String) {
        _state.update { cur ->
            val next = cur.selectedPlaylistUrls.toMutableSet()
            if (!next.add(url)) next.remove(url)
            cur.copy(selectedPlaylistUrls = next)
        }
    }

    fun selectAllPlaylistItems() {
        _state.update { cur ->
            val all = cur.inspectResult?.playlistItems?.map { it.url }?.toSet().orEmpty()
            cur.copy(selectedPlaylistUrls = all)
        }
    }

    fun clearPlaylistSelection() {
        _state.update { it.copy(selectedPlaylistUrls = emptySet()) }
    }

    fun setCreatePlaylistSubfolder(enabled: Boolean) {
        _state.update { it.copy(createPlaylistSubfolder = enabled) }
    }

    fun setDriveSort(sort: String) {
        _state.update { it.copy(driveSort = sort) }
        val open = _state.value.currentDriveFolder
        if (open != null) {
            openDriveFolder(open)
        } else {
            val sortedFolders = when (sort) {
                "name_asc" -> _state.value.folders.sortedBy { it.name.lowercase() }
                else -> _state.value.folders
            }
            _state.update { it.copy(folders = sortedFolders) }
        }
    }

    fun createFolder(name: String) = viewModelScope.launch {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@launch
        val parentId = _state.value.currentDriveFolder?.id
        _state.update { it.copy(isBusy = true) }
        runCatching { api.createDriveFolder(trimmed, parentId) }
            .onSuccess { folder ->
                _state.update {
                    it.copy(
                        isBusy = false,
                        folders = if (parentId == null) listOf(folder) + it.folders else it.folders,
                        messageAr = "تم إنشاء المجلد."
                    )
                }
                if (parentId != null) {
                    refreshCurrentDriveFolder()
                }
            }
            .onFailure {
                _state.update { it.copy(isBusy = false, messageAr = "تعذّر إنشاء المجلد.") }
            }
    }

    fun renameDriveItem(fileId: String, newName: String) = viewModelScope.launch {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return@launch
        _state.update { it.copy(isBusy = true) }
        runCatching { api.renameDriveFile(fileId, trimmed) }
            .onSuccess {
                _state.update { it.copy(isBusy = false, messageAr = "تم تغيير الاسم بنجاح.") }
                refreshCurrentDriveFolder()
                loadFolders()
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر تغيير الاسم."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun moveDriveItem(fileId: String, targetFolderId: String) = viewModelScope.launch {
        val currentParent = _state.value.currentDriveFolder?.id
        _state.update { it.copy(isBusy = true) }
        runCatching { api.moveDriveFile(fileId, targetFolderId, currentParent) }
            .onSuccess {
                _state.update { it.copy(isBusy = false, messageAr = "تم نقل الملف إلى المجلد المحدد.") }
                refreshCurrentDriveFolder()
                loadFolders()
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر نقل الملف."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun deleteDriveItem(fileId: String) = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.deleteDriveFile(fileId) }
            .onSuccess {
                _state.update { it.copy(isBusy = false, messageAr = "تم نقل العنصر إلى سلة المهملات في درايف.") }
                refreshCurrentDriveFolder()
                loadFolders()
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر حذف العنصر."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun loadYoutubeCookiesStatus() = viewModelScope.launch {
        runCatching { api.getYoutubeCookiesStatus() }
            .onSuccess { configured -> _state.update { it.copy(youtubeCookiesConfigured = configured) } }
    }

    fun saveYoutubeCookies(cookiesText: String) = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.saveYoutubeCookies(cookiesText) }
            .onSuccess {
                _state.update {
                    it.copy(
                        isBusy = false,
                        youtubeCookiesConfigured = true,
                        messageAr = "تم تفعيل كوكيز يوتيوب السحابي وحفظها لجميع الأصدقاء."
                    )
                }
            }
            .onFailure { err ->
                val msg = if (err is ApiException) err.messageAr else "تعذّر حفظ كوكيز يوتيوب."
                _state.update { it.copy(isBusy = false, messageAr = msg) }
            }
    }

    fun clearYoutubeCookies() = viewModelScope.launch {
        _state.update { it.copy(isBusy = true) }
        runCatching { api.clearYoutubeCookies() }
            .onSuccess {
                _state.update {
                    it.copy(
                        isBusy = false,
                        youtubeCookiesConfigured = false,
                        messageAr = "تم مسح كوكيز يوتيوب الاحتياطية."
                    )
                }
            }
            .onFailure {
                _state.update { it.copy(isBusy = false, messageAr = "تعذّر مسح الكوكيز.") }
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
                cachedCloudJobs = list.filterNot { hiddenLocalJobIds.contains(it.id) }
                _state.update { it.copy(serverOnline = true) }
                publishMergedJobs()
                val base = api.getServerUrl()
                for (job in list) {
                    if (!hiddenLocalJobIds.contains(job.id) && job.destination == "phone" && job.status == "completed" && autoDownloadedPhoneJobs.add(job.id)) {
                        api.markAutoDownloadedJobId(job.id)
                        val token = runCatching { api.getIdToken(false) }.getOrNull()
                        if (!token.isNullOrBlank()) {
                            val dlUrl = "$base/api/jobs/${job.id}/download"
                            val isAudio = job.fileName.endsWith(".mp3", true) || job.fileName.endsWith(".m4a", true)
                            enqueuePhoneDownload(
                                url = dlUrl,
                                title = job.fileName,
                                mimeType = if (isAudio) "audio/mp4" else "video/mp4",
                                extHint = if (isAudio) "m4a" else "mp4",
                                expectedBytes = job.totalBytes,
                                authToken = token,
                                userAgent = null
                            )
                            // Remove intermediate cloud phone-handoff job so only ONE card appears in JobsScreen
                            hiddenLocalJobIds.add(job.id)
                            api.addHiddenJobId(job.id)
                            cachedCloudJobs = cachedCloudJobs.filterNot { it.id == job.id }
                            publishMergedJobs()
                            viewModelScope.launch { runCatching { api.deleteJob(job.id) } }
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
                delay(4_000L)
            }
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
        jobsPollingJob?.cancel()
        autoInspectJob?.cancel()
    }
}
