package com.alssaedy.teledrive.data

data class UserSettings(
    val defaultFolderId: String? = null,
    val defaultFolderName: String = "ملفات تليجرام",
    val defaultDestination: String = "drive",
    val defaultQuality: String = "720",
    val autoCategorize: Boolean = true,
    val skipDuplicates: Boolean = true
)

data class AccountProfile(
    val uid: String = "",
    val email: String = "",
    val displayName: String = "",
    val isAdmin: Boolean = false,
    val driveLinked: Boolean = false,
    val telegramLinked: Boolean = false,
    val telegramUsername: String? = null,
    val botUsername: String? = null,
    val settings: UserSettings = UserSettings()
)

data class DriveFolder(
    val id: String,
    val name: String
)

data class MediaFormatOption(
    val id: String,
    val labelAr: String,
    val quality: String,
    val ext: String,
    val estimatedBytes: Long,
    val isAudioOnly: Boolean
)

data class MediaInspectResult(
    val title: String,
    val platformAr: String,
    val durationSec: Int,
    val formats: List<MediaFormatOption>
)

data class TransferJob(
    val id: String = "",
    val source: String = "telegram_file",
    val destination: String = "drive",
    val status: String = "queued",
    val fileName: String = "",
    val totalBytes: Long = 0L,
    val bytesTransferred: Long = 0L,
    val speedBps: Long = 0L,
    val queuePosition: Int = 0,
    val driveFolderName: String? = null,
    val errorMessageAr: String? = null,
    val createdAt: Long = 0L
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt()
}

data class AllowedMember(
    val email: String,
    val note: String = "",
    val addedAt: Long = 0L
)
