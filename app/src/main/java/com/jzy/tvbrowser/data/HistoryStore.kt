package com.jzy.tvbrowser.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.jzy.tvbrowser.browser.UrlFormatter
import org.json.JSONArray
import org.json.JSONObject

data class HistoryEntry(
    val title: String,
    val url: String,
    val visitedAtMs: Long,
)

/**
 * Ultra-lightweight persistent recent-history store (capped at 20 entries in SharedPreferences, ~2 KB).
 * Powers the "↺ Resume Last" pill on Home, the Recent History dialog, and URL bar autocomplete.
 */
class HistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var cache: List<HistoryEntry>? = null

    fun getEntries(): List<HistoryEntry> {
        cache?.let { return it }
        return decodeJson(prefs.getString(KEY_HISTORY, "[]") ?: "[]").also { cache = it }
    }

    fun latest(): HistoryEntry? = getEntries().firstOrNull()

    fun asTitleUrlPairs(): List<Pair<String, String>> =
        getEntries().map { it.title to it.url }

    fun record(title: String, url: String, nowMs: Long = System.currentTimeMillis()) {
        val updated = addOrMoveToTop(getEntries(), title, url, nowMs, MAX_ENTRIES)
        if (updated === cache) return
        save(updated)
    }

    fun clear() {
        save(emptyList())
    }

    fun exportJsonArray(): JSONArray = encodeJsonArray(getEntries())

    fun importJsonArray(array: JSONArray?): Int {
        if (array == null) return 0
        val decoded = decodeJsonArray(array).take(MAX_ENTRIES)
        save(decoded)
        return decoded.size
    }

    private fun save(entries: List<HistoryEntry>) {
        cache = entries
        prefs.edit { putString(KEY_HISTORY, encodeJsonArray(entries).toString()) }
    }

    companion object {
        private const val TAG = "HistoryStore"
        private const val PREFS_NAME = "kaizoku_history_prefs"
        private const val KEY_HISTORY = "recent_history_json"
        const val MAX_ENTRIES = 20

        fun addOrMoveToTop(
            existing: List<HistoryEntry>,
            rawTitle: String,
            rawUrl: String,
            nowMs: Long = System.currentTimeMillis(),
            maxEntries: Int = MAX_ENTRIES,
        ): List<HistoryEntry> {
            val url = rawUrl.trim()
            if (!url.startsWith("http://", ignoreCase = true) &&
                !url.startsWith("https://", ignoreCase = true)
            ) {
                return existing
            }
            val cleanTitle = rawTitle.trim()
                .ifBlank { UrlFormatter.extractDisplayHost(url).ifBlank { url } }

            // Avoid redundant disk writes if the top entry already has identical url & title
            val first = existing.firstOrNull()
            if (first != null &&
                first.url.equals(url, ignoreCase = true) &&
                first.title == cleanTitle
            ) {
                return existing
            }

            val next = ArrayList<HistoryEntry>(maxEntries.coerceAtLeast(1))
            next.add(HistoryEntry(title = cleanTitle, url = url, visitedAtMs = nowMs))
            for (item in existing) {
                if (next.size >= maxEntries) break
                if (!item.url.equals(url, ignoreCase = true)) {
                    next.add(item)
                }
            }
            return next
        }

        fun encodeJsonArray(entries: List<HistoryEntry>): JSONArray {
            val arr = JSONArray()
            for (e in entries) {
                arr.put(
                    JSONObject().apply {
                        put("title", e.title)
                        put("url", e.url)
                        put("visitedAtMs", e.visitedAtMs)
                    }
                )
            }
            return arr
        }

        fun decodeJson(raw: String): List<HistoryEntry> {
            return try {
                decodeJsonArray(JSONArray(raw))
            } catch (e: Exception) {
                Log.w(TAG, "Failed decoding history JSON", e)
                emptyList()
            }
        }

        fun decodeJsonArray(arr: JSONArray): List<HistoryEntry> {
            val out = mutableListOf<HistoryEntry>()
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val url = obj.optString("url").trim()
                if (!url.startsWith("http://", ignoreCase = true) &&
                    !url.startsWith("https://", ignoreCase = true)
                ) continue
                if (!seen.add(url.lowercase())) continue
                val title = obj.optString("title").trim()
                    .ifBlank { UrlFormatter.extractDisplayHost(url).ifBlank { url } }
                val ts = obj.optLong("visitedAtMs", 0L)
                out.add(HistoryEntry(title = title, url = url, visitedAtMs = ts))
                if (out.size >= MAX_ENTRIES) break
            }
            return out
        }
    }
}
