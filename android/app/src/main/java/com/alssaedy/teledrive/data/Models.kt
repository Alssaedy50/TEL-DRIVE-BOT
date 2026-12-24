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
    val driveEmail: String = "",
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

data class DriveFileItem(
    val id: String,
    val name: String,
    val mimeType: String = "application/octet-stream",
    val size: Long = 0L,
    val modifiedTime: String = "",
    val isFolder: Boolean = false
)

data class MediaFormatOption(
    val id: String,
    val labelAr: String,
    val quality: String,
    val ext: String,
    val estimatedBytes: Long,
    val isAudioOnly: Boolean
)

data class PlaylistVideoItem(
    val url: String,
    val title: String,
    val durationSec: Int = 0,
    val author: String = ""
)

data class MediaInspectResult(
    val title: String,
    val platformAr: String,
    val durationSec: Int,
    val formats: List<MediaFormatOption>,
    val author: String = "",
    val isDirectFile: Boolean = false,
    val isPlaylist: Boolean = false,
    val playlistItems: List<PlaylistVideoItem> = emptyList()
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
    val driveFileId: String? = null,
    val driveWebViewLink: String? = null,
    val quality: String? = null,
    val errorMessageAr: String? = null,
    val createdAt: Long = 0L,
    val isLocal: Boolean = false,
    val explicitPercent: Int? = null,
    val localUri: String = "",
    val mimeType: String = ""
) {
    val progressFraction: Float
        get() = when {
            status == "completed" -> 1f
            explicitPercent != null -> (explicitPercent.coerceIn(0, 100) / 100f)
            totalBytes > 0L -> (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val progressPercent: Int
        get() = when {
            status == "completed" -> 100
            explicitPercent != null -> explicitPercent.coerceIn(0, 100)
            totalBytes > 0L -> ((bytesTransferred * 100L) / totalBytes).toInt().coerceIn(0, 100)
            else -> 0
        }
}

data class AllowedMember(
    val email: String,
    val note: String = "",
    val addedAt: Long = 0L
)

enum class MediaKind(val labelAr: String) {
    VIDEO("فيديو"),
    AUDIO("صوت"),
    IMAGE("صورة"),
    PDF("PDF"),
    DOCUMENT("مستند"),
    ARCHIVE("أرشيف"),
    FOLDER("مجلد"),
    OTHER("ملف")
}

fun detectMediaKind(fileName: String, mimeType: String = "", isFolder: Boolean = false): MediaKind {
    if (isFolder) return MediaKind.FOLDER
    val m = mimeType.lowercase()
    val ext = fileName.substringAfterLast('.', "").lowercase()
    return when {
        m.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts") -> MediaKind.VIDEO
        m.startsWith("audio/") || ext in setOf("mp3", "m4a", "ogg", "opus", "wav", "aac", "flac") -> MediaKind.AUDIO
        m.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic") -> MediaKind.IMAGE
        m == "application/pdf" || ext == "pdf" -> MediaKind.PDF
        ext in setOf("zip", "rar", "7z", "tar", "gz", "apk") || m.contains("zip") || m.contains("compressed") -> MediaKind.ARCHIVE
        ext in setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "json") || m.startsWith("text/") -> MediaKind.DOCUMENT
        else -> MediaKind.OTHER
    }
}

fun estimateMediaBytes(durationSec: Int, quality: String): Long {
    if (durationSec <= 0) return 0L
    val bytesPerSec = when (quality.lowercase()) {
        "1080", "best" -> 340_000L
        "720" -> 175_000L
        "480" -> 95_000L
        "360" -> 55_000L
        "audio_mp3" -> 24_000L
        "audio" -> 16_000L
        "audio_low" -> 8_000L
        else -> 150_000L
    }
    return durationSec.toLong() * bytesPerSec
}


data class AppUpdateInfo(
    val tagName: String = "",
    val versionName: String = "",
    val releaseNotes: String = "",
    val publishedAt: String = "",
    val apkUrl: String = "",
    val apkName: String = "",
    val apkSizeBytes: Long = 0L,
    val zipUrl: String = "",
    val zipName: String = "",
    val zipSizeBytes: Long = 0L,
    val hasNewerVersion: Boolean = false
)

data class AppUpdateDownloadState(
    val status: String = "idle", // idle, downloading, paused, interrupted, completed, failed
    val format: String = "apk",
    val versionTag: String = "",
    val fileName: String = "",
    val url: String = "",
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Long = 0L,
    val savedPath: String = "",
    val errorAr: String? = null
) {
    val percent: Int
        get() = if (totalBytes > 0L) ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}
