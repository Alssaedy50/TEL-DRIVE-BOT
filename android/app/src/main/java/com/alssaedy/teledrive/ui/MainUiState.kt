package com.alssaedy.teledrive.ui

import com.alssaedy.teledrive.data.AccountProfile
import com.alssaedy.teledrive.data.AllowedMember
import com.alssaedy.teledrive.data.AppUpdateDownloadState
import com.alssaedy.teledrive.data.AppUpdateInfo
import com.alssaedy.teledrive.data.DriveFileItem
import com.alssaedy.teledrive.data.DriveFolder
import com.alssaedy.teledrive.data.MediaInspectResult
import com.alssaedy.teledrive.data.TransferJob
import com.alssaedy.teledrive.study.StudyAlarmSettings
import com.alssaedy.teledrive.study.StudyChannel
import com.alssaedy.teledrive.study.StudyEvent
import com.alssaedy.teledrive.study.StudyForwardConfig
import com.alssaedy.teledrive.study.StudyForwardLog
import com.alssaedy.teledrive.study.StudyForwardTestResult
import com.alssaedy.teledrive.study.StudyHealth
import com.alssaedy.teledrive.study.StudyTaskItem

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
    val maxMembers: Int = 50,
    val studyBusy: Boolean = false,
    val studyHealth: StudyHealth = StudyHealth(),
    val studyEvents: List<StudyEvent> = emptyList(),
    val studyChannels: List<StudyChannel> = emptyList(),
    val studyForwardConfig: StudyForwardConfig = StudyForwardConfig(),
    val studyForwardLogs: List<StudyForwardLog> = emptyList(),
    val studyForwardTestResult: StudyForwardTestResult? = null,
    val studyAlarmSettings: StudyAlarmSettings = StudyAlarmSettings(),
    val studyTasks: List<StudyTaskItem> = emptyList()
)
