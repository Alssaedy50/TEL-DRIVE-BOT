package com.alssaedy.teledrive.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import java.io.File
import org.json.JSONObject
import okhttp3.Request
import okhttp3.OkHttpClient
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.alssaedy.teledrive.worker.UpdateDownloadWorker
import com.alssaedy.teledrive.data.AppUpdateInfo
import com.alssaedy.teledrive.data.AppUpdateDownloadState
import com.alssaedy.teledrive.BuildConfig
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
import com.alssaedy.teledrive.study.*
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
    private val cleanedUpPhoneCloudJobs = mutableSetOf<String>()
    private val autoPushedLocalJobs = api.getAutoPushedJobIds()
    private val localJobMeta = api.getLocalJobMeta() // persisted workId -> (fileName, createdAt)
    private val localRetrySpecs = mutableMapOf<String, Pair<Boolean, Data>>()
    private var rawRootFolders: List<DriveFolder> = emptyList()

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

    private val updatePrefs by lazy {
        getApplication<Application>().getSharedPreferences(UpdateDownloadWorker.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val githubHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    init {
        checkServerHealth()
        observeLocalDownloads()
        initAppUpdater()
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
                        val meta = localJobMeta[idStr] ?: api.getLocalJobMeta()[idStr]?.also {
                            localJobMeta[idStr] = it
                        }
                        val prog = info.progress
                        val out = info.outputData
                        if (info.state == WorkInfo.State.SUCCEEDED) {
                            val cleanupId = out.getString(LocalDownloadWorker.KEY_CLEANUP_CLOUD_JOB_ID).orEmpty()
                            if (cleanupId.isNotBlank() && cleanedUpPhoneCloudJobs.add(cleanupId)) {
                                viewModelScope.launch { runCatching { api.cleanupPhoneTempJob(cleanupId) } }
                            }
                            val autoPushDest = out.getString(LocalDownloadWorker.KEY_AUTO_PUSH_DEST).orEmpty()
                            val savedUriForPush = out.getString(LocalDownloadWorker.KEY_SAVED_URI).orEmpty()
                            val handledInWorker = out.getBoolean(LocalDownloadWorker.KEY_AUTO_PUSH_HANDLED, false)
                            if (handledInWorker) {
                                if (autoPushedLocalJobs.add(idStr)) {
                                    api.markAutoPushedJobId(idStr)
                                }
                            } else if ((autoPushDest == "drive" || autoPushDest == "telegram") &&
                                savedUriForPush.isNotBlank() &&
                                autoPushedLocalJobs.add(idStr)
                            ) {
                                api.markAutoPushedJobId(idStr)
                                val pushName = out.getString(LocalDownloadWorker.KEY_FILE_NAME).orEmpty().ifBlank { meta?.first ?: "media.mp4" }
                                val pushMime = out.getString(LocalDownloadWorker.KEY_MIME_TYPE).orEmpty().ifBlank { "video/mp4" }
                                val pushBytes = out.getLong(LocalDownloadWorker.KEY_PROG_TOTAL, 0L)
                                handleSavedBlobTransfer(savedUriForPush, pushName, pushMime, pushBytes, autoPushDest)
                            }
                        }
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
                        val uploadTarget = prog.getString(LocalUploadWorker.KEY_TARGET)
                            ?: out.getString(LocalUploadWorker.KEY_TARGET)
                            ?: if (info.tags.contains("naqel_target_telegram")) "telegram"
                            else if (info.tags.contains("naqel_target_drive")) "drive"
                            else null
                        val isUpload = info.tags.contains(LocalUploadWorker.TAG_LOCAL_UPLOAD) || !uploadTarget.isNullOrBlank()
                        val errMsg = if (status == "failed") {
                            out.getString(LocalDownloadWorker.KEY_ERROR)
                                ?: if (isUpload) "تعذّر رفع الملف." else "تعذّر حفظ الملف على الهاتف."
                        } else null

                        val savedUri = out.getString(LocalDownloadWorker.KEY_SAVED_URI).orEmpty()
                        val savedMime = out.getString(LocalDownloadWorker.KEY_MIME_TYPE).orEmpty()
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

        // 2.5 On-device Facebook inspection (uses residential IP to extract real stream Content-Length & duration)
        if (com.alssaedy.teledrive.data.SocialMediaInspector.isFacebookUrl(url)) {
            val fbRes = runCatching { com.alssaedy.teledrive.data.SocialMediaInspector.inspectFacebook(url) }.getOrNull()
            if (fbRes != null) {
                val defaultQ = fbRes.formats.firstOrNull { it.quality == _state.value.selectedQuality }?.quality
                    ?: fbRes.formats.firstOrNull()?.quality
                    ?: "best"
                _state.update { it.copy(isInspecting = false, inspectResult = fbRes, selectedQuality = defaultQ) }
                return@launch
            }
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
                            extHint = when (s.selectedQuality) { "audio" -> "m4a"; "audio_mp3", "audio_low" -> "mp3"; else -> "mp4" },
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
                        extHint = when (s.selectedQuality) { "audio" -> "m4a"; "audio_mp3", "audio_low" -> "mp3"; else -> "mp4" },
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

    fun handleSavedBlobTransfer(
        savedUri: String,
        fileName: String,
        mimeType: String,
        sizeBytes: Long,
        destination: String
    ) {
        if (destination == "phone") {
            _state.update { it.copy(messageAr = "تم حفظ «$fileName» بنجاح في مجلد Downloads/ناقل.") }
            return
        }
        val s = _state.value
        if (destination == "drive" && !s.profile.driveLinked) {
            _state.update { it.copy(messageAr = "تم حفظ «$fileName» على الهاتف. اربط جوجل درايف من الإعدادات لرفعه.") }
            return
        }
        if (destination == "telegram" && !s.profile.telegramLinked) {
            _state.update { it.copy(messageAr = "تم حفظ «$fileName» على الهاتف. اربط تليجرام من الإعدادات لإرساله.") }
            return
        }
        val tempJob = TransferJob(
            id = "blob_${System.currentTimeMillis()}",
            source = "phone_local",
            destination = "phone",
            status = "completed",
            fileName = fileName,
            totalBytes = sizeBytes,
            bytesTransferred = sizeBytes,
            isLocal = true,
            localUri = savedUri,
            mimeType = mimeType
        )
        if (destination == "drive") {
            pushLocalJobToDrive(tempJob, s.transferFolderId ?: s.profile.settings.defaultFolderId)
            _state.update { it.copy(messageAr = "تم التقاط «$fileName» وجارٍ رفعه تلقائياً إلى جوجل درايف.") }
        } else {
            pushLocalJobToTelegram(tempJob)
            _state.update { it.copy(messageAr = "تم التقاط «$fileName» وجارٍ إرساله تلقائياً إلى تليجرام.") }
        }
    }

    private fun shouldUseOnDeviceBridge(item: DetectedMediaItem): Boolean {
        val low = item.url.lowercase()
        if (!low.startsWith("http")) return false
        if (item.ext.equals("m3u8", ignoreCase = true) || low.contains(".m3u8")) return false
        val refLow = item.referer.lowercase()
        if (refLow.contains("flow.google") || refLow.contains("labs.google") ||
            low.contains("flow.google") || low.contains("labs.google") ||
            low.contains("aisandbox") || low.contains("storage.googleapis.com") ||
            low.contains("googleusercontent.com") || low.contains("gvt1.com")
        ) {
            return true
        }
        if (item.cookies.isNotBlank() || item.sizeBytes > 0L) return true
        if (low.contains("signature=") || low.contains("x-goog-signature=") || low.contains("googleaccessid=")) {
            return true
        }
        return true
    }

    fun startBrowserMediaTransfer(item: DetectedMediaItem, destination: String) = viewModelScope.launch {
        val s = _state.value
        if (destination == "phone") {
            enqueuePhoneDownload(
                url = item.url,
                title = item.title,
                mimeType = item.mimeType.ifBlank { "application/octet-stream" },
                extHint = item.ext.ifBlank { "mp4" },
                expectedBytes = item.sizeBytes,
                authToken = null,
                userAgent = MOBILE_CHROME_UA,
                cookie = item.cookies.takeIf { it.isNotBlank() },
                referer = item.referer.takeIf { it.isNotBlank() }
            )
            _state.update { it.copy(messageAr = "بدأ التنزيل إلى الهاتف: ${item.title}") }
            return@launch
        }

        if (destination == "drive" && !s.profile.driveLinked) {
            _state.update { it.copy(messageAr = "يرجى ربط حساب جوجل درايف من الإعدادات أولاً.") }
            return@launch
        }
        if (destination == "telegram" && !s.profile.telegramLinked) {
            _state.update { it.copy(messageAr = "يرجى ربط حساب تليجرام من الإعدادات أولاً.") }
            return@launch
        }

        // Smart Cookie Bridge: direct media/files captured in the browser are fetched with session headers and auto-uploaded
        if (shouldUseOnDeviceBridge(item)) {
            val destLabel = if (destination == "drive") "جوجل درايف" else "تليجرام"
            val targetFolderId = if (destination == "drive") (s.transferFolderId ?: s.profile.settings.defaultFolderId) else null
            enqueuePhoneDownload(
                url = item.url,
                title = item.title,
                mimeType = item.mimeType.ifBlank { "video/mp4" },
                extHint = item.ext.ifBlank { "mp4" },
                expectedBytes = item.sizeBytes,
                authToken = null,
                userAgent = MOBILE_CHROME_UA,
                cookie = item.cookies.takeIf { it.isNotBlank() },
                referer = item.referer.takeIf { it.isNotBlank() },
                autoPushDest = destination,
                autoPushFolderId = targetFolderId
            )
            _state.update { it.copy(messageAr = "جارٍ جلب «${item.title}» عبر جلستك ثم رفعه تلقائياً إلى $destLabel.") }
            return@launch
        }

        _state.update { it.copy(isBusy = true) }
        runCatching {
            api.startCloudJob(
                url = item.url,
                destination = destination,
                quality = if (item.isAudio) "audio" else "best",
                title = item.title,
                estimatedBytes = item.sizeBytes,
                folderId = if (destination == "drive") (s.transferFolderId ?: s.profile.settings.defaultFolderId) else null,
                folderName = if (destination == "drive") (s.transferFolderName ?: s.profile.settings.defaultFolderName) else null
            )
        }.onSuccess {
            val destLabel = if (destination == "drive") "جوجل درايف" else "تليجرام"
            _state.update {
                it.copy(
                    isBusy = false,
                    messageAr = "تمت إضافة «${item.title}» إلى طابور النقل السحابي ($destLabel)."
                )
            }
            refreshJobsOnce()
        }.onFailure { err ->
            val msg = if (err is ApiException) err.messageAr else "تعذّر إرسال الملف للسحابة."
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
        fallbackUrl: String? = null,
        cleanupCloudJobId: String? = null,
        cookie: String? = null,
        referer: String? = null,
        autoPushDest: String? = null,
        autoPushFolderId: String? = null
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
        if (!cleanupCloudJobId.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_CLEANUP_CLOUD_JOB_ID, cleanupCloudJobId)
        }
        if (!userAgent.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_USER_AGENT, userAgent)
        }
        if (!cookie.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_COOKIE, cookie)
        }
        if (!referer.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_REFERER, referer)
        }
        if (!autoPushDest.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_AUTO_PUSH_DEST, autoPushDest)
        }
        if (!autoPushFolderId.isNullOrBlank()) {
            builder.putString(LocalDownloadWorker.KEY_AUTO_PUSH_FOLDER_ID, autoPushFolderId)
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
        val inputData = builder.build()
        val req = OneTimeWorkRequestBuilder<LocalDownloadWorker>()
            .addTag(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
            .setConstraints(netConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
            .setInputData(inputData)
            .build()
        val nowTs = System.currentTimeMillis()
        val reqId = req.id.toString()
        localJobMeta[reqId] = finalName to nowTs
        localRetrySpecs[reqId] = false to inputData
        api.saveLocalJobMeta(reqId, finalName, nowTs)
        val uniqueName = "naqel_dl_${(url + "|" + finalName).hashCode()}"
        workManager.enqueueUniqueWork(uniqueName, ExistingWorkPolicy.KEEP, req)
    }

    fun performJobAction(jobId: String, action: String) = viewModelScope.launch {
        val local = cachedLocalJobs.firstOrNull { it.id == jobId }
        if (local != null) {
            when (action) {
                "cancel" -> runCatching { workManager.cancelWorkById(UUID.fromString(jobId)) }
                "retry" -> {
                    val spec = localRetrySpecs[jobId]
                    if (spec == null) {
                        _state.update { it.copy(messageAr = "انتهت بيانات إعادة المحاولة لهذه العملية، أعد إرسال الطلب.") }
                        return@launch
                    }
                    hiddenLocalJobIds.add(jobId)
                    api.addHiddenJobId(jobId)
                    runCatching { workManager.cancelWorkById(UUID.fromString(jobId)) }
                    cachedLocalJobs = cachedLocalJobs.filterNot { it.id == jobId }
                    publishMergedJobs()

                    val netConstraints = Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                    val (isUpload, inputData) = spec
                    val req = if (isUpload) {
                        val retryTarget = inputData.getString(LocalUploadWorker.KEY_TARGET) ?: "drive"
                        OneTimeWorkRequestBuilder<LocalUploadWorker>()
                            .addTag(LocalUploadWorker.TAG_LOCAL_UPLOAD)
                            .addTag(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
                            .addTag("naqel_target_$retryTarget")
                            .setConstraints(netConstraints)
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
                            .setInputData(inputData)
                            .build()
                    } else {
                        OneTimeWorkRequestBuilder<LocalDownloadWorker>()
                            .addTag(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
                            .setConstraints(netConstraints)
                            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
                            .setInputData(inputData)
                            .build()
                    }
                    val nowTs = System.currentTimeMillis()
                    val newId = req.id.toString()
                    localJobMeta[newId] = local.fileName to nowTs
                    localRetrySpecs[newId] = spec
                    api.saveLocalJobMeta(newId, local.fileName, nowTs)
                    workManager.enqueueUniqueWork("naqel_retry_$newId", ExistingWorkPolicy.REPLACE, req)
                    _state.update { it.copy(messageAr = "تمت إعادة جدولة: ${local.fileName}") }
                }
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
            val (_, msg) = api.wakeCloudWorker()
            _state.update { it.copy(messageAr = msg) }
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
            .onSuccess { list ->
                rawRootFolders = list
                val sorted = if (_state.value.driveSort == "name_asc") {
                    list.sortedBy { it.name.lowercase() }
                } else {
                    list
                }
                _state.update { it.copy(folders = sorted) }
            }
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
        enqueueLocalUriUpload(
            uriStr = job.localUri,
            fileName = job.fileName,
            mimeType = job.mimeType,
            totalBytes = job.totalBytes,
            target = target,
            folderId = folderId,
            uniqueKey = "naqel_up_${job.id}_$target"
        )
    }

    private fun enqueueLocalUriUpload(
        uriStr: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        target: String,
        folderId: String?,
        uniqueKey: String
    ) {
        val data = Data.Builder()
            .putString(LocalUploadWorker.KEY_URI, uriStr)
            .putString(LocalUploadWorker.KEY_FILE_NAME, fileName)
            .putString(LocalUploadWorker.KEY_MIME_TYPE, mimeType)
            .putString(LocalUploadWorker.KEY_TARGET, target)
            .putLong(LocalUploadWorker.KEY_TOTAL_BYTES, totalBytes)
        if (!folderId.isNullOrBlank()) {
            data.putString(LocalUploadWorker.KEY_FOLDER_ID, folderId)
        }
        val inputData = data.build()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val req = OneTimeWorkRequestBuilder<LocalUploadWorker>()
            .addTag(LocalUploadWorker.TAG_LOCAL_UPLOAD)
            .addTag(LocalDownloadWorker.TAG_LOCAL_DOWNLOAD)
            .addTag("naqel_target_$target")
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
            .setInputData(inputData)
            .build()
        val nowTs = System.currentTimeMillis()
        val reqId = req.id.toString()
        localJobMeta[reqId] = fileName to nowTs
        localRetrySpecs[reqId] = true to inputData
        api.saveLocalJobMeta(reqId, fileName, nowTs)
        workManager.enqueueUniqueWork(uniqueKey, ExistingWorkPolicy.KEEP, req)
        val label = if (target == "telegram") "تليجرام" else "درايف"
        _state.update { it.copy(messageAr = "بدأ الرفع في الخلفية إلى $label — يستمر حتى عند الخروج أو انقطاع الإنترنت.") }
    }

    fun uploadPickedLocalFile(uri: Uri) {
        val s = _state.value
        val target = if (s.selectedDestination == "telegram") "telegram" else "drive"
        if (target == "drive" && !s.profile.driveLinked) {
            _state.update { it.copy(messageAr = "يرجى ربط حساب درايف من الإعدادات أولاً.") }
            return
        }
        if (target == "telegram" && !s.profile.telegramLinked) {
            _state.update { it.copy(messageAr = "يرجى ربط تليجرام من الإعدادات أولاً.") }
            return
        }
        val ctx = getApplication<Application>()
        val cr = ctx.contentResolver
        runCatching {
            cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        var displayName = "ملف_${System.currentTimeMillis()}"
        var sizeBytes = 0L
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !c.isNull(nameIdx)) {
                        val n = c.getString(nameIdx)
                        if (!n.isNullOrBlank()) displayName = n
                    }
                    if (sizeIdx >= 0 && !c.isNull(sizeIdx)) {
                        sizeBytes = c.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }
        val mimeType = cr.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
        val folderId = if (target == "drive") (s.transferFolderId ?: s.profile.settings.defaultFolderId) else null
        enqueueLocalUriUpload(
            uriStr = uri.toString(),
            fileName = displayName,
            mimeType = mimeType,
            totalBytes = sizeBytes,
            target = target,
            folderId = folderId,
            uniqueKey = "naqel_pick_${UUID.randomUUID()}_$target"
        )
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
            val baseList = if (rawRootFolders.isNotEmpty()) rawRootFolders else _state.value.folders
            val sortedFolders = when (sort) {
                "name_asc" -> baseList.sortedBy { it.name.lowercase() }
                else -> baseList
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
                if (parentId == null) {
                    rawRootFolders = listOf(folder) + rawRootFolders
                }
                _state.update {
                    it.copy(
                        isBusy = false,
                        folders = if (parentId == null) {
                            if (it.driveSort == "name_asc") rawRootFolders.sortedBy { f -> f.name.lowercase() }
                            else rawRootFolders
                        } else it.folders,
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
                            val isMp3 = job.fileName.endsWith(".mp3", true)
                            val isM4a = job.fileName.endsWith(".m4a", true)
                            enqueuePhoneDownload(
                                url = dlUrl,
                                title = job.fileName,
                                mimeType = when {
                                    isMp3 -> "audio/mpeg"
                                    isM4a -> "audio/mp4"
                                    else -> "video/mp4"
                                },
                                extHint = when {
                                    isMp3 -> "mp3"
                                    isM4a -> "m4a"
                                    else -> "mp4"
                                },
                                expectedBytes = job.totalBytes,
                                authToken = token,
                                userAgent = null,
                                cleanupCloudJobId = job.id
                            )
                            // Hide intermediate cloud phone-handoff card locally (keep Firestore doc alive so LocalDownloadWorker can stream & resume without HTTP 404)
                            hiddenLocalJobIds.add(job.id)
                            api.addHiddenJobId(job.id)
                            cachedCloudJobs = cachedCloudJobs.filterNot { it.id == job.id }
                            publishMergedJobs()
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

    private fun initAppUpdater() {
        val autoEnabled = updatePrefs.getBoolean("auto_check_updates", true)
        _state.update {
            it.copy(
                autoCheckUpdates = autoEnabled,
                updateDownload = readSavedUpdateDownloadState()
            )
        }
        observeUpdateDownload()
        if (autoEnabled) {
            val lastCheck = updatePrefs.getLong("last_update_check_at", 0L)
            if (System.currentTimeMillis() - lastCheck > 4L * 60L * 60L * 1000L) {
                checkForAppUpdates(silent = true)
            }
        }
    }

    private fun readSavedUpdateDownloadState(): AppUpdateDownloadState {
        val status = updatePrefs.getString("dl_status", "idle") ?: "idle"
        val fileName = updatePrefs.getString("dl_file_name", "") ?: ""
        val savedPath = updatePrefs.getString("dl_saved_path", "") ?: ""
        val validStatus = if (status == "completed" && savedPath.isNotBlank() && !File(savedPath).exists()) {
            "idle"
        } else {
            status
        }
        return AppUpdateDownloadState(
            status = validStatus,
            format = updatePrefs.getString("dl_format", "apk") ?: "apk",
            versionTag = updatePrefs.getString("dl_version", "") ?: "",
            fileName = fileName,
            url = updatePrefs.getString("dl_url", "") ?: "",
            bytesDownloaded = updatePrefs.getLong("dl_bytes", 0L),
            totalBytes = updatePrefs.getLong("dl_total", 0L),
            speedBps = updatePrefs.getLong("dl_speed", 0L),
            savedPath = savedPath,
            errorAr = updatePrefs.getString("dl_error", "")?.takeIf { it.isNotBlank() }
        )
    }

    private fun observeUpdateDownload() {
        viewModelScope.launch {
            workManager.getWorkInfosForUniqueWorkFlow(UpdateDownloadWorker.UNIQUE_WORK_NAME)
                .collectLatest { infos ->
                    val saved = readSavedUpdateDownloadState()
                    val info = infos.firstOrNull()
                    if (info == null) {
                        _state.update { it.copy(updateDownload = saved) }
                        return@collectLatest
                    }
                    val updated = when (info.state) {
                        WorkInfo.State.RUNNING -> {
                            val p = info.progress
                            val bytes = p.getLong(UpdateDownloadWorker.KEY_BYTES_DOWNLOADED, saved.bytesDownloaded)
                            val total = p.getLong(UpdateDownloadWorker.KEY_TOTAL_BYTES, saved.totalBytes)
                            val speed = p.getLong(UpdateDownloadWorker.KEY_SPEED_BPS, saved.speedBps)
                            saved.copy(
                                status = "downloading",
                                bytesDownloaded = bytes,
                                totalBytes = total,
                                speedBps = speed,
                                errorAr = null
                            )
                        }
                        WorkInfo.State.ENQUEUED -> {
                            if (saved.status == "interrupted") saved else saved.copy(status = "downloading")
                        }
                        WorkInfo.State.SUCCEEDED -> {
                            val outPath = info.outputData.getString(UpdateDownloadWorker.KEY_SAVED_PATH)
                                ?.takeIf { it.isNotBlank() } ?: saved.savedPath
                            saved.copy(status = "completed", savedPath = outPath, speedBps = 0L, errorAr = null)
                        }
                        WorkInfo.State.CANCELLED -> {
                            if (saved.status == "cancelled" || saved.status == "idle") {
                                AppUpdateDownloadState()
                            } else {
                                saved.copy(status = "paused", speedBps = 0L)
                            }
                        }
                        WorkInfo.State.FAILED -> {
                            if (saved.status == "paused" || saved.status == "cancelled" || saved.status == "idle") {
                                saved
                            } else {
                                saved.copy(status = "interrupted", speedBps = 0L)
                            }
                        }
                        else -> saved
                    }
                    _state.update { it.copy(updateDownload = updated) }
                }
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        updatePrefs.edit().putBoolean("auto_check_updates", enabled).apply()
        _state.update { it.copy(autoCheckUpdates = enabled) }
        if (enabled && _state.value.appUpdateInfo == null) {
            checkForAppUpdates(silent = true)
        }
    }

    private fun compareSemVer(remote: String, current: String): Int {
        val r = remote.trim().removePrefix("v").removePrefix("V").split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val c = current.trim().removePrefix("v").removePrefix("V").split(".").map { it.filter { ch -> ch.isDigit() }.toIntOrNull() ?: 0 }
        val maxLen = maxOf(r.size, c.size)
        for (i in 0 until maxLen) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv.compareTo(cv)
        }
        return 0
    }

    fun checkForAppUpdates(silent: Boolean = false) {
        if (_state.value.isCheckingUpdates) return
        viewModelScope.launch {
            _state.update { it.copy(isCheckingUpdates = true, appUpdateErrorAr = null) }
            try {
                val info = withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url("https://api.github.com/repos/Alssaedy50/TEL-DRIVE-BOT/releases/latest")
                        .header("Accept", "application/vnd.github+json")
                        .header("User-Agent", "Naqel-Android-Updater/1.0")
                        .build()
                    githubHttpClient.newCall(req).execute().use { res ->
                        if (!res.isSuccessful) throw Exception("HTTP ${res.code}")
                        val obj = JSONObject(res.body?.string().orEmpty())
                        val tag = obj.optString("tag_name").trim()
                        val ver = tag.removePrefix("v").removePrefix("V")
                        val notes = obj.optString("body").trim()
                        val pub = obj.optString("published_at").take(10)
                        val assets = obj.optJSONArray("assets")
                        var apkUrl = ""
                        var apkName = "Naqel-$tag.apk"
                        var apkSize = 0L
                        var zipUrl = ""
                        var zipName = "Naqel-$tag.zip"
                        var zipSize = 0L
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val a = assets.getJSONObject(i)
                                val name = a.optString("name")
                                val dlUrl = a.optString("browser_download_url")
                                val sz = a.optLong("size", 0L)
                                when {
                                    name.endsWith(".apk", ignoreCase = true) -> {
                                        apkUrl = dlUrl; apkName = name; apkSize = sz
                                    }
                                    name.endsWith(".zip", ignoreCase = true) -> {
                                        zipUrl = dlUrl; zipName = name; zipSize = sz
                                    }
                                }
                            }
                        }
                        if (zipUrl.isBlank()) {
                            zipUrl = obj.optString("zipball_url")
                            zipName = "Naqel-$tag-source.zip"
                        }
                        AppUpdateInfo(
                            tagName = tag,
                            versionName = ver,
                            releaseNotes = notes,
                            publishedAt = pub,
                            apkUrl = apkUrl,
                            apkName = apkName,
                            apkSizeBytes = apkSize,
                            zipUrl = zipUrl,
                            zipName = zipName,
                            zipSizeBytes = zipSize,
                            hasNewerVersion = compareSemVer(ver, BuildConfig.VERSION_NAME) > 0
                        )
                    }
                }
                updatePrefs.edit().putLong("last_update_check_at", System.currentTimeMillis()).apply()
                _state.update {
                    it.copy(
                        isCheckingUpdates = false,
                        appUpdateInfo = info,
                        appUpdateErrorAr = null,
                        messageAr = if (!silent) {
                            if (info.hasNewerVersion) "يتوفر تحديث جديد: ${info.tagName}" else "تطبيق ناقل محدّث إلى أحدث إصدار (v${BuildConfig.VERSION_NAME})."
                        } else if (info.hasNewerVersion) {
                            "يتوفر تحديث جديد لتطبيق ناقل (${info.tagName}) في الإعدادات."
                        } else {
                            it.messageAr
                        }
                    )
                }
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isCheckingUpdates = false,
                        appUpdateErrorAr = if (!silent) "تعذّر فحص تحديثات GitHub حالياً، تحقق من اتصال الإنترنت." else null
                    )
                }
            }
        }
    }

    fun startUpdateDownload(format: String) {
        val info = _state.value.appUpdateInfo ?: return
        val isZip = format.equals("zip", ignoreCase = true)
        val url = if (isZip) info.zipUrl else info.apkUrl
        val fileName = if (isZip) info.zipName else info.apkName
        val expectedSize = if (isZip) info.zipSizeBytes else info.apkSizeBytes
        if (url.isBlank()) {
            _state.update { it.copy(messageAr = "رابط ملف التحديث غير متوفر لهذا الإصدار.") }
            return
        }
        enqueueUpdateWorker(url, fileName, if (isZip) "zip" else "apk", info.tagName, expectedSize)
    }

    fun resumeUpdateDownload() {
        val dl = _state.value.updateDownload
        if (dl.url.isBlank() || dl.fileName.isBlank()) return
        enqueueUpdateWorker(dl.url, dl.fileName, dl.format, dl.versionTag, dl.totalBytes)
    }

    private fun enqueueUpdateWorker(
        url: String,
        fileName: String,
        format: String,
        versionTag: String,
        expectedBytes: Long
    ) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val data = Data.Builder()
            .putString(UpdateDownloadWorker.KEY_URL, url)
            .putString(UpdateDownloadWorker.KEY_FILE_NAME, fileName)
            .putString(UpdateDownloadWorker.KEY_FORMAT, format)
            .putString(UpdateDownloadWorker.KEY_VERSION, versionTag)
            .putLong(UpdateDownloadWorker.KEY_EXPECTED_BYTES, expectedBytes)
            .build()
        val request = OneTimeWorkRequestBuilder<UpdateDownloadWorker>()
            .setConstraints(constraints)
            .setInputData(data)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        updatePrefs.edit()
            .putString("dl_status", "downloading")
            .putString("dl_url", url)
            .putString("dl_file_name", fileName)
            .putString("dl_format", format)
            .putString("dl_version", versionTag)
            .putLong("dl_total", expectedBytes)
            .putString("dl_error", "")
            .apply()

        workManager.enqueueUniqueWork(
            UpdateDownloadWorker.UNIQUE_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
        _state.update {
            it.copy(
                updateDownload = it.updateDownload.copy(
                    status = "downloading",
                    url = url,
                    fileName = fileName,
                    format = format,
                    versionTag = versionTag,
                    totalBytes = expectedBytes,
                    errorAr = null
                ),
                messageAr = "بدأ تحميل التحديث ($fileName) مع دعم الإكمال التلقائي."
            )
        }
    }

    fun pauseUpdateDownload() {
        updatePrefs.edit().putString("dl_status", "paused").putLong("dl_speed", 0L).apply()
        workManager.cancelUniqueWork(UpdateDownloadWorker.UNIQUE_WORK_NAME)
        _state.update {
            it.copy(
                updateDownload = it.updateDownload.copy(status = "paused", speedBps = 0L),
                messageAr = "تم إيقاف تحميل التحديث مؤقتاً، يمكنك الاستئناف من نفس النقطة."
            )
        }
    }

    fun cancelUpdateDownload() {
        val fileName = _state.value.updateDownload.fileName.ifBlank {
            updatePrefs.getString("dl_file_name", "") ?: ""
        }
        updatePrefs.edit()
            .putString("dl_status", "cancelled")
            .putLong("dl_bytes", 0L)
            .putLong("dl_total", 0L)
            .putLong("dl_speed", 0L)
            .putString("dl_saved_path", "")
            .putString("dl_error", "")
            .apply()
        workManager.cancelUniqueWork(UpdateDownloadWorker.UNIQUE_WORK_NAME)
        if (fileName.isNotBlank()) {
            val updatesDir = File(
                getApplication<Application>().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "updates"
            )
            File(updatesDir, "$fileName.part").delete()
        }
        _state.update {
            it.copy(
                updateDownload = AppUpdateDownloadState(),
                messageAr = "تم إلغاء تحميل التحديث."
            )
        }
    }

    // ==================== Owner-Only StudyAlert & MEDBOT-JS Bridge ====================

    private val studyAlarmStore by lazy { StudyAlarmStore(getApplication()) }

    fun refreshStudyAssistant() {
        val localSettings = studyAlarmStore.loadSettings()
        val cachedEvents = studyAlarmStore.loadCachedEvents()
        _state.update { it.copy(studyAlarmSettings = localSettings, studyEvents = it.studyEvents.ifEmpty { cachedEvents }, studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val health = api.getStudyHealth()
                val events = api.getStudyEvents()
                val channels = api.getStudyChannels()
                val fwdCfg = api.getStudyForwardConfig()
                val logs = api.getStudyForwardLogs()
                val tasks = runCatching { api.getStudyTasks() }.getOrDefault(emptyList())
                studyAlarmStore.saveCachedEvents(events)
                val scheduled = StudyNotificationHelper.scheduleAllAlarms(getApplication(), events, localSettings)
                _state.update {
                    it.copy(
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
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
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
                _state.update { it.copy(studyBusy = false, studyHealth = health, messageAr = "تم حفظ وتشفير المفاتيح في السحابة ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حفظ المفاتيح.") }
            }
        }
    }

    private suspend fun awaitStudyTaskIfQueued(resp: JSONObject, successLabel: String): String {
        val queued = resp.optBoolean("queued", false)
        val taskId = resp.optString("taskId", "")
        if (!queued || taskId.isBlank()) return successLabel

        // Bounded poll (up to ~75s) for GitHub Actions worker completion
        repeat(25) {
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
                _state.update { it.copy(studyBusy = false, messageAr = "تمت إضافة الموعد وتحديث المنبهات ✓") }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت إضافة الموعد.") }
            }
        }
    }

    fun analyzeStudyDirect(channelTitle: String, text: String, fileUri: Uri?) {
        if (text.isBlank() && fileUri == null) {
            showMessage("أدخل نصاً أو اختر صورة جدول/ملف PDF أولاً.")
            return
        }
        _state.update { it.copy(studyBusy = true) }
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
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر تحليل المحتوى.") }
            }
        }
    }

    fun deleteStudyKey(keyName: String, labelAr: String) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.deleteStudyKey(keyName)
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyHealth = health, messageAr = "تم حذف $labelAr ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حذف المفتاح.") }
            }
        }
    }

    fun clearStudyCooldown() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.clearStudyCooldown()
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyHealth = health, messageAr = "تمت إزالة التهدئة ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت إزالة التهدئة.") }
            }
        }
    }

    fun logoutStudyTg() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.logoutStudyTg()
                _state.update { it.copy(studyBusy = false, messageAr = "تم فصل حساب تليجرام الشخصي وحذف الجلسة ✓") }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر فصل الحساب.") }
            }
        }
    }

    fun resetStudyForwardDedup() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.resetStudyForwardDedup()
                _state.update { it.copy(studyBusy = false, messageAr = "تمت إعادة ضبط ذاكرة الفحص ✓ يمكنك إعادة فحص القنوات الآن.") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت إعادة الضبط.") }
            }
        }
    }

    fun approveStudyForwardLog(logId: String, contextHeader: String?) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.approveStudyForwardLog(logId, contextHeader)
                val msg = awaitStudyTaskIfQueued(resp, "تم التحويل اليدوي إلى MEDBOT ✓")
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر التحويل اليدوي.") }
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
                _state.update { it.copy(studyBusy = false, messageAr = "تم إلغاء $cancelled مهمة معلّقة ✓") }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر إلغاء المهام.") }
            }
        }
    }

    fun sendStudyTgCode(phone: String) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.sendStudyTgCode(phone)
                val msg = awaitStudyTaskIfQueued(resp, "تم إرسال رمز التحقق إلى حسابك في تليجرام ✓")
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر إرسال الرمز.") }
            }
        }
    }

    fun verifyStudyTgCode(phone: String, code: String, password: String?) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.verifyStudyTgCode(phone, code, password)
                val msg = awaitStudyTaskIfQueued(resp, "تم تسجيل الدخول وحفظ الجلسة مشفرة ✓")
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر التحقق من الرمز.") }
            }
        }
    }

    fun refreshStudyChannels() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.refreshStudyChannels()
                val msg = awaitStudyTaskIfQueued(resp, "تم تحديث قائمة قنواتك ✓")
                val channels = api.getStudyChannels()
                _state.update { it.copy(studyBusy = false, studyChannels = channels, messageAr = msg) }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر جلب القنوات.") }
            }
        }
    }

    fun saveStudyChannels(ids: List<String>) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.selectStudyChannels(ids)
                val channels = api.getStudyChannels()
                val health = api.getStudyHealth()
                _state.update { it.copy(studyBusy = false, studyChannels = channels, studyHealth = health, messageAr = "تم تفعيل مراقبة ${ids.size} قناة ✓") }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حفظ القنوات.") }
            }
        }
    }

    fun syncStudyEventsNow() {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.triggerStudySync()
                val msg = awaitStudyTaskIfQueued(resp, "اكتملت مزامنة المواعيد ✓")
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّرت المزامنة.") }
            }
        }
    }

    fun saveStudyForwardConfig(cfg: StudyForwardConfig) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                api.saveStudyForwardConfig(cfg)
                val health = api.getStudyHealth()
                _state.update {
                    it.copy(
                        studyBusy = false,
                        studyForwardConfig = cfg,
                        studyHealth = health,
                        messageAr = if (cfg.dryRun) "تم الحفظ في وضع المعاينة الآمن (Dry Run) ✓" else "تم حفظ وتفعيل التحويل الذكي إلى MEDBOT ✓"
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر حفظ الإعدادات.") }
            }
        }
    }

    fun runStudyForwardNow(force: Boolean) {
        _state.update { it.copy(studyBusy = true) }
        viewModelScope.launch {
            runCatching {
                val resp = api.triggerStudyForwardRun(force)
                val msg = awaitStudyTaskIfQueued(resp, "اكتمل فحص التحويل إلى MEDBOT ✓")
                _state.update { it.copy(studyBusy = false, messageAr = msg) }
                refreshStudyAssistant()
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر تشغيل التحويل.") }
            }
        }
    }

    fun testStudyForwardFilter(channel: String, kind: String, fileName: String, text: String, ctxBefore: String, excludeRules: String) {
        _state.update { it.copy(studyBusy = true, studyForwardTestResult = null) }
        viewModelScope.launch {
            runCatching {
                val res = api.testStudyForwardFilter(channel, kind, fileName, text, ctxBefore, excludeRules)
                _state.update { it.copy(studyBusy = false, studyForwardTestResult = res) }
            }.onFailure { err ->
                _state.update { it.copy(studyBusy = false, messageAr = (err as? ApiException)?.messageAr ?: "تعذّر اختبار الفلتر.") }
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
}
