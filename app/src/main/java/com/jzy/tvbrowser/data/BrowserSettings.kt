package com.jzy.tvbrowser.data

import android.content.Context
import androidx.core.content.edit
import org.json.JSONObject

enum class SearchEngine(val id: String, val label: String, val queryUrlTemplate: String) {
    GOOGLE("google", "Google", "https://www.google.com/search?q=%s"),
    DUCKDUCKGO("ddg", "DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BING("bing", "Bing", "https://www.bing.com/search?q=%s");

    companion object {
        fun fromId(id: String?): SearchEngine = entries.firstOrNull { it.id == id } ?: GOOGLE
    }
}

enum class ChannelKeyAction(val id: String, val label: String) {
    SCROLL_PAGE("scroll", "Scroll Page"),
    SWITCH_TABS("tabs", "Switch Tabs");

    companion object {
        fun fromId(id: String?): ChannelKeyAction = entries.firstOrNull { it.id == id } ?: SCROLL_PAGE
    }
}

enum class DohProvider(val id: String, val label: String, val trrUri: String) {
    SYSTEM("system", "System Default", ""),
    CLOUDFLARE("cloudflare", "Cloudflare (1.1.1.1)", "https://mozilla.cloudflare-dns.com/dns-query"),
    ADGUARD("adguard", "AdGuard DNS (Ad-Block)", "https://dns.adguard-dns.com/dns-query"),
    QUAD9("quad9", "Quad9 (Security)", "https://dns.quad9.net/dns-query");

    companion object {
        fun fromId(id: String?): DohProvider = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

class BrowserSettings(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var desktopMode: Boolean
        get() = prefs.getBoolean(KEY_DESKTOP_MODE, true)
        set(value) = prefs.edit { putBoolean(KEY_DESKTOP_MODE, value) }

    var autoHideTopBar: Boolean
        get() = prefs.getBoolean(KEY_AUTO_HIDE_BAR, false)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_HIDE_BAR, value) }

    var rightEdgeScrollbar: Boolean
        get() = prefs.getBoolean(KEY_RIGHT_SCROLLBAR, true)
        set(value) = prefs.edit { putBoolean(KEY_RIGHT_SCROLLBAR, value) }

    var edgeAutoScroll: Boolean
        get() = prefs.getBoolean(KEY_EDGE_AUTO_SCROLL, true)
        set(value) = prefs.edit { putBoolean(KEY_EDGE_AUTO_SCROLL, value) }

    var autoUnmuteMedia: Boolean
        get() = prefs.getBoolean(KEY_AUTO_UNMUTE, true)
        set(value) = prefs.edit { putBoolean(KEY_AUTO_UNMUTE, value) }

    var blockUnrequestedPopups: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_POPUPS, true)
        set(value) = prefs.edit { putBoolean(KEY_BLOCK_POPUPS, value) }

    var blockWebRtcP2p: Boolean
        get() = prefs.getBoolean(KEY_BLOCK_WEBRTC_P2P, false)
        set(value) = prefs.edit { putBoolean(KEY_BLOCK_WEBRTC_P2P, value) }

    var clearDataOnExit: Boolean
        get() = prefs.getBoolean(KEY_CLEAR_ON_EXIT, false)
        set(value) = prefs.edit { putBoolean(KEY_CLEAR_ON_EXIT, value) }

    var searchEngine: SearchEngine
        get() = SearchEngine.fromId(prefs.getString(KEY_SEARCH_ENGINE, SearchEngine.GOOGLE.id))
        set(value) = prefs.edit { putString(KEY_SEARCH_ENGINE, value.id) }

    var channelKeyAction: ChannelKeyAction
        get() = ChannelKeyAction.fromId(prefs.getString(KEY_CHANNEL_KEY_ACTION, ChannelKeyAction.SCROLL_PAGE.id))
        set(value) = prefs.edit { putString(KEY_CHANNEL_KEY_ACTION, value.id) }

    var dohProvider: DohProvider
        get() = DohProvider.fromId(prefs.getString(KEY_DOH_PROVIDER, DohProvider.SYSTEM.id))
        set(value) = prefs.edit { putString(KEY_DOH_PROVIDER, value.id) }

