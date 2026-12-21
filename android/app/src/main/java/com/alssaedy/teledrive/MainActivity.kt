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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.lifecycle.lifecycleScope
import com.alssaedy.teledrive.ui.*
import com.alssaedy.teledrive.ui.theme.CardDark
import com.alssaedy.teledrive.ui.theme.TeleDriveTheme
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

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        extractSharedUrl(intent)
        requestNotificationsIfNeeded()

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                TeleDriveTheme {
                    val state by viewModel.state.collectAsState()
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

                    val launchDriveAuthorization: () -> Unit = {
                        val req = AuthorizationRequest.builder()
                            .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.file")))
                            .requestOfflineAccess(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                            .build()
                        Identity.getAuthorizationClient(this)
                            .authorize(req)
                            .addOnSuccessListener { res ->
                                if (res.hasResolution()) {
                                    res.pendingIntent?.let { pending ->
                                        driveAuthLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                                    }
                                } else {
                                    res.serverAuthCode?.let { viewModel.handleDriveAuthCode(it) }
                                }
                            }
                            .addOnFailureListener {
                                viewModel.showMessage("تعذّر فتح نافذة ربط درايف.")
                            }
                    }

                    LaunchedEffect(state.messageAr) {
                        state.messageAr?.let {
                            snackbarHostState.showSnackbar(it)
                            viewModel.clearMessage()
                        }
                    }

                    if (!state.isSignedIn) {
                        SignInScreen(
                            isBusy = state.isBusy,
                            messageAr = state.messageAr,
                            onSignInClick = { startGoogleSignIn() },
                            onPreviewClick = { viewModel.enterPreviewMode() }
                        )
                    } else {
                        var activeTab by remember { mutableIntStateOf(0) }
                        Scaffold(
                            snackbarHost = { SnackbarHost(snackbarHostState) },
                            bottomBar = {
                                NavigationBar(containerColor = CardDark, tonalElevation = 0.dp) {
                                    val tabs = listOf(
                                        Triple(0, ArabicText.NAV_HOME, Icons.Rounded.Home),
                                        Triple(1, ArabicText.NAV_JOBS, Icons.Rounded.Sync),
                                        Triple(2, ArabicText.NAV_DRIVE, Icons.Rounded.Folder),
                                        Triple(3, ArabicText.NAV_SETTINGS, Icons.Rounded.Settings)
                                    )
                                    tabs.forEach { (index, label, icon) ->
                                        NavigationBarItem(
                                            selected = activeTab == index,
                                            onClick = { activeTab = index },
                                            icon = { Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp)) },
                                            label = { Text(label, fontSize = 11.sp) }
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
                                        onInspect = viewModel::inspectUrl,
                                        onStart = viewModel::startTransfer
                                    )
                                    1 -> JobsScreen(
                                        jobs = state.jobs,
                                        onAction = viewModel::performJobAction,
                                        onDelete = viewModel::deleteJob
                                    )
                                    2 -> DriveFoldersScreen(
                                        state = state,
                                        onRefresh = viewModel::loadFolders,
                                        onCreateFolder = viewModel::createFolder,
                                        onSelectDefault = { id, name ->
                                            viewModel.saveSettings(
                                                state.profile.settings.copy(
                                                    defaultFolderId = id,
                                                    defaultFolderName = name
                                                )
                                            )
                                        },
                                        onLinkDrive = launchDriveAuthorization
                                    )
                                    3 -> SettingsScreen(
                                        state = state,
                                        onSaveServerUrl = viewModel::saveServerUrl,
                                        onLinkDrive = launchDriveAuthorization,
                                        onUnlinkDrive = viewModel::unlinkDrive,
                                        onLinkTelegram = {
                                            viewModel.requestTelegramDeepLink { url ->
                                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                            }
                                        },
                                        onToggleAutoCategorize = { enabled ->
                                            viewModel.saveSettings(state.profile.settings.copy(autoCategorize = enabled))
                                        },
                                        onToggleSkipDuplicates = { enabled ->
                                            viewModel.saveSettings(state.profile.settings.copy(skipDuplicates = enabled))
                                        },
                                        onAddMember = viewModel::addMember,
                                        onRemoveMember = viewModel::removeMember,
                                        onSignOut = viewModel::signOut
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        extractSharedUrl(intent)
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

    private fun extractSharedUrl(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val match = Regex("https?://\\S+").find(shared)?.value
            if (!match.isNullOrBlank()) {
                viewModel.setInputUrl(match)
            }
        }
    }

    private fun startGoogleSignIn() {
        lifecycleScope.launch {
            runCatching {
                if (FirebaseApp.getApps(this@MainActivity).isEmpty()) {
                    viewModel.showMessage("تعذّر تهيئة الدخول، يمكنك استخدام وضع التجربة مؤقتاً.")
                    return@launch
                }
                val cm = CredentialManager.create(this@MainActivity)
                val googleIdOption = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                    .build()
                val req = GetCredentialRequest.Builder()
                    .addCredentialOption(googleIdOption)
                    .build()
                val result = cm.getCredential(this@MainActivity, req)
                val token = GoogleIdTokenCredential.createFrom(result.credential.data).idToken
                val cred = GoogleAuthProvider.getCredential(token, null)
                FirebaseAuth.getInstance().signInWithCredential(cred).await()
                viewModel.onSignedIn()
            }.onFailure {
                viewModel.showMessage("تعذّر تسجيل الدخول بحساب جوجل. تأكد من الإنترنت أو جرّب وضع التجربة.")
            }
        }
    }
}
