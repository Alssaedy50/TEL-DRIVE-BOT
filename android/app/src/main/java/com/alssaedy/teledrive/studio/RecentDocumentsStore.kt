package com.alssaedy.teledrive.studio

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class RecentPdfDoc(
    val uriString: String,
    val title: String,
    val lastPage: Int,
    val pageCount: Int,
    val lastOpenedMs: Long
)

object RecentDocumentsStore {
    private const val PREFS_NAME = "naqel_recent_docs"
    private const val KEY_ITEMS = "recent_pdfs_v1"
    private const val MAX_ITEMS = 15

    fun list(context: Context): List<RecentPdfDoc> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<RecentPdfDoc>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("uri").trim()
                if (u.isEmpty()) continue
                out.add(
                    RecentPdfDoc(
                        uriString = u,
                        title = o.optString("title").ifBlank { "مستند PDF" },
                        lastPage = o.optInt("lastPage", 0).coerceAtLeast(0),
                        pageCount = o.optInt("pageCount", 0).coerceAtLeast(0),
                        lastOpenedMs = o.optLong("lastOpenedMs", 0L)
                    )
                )
            }
            out.sortedByDescending { it.lastOpenedMs }
        }.getOrDefault(emptyList())
    }

    fun getLastPage(context: Context, uri: Uri): Int {
        val key = uri.toString()
        return list(context).firstOrNull { it.uriString == key }?.lastPage ?: 0
    }

    fun record(context: Context, uri: Uri, title: String, lastPage: Int, pageCount: Int) {
        val key = uri.toString()
        if (key.isBlank()) return
        val existing = list(context).filterNot { it.uriString == key }
        val entry = RecentPdfDoc(
            uriString = key,
            title = title.ifBlank { "مستند PDF" },
            lastPage = lastPage.coerceAtLeast(0),
            pageCount = pageCount.coerceAtLeast(0),
            lastOpenedMs = System.currentTimeMillis()
        )
        save(context, (listOf(entry) + existing).take(MAX_ITEMS))
    }

    fun remove(context: Context, uriString: String) {
        save(context, list(context).filterNot { it.uriString == uriString })
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ITEMS)
            .apply()
    }

    private fun save(context: Context, items: List<RecentPdfDoc>) {
        val arr = JSONArray()
        items.forEach { d ->
            arr.put(
                JSONObject().apply {
                    put("uri", d.uriString)
                    put("title", d.title)
                    put("lastPage", d.lastPage)
                    put("pageCount", d.pageCount)
                    put("lastOpenedMs", d.lastOpenedMs)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ITEMS, arr.toString())
            .apply()
    }
}

data class PdfBookmark(
    val pageIndex: Int,
    val label: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

object PdfBookmarksStore {
    private const val PREFS_NAME = "naqel_pdf_bookmarks_v1"

    private fun keyForUri(uri: Uri): String {
        val raw = uri.toString()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return "bm_" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun list(context: Context, uri: Uri): List<PdfBookmark> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(keyForUri(uri), null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<PdfBookmark>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val p = o.optInt("pageIndex", -1)
                if (p < 0) continue
                out.add(
                    PdfBookmark(
                        pageIndex = p,
                        label = o.optString("label", "").trim(),
                        createdAtMs = o.optLong("createdAtMs", 0L)
                    )
                )
            }
            out.sortedBy { it.pageIndex }
        }.getOrDefault(emptyList())
    }

    fun toggle(context: Context, uri: Uri, pageIndex: Int, label: String = ""): Boolean {
        val current = list(context, uri)
        val exists = current.any { it.pageIndex == pageIndex }
        val updated = if (exists) {
            current.filterNot { it.pageIndex == pageIndex }
        } else {
            (current + PdfBookmark(pageIndex = pageIndex, label = label.trim(), createdAtMs = System.currentTimeMillis()))
                .sortedBy { it.pageIndex }
        }
        save(context, uri, updated)
        return !exists
    }

    fun remove(context: Context, uri: Uri, pageIndex: Int) {
        val updated = list(context, uri).filterNot { it.pageIndex == pageIndex }
        save(context, uri, updated)
    }

    private fun save(context: Context, uri: Uri, items: List<PdfBookmark>) {
        val arr = JSONArray()
        items.forEach { bm ->
            arr.put(
                JSONObject().apply {
                    put("pageIndex", bm.pageIndex)
                    put("label", bm.label)
                    put("createdAtMs", bm.createdAtMs)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(keyForUri(uri), arr.toString())
            .apply()
    }
}