    // --- Granular Cursor Controls ---
    var cursorTapStepDp: Int
        get() = prefs.getInt(KEY_CURSOR_TAP_STEP_DP, CursorPreset.BALANCED.tapStepDp)
            .coerceIn(MIN_TAP_STEP_DP, MAX_TAP_STEP_DP)
        set(value) = prefs.edit {
            putInt(KEY_CURSOR_TAP_STEP_DP, value.coerceIn(MIN_TAP_STEP_DP, MAX_TAP_STEP_DP))
        }

    var cursorHoldDelayMs: Int
        get() = prefs.getInt(KEY_CURSOR_HOLD_DELAY_MS, CursorPreset.BALANCED.holdDelayMs)
            .coerceIn(MIN_HOLD_DELAY_MS, MAX_HOLD_DELAY_MS)
        set(value) = prefs.edit {
            putInt(KEY_CURSOR_HOLD_DELAY_MS, value.coerceIn(MIN_HOLD_DELAY_MS, MAX_HOLD_DELAY_MS))
        }

    var cursorHoldBaseSpeedDp: Int
        get() = prefs.getInt(KEY_CURSOR_HOLD_BASE_SPEED_DP, CursorPreset.BALANCED.holdBaseSpeedDp)
            .coerceIn(MIN_HOLD_BASE_SPEED_DP, MAX_HOLD_BASE_SPEED_DP)
        set(value) = prefs.edit {
            putInt(KEY_CURSOR_HOLD_BASE_SPEED_DP, value.coerceIn(MIN_HOLD_BASE_SPEED_DP, MAX_HOLD_BASE_SPEED_DP))
        }

    var cursorHoldMaxSpeedDp: Int
        get() = prefs.getInt(KEY_CURSOR_HOLD_MAX_SPEED_DP, CursorPreset.BALANCED.holdMaxSpeedDp)
            .coerceIn(MIN_HOLD_MAX_SPEED_DP, MAX_HOLD_MAX_SPEED_DP)
        set(value) = prefs.edit {
            putInt(KEY_CURSOR_HOLD_MAX_SPEED_DP, value.coerceIn(MIN_HOLD_MAX_SPEED_DP, MAX_HOLD_MAX_SPEED_DP))
        }

    var cursorSize: CursorSize
        get() = CursorSize.fromId(prefs.getString(KEY_CURSOR_SIZE, CursorSize.MEDIUM.id))
        set(value) = prefs.edit { putString(KEY_CURSOR_SIZE, value.id) }

    var cursorClickMode: CursorClickMode
        get() = CursorClickMode.fromId(prefs.getString(KEY_CURSOR_CLICK_MODE, CursorClickMode.TOUCH_TAP.id))
        set(value) = prefs.edit { putString(KEY_CURSOR_CLICK_MODE, value.id) }

    fun getCursorConfig(): CursorConfig = CursorConfig(
        tapStepDp = cursorTapStepDp,
        holdDelayMs = cursorHoldDelayMs,
        holdBaseSpeedDp = cursorHoldBaseSpeedDp,
        holdMaxSpeedDp = cursorHoldMaxSpeedDp.coerceAtLeast(cursorHoldBaseSpeedDp),
        cursorSize = cursorSize,
        edgeAutoScroll = edgeAutoScroll,
        clickMode = cursorClickMode,
    )

    fun detectCursorPreset(): CursorPreset {
        val c = getCursorConfig()
        return listOf(CursorPreset.FINE_PRECISION, CursorPreset.BALANCED, CursorPreset.FAST)
            .firstOrNull { p ->
                p.tapStepDp == c.tapStepDp &&
                    p.holdDelayMs == c.holdDelayMs &&
                    p.holdBaseSpeedDp == c.holdBaseSpeedDp &&
                    p.holdMaxSpeedDp == c.holdMaxSpeedDp
            } ?: CursorPreset.CUSTOM
    }

