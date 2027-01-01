package com.alssaedy.teledrive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.lifecycleScope
import com.alssaedy.teledrive.studio.DocumentStudioEngine
import com.alssaedy.teledrive.studio.DocumentStudioScreen
import com.alssaedy.teledrive.studio.DocumentViewerDialog
import com.alssaedy.teledrive.study.StudyAssistantDialog
import com.alssaedy.teledrive.study.StudyAssistantViewModel
import com.alssaedy.teledrive.ui.*
import com.alssaedy.teledrive.ui.theme.AccentPillBg
import com.alssaedy.teledrive.ui.theme.BrandBlue
import com.alssaedy.teledrive.ui.theme.CardDark
import com.alssaedy.teledrive.ui.theme.TeleDriveTheme
import com.alssaedy.teledrive.ui.theme.TextMuted
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()
    private val studyViewModel: StudyAssistantViewModel by viewModels()
    private val sharedStudioImages = mutableStateOf<List<Uri>>(emptyList())
    private val openStudioRequested = mutableStateOf(false)
    private val openStudyRequested = mutableStateOf(false)
    private val externalViewerPdf = mutableStateOf<Pair<Uri, String>?>(null)
    private val browserController: SmartBrowserStateHolder by lazy { SmartBrowserStateHolder(applicationContext) }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingIntent(intent)
        requestNotificationsIfNeeded()

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                TeleDriveTheme {
                    val state by viewModel.state.collectAsState()
                    val studyState by studyViewModel.state.collectAsState()
                    val context = LocalContext.current
                    val snackbarHostState = remember { SnackbarHostState() }

                    val driveAuthLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.StartIntentSenderForResult()
                    ) { result ->
                        runCatching {
                            val authResult = Identity.getAuthorizationClient(context)
                                .getAuthorizationResultFromIntent(result.data)
                            val code = authResult.serverAuthCode
                            if (!code.isNullOrBlank()) {
                                viewModel.handleDriveAuthCode(code)
                            }
                        }.onFailure {
                            viewModel.showMessage("تعذّر إتمام ربط درايف.")
                        }
                    }

                    val filePickerLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.OpenDocument()
                    ) { uri ->
                        if (uri != null) {
                            viewModel.uploadPickedLocalFile(uri)
                        }
                    }

                    val launchDriveAuthorization: () -> Unit = {
                        startBrowserGoogleAuth()
                    }

                    LaunchedEffect(state.messageAr) {
                        state.messageAr?.let {
                            snackbarHostState.showSnackbar(it)
                            viewModel.clearMessage()
                        }
                    }

                    LaunchedEffect(studyState.messageAr) {
                        studyState.messageAr?.let {
                            snackbarHostState.showSnackbar(it)
                            studyViewModel.clearMessage()
                        }
                    }

                    if (!state.isSignedIn) {
                        Box(modifier = Modifier.fillMaxSize()) {
                        SignInScreen(
                            isFirebaseConfigured = state.isFirebaseConfigured,
                            isBusy = state.isBusy,
                            onGoogleSignIn = { startGoogleSignIn() },
                            onPreviewMode = { viewModel.enterPreviewMode() }
                        )
                        externalViewerPdf.value?.let { (pdfUri, pdfTitle) ->
                            DocumentViewerDialog(
                                pdfUri = pdfUri,
                                title = pdfTitle,
                                onDismiss = { externalViewerPdf.value = null },
                                onMessage = viewModel::showMessage
                            )
                        }
                        }
                    } else {
                        var activeTab by rememberSaveable { mutableIntStateOf(0) }
                        var activePdfViewer by remember { mutableStateOf<Pair<Uri, String>?>(null) }
                        val extPdf by externalViewerPdf
                        LaunchedEffect(extPdf) {
                            if (extPdf != null) {
                                activePdfViewer = extPdf
                                externalViewerPdf.value = null
                            }
                        }
                        var pendingEditPdfUri by remember { mutableStateOf<Uri?>(null) }
                        Box(modifier = Modifier.fillMaxSize()) {
                        Scaffold(
                            bottomBar = {
                                NavigationBar(containerColor = CardDark, tonalElevation = 0.dp) {
                                    val studioJump by openStudioRequested
                                    LaunchedEffect(studioJump) {
                                        if (studioJump) {
                                            activeTab = 5
                                            openStudioRequested.value = false
                                        }
                                    }
                                    val tabs = listOf(
                                        Triple(0, ArabicText.NAV_HOME, Icons.Rounded.Home),
                                        Triple(1, ArabicText.NAV_BROWSER, Icons.Rounded.Public),
                                        Triple(2, ArabicText.NAV_JOBS, Icons.Rounded.Sync),
                                        Triple(3, ArabicText.NAV_DRIVE, Icons.Rounded.Folder),
                                        Triple(5, ArabicText.NAV_STUDIO, Icons.Rounded.Description),
                                        Triple(4, ArabicText.NAV_SETTINGS, Icons.Rounded.Settings)
                                    )
                                    tabs.forEach { (index, label, icon) ->
                                        NavigationBarItem(
                                            selected = activeTab == index,
                                            onClick = { activeTab = index; if (index == 4) viewModel.checkServerHealth() },
                                            icon = { Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp)) },
                                            label = { Text(label, fontSize = 10.sp, maxLines = 1) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = BrandBlue,
                                                selectedTextColor = BrandBlue,
                                                indicatorColor = AccentPillBg,
                                                unselectedIconColor = TextMuted,
                                                unselectedTextColor = TextMuted
                                            )
                                        )
                                    }
                                }
                            }
                        ) { padding ->
                            Box(modifier = Modifier.padding(padding)) {
                                when (activeTab) {
                                    0 -> HomeScreen(
                                        state = state,
                                        onUrlChange = viewModel::setInputUrl,
                                        onDestinationChange = viewModel::setDestination,
                                        onQualityChange = viewModel::setQuality,
                                        onSelectTransferFolder = viewModel::setTransferFolder,
                                        onListSubfolders = viewModel::listSubfolders,
                                        onTogglePlaylistItem = viewModel::togglePlaylistItem,
                                        onSelectAllPlaylist = viewModel::selectAllPlaylistItems,
                                        onClearPlaylist = viewModel::clearPlaylistSelection,
                                        onTogglePlaylistSubfolder = viewModel::setCreatePlaylistSubfolder,
                                        onPickLocalFile = { filePickerLauncher.launch(arrayOf("*/*")) },
                                        onInspect = { viewModel.inspectUrl(false) },
                                        onStart = viewModel::startTransfer
                                    )
                                    1 -> SmartBrowserScreen(
                                        controller = browserController,
                                        onTransferDetected = { item, dest ->
                                            viewModel.startBrowserMediaTransfer(item, dest)
                                        },
                                        onBlobFileSaved = viewModel::handleSavedBlobTransfer,
                                        onStatusMessage = viewModel::showMessage,
                                        onSendPageToCloud = { pageUrl ->
                                            viewModel.setInputUrl(pageUrl)
                                            activeTab = 0
                                            viewModel.inspectUrl(false)
                                        },
                                        onSendImageToStudio = { imgUrl, ref, ck, title ->
                                            viewModel.downloadBrowserImageToStudio(imgUrl, ref, ck, title) { uri ->
                                                sharedStudioImages.value = sharedStudioImages.value + uri
                                                activeTab = 5
                                            }
                                        }
                                    )
                                    2 -> JobsScreen(
                                        jobs = state.jobs,
                                        onAction = viewModel::performJobAction,
                                        onDelete = viewModel::deleteJob,
                                        onBatchAction = viewModel::performBatchJobAction,
                                        onBatchDelete = viewModel::deleteJobs,
                        onWakeCloudWorker = viewModel::wakeCloudWorker,
                                        onPushToDrive = { viewModel.pushLocalJobToDrive(it) },
                                        onPushToTelegram = viewModel::pushLocalJobToTelegram
                                    )
                                    3 -> DriveFoldersScreen(
                                        state = state,
                                        onRefresh = viewModel::refreshCurrentDriveFolder,
                                        onCreateFolder = viewModel::createFolder,
                                        onSelectDefault = { id, name ->
                                            viewModel.saveSettings(
                                                state.profile.settings.copy(
                                                    defaultFolderId = id,
                                                    defaultFolderName = name
                                                )
                                            )
                                        },
                                        onOpenFolder = viewModel::openDriveFolder,
                                        onCloseFolder = viewModel::closeDriveFolder,
                                        onNavigateRoot = viewModel::navigateToDriveRoot,
                                        onBuildStreamRequest = viewModel::buildDriveStreamRequest,
                                        onSortChange = viewModel::setDriveSort,
                                        onDownloadFile = viewModel::downloadDriveFileToPhone,
                                        onSendFileToTelegram = viewModel::sendDriveFileToTelegram,
                                        onRenameItem = viewModel::renameDriveItem,
                                        onMoveItem = viewModel::moveDriveItem,
                                        onListSubfolders = viewModel::listSubfolders,
                                        onDeleteItem = viewModel::deleteDriveItem,
                                        onLinkDrive = launchDriveAuthorization
                                    )
                                    5 -> DocumentStudioScreen(
                                        sharedImageUris = sharedStudioImages.value,
                                        onConsumeSharedImages = { sharedStudioImages.value = emptyList() },
                                        onUploadFileToDrive = { uri -> viewModel.uploadPickedLocalFile(uri) },
                                        onMessage = viewModel::showMessage,
                                        onOpenPdfViewer = { uri, title -> activePdfViewer = uri to title },
                                        externalEditPdfUri = pendingEditPdfUri,
                                        onConsumeExternalEditPdf = { pendingEditPdfUri = null }
                                    )
                                    4 -> SettingsScreen(
                                        state = state,
                                        onSaveServerUrl = viewModel::saveServerUrl,
                                        onLinkDrive = launchDriveAuthorization,
                                        onUnlinkDrive = viewModel::unlinkDrive,
                                        onLinkTelegram = {
                                            viewModel.requestTelegramDeepLink { url ->
                                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            }
                                        },
                                        onSaveSettings = viewModel::saveSettings,
                                        onAddMember = viewModel::addMember,
                                        onRemoveMember = viewModel::removeMember,
                                        onSaveYoutubeCookies = viewModel::saveYoutubeCookies,
                                        onClearYoutubeCookies = viewModel::clearYoutubeCookies,
                                        onToggleAutoCheckUpdates = viewModel::setAutoCheckUpdates,
                                        onCheckUpdatesNow = { viewModel.checkForAppUpdates(silent = false) },
                                        onDownloadUpdate = viewModel::startUpdateDownload,
                                        onPauseUpdateDownload = viewModel::pauseUpdateDownload,
                                        onResumeUpdateDownload = viewModel::resumeUpdateDownload,
                                        onCancelUpdateDownload = viewModel::cancelUpdateDownload,
                                        onOpenStudyAssistant = { openStudyRequested.value = true },
                                        onSignOut = viewModel::signOut
                                    )
                                }
                            }
                        }
                        if (openStudyRequested.value && state.profile.isAdmin) {
                            StudyAssistantDialog(
                                state = studyState,
                                onDismiss = { openStudyRequested.value = false },
                                onRefresh = studyViewModel::refreshStudyAssistant,
                                onRunHealthCheck = studyViewModel::runHealthCheck,
                                onSyncEvents = studyViewModel::syncStudyEventsNow,
                                onAddEvent = studyViewModel::addStudyEvent,
                                onAnalyzeDirect = studyViewModel::analyzeStudyDirect,
                                onDeleteEvent = studyViewModel::deleteStudyEvent,
                                onSaveAlarmSettings = studyViewModel::saveStudyAlarmSettings,
                                onTestAlarm = studyViewModel::sendStudyTestAlarm,
                                onSaveKeys = studyViewModel::saveStudyKeys,
                                onDeleteKey = studyViewModel::deleteStudyKey,
                                onClearCooldown = studyViewModel::clearStudyCooldown,
                                onSendTgCode = studyViewModel::sendStudyTgCode,
                                onVerifyTgCode = studyViewModel::verifyStudyTgCode,
                                onLogoutTg = studyViewModel::logoutStudyTg,
                                onRefreshChannels = studyViewModel::refreshStudyChannels,
                                onSaveChannels = studyViewModel::saveStudyChannels,
                                onSaveForwardConfig = studyViewModel::saveStudyForwardConfig,
                                onResetForwardDedup = studyViewModel::resetStudyForwardDedup,
                                onRunForwardNow = studyViewModel::runStudyForwardNow,
                                onTestForwardFilter = studyViewModel::testStudyForwardFilter,
                                onApproveForwardLog = studyViewModel::approveStudyForwardLog,
                                onDismissForwardLog = studyViewModel::dismissStudyForwardLog,
                                onClearForwardLogs = studyViewModel::clearStudyForwardLogs,
                                onCancelPendingTasks = studyViewModel::cancelPendingStudyTasks
                            )
                        }
                        activePdfViewer?.let { (pdfUri, pdfTitle) ->
                            DocumentViewerDialog(
                                pdfUri = pdfUri,
                                title = pdfTitle,
                                onDismiss = { activePdfViewer = null },
                                onEditInStudio = { editTarget ->
                                    activePdfViewer = null
                                    activeTab = 5
                                    pendingEditPdfUri = editTarget
                                },
                                onUploadToDrive = { u, _ -> viewModel.uploadPickedLocalFile(u) },
                                onSummarizePage = studyViewModel::summarizePdfPage,
                                onMessage = viewModel::showMessage
                            )
                        }
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
                                .padding(bottom = 12.dp, start = 12.dp, end = 12.dp)
                        ) { data ->
                            Snackbar(
                                snackbarData = data,
                                containerColor = Color(0xFF1E293B),
                                contentColor = Color.White
                            )
                        }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshOnResume()
    }

    override fun onPause() {
        browserController.persistOnPause()
        super.onPause()
    }

    override fun onStop() {
        browserController.persistOnPause()
        super.onStop()
    }

    override fun onDestroy() {
        browserController.destroyWebView()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra("open_study_assistant", false)) {
            openStudyRequested.value = true
        }
        val data = intent.data
        if (intent.action == Intent.ACTION_VIEW && (data?.scheme == "naqel" || data?.scheme == "iktifa") && data.host == "auth") {
            val err = data.getQueryParameter("error")
            val token = data.getQueryParameter("token")
            if (!err.isNullOrBlank()) {
                viewModel.showMessage(err)
                return
            }
            if (!token.isNullOrBlank()) {
                lifecycleScope.launch {
                    runCatching {
                        FirebaseAuth.getInstance().signInWithCustomToken(token).await()
                        viewModel.onSignedIn()
                        viewModel.showMessage("تم تسجيل الدخول وربط درايف بنجاح.")
                    }.onFailure { e ->
                        viewModel.showMessage("تعذّر إتمام الجلسة: ${e.localizedMessage ?: "حاول مجدداً"}")
                    }
                }
                return
            }
        }

        if (intent.action == Intent.ACTION_VIEW && data != null) {
            val mime = (intent.type ?: runCatching { contentResolver.getType(data) }.getOrNull()).orEmpty()
            val isPdf = mime.equals("application/pdf", ignoreCase = true) ||
                data.toString().lowercase().endsWith(".pdf")
            if (isPdf) {
                runCatching {
                    contentResolver.takePersistableUriPermission(data, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val name = runCatching { DocumentStudioEngine.queryFileMeta(this, data).first }
                    .getOrDefault("مستند PDF")
                    .ifBlank { "مستند PDF" }
                externalViewerPdf.value = data to name
                return
            }
        }

        if (intent.action == Intent.ACTION_SEND) {
            if (intent.type == "text/plain") {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val match = Regex("https?://\\S+").find(shared)?.value
                if (!match.isNullOrBlank()) {
                    viewModel.setInputUrl(match)
                }
            } else {
                val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    viewModel.uploadPickedLocalFile(streamUri)
                }
            }
        } else if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            val uris: List<Uri> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            }
            if (uris.isNotEmpty()) {
                sharedStudioImages.value = uris
                openStudioRequested.value = true
            }
        }
    }

    private fun startGoogleSignIn() {
        startBrowserGoogleAuth()
    }

    private fun startBrowserGoogleAuth() {
        val base = viewModel.state.value.serverUrl.trim().trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            viewModel.showMessage("رابط الخدمة السحابية غير مضبوط.")
            return
        }
        runCatching {
            val authUri = Uri.parse("$base/auth/google/start")
            startActivity(Intent(Intent.ACTION_VIEW, authUri))
        }.onFailure {
            viewModel.showMessage("تعذّر فتح المتصفح لتسجيل الدخول.")
        }
    }
}
