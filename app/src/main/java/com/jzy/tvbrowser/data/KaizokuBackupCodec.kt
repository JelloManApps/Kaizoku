package com.jzy.tvbrowser.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Versioned JSON backup & restore codec for Kaizoku bookmarks, settings, per-site prefs, and history.
 * Used on-demand by the LAN QR PhoneSendServer (0% idle CPU/RAM).
 */
object KaizokuBackupCodec {
    const val SCHEMA_VERSION = 1

    data class ImportSummary(
        val ok: Boolean,
        val bookmarksCount: Int = 0,
        val sitePrefsCount: Int = 0,
        val historyCount: Int = 0,
        val message: String,
    )

    fun buildBackupJson(
        bookmarksJson: JSONArray,
        settingsJson: JSONObject,
        sitePrefsJson: JSONObject,
        historyJson: JSONArray,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject().apply {
            put("app", "Kaizoku")
            put("schemaVersion", SCHEMA_VERSION)
            put("exportedAtMs", exportedAtMs)
            put("bookmarks", bookmarksJson)
            put("settings", settingsJson)
            put("sitePrefs", sitePrefsJson)
            put("history", historyJson)
        }
        return root.toString(2)
    }

    fun exportAll(
        settings: BrowserSettings,
        fmhyRepo: FmhyLinkRepository,
        sitePrefsStore: SitePrefsStore,
        historyStore: HistoryStore,
    ): String = buildBackupJson(
        bookmarksJson = fmhyRepo.exportFavoritesJsonArray(),
        settingsJson = settings.exportJson(),
        sitePrefsJson = sitePrefsStore.exportJson(),
        historyJson = historyStore.exportJsonArray(),
    )

    fun parseBackupRoot(rawJson: String): JSONObject? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            val hasKnownKey = obj.has("bookmarks") || obj.has("settings") || obj.has("sitePrefs") || obj.has("history")
            if (hasKnownKey) obj else null
        }.getOrNull()
    }

    fun importAll(
        rawJson: String,
        settings: BrowserSettings,
        fmhyRepo: FmhyLinkRepository,
        sitePrefsStore: SitePrefsStore,
        historyStore: HistoryStore,
    ): ImportSummary {
        val root = parseBackupRoot(rawJson)
            ?: return ImportSummary(ok = false, message = "Invalid Kaizoku backup file")

        var bookmarksCount = 0
        var sitePrefsCount = 0
        var historyCount = 0

        root.optJSONArray("bookmarks")?.let { arr ->
            bookmarksCount = fmhyRepo.importFavoritesJsonArray(arr)
        }
        root.optJSONObject("settings")?.let { obj ->
            settings.importJson(obj)
        }
        root.optJSONObject("sitePrefs")?.let { obj ->
            sitePrefsCount = sitePrefsStore.importJson(obj)
        }
        root.optJSONArray("history")?.let { arr ->
            historyCount = historyStore.importJsonArray(arr)
        }

        val summary = "Restored $bookmarksCount bookmarks, $sitePrefsCount site prefs, settings & $historyCount history items"
        return ImportSummary(
            ok = true,
            bookmarksCount = bookmarksCount,
            sitePrefsCount = sitePrefsCount,
            historyCount = historyCount,
            message = summary,
        )
    }
}