    fun applyCursorPreset(preset: CursorPreset) {
        if (preset == CursorPreset.CUSTOM) return
        prefs.edit {
            putInt(KEY_CURSOR_TAP_STEP_DP, preset.tapStepDp)
            putInt(KEY_CURSOR_HOLD_DELAY_MS, preset.holdDelayMs)
            putInt(KEY_CURSOR_HOLD_BASE_SPEED_DP, preset.holdBaseSpeedDp)
            putInt(KEY_CURSOR_HOLD_MAX_SPEED_DP, preset.holdMaxSpeedDp)
        }
    }

    fun exportJson(): JSONObject = JSONObject().apply {
        put(KEY_DESKTOP_MODE, desktopMode)
        put(KEY_AUTO_HIDE_BAR, autoHideTopBar)
        put(KEY_RIGHT_SCROLLBAR, rightEdgeScrollbar)
        put(KEY_EDGE_AUTO_SCROLL, edgeAutoScroll)
        put(KEY_AUTO_UNMUTE, autoUnmuteMedia)
        put(KEY_BLOCK_POPUPS, blockUnrequestedPopups)
        put(KEY_BLOCK_WEBRTC_P2P, blockWebRtcP2p)
        put(KEY_CLEAR_ON_EXIT, clearDataOnExit)
        put(KEY_SEARCH_ENGINE, searchEngine.id)
        put(KEY_CHANNEL_KEY_ACTION, channelKeyAction.id)
        put(KEY_DOH_PROVIDER, dohProvider.id)
        put(KEY_CURSOR_TAP_STEP_DP, cursorTapStepDp)
        put(KEY_CURSOR_HOLD_DELAY_MS, cursorHoldDelayMs)
        put(KEY_CURSOR_HOLD_BASE_SPEED_DP, cursorHoldBaseSpeedDp)
        put(KEY_CURSOR_HOLD_MAX_SPEED_DP, cursorHoldMaxSpeedDp)
        put(KEY_CURSOR_SIZE, cursorSize.id)
        put(KEY_CURSOR_CLICK_MODE, cursorClickMode.id)
    }

    fun importJson(obj: JSONObject) {
        prefs.edit {
            if (obj.has(KEY_DESKTOP_MODE)) putBoolean(KEY_DESKTOP_MODE, obj.optBoolean(KEY_DESKTOP_MODE, true))
            if (obj.has(KEY_AUTO_HIDE_BAR)) putBoolean(KEY_AUTO_HIDE_BAR, obj.optBoolean(KEY_AUTO_HIDE_BAR, false))
            if (obj.has(KEY_RIGHT_SCROLLBAR)) putBoolean(KEY_RIGHT_SCROLLBAR, obj.optBoolean(KEY_RIGHT_SCROLLBAR, true))
            if (obj.has(KEY_EDGE_AUTO_SCROLL)) putBoolean(KEY_EDGE_AUTO_SCROLL, obj.optBoolean(KEY_EDGE_AUTO_SCROLL, true))
            if (obj.has(KEY_AUTO_UNMUTE)) putBoolean(KEY_AUTO_UNMUTE, obj.optBoolean(KEY_AUTO_UNMUTE, true))
            if (obj.has(KEY_BLOCK_POPUPS)) putBoolean(KEY_BLOCK_POPUPS, obj.optBoolean(KEY_BLOCK_POPUPS, true))
            if (obj.has(KEY_BLOCK_WEBRTC_P2P)) putBoolean(KEY_BLOCK_WEBRTC_P2P, obj.optBoolean(KEY_BLOCK_WEBRTC_P2P, false))
            if (obj.has(KEY_CLEAR_ON_EXIT)) putBoolean(KEY_CLEAR_ON_EXIT, obj.optBoolean(KEY_CLEAR_ON_EXIT, false))
            if (obj.has(KEY_SEARCH_ENGINE)) putString(KEY_SEARCH_ENGINE, SearchEngine.fromId(obj.optString(KEY_SEARCH_ENGINE)).id)
            if (obj.has(KEY_CHANNEL_KEY_ACTION)) putString(KEY_CHANNEL_KEY_ACTION, ChannelKeyAction.fromId(obj.optString(KEY_CHANNEL_KEY_ACTION)).id)
            if (obj.has(KEY_DOH_PROVIDER)) putString(KEY_DOH_PROVIDER, DohProvider.fromId(obj.optString(KEY_DOH_PROVIDER)).id)
            if (obj.has(KEY_CURSOR_TAP_STEP_DP)) {
                putInt(KEY_CURSOR_TAP_STEP_DP, obj.optInt(KEY_CURSOR_TAP_STEP_DP, CursorPreset.BALANCED.tapStepDp).coerceIn(MIN_TAP_STEP_DP, MAX_TAP_STEP_DP))
            }
            if (obj.has(KEY_CURSOR_HOLD_DELAY_MS)) {
                putInt(KEY_CURSOR_HOLD_DELAY_MS, obj.optInt(KEY_CURSOR_HOLD_DELAY_MS, CursorPreset.BALANCED.holdDelayMs).coerceIn(MIN_HOLD_DELAY_MS, MAX_HOLD_DELAY_MS))
            }
            if (obj.has(KEY_CURSOR_HOLD_BASE_SPEED_DP)) {
                putInt(KEY_CURSOR_HOLD_BASE_SPEED_DP, obj.optInt(KEY_CURSOR_HOLD_BASE_SPEED_DP, CursorPreset.BALANCED.holdBaseSpeedDp).coerceIn(MIN_HOLD_BASE_SPEED_DP, MAX_HOLD_BASE_SPEED_DP))
            }
            if (obj.has(KEY_CURSOR_HOLD_MAX_SPEED_DP)) {
                putInt(KEY_CURSOR_HOLD_MAX_SPEED_DP, obj.optInt(KEY_CURSOR_HOLD_MAX_SPEED_DP, CursorPreset.BALANCED.holdMaxSpeedDp).coerceIn(MIN_HOLD_MAX_SPEED_DP, MAX_HOLD_MAX_SPEED_DP))
            }
            if (obj.has(KEY_CURSOR_SIZE)) putString(KEY_CURSOR_SIZE, CursorSize.fromId(obj.optString(KEY_CURSOR_SIZE)).id)
            if (obj.has(KEY_CURSOR_CLICK_MODE)) putString(KEY_CURSOR_CLICK_MODE, CursorClickMode.fromId(obj.optString(KEY_CURSOR_CLICK_MODE)).id)
        }
    }

