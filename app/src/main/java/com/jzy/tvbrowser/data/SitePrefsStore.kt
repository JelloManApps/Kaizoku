package com.jzy.tvbrowser.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.jzy.tvbrowser.browser.UrlFormatter
import org.json.JSONObject

data class SitePrefs(
    val desktopMode: Boolean? = null, // null = inherit global setting
    val zoomPercent: Int = DEFAULT_ZOOM_PERCENT,
    val chromeUa: Boolean = false,
) {
    companion object {
        const val DEFAULT_ZOOM_PERCENT = 100
        val ZOOM_STEPS = listOf(75, 90, 100, 115, 125, 140, 150)

        fun clampZoom(percent: Int): Int =
            ZOOM_STEPS.minByOrNull { kotlin.math.abs(it - percent) } ?: DEFAULT_ZOOM_PERCENT

        fun stepZoom(current: Int, delta: Int): Int {
            val idx = ZOOM_STEPS.indexOf(clampZoom(current)).coerceAtLeast(0)
            return ZOOM_STEPS[(idx + delta).coerceIn(0, ZOOM_STEPS.lastIndex)]
        }
    }
}

/**
 * Remembers Desktop/Mobile mode and Page Zoom % per website domain.
 * Lightweight local JSON cache in SharedPreferences with zero runtime overhead.
 */
class SitePrefsStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cache = LinkedHashMap<String, SitePrefs>()

    init {
        loadAll()
    }

    fun hostKey(urlOrHost: String): String {
        val raw = urlOrHost.trim()
        if (raw.isEmpty()) return ""
        val host = if (raw.contains("://")) UrlFormatter.extractDisplayHost(raw) else raw
        return host.lowercase().removePrefix("www.").trim()
    }

    fun getForUrl(url: String): SitePrefs {
        val key = hostKey(url)
        if (key.isEmpty()) return SitePrefs()
        return cache[key] ?: SitePrefs()
    }

    fun resolveDesktopMode(url: String, globalDefault: Boolean): Boolean {
        return getForUrl(url).desktopMode ?: globalDefault
    }

    fun resolveZoomPercent(url: String): Int {
        return getForUrl(url).zoomPercent
    }

    fun resolveChromeUa(url: String): Boolean {
        return getForUrl(url).chromeUa
    }

    fun setDesktopModeForUrl(url: String, desktop: Boolean) {
        val key = hostKey(url)
        if (key.isEmpty()) return
        val updated = (cache[key] ?: SitePrefs()).copy(desktopMode = desktop)
        putAndSave(key, updated)
    }

    fun setChromeUaForUrl(url: String, chromeUa: Boolean) {
        val key = hostKey(url)
        if (key.isEmpty()) return
        val updated = (cache[key] ?: SitePrefs()).copy(chromeUa = chromeUa)
        putAndSave(key, updated)
    }

    fun setZoomForUrl(url: String, zoomPercent: Int): Int {
        val key = hostKey(url)
        val clamped = SitePrefs.clampZoom(zoomPercent)
        if (key.isEmpty()) return clamped
        val updated = (cache[key] ?: SitePrefs()).copy(zoomPercent = clamped)
        putAndSave(key, updated)
        return clamped
    }

    private fun putAndSave(key: String, entry: SitePrefs) {
        if (entry.desktopMode == null && entry.zoomPercent == SitePrefs.DEFAULT_ZOOM_PERCENT && !entry.chromeUa) {
            cache.remove(key)
        } else {
            cache.remove(key)
            cache[key] = entry
            while (cache.size > MAX_SAVED_HOSTS) {
                val oldest = cache.keys.firstOrNull() ?: break
                cache.remove(oldest)
            }
        }
        persist()
    }

    private fun loadAll() {
        cache.clear()
        val raw = prefs.getString(KEY_SITE_PREFS, "{}") ?: "{}"
        try {
            val root = JSONObject(raw)
            val keys = root.keys()
            while (keys.hasNext()) {
                val host = keys.next()
                val obj = root.optJSONObject(host) ?: continue
                val dm = if (obj.has("desktop")) obj.optBoolean("desktop") else null
                val zoom = SitePrefs.clampZoom(obj.optInt("zoom", SitePrefs.DEFAULT_ZOOM_PERCENT))
                val chromeUa = obj.optBoolean("chromeUa", false)
                cache[host] = SitePrefs(desktopMode = dm, zoomPercent = zoom, chromeUa = chromeUa)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading site prefs", e)
        }
    }

    fun exportJson(): JSONObject {
        val root = JSONObject()
        for ((host, entry) in cache) {
            root.put(
                host,
                JSONObject().apply {
                    if (entry.desktopMode != null) put("desktop", entry.desktopMode)
                    put("zoom", entry.zoomPercent)
                    if (entry.chromeUa) put("chromeUa", true)
                }
            )
        }
        return root
    }

    fun importJson(root: JSONObject): Int {
        cache.clear()
        val keys = root.keys()
        while (keys.hasNext() && cache.size < MAX_SAVED_HOSTS) {
            val rawHost = keys.next()
            val key = hostKey(rawHost)
            if (key.isEmpty()) continue
            val obj = root.optJSONObject(rawHost) ?: continue
            val dm = if (obj.has("desktop")) obj.optBoolean("desktop") else null
            val zoom = SitePrefs.clampZoom(obj.optInt("zoom", SitePrefs.DEFAULT_ZOOM_PERCENT))
            val chromeUa = obj.optBoolean("chromeUa", false)
            if (dm != null || zoom != SitePrefs.DEFAULT_ZOOM_PERCENT || chromeUa) {
                cache[key] = SitePrefs(desktopMode = dm, zoomPercent = zoom, chromeUa = chromeUa)
            }
        }
        persist()
        return cache.size
    }

    private fun persist() {
        prefs.edit { putString(KEY_SITE_PREFS, exportJson().toString()) }
    }

    companion object {
        private const val TAG = "SitePrefsStore"
        private const val PREFS_NAME = "kaizoku_site_prefs"
        private const val KEY_SITE_PREFS = "per_host_prefs_json"
        private const val MAX_SAVED_HOSTS = 120
    }
}
