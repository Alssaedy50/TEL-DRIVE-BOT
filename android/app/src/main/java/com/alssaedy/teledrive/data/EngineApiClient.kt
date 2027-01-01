package com.alssaedy.teledrive.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.alssaedy.teledrive.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import com.alssaedy.teledrive.study.*

class ApiException(val messageAr: String) : Exception(messageAr)

class EngineApiClient(context: Context? = null) {
    private val prefs = context?.getSharedPreferences("naqel_prefs", Context.MODE_PRIVATE)
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val client = OkHttpClient.Builder()
        .dns(NaqelDns)
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val uploadClient = OkHttpClient.Builder()
        .dns(NaqelDns)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    fun getServerUrl(): String {
        val saved = prefs?.getString(KEY_SERVER_URL, "")?.trim().orEmpty()
        val migrated = if (saved.contains("tel-drive-bot.alssaedy50.workers.dev", ignoreCase = true)) "" else saved
        val raw = migrated.ifBlank { BuildConfig.API_BASE_URL.trim() }
        return raw.trimEnd('/')
    }

    fun setServerUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        prefs?.edit()?.putString(KEY_SERVER_URL, clean)?.apply()
    }

    private fun requireBaseUrl(): String {
        val base = getServerUrl()
        if (!base.startsWith("http://") && !base.startsWith("https://")) {
            throw ApiException("أدخل رابط الخدمة السحابية من قسم الإعدادات أولاً.")
        }
        return base
    }

    suspend fun checkServerHealth(): Boolean = withContext(Dispatchers.IO) {
        val base = getServerUrl()
        if (!base.startsWith("http://") && !base.startsWith("https://")) return@withContext false
        runCatching {
            val req = Request.Builder().url("$base/health").get().build()
            client.newCall(req).execute().use { resp -> resp.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun getIdToken(forceRefresh: Boolean = false): String {
        val firebaseReady = runCatching { FirebaseApp.getInstance() }.isSuccess
        if (!firebaseReady) {
            throw ApiException("خدمة تسجيل الدخول غير مهيأة حالياً.")
        }
        val user = FirebaseAuth.getInstance().currentUser
            ?: throw ApiException("يرجى تسجيل الدخول بحساب جوجل أولاً.")
        val result = user.getIdToken(forceRefresh).await()
        return result.token ?: throw ApiException("تعذّر التحقق من الجلسة، أعد الدخول.")
    }

    fun getCachedProfile(): AccountProfile? {
        val raw = prefs?.getString(KEY_CACHED_PROFILE, null) ?: return null
        return runCatching {
            val j = JSONObject(raw)
            val s = j.optJSONObject("settings") ?: JSONObject()
            AccountProfile(
                uid = j.optString("uid"),
                email = j.optString("email"),
                driveEmail = j.optString("driveEmail"),
                displayName = j.optString("displayName"),
                isAdmin = j.optBoolean("isAdmin", false),
                driveLinked = j.optBoolean("driveLinked", false),
                telegramLinked = j.optBoolean("telegramLinked", false),
                telegramUsername = j.optString("telegramUsername").takeIf { it.isNotBlank() && it != "null" },
                botUsername = j.optString("botUsername").takeIf { it.isNotBlank() && it != "null" },
                settings = UserSettings(
                    defaultFolderId = s.optString("defaultFolderId").takeIf { it.isNotBlank() && it != "null" },
                    defaultFolderName = s.optString("defaultFolderName", "ملفات تليجرام"),
                    defaultDestination = s.optString("defaultDestination", "drive"),
                    defaultQuality = s.optString("defaultQuality", "720"),
                    autoCategorize = s.optBoolean("autoCategorize", true),
                    skipDuplicates = s.optBoolean("skipDuplicates", true)
                )
            )
        }.getOrNull()
    }

    fun clearCachedProfile() {
        prefs?.edit()?.remove(KEY_CACHED_PROFILE)?.apply()
    }

    private fun executeRequest(baseUrl: String, method: String, path: String, token: String, body: JSONObject?): Pair<Int, String> {
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post((body?.toString() ?: "{}").toRequestBody(jsonMedia))
            "PUT" -> builder.put((body?.toString() ?: "{}").toRequestBody(jsonMedia))
            "PATCH" -> builder.patch((body?.toString() ?: "{}").toRequestBody(jsonMedia))
            "DELETE" -> builder.delete()
        }
        client.newCall(builder.build()).execute().use { resp ->
            return resp.code to resp.body?.string().orEmpty()
        }
    }

    private suspend fun requestJson(
        method: String,
        path: String,
        body: JSONObject? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val baseUrl = requireBaseUrl()
        var (code, raw) = executeRequest(baseUrl, method, path, getIdToken(false), body)
        if (code == 401) {
            val fresh = executeRequest(baseUrl, method, path, getIdToken(true), body)
            code = fresh.first
            raw = fresh.second
        }
        val json = try {
            if (raw.isNotBlank()) JSONObject(raw) else JSONObject()
        } catch (_: Exception) {
            JSONObject()
        }
        if (code !in 200..299) {
            throw ApiException(json.optString("errorAr").ifBlank { "تعذّر الاتصال بالخدمة حالياً." })
        }
        json
    }

    suspend fun getAccountMe(): AccountProfile {
        val j = requestJson("GET", "/api/account/me")
        prefs?.edit()?.putString(KEY_CACHED_PROFILE, j.toString())?.apply()
        val s = j.optJSONObject("settings") ?: JSONObject()
        return AccountProfile(
            uid = j.optString("uid"),
            email = j.optString("email"),
            driveEmail = j.optString("driveEmail"),
            displayName = j.optString("displayName"),
            isAdmin = j.optBoolean("isAdmin", false),
            driveLinked = j.optBoolean("driveLinked", false),
            telegramLinked = j.optBoolean("telegramLinked", false),
            telegramUsername = j.optString("telegramUsername").takeIf { it.isNotBlank() && it != "null" },
            botUsername = j.optString("botUsername").takeIf { it.isNotBlank() && it != "null" },
            settings = UserSettings(
                defaultFolderId = s.optString("defaultFolderId").takeIf { it.isNotBlank() && it != "null" },
                defaultFolderName = s.optString("defaultFolderName", "ملفات تليجرام"),
                defaultDestination = s.optString("defaultDestination", "drive"),
                defaultQuality = s.optString("defaultQuality", "720"),
                autoCategorize = s.optBoolean("autoCategorize", true),
                skipDuplicates = s.optBoolean("skipDuplicates", true)
            )
        )
    }

    suspend fun linkDrive(serverAuthCode: String) {
        val body = JSONObject().put("serverAuthCode", serverAuthCode)
        requestJson("POST", "/api/account/link-drive", body)
    }

    suspend fun unlinkDrive() {
        requestJson("POST", "/api/account/unlink-drive")
    }

    suspend fun requestTelegramLinkUrl(): String {
        val j = requestJson("POST", "/api/account/link-telegram")
        return j.optString("deepLinkUrl")
    }

    suspend fun registerFcmToken(token: String) {
        runCatching {
            requestJson("POST", "/api/account/fcm-token", JSONObject().put("fcmToken", token))
        }
    }

    suspend fun updateSettings(settings: UserSettings): UserSettings {
        val body = JSONObject()
            .put("defaultFolderId", settings.defaultFolderId ?: JSONObject.NULL)
            .put("defaultFolderName", settings.defaultFolderName)
            .put("defaultDestination", settings.defaultDestination)
            .put("defaultQuality", settings.defaultQuality)
            .put("autoCategorize", settings.autoCategorize)
            .put("skipDuplicates", settings.skipDuplicates)
        val j = requestJson("PUT", "/api/settings", body)
        val s = j.optJSONObject("settings") ?: body
        return UserSettings(
            defaultFolderId = s.optString("defaultFolderId").takeIf { it.isNotBlank() && it != "null" },
            defaultFolderName = s.optString("defaultFolderName", "ملفات تليجرام"),
            defaultDestination = s.optString("defaultDestination", "drive"),
            defaultQuality = s.optString("defaultQuality", "720"),
            autoCategorize = s.optBoolean("autoCategorize", true),
            skipDuplicates = s.optBoolean("skipDuplicates", true)
        )
    }

    suspend fun listDriveFolders(): List<DriveFolder> {
        val j = requestJson("GET", "/api/drive/folders")
        val arr = j.optJSONArray("folders") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(DriveFolder(id = obj.optString("id"), name = obj.optString("name")))
            }
        }
    }

    suspend fun listDriveFiles(folderId: String, sort: String = "date_desc"): List<DriveFileItem> {
        val encoded = URLEncoder.encode(folderId, "UTF-8")
        val encodedSort = URLEncoder.encode(sort, "UTF-8")
        val j = requestJson("GET", "/api/drive/files?folderId=$encoded&sort=$encodedSort")
        val arr = j.optJSONArray("files") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    DriveFileItem(
                        id = o.optString("id"),
                        name = o.optString("name", "ملف"),
                        mimeType = o.optString("mimeType", "application/octet-stream"),
                        size = o.optLong("size", 0L),
                        modifiedTime = o.optString("modifiedTime", ""),
                        isFolder = o.optBoolean("isFolder", false)
                    )
                )
            }
        }
    }

    suspend fun sendDriveFileToTelegram(file: DriveFileItem) {
        val encoded = URLEncoder.encode(file.id, "UTF-8")
        val body = JSONObject()
            .put("fileName", file.name)
            .put("mimeType", file.mimeType)
            .put("size", file.size)
        requestJson("POST", "/api/drive/files/$encoded/send-telegram", body)
    }

    suspend fun createDriveFolder(name: String, parentId: String? = null): DriveFolder {
        val body = JSONObject().put("name", name)
        if (!parentId.isNullOrBlank()) body.put("parentId", parentId)
        val j = requestJson("POST", "/api/drive/folders", body)
        val f = j.getJSONObject("folder")
        return DriveFolder(id = f.optString("id"), name = f.optString("name"))
    }

    suspend fun renameDriveFile(fileId: String, newName: String) {
        val encoded = URLEncoder.encode(fileId, "UTF-8")
        requestJson("PATCH", "/api/drive/files/$encoded", JSONObject().put("name", newName))
    }

    suspend fun moveDriveFile(fileId: String, targetFolderId: String, currentParentId: String? = null) {
        val encoded = URLEncoder.encode(fileId, "UTF-8")
        val body = JSONObject().put("targetFolderId", targetFolderId)
        if (!currentParentId.isNullOrBlank()) body.put("currentParentId", currentParentId)
        requestJson("PATCH", "/api/drive/files/$encoded", body)
    }

    suspend fun deleteDriveFile(fileId: String) {
        val encoded = URLEncoder.encode(fileId, "UTF-8")
        requestJson("DELETE", "/api/drive/files/$encoded")
    }

    suspend fun getYoutubeCookiesStatus(): Boolean {
        val j = requestJson("GET", "/api/admin/youtube-cookies")
        return j.optBoolean("configured", false)
    }

    suspend fun saveYoutubeCookies(cookiesText: String) {
        requestJson("PUT", "/api/admin/youtube-cookies", JSONObject().put("cookiesText", cookiesText))
    }

    suspend fun clearYoutubeCookies() {
        requestJson("DELETE", "/api/admin/youtube-cookies")
    }

    suspend fun inspectMedia(url: String): MediaInspectResult {
        val j = requestJson("POST", "/api/media/inspect", JSONObject().put("url", url))
        val arr = j.optJSONArray("formats") ?: JSONArray()
        val formats = buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    MediaFormatOption(
                        id = obj.optString("id"),
                        labelAr = obj.optString("labelAr"),
                        quality = obj.optString("quality"),
                        ext = obj.optString("ext", "mp4"),
                        estimatedBytes = obj.optLong("estimatedBytes", 0L),
                        isAudioOnly = obj.optBoolean("isAudioOnly", false)
                    )
                )
            }
        }
        return MediaInspectResult(
            title = j.optString("title", "ملف وسائط"),
            platformAr = j.optString("platformAr", "رابط"),
            durationSec = j.optInt("durationSec", 0),
            formats = formats,
            author = j.optString("author", ""),
            isDirectFile = j.optBoolean("isDirectFile", false)
        )
    }

    suspend fun startCloudBatchJobs(
        items: List<PlaylistVideoItem>,
        destination: String,
        quality: String,
        folderId: String?,
        folderName: String?
    ): Pair<Int, Int> {
        val arr = JSONArray()
        items.forEach { item ->
            val est = estimateMediaBytes(item.durationSec, quality)
            arr.put(JSONObject().put("url", item.url).put("title", item.title).put("estimatedBytes", est))
        }
        val body = JSONObject()
            .put("items", arr)
            .put("destination", destination)
            .put("quality", quality)
        if (!folderId.isNullOrBlank()) body.put("folderId", folderId)
        if (!folderName.isNullOrBlank()) body.put("folderName", folderName)
        val res = requestJson("POST", "/api/jobs/start-batch", body)
        return res.optInt("queuedCount", 0) to res.optInt("skippedCount", 0)
    }

    suspend fun startCloudJob(
        url: String,
        destination: String,
        quality: String,
        title: String,
        estimatedBytes: Long,
        folderId: String?,
        folderName: String?
    ) {
        val body = JSONObject()
            .put("url", url)
            .put("destination", destination)
            .put("quality", quality)
            .put("title", title)
            .put("estimatedBytes", estimatedBytes)
        if (!folderId.isNullOrBlank()) body.put("folderId", folderId)
        if (!folderName.isNullOrBlank()) body.put("folderName", folderName)
        requestJson("POST", "/api/jobs/start", body)
    }

    suspend fun wakeCloudWorker(): Pair<Boolean, String> = try {
        val obj = requestJson("POST", "/api/worker/wake", JSONObject())
        val msg = obj.optString("messageAr").ifBlank { "تم تشغيل العامل السحابي بنجاح، سيبدأ النقل خلال لحظات." }
        Pair(true, msg)
    } catch (e: Exception) {
        Pair(false, e.message?.ifBlank { null } ?: "تعذّر الاتصال بالسحابة لتنشيط النقل.")
    }

    suspend fun jobAction(jobId: String, action: String) {
        requestJson("POST", "/api/jobs/$jobId/action", JSONObject().put("action", action))
    }

    suspend fun cleanupPhoneTempJob(jobId: String) {
        requestJson("POST", "/api/jobs/$jobId/cleanup-phone-temp", JSONObject())
    }

    suspend fun deleteJob(jobId: String) {
        requestJson("DELETE", "/api/jobs/$jobId")
    }

    suspend fun listMembers(): Pair<List<AllowedMember>, Int> {
        val j = requestJson("GET", "/api/admin/members")
        val arr = j.optJSONArray("members") ?: JSONArray()
        val members = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    AllowedMember(
                        email = o.optString("email"),
                        note = o.optString("note"),
                        addedAt = o.optLong("addedAt", 0L)
                    )
                )
            }
        }
        return members to j.optInt("maxMembers", 50)
    }

    suspend fun addMember(email: String, note: String) {
        requestJson("POST", "/api/admin/members", JSONObject().put("email", email).put("note", note))
    }

    suspend fun removeMember(email: String) {
        val encoded = URLEncoder.encode(email, "UTF-8")
        requestJson("DELETE", "/api/admin/members/$encoded")
    }

    suspend fun listJobs(): List<TransferJob> {
        val j = requestJson("GET", "/api/jobs")
        val arr = j.optJSONArray("jobs") ?: JSONArray()
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            TransferJob(
                id = o.optString("id"),
                source = o.optString("source", "telegram_file"),
                destination = o.optString("destination", "drive"),
                status = o.optString("status", "queued"),
                fileName = o.optString("fileName", "ملف"),
                totalBytes = o.optLong("totalBytes", 0L),
                bytesTransferred = o.optLong("bytesTransferred", 0L),
                speedBps = o.optLong("speedBps", 0L),
                queuePosition = o.optInt("queuePosition", 0),
                driveFolderName = o.optString("driveFolderName").takeIf { it.isNotBlank() && it != "null" },
                driveFileId = o.optString("driveFileId").takeIf { it.isNotBlank() && it != "null" },
                driveWebViewLink = o.optString("driveWebViewLink").takeIf { it.isNotBlank() && it != "null" },
                quality = o.optString("quality").takeIf { it.isNotBlank() && it != "null" },
                errorMessageAr = o.optString("errorMessageAr").takeIf { it.isNotBlank() && it != "null" },
                createdAt = o.optLong("createdAt", 0L),
                mimeType = o.optString("mimeType", "")
            )
        }
    }

    fun getHiddenJobIds(): MutableSet<String> {
        val out = mutableSetOf<String>()
        // Backward compatibility with legacy StringSet
        prefs?.getStringSet(KEY_HIDDEN_JOBS, emptySet())?.let { out.addAll(it) }
        val raw = prefs?.getString(KEY_HIDDEN_JOBS_JSON, null).orEmpty()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank()) out.add(v)
                }
            }
        }
        return out
    }

    fun addHiddenJobId(jobId: String) {
        if (jobId.isBlank()) return
        val current = getHiddenJobIds()
        current.add(jobId)
        val trimmed = current.toList().takeLast(300)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY_HIDDEN_JOBS_JSON, arr.toString())?.commit()
    }

    fun getAutoDownloadedJobIds(): MutableSet<String> {
        val out = mutableSetOf<String>()
        val raw = prefs?.getString(KEY_AUTO_DOWNLOADED_JOBS, null).orEmpty()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank()) out.add(v)
                }
            }
        }
        return out
    }

    fun markAutoDownloadedJobId(jobId: String) {
        if (jobId.isBlank()) return
        val current = getAutoDownloadedJobIds()
        current.add(jobId)
        val trimmed = current.toList().takeLast(200)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY_AUTO_DOWNLOADED_JOBS, arr.toString())?.commit()
    }

    fun getAutoPushedJobIds(): MutableSet<String> {
        val out = mutableSetOf<String>()
        val raw = prefs?.getString(KEY_AUTO_PUSHED_JOBS, null).orEmpty()
        if (raw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i)
                    if (v.isNotBlank()) out.add(v)
                }
            }
        }
        return out
    }

    fun markAutoPushedJobId(jobId: String) {
        if (jobId.isBlank()) return
        val current = getAutoPushedJobIds()
        current.add(jobId)
        val trimmed = current.toList().takeLast(200)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY_AUTO_PUSHED_JOBS, arr.toString())?.commit()
    }

    fun getLocalJobMeta(): MutableMap<String, Pair<String, Long>> {
        val raw = prefs?.getString(KEY_LOCAL_JOB_META, null).orEmpty()
        val out = mutableMapOf<String, Pair<String, Long>>()
        if (raw.isBlank()) return out
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val item = obj.optJSONObject(k) ?: continue
                val name = item.optString("n", "")
                val ts = item.optLong("t", 0L)
                if (name.isNotBlank() && ts > 0L) out[k] = name to ts
            }
        }
        return out
    }

    fun saveLocalJobMeta(workId: String, fileName: String, createdAt: Long) {
        val current = getLocalJobMeta()
        current[workId] = fileName to createdAt
        // Keep the latest 80 entries to avoid unbounded SharedPreferences growth
        val trimmed = current.entries.sortedByDescending { it.value.second }.take(80)
        val obj = JSONObject()
        trimmed.forEach { (k, v) ->
            obj.put(k, JSONObject().put("n", v.first).put("t", v.second))
        }
        prefs?.edit()?.putString(KEY_LOCAL_JOB_META, obj.toString())?.apply()
    }

    private fun queryUriContentLength(context: Context, uri: Uri): Long {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) {
                        val sz = c.getLong(idx)
                        if (sz > 0L) return sz
                    }
                }
            }
        }
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.length > 0L) return afd.length
            }
        }
        return -1L
    }

    private fun resolveExactUriLength(context: Context, uri: Uri): Long {
        val known = queryUriContentLength(context, uri)
        if (known > 0L) return known
        val input = context.contentResolver.openInputStream(uri)
            ?: throw ApiException("تعذّر قراءة الملف من الهاتف، ربما تم حذفه.")
        var count = 0L
        input.use { stream ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val r = stream.read(buf)
                if (r == -1) break
                count += r
            }
        }
        return count
    }

    private fun buildStreamingUriBody(
        context: Context,
        uri: Uri,
        mediaType: MediaType,
        contentLength: Long,
        onProgress: ((uploaded: Long, total: Long, speedBps: Long) -> Unit)? = null
    ): RequestBody = object : RequestBody() {
        override fun contentType(): MediaType = mediaType
        override fun contentLength(): Long = contentLength
        override fun writeTo(sink: BufferedSink) {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("تعذّر قراءة الملف من الهاتف، ربما تم حذفه.")
            input.use { stream ->
                val buffer = ByteArray(64 * 1024)
                var uploaded = 0L
                val startTime = System.currentTimeMillis()
                var lastReport = 0L
                while (true) {
                    val read = stream.read(buffer)
                    if (read == -1) break
                    sink.write(buffer, 0, read)
                    uploaded += read
                    val now = System.currentTimeMillis()
                    if (onProgress != null && (now - lastReport >= 350L || (contentLength > 0L && uploaded >= contentLength))) {
                        lastReport = now
                        val elapsedSec = ((now - startTime).coerceAtLeast(200L)) / 1000.0
                        val speed = (uploaded / elapsedSec).toLong()
                        onProgress(uploaded, maxOf(contentLength, uploaded), speed)
                    }
                }
                sink.flush()
            }
        }
    }

    suspend fun uploadLocalUriToDrive(
        context: Context,
        uriStr: String,
        fileName: String,
        mimeType: String,
        folderId: String? = null,
        onProgress: ((uploaded: Long, total: Long, speedBps: Long) -> Unit)? = null
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriStr)
        val fileSize = resolveExactUriLength(context, uri)
        if (fileSize <= 0L) throw ApiException("الملف فارغ أو تعذّر تحديد حجمه.")
        // Verify readable before starting Drive upload session
        context.contentResolver.openInputStream(uri)?.close()
            ?: throw ApiException("تعذّر قراءة الملف من الهاتف، ربما تم حذفه.")

        val session = requestJson("GET", "/api/drive/upload-session")
        val accessToken = session.optString("accessToken").trim()
        if (accessToken.isBlank()) throw ApiException("تعذّر الحصول على تصريح رفع درايف.")
        val targetFolderId = folderId?.takeIf { it.isNotBlank() }
            ?: session.optString("defaultFolderId").takeIf { it.isNotBlank() && it != "null" }
        val targetFolderName = session.optString("defaultFolderName").ifBlank { "ملفات تليجرام" }

        val effectiveMime = mimeType.ifBlank { "application/octet-stream" }
        val meta = JSONObject().put("name", fileName)
        if (!targetFolderId.isNullOrBlank()) {
            meta.put("parents", JSONArray().put(targetFolderId))
        }

        val initBuilder = Request.Builder()
            .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&fields=id,name")
            .header("Authorization", "Bearer $accessToken")
            .header("X-Upload-Content-Type", effectiveMime)
            .header("X-Upload-Content-Length", fileSize.toString())
            .post(meta.toString().toRequestBody(jsonMedia))

        val uploadUrl = client.newCall(initBuilder.build()).execute().use { res ->
            if (!res.isSuccessful) {
                val errBody = res.body?.string().orEmpty().take(120)
                throw ApiException("تعذّر بدء الرفع إلى درايف (${res.code}). ${errBody.takeIf { it.isNotBlank() } ?: ""}".trim())
            }
            res.header("Location") ?: throw ApiException("لم يرسل درايف رابط الرفع.")
        }

        val streamingBody = buildStreamingUriBody(
            context = context,
            uri = uri,
            mediaType = effectiveMime.toMediaType(),
            contentLength = fileSize,
            onProgress = onProgress
        )

        val putReq = Request.Builder()
            .url(uploadUrl)
            .header("Content-Type", effectiveMime)
            .put(streamingBody)
            .build()

        val fileId = uploadClient.newCall(putReq).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException("تعذّر رفع الملف إلى درايف (${res.code}).")
            runCatching { JSONObject(raw).optString("id") }.getOrDefault("")
        }
        if (fileId.isBlank()) throw ApiException("تم الرفع دون الحصول على معرّف الملف.")
        fileId to targetFolderName
    }

    suspend fun sendLocalUriToTelegram(
        context: Context,
        uriStr: String,
        fileName: String,
        mimeType: String,
        onProgress: ((uploaded: Long, total: Long, speedBps: Long) -> Unit)? = null
    ): String = withContext(Dispatchers.IO) {
        val uri = Uri.parse(uriStr)
        val fileSize = resolveExactUriLength(context, uri)
        if (fileSize <= 0L) throw ApiException("الملف فارغ أو تعذّر تحديد حجمه.")
        context.contentResolver.openInputStream(uri)?.close()
            ?: throw ApiException("تعذّر قراءة الملف من الهاتف، ربما تم حذفه.")
        val effectiveMime = mimeType.ifBlank { "application/octet-stream" }

        if (fileSize in 1L..3_000_000L) {
            val baseUrl = requireBaseUrl()
            val encodedName = URLEncoder.encode(fileName, "UTF-8").replace("+", "%20")

            fun executeRelay(idToken: String): Pair<Int, String> {
                val streamingBody = buildStreamingUriBody(
                    context = context,
                    uri = uri,
                    mediaType = effectiveMime.toMediaType(),
                    contentLength = fileSize,
                    onProgress = onProgress
                )
                val req = Request.Builder()
                    .url("$baseUrl/api/telegram/send-file")
                    .header("Authorization", "Bearer $idToken")
                    .header("X-File-Name", encodedName)
                    .header("X-Mime-Type", effectiveMime)
                    .post(streamingBody)
                    .build()
                uploadClient.newCall(req).execute().use { res ->
                    return res.code to res.body?.string().orEmpty()
                }
            }

            var (code, raw) = executeRelay(getIdToken(false))
            if (code == 401) {
                val refreshed = executeRelay(getIdToken(true))
                code = refreshed.first
                raw = refreshed.second
            }
            if (code in 200..299) {
                return@withContext "تم إرسال الملف إلى محادثتك في تليجرام مباشرة."
            }
            val j = runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
            if (code != 413) {
                val detail = j.optString("detail").takeIf { it.isNotBlank() }
                val baseMsg = j.optString("errorAr").ifBlank { "تعذّر إرسال الملف إلى تليجرام ($code)." }
                throw ApiException(if (detail != null) "$baseMsg ($detail)" else baseMsg)
            }
        }

        // Larger than 3 MB (or 413): upload to Drive and queue Cloud Worker -> Telegram
        val (driveFileId, _) = try {
            uploadLocalUriToDrive(
                context = context,
                uriStr = uriStr,
                fileName = fileName,
                mimeType = effectiveMime,
                folderId = null,
                onProgress = onProgress
            )
        } catch (err: ApiException) {
            if (err.messageAr.contains("ربط حساب جوجل درايف")) {
                throw ApiException("لإرسال ملفات أكبر من 3 م.ب إلى تليجرام، يرجى ربط جوجل درايف من الإعدادات أولاً.")
            }
            throw err
        }
        sendDriveFileToTelegram(
            DriveFileItem(
                id = driveFileId,
                name = fileName,
                mimeType = effectiveMime,
                size = fileSize.coerceAtLeast(0L)
            )
        )
        "تم رفع الملف الكبير إلى درايف وإدراجه للإرسال إلى تليجرام."
    }

    // ==================== Owner-Only StudyAlert & MEDBOT-JS Bridge ====================

    suspend fun getStudyHealth(): StudyHealth {
        val j = requestJson("GET", "/api/study/health")
        val safety = j.optJSONObject("telegramSafety") ?: JSONObject()
        val fwd = j.optJSONObject("forwardStatus") ?: JSONObject()
        val st = fwd.optJSONObject("stats") ?: JSONObject()
        return StudyHealth(
            transferBotUsername = j.optString("transferBotUsername", "UMED_TD_bot").ifBlank { "UMED_TD_bot" },
            hasAi = j.optBoolean("hasAi", false),
            hasGemini = j.optBoolean("hasGemini", false),
            hasGroq = j.optBoolean("hasGroq", false),
            hasOpenrouter = j.optBoolean("hasOpenrouter", false),
            hasMtproto = j.optBoolean("hasMtproto", false),
            telegramApiId = j.optInt("telegramApiId", 0).takeIf { it > 0 },
            telegramAuthorized = j.optBoolean("telegramAuthorized", false),
            monitoredCount = j.optInt("monitoredCount", 0),
            aiProvider = j.optString("aiProvider", ""),
            aiModel = j.optString("aiModel", ""),
            aiStatus = j.optString("aiStatus", "ready"),
            floodWaitSeconds = safety.optInt("floodWaitSeconds", 0),
            forwardLive = safety.optBoolean("forwardLive", false),
            forwardEnabled = fwd.optBoolean("enabled", false),
            forwardDryRun = fwd.optBoolean("dryRun", true),
            stats = StudyForwardStats(
                total = st.optInt("total", 0),
                forwarded = st.optInt("forwarded", 0),
                dryRun = st.optInt("dry_run", 0),
                skipped = st.optInt("skipped", 0),
                review = st.optInt("review", 0),
                error = st.optInt("error", 0)
            )
        )
    }

    suspend fun saveStudyConfig(
        apiId: Int?,
        apiHash: String,
        gemini: String,
        groq: String,
        openrouter: String
    ) {
        val body = JSONObject()
        if (apiId != null && apiId > 0) body.put("telegramApiId", apiId)
        if (apiHash.isNotBlank()) body.put("telegramApiHash", apiHash.trim())
        if (gemini.isNotBlank()) body.put("geminiApiKey", gemini.trim())
        if (groq.isNotBlank()) body.put("groqApiKey", groq.trim())
        if (openrouter.isNotBlank()) body.put("openrouterApiKey", openrouter.trim())
        requestJson("POST", "/api/study/config", body)
    }

    suspend fun deleteStudyKey(keyName: String) {
        requestJson("DELETE", "/api/study/config/key/${URLEncoder.encode(keyName, "UTF-8")}")
    }

    suspend fun clearStudyCooldown() {
        requestJson("POST", "/api/study/cooldown/clear")
    }

    suspend fun sendStudyTgCode(phone: String): JSONObject {
        return requestJson("POST", "/api/study/auth/send-code", JSONObject().put("phone", phone.trim()))
    }

    suspend fun verifyStudyTgCode(phone: String, code: String, password: String?): JSONObject {
        val body = JSONObject().put("phone", phone.trim()).put("code", code.trim())
        if (!password.isNullOrBlank()) body.put("password", password)
        return requestJson("POST", "/api/study/auth/verify", body)
    }

    suspend fun logoutStudyTg() {
        requestJson("POST", "/api/study/auth/logout")
    }

    suspend fun getStudyChannels(): List<StudyChannel> {
        val j = requestJson("GET", "/api/study/channels")
        val arr = j.optJSONArray("channels") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    StudyChannel(
                        id = o.optString("id"),
                        title = o.optString("title", "قناة بدون اسم"),
                        username = o.optString("username").takeIf { it.isNotBlank() && it != "null" },
                        isPrivate = o.optBoolean("isPrivate", false),
                        isMonitored = o.optBoolean("isMonitored", false)
                    )
                )
            }
        }
    }

    suspend fun refreshStudyChannels(): JSONObject {
        return requestJson("POST", "/api/study/channels/refresh")
    }

    suspend fun selectStudyChannels(ids: List<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        requestJson("POST", "/api/study/channels/select", JSONObject().put("channelIds", arr))
    }

    suspend fun getStudyEvents(): List<StudyEvent> {
        val j = requestJson("GET", "/api/study/events")
        val arr = j.optJSONArray("events") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    StudyEvent(
                        id = o.optString("id"),
                        channelId = o.optString("channelId"),
                        channelTitle = o.optString("channelTitle", "قناة دراسية"),
                        messageId = o.optLong("messageId", 0L),
                        eventType = o.optString("eventType", "announcement"),
                        course = o.optString("course", "عام"),
                        title = o.optString("title"),
                        date = o.optString("date").takeIf { it.isNotBlank() && it != "null" },
                        startTime = o.optString("startTime").takeIf { it.isNotBlank() && it != "null" },
                        endTime = o.optString("endTime").takeIf { it.isNotBlank() && it != "null" },
                        locationOrLink = o.optString("locationOrLink").takeIf { it.isNotBlank() && it != "null" },
                        notes = o.optString("notes", ""),
                        rawText = o.optString("rawText", ""),
                        isUrgent = o.optBoolean("isUrgent", false),
                        createdAt = o.optString("createdAt").takeIf { it.isNotBlank() && it != "null" }
                    )
                )
            }
        }
    }

    suspend fun addStudyEvent(
        eventType: String,
        course: String,
        title: String,
        date: String?,
        startTime: String?,
        endTime: String?,
        locationOrLink: String?,
        notes: String,
        isUrgent: Boolean
    ): JSONObject {
        val body = JSONObject()
            .put("eventType", eventType)
            .put("course", course.ifBlank { "عام" })
            .put("title", title.trim())
            .put("date", date?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("startTime", startTime?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("endTime", endTime?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("locationOrLink", locationOrLink?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
            .put("notes", notes.trim())
            .put("isUrgent", isUrgent)
        return requestJson("POST", "/api/study/events", body)
    }

    suspend fun analyzeStudyDirect(
        channelTitle: String,
        text: String,
        fileBase64: String? = null,
        mimeType: String? = null,
        fileName: String? = null
    ): JSONObject {
        val body = JSONObject()
            .put("channelTitle", channelTitle.ifBlank { "تحليل مباشر" })
            .put("text", text.trim())
        if (!fileBase64.isNullOrBlank() && !mimeType.isNullOrBlank()) {
            body.put("fileBase64", fileBase64)
            body.put("mimeType", mimeType)
            if (!fileName.isNullOrBlank()) body.put("fileName", fileName)
        }
        return requestJson("POST", "/api/study/analyze", body)
    }

    suspend fun summarizePdfPage(
        text: String,
        pageNumber: Int,
        fileName: String,
        mode: String = "summary"
    ): JSONObject {
        val body = JSONObject()
            .put("text", text.trim())
            .put("pageNumber", pageNumber)
            .put("fileName", fileName.trim())
            .put("mode", mode)
        return requestJson("POST", "/api/study/summarize-page", body)
    }

    suspend fun deleteStudyEvent(id: String) {
        requestJson("DELETE", "/api/study/events/${URLEncoder.encode(id, "UTF-8")}")
    }

    suspend fun triggerStudySync(): JSONObject {
        return requestJson("POST", "/api/study/sync")
    }

    suspend fun getStudyForwardConfig(): StudyForwardConfig {
        val j = requestJson("GET", "/api/study/forward/config")
        val c = j.optJSONObject("config") ?: JSONObject()
        val srcArr = c.optJSONArray("sourceChannelIds")
        val srcIds = buildList {
            if (srcArr != null) {
                for (i in 0 until srcArr.length()) {
                    val v = srcArr.optString(i, "").trim()
                    if (v.isNotBlank()) add(v)
                }
            }
        }
        return StudyForwardConfig(
            enabled = c.optBoolean("enabled", false),
            target = c.optString("target", ""),
            dryRun = c.optBoolean("dryRun", true),
            sendContextHeader = c.optBoolean("sendContextHeader", true),
            minConfidence = c.optDouble("minConfidence", 0.85),
            delaySeconds = c.optDouble("delaySeconds", 3.0),
            excludeRules = c.optString("excludeRules", StudyForwardConfig.DEFAULT_EXCLUDE_RULES),
            blockedKeywords = c.optString("blockedKeywords", ""),
            includeVideos = c.optBoolean("includeVideos", true),
            includeAudio = c.optBoolean("includeAudio", true),
            includePhotos = c.optBoolean("includePhotos", true),
            includeDocuments = c.optBoolean("includeDocuments", true),
            includeLinks = c.optBoolean("includeLinks", true),
            sourceChannelIds = srcIds
        )
    }

    suspend fun saveStudyForwardConfig(cfg: StudyForwardConfig) {
        val srcArr = JSONArray()
        cfg.sourceChannelIds.forEach { srcArr.put(it) }
        val body = JSONObject()
            .put("enabled", cfg.enabled)
            .put("target", cfg.target)
            .put("dryRun", cfg.dryRun)
            .put("sendContextHeader", cfg.sendContextHeader)
            .put("minConfidence", cfg.minConfidence)
            .put("delaySeconds", cfg.delaySeconds)
            .put("excludeRules", cfg.excludeRules)
            .put("blockedKeywords", cfg.blockedKeywords)
            .put("includeVideos", cfg.includeVideos)
            .put("includeAudio", cfg.includeAudio)
            .put("includePhotos", cfg.includePhotos)
            .put("includeDocuments", cfg.includeDocuments)
            .put("includeLinks", cfg.includeLinks)
            .put("sourceChannelIds", srcArr)
        requestJson("POST", "/api/study/forward/config", body)
    }

    suspend fun resetStudyForwardDedup() {
        requestJson("POST", "/api/study/forward/reset-dedup")
    }

    suspend fun triggerStudyForwardRun(force: Boolean): JSONObject {
        return requestJson("POST", "/api/study/forward/run?limit=15&force=${if (force) "true" else "false"}")
    }

    suspend fun testStudyForwardFilter(
        channelTitle: String,
        mediaKind: String,
        fileName: String,
        text: String,
        contextBefore: String,
        excludeRules: String
    ): StudyForwardTestResult {
        val ctxArr = JSONArray()
        if (contextBefore.isNotBlank()) ctxArr.put(contextBefore.trim())
        val body = JSONObject()
            .put("channelTitle", channelTitle)
            .put("mediaKind", mediaKind)
            .put("fileName", fileName.ifBlank { JSONObject.NULL })
            .put("text", text)
            .put("contextBefore", ctxArr)
            .put("excludeRules", excludeRules)
        val j = requestJson("POST", "/api/study/forward/test", body)
        val d = j.optJSONObject("decision") ?: JSONObject()
        return StudyForwardTestResult(
            effectiveAction = j.optString("effectiveAction", d.optString("decision", "skip")),
            confidence = d.optDouble("confidence", 0.0),
            category = d.optString("category", "other"),
            reason = d.optString("reason", ""),
            contextHeader = j.optString("contextHeader").takeIf { it.isNotBlank() && it != "null" },
            provider = j.optString("provider", ""),
            model = j.optString("model", "")
        )
    }

    suspend fun getStudyForwardLogs(): List<StudyForwardLog> {
        val j = requestJson("GET", "/api/study/forward/logs?limit=80")
        val arr = j.optJSONArray("logs") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val msgArr = o.optJSONArray("messageIds")
                val msgIds = buildList {
                    if (msgArr != null) {
                        for (k in 0 until msgArr.length()) {
                            val v = msgArr.optLong(k, 0L)
                            if (v > 0L) add(v)
                        }
                    } else {
                        val single = o.optLong("messageId", 0L)
                        if (single > 0L) add(single)
                    }
                }
                add(
                    StudyForwardLog(
                        id = o.optString("id"),
                        channelId = o.optString("channelId", ""),
                        messageIds = msgIds,
                        channelTitle = o.optString("channelTitle", ""),
                        mediaKind = o.optString("mediaKind", "text"),
                        fileName = o.optString("fileName").takeIf { it.isNotBlank() && it != "null" },
                        snippet = o.optString("snippet", ""),
                        status = o.optString("status", "skipped"),
                        confidence = o.optDouble("confidence", 0.0),
                        reason = o.optString("reason", ""),
                        category = o.optString("category", "other"),
                        course = o.optString("course").takeIf { it.isNotBlank() && it != "null" },
                        contextHeader = o.optString("contextHeader").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = o.optString("createdAt", "")
                    )
                )
            }
        }
    }

    suspend fun approveStudyForwardLog(logId: String, contextHeader: String?): JSONObject {
        val body = JSONObject()
        if (!contextHeader.isNullOrBlank()) body.put("contextHeader", contextHeader.trim())
        return requestJson("POST", "/api/study/forward/logs/${URLEncoder.encode(logId, "UTF-8")}/approve", body)
    }

    suspend fun dismissStudyForwardLog(logId: String) {
        requestJson("POST", "/api/study/forward/logs/${URLEncoder.encode(logId, "UTF-8")}/dismiss")
    }

    suspend fun clearStudyForwardLogs() {
        requestJson("DELETE", "/api/study/forward/logs")
    }

    suspend fun getStudyTasks(): List<StudyTaskItem> {
        val j = requestJson("GET", "/api/study/tasks")
        val arr = j.optJSONArray("tasks") ?: JSONArray()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(
                    StudyTaskItem(
                        id = o.optString("id"),
                        action = o.optString("action"),
                        status = o.optString("status", "queued"),
                        errorAr = o.optString("errorAr").takeIf { it.isNotBlank() && it != "null" },
                        createdAt = o.optLong("createdAt", 0L)
                    )
                )
            }
        }
    }

    suspend fun cancelPendingStudyTasks(): Int {
        val j = requestJson("DELETE", "/api/study/tasks/pending")
        return j.optInt("cancelled", 0)
    }

    suspend fun getStudyTask(taskId: String): JSONObject {
        return requestJson("GET", "/api/study/tasks/${URLEncoder.encode(taskId, "UTF-8")}")
    }

    companion object {
        private const val KEY_CACHED_PROFILE = "cached_profile"
        private const val KEY_SERVER_URL = "cloud_server_url"
        private const val KEY_HIDDEN_JOBS = "hidden_job_ids"
        private const val KEY_HIDDEN_JOBS_JSON = "hidden_job_ids_json_v2"
        private const val KEY_AUTO_DOWNLOADED_JOBS = "auto_downloaded_job_ids_v1"
        private const val KEY_AUTO_PUSHED_JOBS = "auto_pushed_job_ids_v1"
        private const val KEY_LOCAL_JOB_META = "local_job_meta_v1"
    }
}
