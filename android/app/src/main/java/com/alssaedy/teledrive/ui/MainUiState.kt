package com.alssaedy.teledrive.ui

import com.alssaedy.teledrive.data.AccountProfile
import com.alssaedy.teledrive.data.AllowedMember
import com.alssaedy.teledrive.data.AppUpdateDownloadState
import com.alssaedy.teledrive.data.AppUpdateInfo
import com.alssaedy.teledrive.data.DriveFileItem
import com.alssaedy.teledrive.data.DriveFolder
import com.alssaedy.teledrive.data.MediaInspectResult
import com.alssaedy.teledrive.data.TransferJob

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
    val autoCheckUpdates: Boolean = true,
    val isCheckingUpdates: Boolean = false,
    val appUpdateInfo: AppUpdateInfo? = null,
    val appUpdateErrorAr: String? = null,
    val updateDownload: AppUpdateDownloadState = AppUpdateDownloadState(),
    val selectedPlaylistUrls: Set<String> = emptySet(),
    val createPlaylistSubfolder: Boolean = true,
    val youtubeCookiesConfigured: Boolean = false,
    val members: List<AllowedMember> = emptyList(),
    val maxMembers: Int = 50
)