    companion object {
        const val MIN_TAP_STEP_DP = 2
        const val MAX_TAP_STEP_DP = 24
        const val MIN_HOLD_DELAY_MS = 100
        const val MAX_HOLD_DELAY_MS = 350
        const val MIN_HOLD_BASE_SPEED_DP = 60
        const val MAX_HOLD_BASE_SPEED_DP = 500
        const val MIN_HOLD_MAX_SPEED_DP = 300
        const val MAX_HOLD_MAX_SPEED_DP = 1_600

        private const val PREFS_NAME = "gecko_tv_browser_prefs"
        private const val KEY_DESKTOP_MODE = "desktop_mode"
        private const val KEY_AUTO_HIDE_BAR = "auto_hide_top_bar"
        private const val KEY_RIGHT_SCROLLBAR = "right_edge_scrollbar"
        private const val KEY_EDGE_AUTO_SCROLL = "edge_auto_scroll"
        private const val KEY_AUTO_UNMUTE = "auto_unmute_media"
        private const val KEY_BLOCK_POPUPS = "block_unrequested_popups"
        private const val KEY_BLOCK_WEBRTC_P2P = "block_webrtc_p2p"
        private const val KEY_CLEAR_ON_EXIT = "clear_data_on_exit"
        private const val KEY_SEARCH_ENGINE = "search_engine"
        private const val KEY_CHANNEL_KEY_ACTION = "channel_key_action"
        private const val KEY_DOH_PROVIDER = "doh_provider"
        private const val KEY_CURSOR_TAP_STEP_DP = "cursor_tap_step_dp"
        private const val KEY_CURSOR_HOLD_DELAY_MS = "cursor_hold_delay_ms"
        private const val KEY_CURSOR_HOLD_BASE_SPEED_DP = "cursor_hold_base_speed_dp"
        private const val KEY_CURSOR_HOLD_MAX_SPEED_DP = "cursor_hold_max_speed_dp"
        private const val KEY_CURSOR_SIZE = "cursor_size"
        private const val KEY_CURSOR_CLICK_MODE = "cursor_click_mode"
    }
}
