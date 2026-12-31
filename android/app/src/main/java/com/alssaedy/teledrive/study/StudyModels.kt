package com.alssaedy.teledrive.study

data class StudyEvent(
    val id: String = "",
    val channelId: String = "",
    val channelTitle: String = "قناة دراسية",
    val messageId: Long = 0L,
    val eventType: String = "announcement",
    val course: String = "عام",
    val title: String = "",
    val date: String? = null,
    val startTime: String? = null,
    val endTime: String? = null,
    val locationOrLink: String? = null,
    val notes: String = "",
    val rawText: String = "",
    val isUrgent: Boolean = false,
    val createdAt: String? = null
)

data class StudyChannel(
    val id: String,
    val title: String,
    val username: String? = null,
    val isPrivate: Boolean = false,
    val isMonitored: Boolean = false
)

data class StudyForwardStats(
    val total: Int = 0,
    val forwarded: Int = 0,
    val dryRun: Int = 0,
    val skipped: Int = 0,
    val review: Int = 0,
    val error: Int = 0
)

data class StudyForwardConfig(
    val enabled: Boolean = false,
    val target: String = "",
    val dryRun: Boolean = true,
    val sendContextHeader: Boolean = true,
    val minConfidence: Double = 0.85,
    val delaySeconds: Double = 3.0,
    val excludeRules: String = DEFAULT_EXCLUDE_RULES,
    val blockedKeywords: String = "",
    val includeVideos: Boolean = true,
    val includeAudio: Boolean = true,
    val includePhotos: Boolean = true,
    val includeDocuments: Boolean = true,
    val includeLinks: Boolean = true,
    val sourceChannelIds: List<String> = emptyList()
) {
    companion object {
        const val DEFAULT_EXCLUDE_RULES =
            "استبعد الرسائل التي لا تضيف قيمة دراسية مثل: الدردشة الجانبية، التحيات والتهاني، الميمز، الملصقات، إعلانات الدورات المدفوعة أو القنوات الأخرى، الروابط الترويجية، الاستطلاعات غير الأكاديمية، والرسائل المكررة أو القصيرة جدًا بدون معلومات."
    }
}

data class StudyForwardLog(
    val id: String = "",
    val channelId: String = "",
    val messageIds: List<Long> = emptyList(),
    val channelTitle: String = "",
    val mediaKind: String = "text",
    val fileName: String? = null,
    val snippet: String = "",
    val status: String = "skipped",
    val confidence: Double = 0.0,
    val reason: String = "",
    val category: String = "other",
    val course: String? = null,
    val contextHeader: String? = null,
    val createdAt: String = ""
)

data class StudyForwardTestResult(
    val effectiveAction: String = "skip",
    val confidence: Double = 0.0,
    val category: String = "other",
    val reason: String = "",
    val contextHeader: String? = null,
    val provider: String = "",
    val model: String = ""
)

data class StudyTaskItem(
    val id: String = "",
    val action: String = "",
    val status: String = "queued",
    val errorAr: String? = null,
    val createdAt: Long = 0L
)

data class StudyHealth(
    val transferBotUsername: String = "UMED_TD_bot",
    val hasAi: Boolean = false,
    val hasGemini: Boolean = false,
    val hasGroq: Boolean = false,
    val hasOpenrouter: Boolean = false,
    val hasMtproto: Boolean = false,
    val telegramApiId: Int? = null,
    val telegramAuthorized: Boolean = false,
    val monitoredCount: Int = 0,
    val aiProvider: String = "",
    val aiModel: String = "",
    val aiStatus: String = "ready",
    val floodWaitSeconds: Int = 0,
    val forwardLive: Boolean = false,
    val forwardEnabled: Boolean = false,
    val forwardDryRun: Boolean = true,
    val stats: StudyForwardStats = StudyForwardStats()
)

data class StudyAlarmSettings(
    val notificationsEnabled: Boolean = true,
    val alertMinutesBefore: Int = 30,
    val eveningExamReminder: Boolean = true,
    val morningDigestEnabled: Boolean = true
)
