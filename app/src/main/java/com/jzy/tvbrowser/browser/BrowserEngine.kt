package com.jzy.tvbrowser.browser

import android.content.Context
import android.graphics.Color
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.jzy.tvbrowser.BuildConfig
import com.jzy.tvbrowser.data.BrowserSettings
import com.jzy.tvbrowser.data.DohProvider
import com.jzy.tvbrowser.data.SitePrefs
import com.jzy.tvbrowser.data.SitePrefsStore
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.MediaSession
import org.mozilla.geckoview.StorageController
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.WebRequestError
import org.mozilla.geckoview.WebResponse
import java.io.File

class BrowserEngine(
    private val context: Context,
    private val mainGeckoView: GeckoView,
    private val popupGeckoView: GeckoView,
    private val sitePrefsStore: SitePrefsStore,
    private val webPromptDelegate: GeckoSession.PromptDelegate,
    private val listener: Listener,
) {

    enum class VideoFitMode(val id: String, val shortLabel: String, val toastLabel: String) {
        NORMAL("normal", "Normal", "Video Fit: Normal (Original)"),
        FILL("fill", "Fill", "Video Fit: Fill Screen (Crop Bars)"),
        ZOOM("zoom", "Zoom 112%", "Video Fit: Zoom 112% (Overscan)");

        fun step(delta: Int): VideoFitMode {
            val all = entries
            return all[(all.indexOf(this) + delta + all.size) % all.size]
        }
    }

    data class PageErrorInfo(
        val url: String,
        val title: String,
        val detail: String,
        val isSslError: Boolean,
    )

    data class TabInfo(
        val id: Int,
        val title: String,
        val url: String,
        val isActive: Boolean,
        val isStartPage: Boolean,
        val isSleeping: Boolean,
        val canGoBack: Boolean,
        val canGoForward: Boolean,
        val isLoading: Boolean,
        val progress: Int,
        val isPlayingAudio: Boolean,
    )

    data class MediaStateSnapshot(
        val hasMedia: Boolean,
        val isPlaying: Boolean,
        val positionSec: Double,
        val durationSec: Double,
        val title: String,
        val isLive: Boolean,
    )

    data class ExtensionInfo(
        val id: String,
        val name: String,
        val version: String,
        val description: String,
        val enabled: Boolean,
        val isBuiltIn: Boolean,
        val hasPopupAction: Boolean,
        val hasOptionsPage: Boolean,
        val badgeText: String,
    )

    data class ElementPickCandidate(
        val label: String,
        val domain: String,
        val selector: String,
        val textMatch: String,
        val ublockRule: String,
        val sizeLabel: String,
    )

    private class ManagedTab(
        val id: Int,
        var session: GeckoSession? = null,
        var title: String = "Home",
        var url: String = "",
        var topLevelHost: String = "",
        var isSleeping: Boolean = false,
        var lastActiveAtMs: Long = SystemClock.uptimeMillis(),
        var canGoBack: Boolean = false,
        var canGoForward: Boolean = false,
        var isLoading: Boolean = false,
        var progress: Int = 0,
        var isPlayingAudio: Boolean = false,
        var mediaSession: MediaSession? = null,
        var mediaIsPlaying: Boolean = false,
        var mediaPositionSec: Double = 0.0,
        var mediaDurationSec: Double = 0.0,
        var mediaPlaybackRate: Double = 1.0,
        var mediaPositionUpdatedAtMs: Long = 0L,
        var mediaTitle: String = "",
        var lastError: PageErrorInfo? = null,
        var lastCrashAtMs: Long = 0L,
        var consecutiveCrashes: Int = 0,
        var openerTabId: Int? = null,
        var openerUrl: String? = null,
        var popupGuardUntilMs: Long = 0L,
        val extensionActions: MutableMap<String, WebExtension.Action> = mutableMapOf(),
    ) {
        val isStartPage: Boolean get() = session == null && !isSleeping && url.isBlank()

        fun toInfo(activeId: Int?): TabInfo = TabInfo(
            id = id,
            title = title.ifBlank { UrlFormatter.extractDisplayHost(url).ifBlank { "Home" } },
            url = url,
            isActive = id == activeId,
            isStartPage = isStartPage,
            isSleeping = isSleeping,
            canGoBack = canGoBack,
            canGoForward = canGoForward,
            isLoading = isLoading,
            progress = progress,
            isPlayingAudio = isPlayingAudio,
        )

        fun toMediaSnapshot(): MediaStateSnapshot {
            val hasMedia = mediaSession != null
            val isLive = !hasMedia || mediaDurationSec <= 0.0 ||
                mediaDurationSec.isInfinite() || mediaDurationSec.isNaN()
            val pos = if (!hasMedia) {
                0.0
            } else if (!isLive && mediaIsPlaying && mediaPositionUpdatedAtMs > 0L) {
                val elapsedSec = (SystemClock.uptimeMillis() - mediaPositionUpdatedAtMs) / 1000.0
                (mediaPositionSec + elapsedSec * mediaPlaybackRate).coerceIn(0.0, mediaDurationSec)
            } else {
                mediaPositionSec.coerceAtLeast(0.0)
            }
            return MediaStateSnapshot(
                hasMedia = hasMedia,
                isPlaying = mediaIsPlaying,
                positionSec = pos,
                durationSec = if (isLive) 0.0 else mediaDurationSec,
                title = mediaTitle.ifBlank { title },
                isLive = isLive,
            )
        }
    }

    interface Listener {
        fun onTabsChanged(tabs: List<TabInfo>, activeTab: TabInfo?)
        fun onActiveTabLoadingChanged(progress: Int, isLoading: Boolean)
        fun onActiveMediaStateChanged(state: MediaStateSnapshot)
        fun onPageLoadError(error: PageErrorInfo?)
        fun onFullScreenChanged(fullScreen: Boolean)
        fun onUBlockStateChanged(ready: Boolean, badgeText: String)
        fun onExtensionsChanged(extensions: List<ExtensionInfo>)
        fun onExtensionPopupChanged(open: Boolean, title: String)
        fun onHistoryRecorded(title: String, url: String)
        fun onXpiInstallRequested(xpiUrl: String)
        fun onElementPicked(
            candidates: List<ElementPickCandidate>,
            defaultIndex: Int,
            linkUrl: String? = null,
            linkLabel: String? = null,
        )
        fun onUBlockFilterSaved(success: Boolean, filter: String, error: String)
        fun onStatusMessage(message: String)
    }

    private val runtime: GeckoRuntime = getOrCreateRuntime(context.applicationContext)
    private val maxLiveSessions: Int = TabMemoryPolicy.maxLiveSessions(context)
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var hasAudioFocus = false
    private var pausedByTransientAudioFocus = false

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val active = activeTab()
        val ms = active?.mediaSession
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                pausedByTransientAudioFocus = false
                ms?.let {
                    runCatching {
                        it.notifySystemAudioFocusChange(MediaSession.SYSTEM_AUDIO_FOCUS_PERMANENT_LOSS)
                        it.pause()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (active?.mediaIsPlaying == true) {
                    pausedByTransientAudioFocus = true
                }
                ms?.let {
                    runCatching {
                        it.notifySystemAudioFocusChange(MediaSession.SYSTEM_AUDIO_FOCUS_TRANSIENT_LOSS)
                        it.pause()
                    }
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                ms?.let {
                    runCatching {
                        it.notifySystemAudioFocusChange(MediaSession.SYSTEM_AUDIO_FOCUS_GAIN)
                        if (pausedByTransientAudioFocus) {
                            pausedByTransientAudioFocus = false
                            it.play()
                        }
                    }
                }
            }
        }
    }

    private val audioFocusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build()
        )
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener(audioFocusListener)
        .build()

    private fun requestSystemAudioFocus() {
        if (hasAudioFocus) return
        val res = runCatching { audioManager?.requestAudioFocus(audioFocusRequest) }.getOrNull()
        hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
    }

    private fun abandonSystemAudioFocus() {
        if (!hasAudioFocus) return
        hasAudioFocus = false
        pausedByTransientAudioFocus = false
        runCatching { audioManager?.abandonAudioFocusRequest(audioFocusRequest) }
    }

    private val tabs = mutableListOf<ManagedTab>()
    private var nextTabId = 1
    private var activeTabId: Int? = null

    private val installedExtensions = LinkedHashMap<String, WebExtension>()
    private val defaultActions = mutableMapOf<String, WebExtension.Action>()

    private var popupSession: GeckoSession? = null
    private var popupExtensionId: String? = null
    private var uBlockReady: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var controlsPort: WebExtension.Port? = null
    private var uBlockBridgePort: WebExtension.Port? = null
    private val pendingUBlockFilters = ArrayDeque<Pair<String, String?>>()
    private var nextBridgeRequestId = 1
    private val pendingGetFiltersCallbacks = mutableMapOf<Int, (Boolean, String) -> Unit>()
    private val pendingRemoveFilterCallbacks = mutableMapOf<Int, (Boolean, String, String) -> Unit>()
    private val pendingPopupCallbacks = mutableMapOf<Int, (Boolean, String) -> Unit>()

    var desktopMode: Boolean = true
        private set
    var autoUnmuteMedia: Boolean = true
    var blockUnrequestedPopups: Boolean = true
    var activeVideoFitMode: VideoFitMode = VideoFitMode.NORMAL
        private set

    val isExtensionPopupOpen: Boolean
        get() = popupSession != null

    val tabCount: Int
        get() = tabs.size

    fun initialize(
        desktopMode: Boolean,
        autoUnmuteMedia: Boolean,
        blockUnrequestedPopups: Boolean,
        dohProvider: DohProvider = DohProvider.SYSTEM,
    ) {
        this.desktopMode = desktopMode
        this.autoUnmuteMedia = autoUnmuteMedia
        this.blockUnrequestedPopups = blockUnrequestedPopups

        setDohProvider(dohProvider)

        mainGeckoView.coverUntilFirstPaint(Color.parseColor("#050508"))
        popupGeckoView.coverUntilFirstPaint(Color.parseColor("#0A0C14"))

        registerExtensionControllerDelegates()
        loadExtensions()
        openNewTab(url = null, switchToIt = true)
    }

    fun setDohProvider(provider: DohProvider) {
        runCatching {
            val rs = runtime.settings
            if (provider == DohProvider.SYSTEM || provider.trrUri.isBlank()) {
                rs.setDohAutoselectEnabled(false)
                rs.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_OFF)
                rs.setTrustedRecursiveResolverUri("")
            } else {
                rs.setDohAutoselectEnabled(false)
                rs.setTrustedRecursiveResolverUri(provider.trrUri)
                rs.setTrustedRecursiveResolverMode(GeckoRuntimeSettings.TRR_MODE_FIRST)
            }
            Log.i(TAG, "DNS-over-HTTPS configured: ${provider.label}")
        }.onFailure { err ->
            Log.w(TAG, "Failed applying DoH setting (${provider.label})", err)
        }
    }

    private fun registerExtensionControllerDelegates() {
        runtime.webExtensionController.promptDelegate = object : WebExtensionController.PromptDelegate {
            override fun onInstallPromptRequest(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<WebExtension.PermissionPromptResponse> {
                return GeckoResult.fromValue(
                    WebExtension.PermissionPromptResponse(
                        /* isPermissionsGranted = */ true,
                        /* isPrivateModeGranted = */ true,
                        /* isTechnicalAndInteractionDataGranted = */ false,
                    )
                )
            }

            override fun onUpdatePrompt(
                extension: WebExtension,
                newPermissions: Array<String>,
                newOrigins: Array<String>,
                newDataCollectionPermissions: Array<String>,
            ): GeckoResult<AllowOrDeny> = GeckoResult.fromValue(AllowOrDeny.ALLOW)

            override fun onOptionalPrompt(
                extension: WebExtension,
                permissions: Array<String>,
                origins: Array<String>,
                dataCollectionPermissions: Array<String>,
            ): GeckoResult<AllowOrDeny> = GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }

        runtime.webExtensionController.setAddonManagerDelegate(
            object : WebExtensionController.AddonManagerDelegate {
                override fun onInstalled(extension: WebExtension) {
                    if (extension.id == CONTROLS_EXTENSION_ID) {
                        attachControlsExtension(extension)
                        return
                    }
                    registerExtension(extension)
                    if (extension.id != UBLOCK_EXTENSION_ID) {
                        listener.onStatusMessage("Installed: ${extension.metaData.name ?: extension.id}")
                    }
                }

                override fun onEnabled(extension: WebExtension) {
                    if (extension.id == CONTROLS_EXTENSION_ID) {
                        attachControlsExtension(extension)
                        return
                    }
                    registerExtension(extension)
                }

                override fun onDisabled(extension: WebExtension) {
                    if (extension.id == CONTROLS_EXTENSION_ID) return
                    installedExtensions[extension.id] = extension
                    emitExtensionsChanged()
                }

                override fun onUninstalled(extension: WebExtension) {
                    if (extension.id == CONTROLS_EXTENSION_ID) return
                    installedExtensions.remove(extension.id)
                    defaultActions.remove(extension.id)
                    tabs.forEach { it.extensionActions.remove(extension.id) }
                    if (popupExtensionId == extension.id) closeExtensionPopup()
                    emitExtensionsChanged()
                }

                override fun onReady(extension: WebExtension) {
                    if (extension.id == CONTROLS_EXTENSION_ID) {
                        attachControlsExtension(extension)
                        return
                    }
                    registerExtension(extension)
                }

                override fun onInstallationFailed(
                    extension: WebExtension?,
                    failException: WebExtension.InstallException,
                ) {
                    Log.w(TAG, "Extension install failed", failException)
                    listener.onStatusMessage("Add-on install failed (${failException.code})")
                }
            }
        )
    }

    private fun loadExtensions() {
        runtime.webExtensionController
            .installBuiltIn(CONTROLS_ASSET_URI)
            .accept(
                { ext ->
                    if (ext != null) {
                        attachControlsExtension(ext)
                        Log.i(TAG, "Player controls extension installed: ${ext.id} v${ext.metaData.version}")
                    }
                },
                {
                    runtime.webExtensionController
                        .ensureBuiltIn(CONTROLS_ASSET_URI, CONTROLS_EXTENSION_ID)
                        .accept(
                            { ext ->
                                if (ext != null) {
                                    attachControlsExtension(ext)
                                    Log.i(TAG, "Player controls extension ready: ${ext.id}")
                                }
                            },
                            { err -> Log.w(TAG, "Failed to load passive player controls extension", err) }
                        )
                }
            )

        runtime.webExtensionController
            .installBuiltIn(UBLOCK_ASSET_URI)
            .accept(
                { ext ->
                    if (ext != null) {
                        uBlockReady = true
                        registerExtension(ext)
                        Log.i(TAG, "uBlock Origin installed: ${ext.id} v${ext.metaData.version}")
                    } else {
                        uBlockReady = false
                        emitUBlockState()
                    }
                },
                { err ->
                    Log.w(TAG, "installBuiltIn(uBlock) fallback to ensureBuiltIn", err)
                    runtime.webExtensionController
                        .ensureBuiltIn(UBLOCK_ASSET_URI, UBLOCK_EXTENSION_ID)
                        .accept(
                            { ext ->
                                if (ext != null) {
                                    uBlockReady = true
                                    registerExtension(ext)
                                    Log.i(TAG, "uBlock Origin ready: ${ext.id} v${ext.metaData.version}")
                                } else {
                                    uBlockReady = false
                                    emitUBlockState()
                                }
                            },
                            { e2 ->
                                Log.e(TAG, "Failed to load bundled uBlock Origin", e2)
                                uBlockReady = false
                                emitUBlockState()
                            }
                        )
                }
            )

        refreshExtensionList()
    }

    fun refreshExtensionList() {
        runtime.webExtensionController.list().accept(
            { list ->
                if (list != null) {
                    for (ext in list) {
                        registerExtension(ext)
                    }
                    emitExtensionsChanged()
                }
            },
            { err -> Log.w(TAG, "Failed to list extensions", err) }
        )
    }

    private fun attachControlsExtension(ext: WebExtension) {
        ext.setMessageDelegate(controlsMessageDelegate, CONTROLS_NATIVE_APP)
    }

    private val controlsPortDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            handleControlsPayload(message)
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (controlsPort == port) {
                controlsPort = null
            }
        }
    }

    private val uBlockBridgePortDelegate = object : WebExtension.PortDelegate {
        override fun onPortMessage(message: Any, port: WebExtension.Port) {
            handleUBlockBridgePayload(message)
        }

        override fun onDisconnect(port: WebExtension.Port) {
            if (uBlockBridgePort == port) {
                uBlockBridgePort = null
                val getCbs = pendingGetFiltersCallbacks.values.toList()
                pendingGetFiltersCallbacks.clear()
                getCbs.forEach { it(false, "") }
                val remCbs = pendingRemoveFilterCallbacks.values.toList()
                pendingRemoveFilterCallbacks.clear()
                remCbs.forEach { it(false, "", "uBlock bridge disconnected") }
                val popupCbs = pendingPopupCallbacks.values.toList()
                pendingPopupCallbacks.clear()
                popupCbs.forEach { it(false, "disconnected") }
            }
        }
    }

    private val uBlockBridgeMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            Log.i(TAG, "uBlock native My filters bridge CONNECTED")
            uBlockBridgePort = port
            port.setDelegate(uBlockBridgePortDelegate)
            flushPendingUBlockFilters()
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? {
            handleUBlockBridgePayload(message)
            return null
        }
    }

    private fun handleUBlockBridgePayload(message: Any) {
        val json = when (message) {
            is JSONObject -> message
            is Map<*, *> -> JSONObject(message)
            is String -> runCatching { JSONObject(message) }.getOrNull()
            else -> null
        } ?: return

        when (json.optString("type")) {
            "GTV_UBLOCK_BRIDGE_READY" -> flushPendingUBlockFilters()
            "GTV_UBLOCK_FILTER_SAVED" -> {
                val ok = json.optBoolean("ok", false)
                val filter = json.optString("filter")
                val error = json.optString("error")
                Log.i(TAG, "uBlock My filters save result: ok=$ok filter=$filter error=$error")
                listener.onUBlockFilterSaved(ok, filter, error)
            }
            "GTV_UBLOCK_USER_FILTERS" -> {
                val requestId = json.optInt("requestId", 0)
                val ok = json.optBoolean("ok", false)
                val content = json.optString("content", "")
                pendingGetFiltersCallbacks.remove(requestId)?.invoke(ok, content)
            }
            "GTV_UBLOCK_FILTER_REMOVED" -> {
                val requestId = json.optInt("requestId", 0)
                val ok = json.optBoolean("ok", false)
                val content = json.optString("content", "")
                val error = json.optString("error", "")
                Log.i(TAG, "uBlock My filters remove result: ok=$ok error=$error")
                pendingRemoveFilterCallbacks.remove(requestId)?.invoke(ok, content, error)
            }
            "GTV_UBLOCK_POPUP_DECISION" -> {
                val requestId = json.optInt("requestId", 0)
                val block = json.optBoolean("block", false)
                val reason = json.optString("reason", "")
                pendingPopupCallbacks.remove(requestId)?.invoke(block, reason)
            }
        }
    }

    private fun flushPendingUBlockFilters() {
        val port = uBlockBridgePort ?: return
        while (pendingUBlockFilters.isNotEmpty()) {
            val (filter, docUrl) = pendingUBlockFilters.removeFirst()
            val payload = JSONObject().apply {
                put("action", "ADD_USER_FILTER")
                put("filter", filter)
                if (!docUrl.isNullOrBlank()) put("docURL", docUrl)
            }
            runCatching { port.postMessage(payload) }
                .onFailure { Log.w(TAG, "Failed posting filter to uBlock bridge", it) }
        }
    }

    fun addRuleToUBlockMyFilters(filter: String, docUrl: String?) {
        val trimmed = filter.trim()
        if (trimmed.isEmpty()) return
        val port = uBlockBridgePort
        if (port == null) {
            pendingUBlockFilters.addLast(trimmed to docUrl)
            Log.w(TAG, "uBlock bridge port not yet connected; queued filter: $trimmed")
            return
        }
        val payload = JSONObject().apply {
            put("action", "ADD_USER_FILTER")
            put("filter", trimmed)
            if (!docUrl.isNullOrBlank()) put("docURL", docUrl)
        }
        runCatching { port.postMessage(payload) }
            .onFailure { err ->
                Log.w(TAG, "addRuleToUBlockMyFilters failed", err)
                listener.onUBlockFilterSaved(false, trimmed, err.message ?: "bridge error")
            }
    }

    fun requestUBlockUserFilters(onResult: (ok: Boolean, rawContent: String) -> Unit) {
        val port = uBlockBridgePort
        if (port == null) {
            onResult(false, "")
            return
        }
        val reqId = nextBridgeRequestId++
        pendingGetFiltersCallbacks[reqId] = onResult
        val payload = JSONObject().apply {
            put("action", "GET_USER_FILTERS")
            put("requestId", reqId)
        }
        runCatching { port.postMessage(payload) }
            .onFailure { err ->
                Log.w(TAG, "requestUBlockUserFilters failed", err)
                pendingGetFiltersCallbacks.remove(reqId)?.invoke(false, "")
            }
    }

    fun removeRuleFromUBlockMyFilters(
        filter: String,
        docUrl: String?,
        onResult: (ok: Boolean, updatedContent: String, error: String) -> Unit,
    ) {
        val trimmed = filter.trim()
        if (trimmed.isEmpty()) {
            onResult(false, "", "Empty rule")
            return
        }
        val port = uBlockBridgePort
        if (port == null) {
            onResult(false, "", "uBlock is still loading")
            return
        }
        val reqId = nextBridgeRequestId++
        pendingRemoveFilterCallbacks[reqId] = onResult
        val payload = JSONObject().apply {
            put("action", "REMOVE_USER_FILTER")
            put("requestId", reqId)
            put("filter", trimmed)
            if (!docUrl.isNullOrBlank()) put("docURL", docUrl)
        }
        runCatching { port.postMessage(payload) }
            .onFailure { err ->
                Log.w(TAG, "removeRuleFromUBlockMyFilters failed", err)
                pendingRemoveFilterCallbacks.remove(reqId)?.invoke(false, "", err.message ?: "bridge error")
            }
    }

    private fun checkPopupWithUBlock(
        openerUrl: String,
        targetUrl: String,
        onDecision: (block: Boolean, reason: String) -> Unit,
    ) {
        val trimmedTarget = targetUrl.trim()
        if (!trimmedTarget.startsWith("http")) {
            onDecision(false, "non-http")
            return
        }
        val port = uBlockBridgePort
        if (port == null) {
            onDecision(false, "no-bridge")
            return
        }
        val reqId = nextBridgeRequestId++
        val timeoutRunnable = Runnable {
            pendingPopupCallbacks.remove(reqId)?.invoke(false, "timeout")
        }
        pendingPopupCallbacks[reqId] = { block, reason ->
            mainHandler.removeCallbacks(timeoutRunnable)
            onDecision(block, reason)
        }
        mainHandler.postDelayed(timeoutRunnable, 600L)
        val payload = JSONObject().apply {
            put("action", "CHECK_POPUP")
            put("requestId", reqId)
            put("openerURL", openerUrl)
            put("targetURL", trimmedTarget)
            put("strictCrossOrigin", blockUnrequestedPopups)
        }
        runCatching { port.postMessage(payload) }
            .onFailure {
                mainHandler.removeCallbacks(timeoutRunnable)
                pendingPopupCallbacks.remove(reqId)?.invoke(false, "post-error")
            }
    }

    private val controlsMessageDelegate = object : WebExtension.MessageDelegate {
        override fun onConnect(port: WebExtension.Port) {
            controlsPort = port
            port.setDelegate(controlsPortDelegate)
            runCatching {
                port.postMessage(
                    JSONObject().apply {
                        put("action", "SYNC_AUTO_UNMUTE")
                        put("enabled", autoUnmuteMedia)
                    }
                )
            }
        }

        override fun onMessage(
            nativeApp: String,
            message: Any,
            sender: WebExtension.MessageSender,
        ): GeckoResult<Any>? {
            handleControlsPayload(message)
            return null
        }
    }

    private fun handleControlsPayload(message: Any) {
        val json = when (message) {
            is JSONObject -> message
            is Map<*, *> -> JSONObject(message)
            is String -> runCatching { JSONObject(message) }.getOrNull()
            else -> null
        } ?: return

        if (json.optString("type") == "GTV_ELEMENT_PICKED") {
            val arr = json.optJSONArray("candidates") ?: JSONArray()
            val candidates = mutableListOf<ElementPickCandidate>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val selector = obj.optString("selector")
                val domain = obj.optString("domain")
                if (selector.isNotBlank() && domain.isNotBlank()) {
                    candidates.add(
                        ElementPickCandidate(
                            label = obj.optString("label", "Element"),
                            domain = domain,
                            selector = selector,
                            textMatch = obj.optString("textMatch", ""),
                            ublockRule = obj.optString("ublockRule", "$domain##$selector"),
                            sizeLabel = obj.optString("sizeLabel", ""),
                        )
                    )
                }
            }
            val defaultIndex = json.optInt("defaultIndex", (candidates.size - 1).coerceAtLeast(0))
            val linkUrl = json.optString("linkUrl", "").takeIf { it.startsWith("http") }
            val linkLabel = json.optString("linkLabel", "").takeIf { it.isNotBlank() }
            listener.onElementPicked(candidates, defaultIndex, linkUrl, linkLabel)
        }
    }

    private fun postControlsPayload(payload: JSONObject) {
        val port = controlsPort ?: return
        activeTab()?.session?.let { runtime.webExtensionController.setTabActive(it, true) }
        runCatching { port.postMessage(payload) }
            .onFailure { Log.w(TAG, "postControlsPayload failed", it) }
    }

    private fun postControlsCommand(action: String, muted: Boolean? = null) {
        val payload = JSONObject().apply {
            put("action", action)
            if (muted != null) put("muted", muted)
        }
        postControlsPayload(payload)
    }

    fun inspectElementAtNormalizedPoint(normX: Float, normY: Float) {
        if (activeTab()?.isStartPage != false) return
        postControlsPayload(
            JSONObject().apply {
                put("action", "INSPECT_ELEMENT")
                put("normX", normX.toDouble())
                put("normY", normY.toDouble())
            }
        )
    }

    fun highlightPickerCandidate(index: Int) {
        postControlsPayload(
            JSONObject().apply {
                put("action", "PICKER_HIGHLIGHT")
                put("index", index)
            }
        )
    }

    fun hidePickerCandidateNow(index: Int) {
        postControlsPayload(
            JSONObject().apply {
                put("action", "PICKER_HIDE_NOW")
                put("index", index)
            }
        )
    }

    fun cancelElementPicker() {
        postControlsCommand("PICKER_CANCEL")
    }

    fun openUBlockMyFiltersTab() {
        val ext = installedExtensions[UBLOCK_EXTENSION_ID] ?: return
        val base = ext.metaData.baseUrl.orEmpty()
        if (base.isNotBlank()) {
            closeExtensionPopup()
            openNewTab("${base}dashboard.html#1p-filters.html", switchToIt = true)
        }
    }

    private fun registerExtension(ext: WebExtension) {
        if (ext.id == CONTROLS_EXTENSION_ID) {
            attachControlsExtension(ext)
            return
        }
        installedExtensions[ext.id] = ext
        if (ext.id == UBLOCK_EXTENSION_ID) {
            uBlockReady = ext.metaData.enabled
            ext.setMessageDelegate(uBlockBridgeMessageDelegate, UBLOCK_BRIDGE_NATIVE_APP)
        }
        ext.setActionDelegate(createActionDelegate(ext))
        ext.setTabDelegate(createTabDelegate(ext))
        if (!ext.metaData.allowedInPrivateBrowsing) {
            runtime.webExtensionController.setAllowedInPrivateBrowsing(ext, true)
        }

        tabs.forEach { tab ->
            tab.session?.let { attachExtensionToSession(ext, it) }
        }
        emitExtensionsChanged()
        emitUBlockState()
    }

    private fun attachAllExtensionsToSession(session: GeckoSession) {
        for (ext in installedExtensions.values) {
            attachExtensionToSession(ext, session)
        }
    }

    private fun attachExtensionToSession(ext: WebExtension, session: GeckoSession) {
        session.webExtensionController.setActionDelegate(ext, createActionDelegate(ext))
        session.webExtensionController.setTabDelegate(ext, createSessionTabDelegate())
    }

    private fun activeTab(): ManagedTab? =
        tabs.firstOrNull { it.id == activeTabId } ?: tabs.lastOrNull()

    fun getActiveTabInfo(): TabInfo? = activeTab()?.toInfo(activeTabId)

    fun getTabs(): List<TabInfo> = tabs.map { it.toInfo(activeTabId) }

    fun getExtensions(): List<ExtensionInfo> {
        val active = activeTab()
        return installedExtensions.values
            .sortedWith(compareByDescending<WebExtension> { it.id == UBLOCK_EXTENSION_ID }.thenBy { it.metaData.name ?: it.id })
            .map { ext ->
                val merged = getMergedAction(ext.id, active)
                val hasOptions = !ext.metaData.optionsPageUrl.isNullOrBlank() || ext.id == UBLOCK_EXTENSION_ID
                ExtensionInfo(
                    id = ext.id,
                    name = ext.metaData.name?.takeIf { it.isNotBlank() } ?: ext.id,
                    version = ext.metaData.version.orEmpty(),
                    description = ext.metaData.description.orEmpty(),
                    enabled = ext.metaData.enabled,
                    isBuiltIn = ext.isBuiltIn || ext.id == UBLOCK_EXTENSION_ID,
                    hasPopupAction = merged != null || ext.id == UBLOCK_EXTENSION_ID,
                    hasOptionsPage = hasOptions,
                    badgeText = merged?.badgeText.orEmpty(),
                )
            }
    }

    private fun getMergedAction(extId: String, tab: ManagedTab? = activeTab()): WebExtension.Action? {
        val tabAction = tab?.extensionActions?.get(extId)
        val defAction = defaultActions[extId]
        return when {
            tabAction != null && defAction != null -> tabAction.withDefault(defAction)
            tabAction != null -> tabAction
            else -> defAction
        }
    }

    // --- Tab Management ---

    fun openNewTab(url: String? = null, switchToIt: Boolean = true): Int {
        enforceTabLimitBeforeAdding()
        val tab = ManagedTab(id = nextTabId++, lastActiveAtMs = SystemClock.uptimeMillis())
        tabs.add(tab)

        if (!url.isNullOrBlank()) {
            sleepBackgroundTabsIfAtLimit(reserveSlot = true)
            val session = createSessionForTab(tab, initialUrl = url)
            tab.session = session
            tab.isSleeping = false
            tab.url = url
            tab.title = UrlFormatter.extractDisplayHost(url).ifBlank { url }
            if (switchToIt) {
                switchToTab(tab.id)
            } else {
                enforceLiveSessionBudget()
                emitTabsChanged()
            }
            session.loadUri(url)
        } else {
            if (switchToIt) {
                switchToTab(tab.id)
            } else {
                emitTabsChanged()
            }
        }
        return tab.id
    }

    private fun openSessionTabForGecko(
        initialUrl: String?,
        switchToIt: Boolean,
        openerTabId: Int? = null,
        openerUrl: String? = null,
    ): GeckoSession {
        enforceTabLimitBeforeAdding()
        sleepBackgroundTabsIfAtLimit(reserveSlot = true)
        val now = SystemClock.uptimeMillis()
        val tab = ManagedTab(
            id = nextTabId++,
            url = initialUrl.orEmpty(),
            title = if (!initialUrl.isNullOrBlank()) {
                UrlFormatter.extractDisplayHost(initialUrl).ifBlank { "Loading…" }
            } else {
                "Home"
            },
            lastActiveAtMs = now,
            openerTabId = openerTabId,
            openerUrl = openerUrl,
            popupGuardUntilMs = if (!openerUrl.isNullOrBlank()) now + 12_000L else 0L,
        )
        // GeckoView requires NavigationDelegate.onNewSession and WebExtension.TabDelegate.onNewTab
        // to return an UNOPENED GeckoSession; Gecko opens it internally with the newSessionId.
        val session = createSessionForTab(tab, openImmediately = false, initialUrl = initialUrl)
        tab.session = session
        tabs.add(tab)

        if (switchToIt) {
            switchToTab(tab.id)
        } else {
            session.setActive(false)
            runtime.webExtensionController.setTabActive(session, false)
            enforceLiveSessionBudget()
            emitTabsChanged()
        }
        return session
    }

    private fun enforceTabLimitBeforeAdding() {
        while (tabs.size >= MAX_TABS) {
            val victim = tabs.firstOrNull { it.id != activeTabId } ?: break
            closeTabInternal(victim)
        }
    }

    private fun sleepBackgroundTabsIfAtLimit(reserveSlot: Boolean) {
        val targetLive = if (reserveSlot) (maxLiveSessions - 1).coerceAtLeast(0) else maxLiveSessions
        var liveCount = tabs.count { it.session != null }
        while (liveCount > targetLive) {
            val victim = tabs
                .filter { it.id != activeTabId && it.session != null }
                .minByOrNull { it.lastActiveAtMs } ?: break
            sleepTabInternal(victim)
            liveCount--
        }
    }

    private fun enforceLiveSessionBudget() {
        var liveCount = tabs.count { it.session != null }
        while (liveCount > maxLiveSessions) {
            val victim = tabs
                .filter { it.id != activeTabId && it.session != null }
                .minByOrNull { it.lastActiveAtMs } ?: break
            sleepTabInternal(victim)
            liveCount--
        }
    }

    private fun sleepTabInternal(tab: ManagedTab) {
        val session = tab.session ?: return
        if (tab.id == activeTabId) return
        tab.mediaSession?.let { runCatching { it.stop() } }
        tab.mediaSession = null
        tab.mediaIsPlaying = false
        tab.mediaPositionSec = 0.0
        tab.mediaDurationSec = 0.0
        tab.mediaPositionUpdatedAtMs = 0L
        destroySession(session)
        tab.session = null
        tab.isSleeping = tab.url.isNotBlank()
        tab.isLoading = false
        tab.progress = 0
        tab.isPlayingAudio = false
        tab.extensionActions.clear()
        Log.i(TAG, "Slept background tab #${tab.id} (${tab.title}) to keep RAM lean (limit=$maxLiveSessions)")
    }

    fun sleepAllBackgroundTabs() {
        var sleptAny = false
        for (tab in tabs) {
            if (tab.id != activeTabId && tab.session != null) {
                sleepTabInternal(tab)
                sleptAny = true
            }
        }
        if (sleptAny) {
            emitTabsChanged()
        }
    }

    fun navigateActiveTab(url: String) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        closeExtensionPopup()

        val tab = activeTab() ?: run {
            openNewTab(trimmed, switchToIt = true)
            return
        }

        tab.lastActiveAtMs = SystemClock.uptimeMillis()
        tab.isSleeping = false
        tab.lastError = null
        listener.onPageLoadError(null)
        if (tab.session == null) {
            sleepBackgroundTabsIfAtLimit(reserveSlot = true)
            val session = createSessionForTab(tab, initialUrl = trimmed)
            tab.session = session
            tab.url = trimmed
            tab.title = UrlFormatter.extractDisplayHost(trimmed).ifBlank { trimmed }
            attachActiveSessionToView(tab)
            enforceLiveSessionBudget()
            session.loadUri(trimmed)
        } else {
            applySitePrefsToSession(tab.session!!, trimmed)
            tab.url = trimmed
            tab.session?.loadUri(trimmed)
        }
        emitTabsChanged()
    }

    fun showStartPageInActiveTab() {
        closeExtensionPopup()
        val tab = activeTab() ?: run {
            openNewTab(url = null, switchToIt = true)
            return
        }
        if (tab.session != null) {
            val oldSession = tab.session!!
            mainGeckoView.releaseSession()
            destroySession(oldSession)
            tab.session = null
        }
        abandonSystemAudioFocus()
        tab.isSleeping = false
        tab.lastError = null
        tab.mediaSession = null
        tab.mediaIsPlaying = false
        tab.mediaPositionSec = 0.0
        tab.mediaDurationSec = 0.0
        tab.mediaPositionUpdatedAtMs = 0L
        tab.mediaTitle = ""
        tab.url = ""
        tab.topLevelHost = ""
        tab.title = "Home"
        tab.canGoBack = false
        tab.canGoForward = false
        tab.isLoading = false
        tab.progress = 0
        tab.isPlayingAudio = false
        tab.extensionActions.clear()
        listener.onPageLoadError(null)
        emitTabsChanged()
        emitActiveMediaState()
        emitUBlockState()
    }

    fun switchToTab(tabId: Int) {
        val target = tabs.firstOrNull { it.id == tabId } ?: return
        closeExtensionPopup()

        val previous = activeTab()
        if (previous != null && previous.id != target.id) {
            previous.session?.let { prevSession ->
                prevSession.setActive(false)
                runtime.webExtensionController.setTabActive(prevSession, false)
            }
            previous.mediaSession?.let { runCatching { it.pause() } }
        }

        activeTabId = target.id
        target.lastActiveAtMs = SystemClock.uptimeMillis()

        if (target.isSleeping && target.session == null && target.url.isNotBlank()) {
            target.isSleeping = false
            target.lastError = null
            sleepBackgroundTabsIfAtLimit(reserveSlot = true)
            val wokeSession = createSessionForTab(target, initialUrl = target.url)
            target.session = wokeSession
            attachActiveSessionToView(target)
            enforceLiveSessionBudget()
            wokeSession.loadUri(target.url)
        } else if (target.session != null) {
            attachActiveSessionToView(target)
            enforceLiveSessionBudget()
        } else {
            runCatching { mainGeckoView.releaseSession() }
        }

        emitTabsChanged()
        listener.onActiveTabLoadingChanged(target.progress, target.isLoading)
        listener.onPageLoadError(target.lastError)
        emitActiveMediaState()
        emitUBlockState()
    }

    fun switchToAdjacentTab(delta: Int) {
        if (tabs.size <= 1) return
        val idx = tabs.indexOfFirst { it.id == activeTabId }.coerceAtLeast(0)
        val nextIdx = (idx + delta + tabs.size) % tabs.size
        switchToTab(tabs[nextIdx].id)
    }

    private fun attachActiveSessionToView(tab: ManagedTab) {
        val session = tab.session ?: return
        // CRITICAL: Never call coverUntilFirstPaint when session is ALREADY attached to mainGeckoView!
        // GeckoView.setSession() returns immediately on same-session, which would leave the cover
        // stuck permanently over the page (breaking uBlock Element Zapper & Element Picker!).
        if (mainGeckoView.session !== session) {
            mainGeckoView.coverUntilFirstPaint(Color.parseColor("#050508"))
            mainGeckoView.setSession(session)
        }
        session.setActive(true)
        runtime.webExtensionController.setTabActive(session, true)
    }

    fun closeTab(tabId: Int) {
        val idx = tabs.indexOfFirst { it.id == tabId }
        if (idx < 0) return
        val target = tabs[idx]
        val wasActive = target.id == activeTabId

        closeTabInternal(target)

        if (tabs.isEmpty()) {
            activeTabId = null
            openNewTab(url = null, switchToIt = true)
            return
        }

        if (wasActive) {
            val nextIdx = idx.coerceAtMost(tabs.lastIndex)
            switchToTab(tabs[nextIdx].id)
        } else {
            emitTabsChanged()
        }
    }

    fun closeOtherTabs() {
        val keepId = activeTabId ?: return
        val others = tabs.filter { it.id != keepId }
        others.forEach { closeTabInternal(it) }
        emitTabsChanged()
    }

    private fun closeTabInternal(tab: ManagedTab) {
        tabs.remove(tab)
        val wasActive = tab.id == activeTabId
        tab.mediaSession?.let { runCatching { it.stop() } }
        tab.mediaSession = null
        tab.session?.let { s ->
            if (wasActive) {
                runCatching { mainGeckoView.releaseSession() }
            }
            destroySession(s)
        }
        tab.session = null
    }

    private fun destroySession(session: GeckoSession) {
        runCatching {
            runtime.webExtensionController.setTabActive(session, false)
            session.setActive(false)
            session.stop()
            session.close()
        }
    }

    // --- Navigation Controls ---

    fun goBack(): Boolean {
        val tab = activeTab() ?: return false
        val session = tab.session ?: return false
        if (!tab.canGoBack) return false
        session.goBack()
        return true
    }

    fun goForward(): Boolean {
        val tab = activeTab() ?: return false
        val session = tab.session ?: return false
        if (!tab.canGoForward) return false
        session.goForward()
        return true
    }

    fun reloadActiveTab() {
        val tab = activeTab() ?: return
        val session = tab.session ?: return
        tab.lastError = null
        tab.consecutiveCrashes = 0
        listener.onPageLoadError(null)
        if (!session.isOpen) {
            session.open(runtime)
            if (tab.url.startsWith("http")) {
                session.loadUri(tab.url)
                return
            }
        }
        session.reload()
    }

    fun reloadOrStop() {
        val tab = activeTab() ?: return
        val session = tab.session ?: return
        val failedUrl = tab.lastError?.url
        if (tab.isLoading) {
            session.stop()
        } else if (!failedUrl.isNullOrBlank()) {
            tab.lastError = null
            tab.consecutiveCrashes = 0
            listener.onPageLoadError(null)
            if (!session.isOpen) {
                session.open(runtime)
            }
            session.loadUri(failedUrl)
        } else {
            if (!session.isOpen) {
                session.open(runtime)
                if (tab.url.startsWith("http")) {
                    session.loadUri(tab.url)
                    return
                }
            }
            session.reload()
        }
    }

    fun enterNativeVideoFullScreen() {
        if (activeTab()?.isStartPage != false) return
        closeExtensionPopup()
        postControlsCommand("ENTER_FULLSCREEN")
    }

    fun exitFullScreen() {
        activeTab()?.session?.exitFullScreen()
        postControlsCommand("EXIT_FULLSCREEN")
    }

    fun setVideoFitMode(mode: VideoFitMode): VideoFitMode {
        activeVideoFitMode = mode
        if (activeTab()?.isStartPage == false) {
            postControlsPayload(
                JSONObject().apply {
                    put("action", "SET_VIDEO_FIT")
                    put("mode", mode.id)
                }
            )
        }
        return mode
    }

    fun cycleVideoFitMode(delta: Int): VideoFitMode = setVideoFitMode(activeVideoFitMode.step(delta))

    fun setAudioUnmuted(unmuted: Boolean) {
        autoUnmuteMedia = unmuted
        val muted = !unmuted
        activeTab()?.mediaSession?.let { runCatching { it.muteAudio(muted) } }
        if (activeTab()?.isStartPage == false) {
            postControlsCommand("SET_MUTE", muted = muted)
        }
    }

    fun getActiveMediaSnapshot(): MediaStateSnapshot =
        activeTab()?.toMediaSnapshot() ?: MediaStateSnapshot(
            hasMedia = false,
            isPlaying = false,
            positionSec = 0.0,
            durationSec = 0.0,
            title = "",
            isLive = true,
        )

    fun toggleActiveMediaPlayPause(): Boolean {
        val tab = activeTab() ?: return false
        val ms = tab.mediaSession
        return if (ms != null) {
            if (tab.mediaIsPlaying) {
                runCatching { ms.pause() }
                tab.mediaIsPlaying = false
            } else {
                runCatching { ms.play() }
                tab.mediaIsPlaying = true
            }
            emitActiveMediaState()
            tab.mediaIsPlaying
        } else if (!tab.isStartPage) {
            postControlsCommand("TOGGLE_PLAY_PAUSE")
            tab.mediaIsPlaying = !tab.mediaIsPlaying
            emitActiveMediaState()
            tab.mediaIsPlaying
        } else {
            false
        }
    }

    fun playActiveMedia() {
        val tab = activeTab() ?: return
        tab.mediaSession?.let {
            runCatching { it.play() }
            tab.mediaIsPlaying = true
            emitActiveMediaState()
        } ?: if (!tab.isStartPage && !tab.mediaIsPlaying) {
            postControlsCommand("TOGGLE_PLAY_PAUSE")
        } else Unit
    }

    fun pauseActiveMedia() {
        val tab = activeTab() ?: return
        tab.mediaSession?.let {
            runCatching { it.pause() }
            tab.mediaIsPlaying = false
            emitActiveMediaState()
        } ?: if (!tab.isStartPage && tab.mediaIsPlaying) {
            postControlsCommand("TOGGLE_PLAY_PAUSE")
        } else Unit
    }

    fun stopActiveMedia() {
        val tab = activeTab() ?: return
        tab.mediaSession?.let {
            runCatching { it.stop() }
            tab.mediaIsPlaying = false
            emitActiveMediaState()
        }
    }

    fun seekActiveMediaBy(deltaSec: Double) {
        val tab = activeTab() ?: return
        if (tab.isStartPage) return
        val snap = tab.toMediaSnapshot()
        if (snap.hasMedia && !snap.isLive && snap.durationSec > 0.0) {
            val target = (snap.positionSec + deltaSec).coerceIn(0.0, snap.durationSec)
            tab.mediaPositionSec = target
            tab.mediaPositionUpdatedAtMs = SystemClock.uptimeMillis()
            emitActiveMediaState()
        }
        postControlsPayload(
            JSONObject().apply {
                put("action", "SEEK_BY")
                put("deltaSec", deltaSec)
            }
        )
    }

    fun getEffectiveDesktopModeForActiveTab(): Boolean {
        val url = activeTab()?.url.orEmpty()
        return if (url.startsWith("http")) {
            sitePrefsStore.resolveDesktopMode(url, desktopMode)
        } else {
            desktopMode
        }
    }

    fun setDesktopModeForActiveSite(enabled: Boolean) {
        val tab = activeTab()
        val url = tab?.url.orEmpty()
        if (tab == null || tab.isStartPage || !url.startsWith("http")) {
            setDesktopMode(enabled)
            return
        }
        sitePrefsStore.setDesktopModeForUrl(url, enabled)
        tab.session?.let { s ->
            applyDesktopModeFlags(s, enabled)
            s.reload()
        }
    }

    fun getZoomForActiveSite(): Int {
        val url = activeTab()?.url.orEmpty()
        return if (url.startsWith("http")) sitePrefsStore.resolveZoomPercent(url) else SitePrefs.DEFAULT_ZOOM_PERCENT
    }

    fun isChromeUaForActiveSite(): Boolean {
        val url = activeTab()?.url.orEmpty()
        return if (url.startsWith("http")) sitePrefsStore.resolveChromeUa(url) else false
    }

    fun setChromeUaForActiveSite(enabled: Boolean) {
        val tab = activeTab()
        val url = tab?.url.orEmpty()
        if (tab == null || tab.isStartPage || !url.startsWith("http")) return
        sitePrefsStore.setChromeUaForUrl(url, enabled)
        tab.session?.let { s ->
            s.settings.userAgentOverride = if (enabled) CHROME_DESKTOP_UA else null
            s.reload()
        }
    }

    fun setZoomForActiveSite(zoomPercent: Int): Int {
        val tab = activeTab()
        val url = tab?.url.orEmpty()
        if (tab == null || tab.isStartPage || !url.startsWith("http")) {
            return SitePrefs.DEFAULT_ZOOM_PERCENT
        }
        val saved = sitePrefsStore.setZoomForUrl(url, zoomPercent)
        applyZoomToActiveTab(saved)
        return saved
    }

    private fun applyZoomToActiveTab(zoomPercent: Int) {
        postControlsPayload(
            JSONObject().apply {
                put("action", "SET_ZOOM")
                put("zoomPercent", zoomPercent)
            }
        )
    }

    private fun applyDesktopModeFlags(session: GeckoSession, desktop: Boolean) {
        val uaMode = if (desktop) {
            GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.USER_AGENT_MODE_MOBILE
        }
        val vpMode = if (desktop) {
            GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
        } else {
            GeckoSessionSettings.VIEWPORT_MODE_MOBILE
        }
        session.settings.userAgentMode = uaMode
        session.settings.viewportMode = vpMode
    }

    private fun applySitePrefsToSession(session: GeckoSession, url: String) {
        val effectiveDesktop = if (url.startsWith("http")) {
            sitePrefsStore.resolveDesktopMode(url, desktopMode)
        } else {
            desktopMode
        }
        applyDesktopModeFlags(session, effectiveDesktop)
        val chromeUa = url.startsWith("http") && sitePrefsStore.resolveChromeUa(url)
        session.settings.userAgentOverride = if (chromeUa) CHROME_DESKTOP_UA else null
    }

    fun setDesktopMode(enabled: Boolean) {
        if (this.desktopMode == enabled) return
        this.desktopMode = enabled
        tabs.forEach { tab ->
            tab.session?.let { s ->
                val effective = if (tab.url.startsWith("http")) {
                    sitePrefsStore.resolveDesktopMode(tab.url, enabled)
                } else {
                    enabled
                }
                applyDesktopModeFlags(s, effective)
            }
        }
        activeTab()?.session?.reload()
    }

    fun pauseAllMedia() {
        tabs.forEach { tab ->
            tab.mediaSession?.let { runCatching { it.pause() } }
        }
    }

    // --- Real Extension Popups & Add-on Management ---

    fun toggleUBlockPopup() {
        openExtensionPopup(UBLOCK_EXTENSION_ID)
    }

    fun openExtensionPopup(extId: String) {
        if (popupExtensionId == extId && popupSession != null) {
            closeExtensionPopup()
            return
        }
        val ext = installedExtensions[extId]
        if (ext == null) {
            listener.onStatusMessage(
                if (extId == UBLOCK_EXTENSION_ID) "uBlock Origin is still loading…" else "Extension not found"
            )
            return
        }
        val activeSession = activeTab()?.session
        val action = getMergedAction(extId)
        if (activeSession != null && action != null) {
            // Ensure Gecko knows which tab is active so uBlock's popup & Element Picker target it directly!
            runtime.webExtensionController.setTabActive(activeSession, true)
            action.click()
        } else if (extId == UBLOCK_EXTENSION_ID && !ext.metaData.baseUrl.isNullOrBlank()) {
            // On Kaizoku Home (no live GeckoSession tab), GeckoView's action.click() is a no-op;
            // open uBlock's popup directly in the anchored popup panel so stats & Dashboard work immediately!
            openExtensionPopupDirectly(ext, "${ext.metaData.baseUrl}popup-fenix.html")
        } else {
            openExtensionOptionsInTab(extId)
        }
    }

    private fun openExtensionPopupDirectly(ext: WebExtension, popupUrl: String) {
        closeExtensionPopup()
        val session = createPopupSessionForExtension(ext)
        popupSession = session
        popupExtensionId = ext.id
        popupGeckoView.coverUntilFirstPaint(Color.parseColor("#0A0C14"))
        popupGeckoView.setSession(session)
        session.setActive(true)
        listener.onExtensionPopupChanged(
            open = true,
            title = ext.metaData.name?.takeIf { it.isNotBlank() } ?: ext.id,
        )
        session.loadUri(popupUrl)
    }

    fun openExtensionOptionsInTab(extId: String) {
        val ext = installedExtensions[extId] ?: return
        closeExtensionPopup()
        val targetUrl: String = when {
            extId == UBLOCK_EXTENSION_ID && !ext.metaData.baseUrl.isNullOrBlank() ->
                "${ext.metaData.baseUrl}dashboard.html"
            !ext.metaData.optionsPageUrl.isNullOrBlank() ->
                ext.metaData.optionsPageUrl.orEmpty()
            !ext.metaData.baseUrl.isNullOrBlank() ->
                "${ext.metaData.baseUrl}popup-fenix.html"
            else -> ""
        }
        if (targetUrl.isNotBlank()) {
            openNewTab(targetUrl, switchToIt = true)
        } else {
            listener.onStatusMessage("No options page available for ${ext.metaData.name ?: ext.id}")
        }
    }

    fun closeExtensionPopup() {
        val session = popupSession ?: return
        popupSession = null
        popupExtensionId = null
        runCatching {
            popupGeckoView.releaseSession()
            session.setActive(false)
            session.stop()
            session.close()
        }
        listener.onExtensionPopupChanged(open = false, title = "")
    }

    fun installAddonFromUrl(rawInput: String) {
        val xpiUrl = UrlFormatter.resolveAddonInstallUrl(rawInput)
        if (xpiUrl.isBlank()) {
            listener.onStatusMessage("Enter a valid Firefox Add-on URL or slug")
            return
        }
        listener.onStatusMessage("Installing add-on…")
        runtime.webExtensionController.install(xpiUrl).accept(
            { ext ->
                if (ext != null) {
                    registerExtension(ext)
                }
            },
            { err ->
                Log.w(TAG, "install($xpiUrl) failed", err)
                listener.onStatusMessage("Could not install add-on: ${err?.message ?: "download error"}")
            }
        )
    }

    fun setExtensionEnabled(extId: String, enabled: Boolean) {
        val ext = installedExtensions[extId] ?: return
        val op = if (enabled) {
            runtime.webExtensionController.enable(ext, WebExtensionController.EnableSource.USER)
        } else {
            runtime.webExtensionController.disable(ext, WebExtensionController.EnableSource.USER)
        }
        op.accept(
            { updated ->
                if (updated != null) {
                    installedExtensions[updated.id] = updated
                    if (updated.id == UBLOCK_EXTENSION_ID) {
                        uBlockReady = updated.metaData.enabled
                        emitUBlockState()
                    }
                    emitExtensionsChanged()
                }
            },
            { err ->
                Log.w(TAG, "Toggle extension $extId failed", err)
                listener.onStatusMessage("Failed to update add-on state")
            }
        )
    }

    fun uninstallExtension(extId: String) {
        val ext = installedExtensions[extId] ?: return
        if (ext.isBuiltIn || ext.id == UBLOCK_EXTENSION_ID) {
            listener.onStatusMessage("Built-in uBlock Origin cannot be uninstalled (toggle it OFF instead)")
            return
        }
        runtime.webExtensionController.uninstall(ext).accept(
            {
                installedExtensions.remove(extId)
                defaultActions.remove(extId)
                tabs.forEach { it.extensionActions.remove(extId) }
                if (popupExtensionId == extId) closeExtensionPopup()
                emitExtensionsChanged()
                listener.onStatusMessage("Removed ${ext.metaData.name ?: extId}")
            },
            { err ->
                Log.w(TAG, "Uninstall $extId failed", err)
                listener.onStatusMessage("Could not remove add-on")
            }
        )
    }

    fun clearBrowsingData(onDone: (() -> Unit)? = null) {
        val flags = StorageController.ClearFlags.ALL_CACHES or
            StorageController.ClearFlags.COOKIES or
            StorageController.ClearFlags.DOM_STORAGES
        runtime.storageController.clearData(flags).accept(
            { onDone?.invoke() },
            { onDone?.invoke() },
        )
    }

    fun release(clearDataOnExit: Boolean) {
        mainHandler.removeCallbacksAndMessages(null)
        pendingPopupCallbacks.clear()
        pendingGetFiltersCallbacks.clear()
        pendingRemoveFilterCallbacks.clear()
        abandonSystemAudioFocus()
        closeExtensionPopup()
        runCatching { controlsPort?.disconnect() }
        controlsPort = null
        runCatching { uBlockBridgePort?.disconnect() }
        uBlockBridgePort = null
        val copy = tabs.toList()
        tabs.clear()
        activeTabId = null
        runCatching { mainGeckoView.releaseSession() }
        copy.forEach { tab ->
            tab.mediaSession?.let { runCatching { it.stop() } }
            tab.session?.let { destroySession(it) }
        }
        if (clearDataOnExit) {
            clearBrowsingData()
        }
    }

    // --- GeckoSession Factory & Delegates ---

    private fun createSessionForTab(
        tab: ManagedTab,
        openImmediately: Boolean = true,
        initialUrl: String? = null,
    ): GeckoSession {
        val effectiveDesktop = if (!initialUrl.isNullOrBlank() && initialUrl.startsWith("http")) {
            sitePrefsStore.resolveDesktopMode(initialUrl, desktopMode)
        } else {
            desktopMode
        }
        val chromeUa = !initialUrl.isNullOrBlank() && initialUrl.startsWith("http") &&
            sitePrefsStore.resolveChromeUa(initialUrl)
        val settingsBuilder = GeckoSessionSettings.Builder()
            .useTrackingProtection(false) // uBlock Origin handles all content/tracker/ad blocking
            .userAgentMode(
                if (effectiveDesktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP
                else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
            )
            .viewportMode(
                if (effectiveDesktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP
                else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
            )
            .suspendMediaWhenInactive(true)
            .allowJavascript(true)
        if (chromeUa) {
            settingsBuilder.userAgentOverride(CHROME_DESKTOP_UA)
        }
        val settings = settingsBuilder.build()

        val session = GeckoSession(settings)
        session.contentDelegate = createContentDelegate(tab)
        session.navigationDelegate = createNavigationDelegate(tab)
        session.progressDelegate = createProgressDelegate(tab)
        session.permissionDelegate = permissionDelegate
        session.promptDelegate = webPromptDelegate
        session.mediaSessionDelegate = createMediaSessionDelegate(tab)

        if (openImmediately) {
            session.open(runtime)
        }
        attachAllExtensionsToSession(session)
        return session
    }

    private fun createPopupSessionForExtension(ext: WebExtension): GeckoSession {
        val settings = GeckoSessionSettings.Builder()
            .allowJavascript(true)
            .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
            .viewportMode(GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
            .build()

        val session = GeckoSession(settings)
        session.permissionDelegate = permissionDelegate
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) {
                // Triggered when uBlock closes its popup (e.g. launching Element Picker or Zapper!)
                closeExtensionPopup()
            }
        }
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                closeExtensionPopup()
                val newSession = openSessionTabForGecko(initialUrl = uri, switchToIt = true)
                return GeckoResult.fromValue(newSession)
            }
        }
        session.open(runtime)
        return session
    }

    private fun createActionDelegate(ext: WebExtension) = object : WebExtension.ActionDelegate {
        override fun onBrowserAction(
            extension: WebExtension,
            session: GeckoSession?,
            action: WebExtension.Action,
        ) {
            if (session == null) {
                defaultActions[extension.id] = action
            } else {
                tabs.firstOrNull { it.session == session }?.extensionActions?.put(extension.id, action)
            }
            if (extension.id == UBLOCK_EXTENSION_ID) {
                emitUBlockState()
            }
            emitExtensionsChanged()
        }

        override fun onTogglePopup(
            extension: WebExtension,
            action: WebExtension.Action,
        ): GeckoResult<GeckoSession> = handlePopupRequest(extension, isToggle = true)

        override fun onOpenPopup(
            extension: WebExtension,
            action: WebExtension.Action,
        ): GeckoResult<GeckoSession> = handlePopupRequest(extension, isToggle = false)
    }

    private fun handlePopupRequest(
        extension: WebExtension,
        isToggle: Boolean,
    ): GeckoResult<GeckoSession> {
        if (isToggle && popupExtensionId == extension.id && popupSession != null) {
            closeExtensionPopup()
            return GeckoResult.fromValue(null)
        }
        closeExtensionPopup()
        val session = createPopupSessionForExtension(extension)
        popupSession = session
        popupExtensionId = extension.id
        popupGeckoView.coverUntilFirstPaint(Color.parseColor("#0A0C14"))
        popupGeckoView.setSession(session)
        session.setActive(true)
        listener.onExtensionPopupChanged(
            open = true,
            title = extension.metaData.name?.takeIf { it.isNotBlank() } ?: extension.id,
        )
        return GeckoResult.fromValue(session)
    }

    private fun createTabDelegate(ext: WebExtension) = object : WebExtension.TabDelegate {
        override fun onNewTab(
            source: WebExtension,
            createDetails: WebExtension.CreateTabDetails,
        ): GeckoResult<GeckoSession> {
            closeExtensionPopup()
            val makeActive = createDetails.active != false
            val session = openSessionTabForGecko(initialUrl = createDetails.url, switchToIt = makeActive)
            return GeckoResult.fromValue(session)
        }

        override fun onOpenOptionsPage(source: WebExtension) {
            openExtensionOptionsInTab(source.id)
        }
    }

    private fun createSessionTabDelegate() = object : WebExtension.SessionTabDelegate {
        override fun onCloseTab(
            source: WebExtension?,
            session: GeckoSession,
        ): GeckoResult<AllowOrDeny> {
            val matching = tabs.firstOrNull { it.session == session }
            if (matching != null) {
                closeTab(matching.id)
            }
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }

        override fun onUpdateTab(
            source: WebExtension,
            session: GeckoSession,
            details: WebExtension.UpdateTabDetails,
        ): GeckoResult<AllowOrDeny> {
            val matching = tabs.firstOrNull { it.session == session }
            if (matching != null && details.active == true) {
                if (matching.id != activeTabId) {
                    switchToTab(matching.id)
                } else {
                    session.setActive(true)
                    runtime.webExtensionController.setTabActive(session, true)
                }
            }
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }
    }

    private fun createContentDelegate(tab: ManagedTab) = object : GeckoSession.ContentDelegate {
        override fun onTitleChange(session: GeckoSession, title: String?) {
            if (!title.isNullOrBlank()) {
                tab.title = title
                emitTabsChanged()
                if (tab.url.startsWith("http")) {
                    listener.onHistoryRecorded(title, tab.url)
                }
            }
        }

        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) {
            if (tab.id == activeTabId) {
                listener.onFullScreenChanged(fullScreen)
            }
        }

        override fun onCloseRequest(session: GeckoSession) {
            closeTab(tab.id)
        }

        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            val ct = response.headers["Content-Type"] ?: response.headers["content-type"]
            if (UrlFormatter.isXpiDownload(response.uri, ct)) {
                listener.onXpiInstallRequested(response.uri)
            }
        }

        override fun onCrash(session: GeckoSession) {
            val now = SystemClock.uptimeMillis()
            if (now - tab.lastCrashAtMs > CRASH_WINDOW_MS) {
                tab.consecutiveCrashes = 0
            }
            tab.lastCrashAtMs = now
            tab.consecutiveCrashes++

            if (tab.consecutiveCrashes <= MAX_AUTO_CRASH_RETRIES && tab.url.startsWith("http")) {
                Log.w(TAG, "Tab ${tab.id} content process crashed; auto-recovering once")
                session.open(runtime)
                session.loadUri(tab.url)
            } else {
                Log.w(TAG, "Tab ${tab.id} crashed repeatedly (${tab.consecutiveCrashes}x); halting auto-reload")
                tab.isLoading = false
                tab.progress = 100
                val errInfo = PageErrorInfo(
                    url = tab.url,
                    title = "TAB RECOVERED FROM LOW MEMORY",
                    detail = "This page exceeded the TV's memory budget. Tap Reload, try an alternate mirror, or go Home.",
                    isSslError = false,
                )
                tab.lastError = errInfo
                if (tab.id == activeTabId) {
                    listener.onActiveTabLoadingChanged(100, false)
                    listener.onPageLoadError(errInfo)
                }
                emitTabsChanged()
            }
        }
    }

    private fun createNavigationDelegate(tab: ManagedTab) = object : GeckoSession.NavigationDelegate {
        override fun onLocationChange(
            session: GeckoSession,
            url: String?,
            perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
            hasUserGesture: Boolean,
        ) {
            if (url.isNullOrBlank() || url == "about:blank" || url == "about:srcdoc") return
            if (url.startsWith("data:") || url.startsWith("blob:")) return
            // uBlock Origin injects epicker-ui.html in a shadow iframe for Element Zapper & Picker;
            // never overwrite the URL bar with it, and show a quick TV remote hint when activated!
            if (url.contains("/web_accessible_resources/epicker-ui.html")) {
                if (tab.id == activeTabId) {
                    val isZap = url.contains("zap=1")
                    listener.onStatusMessage(
                        if (isZap) "⚡ uBlock Element Zapper: Move D-pad to highlight, OK to zap"
                        else "🎯 uBlock Element Picker: Move D-pad to highlight, OK to pick & Create"
                    )
                }
                return
            }
            // Ignore cross-origin subframe LocationChange noise (e.g. chat widgets / Cloudflare Turnstile iframes)
            val newHost = UrlFormatter.extractDisplayHost(url)
            if (tab.topLevelHost.isNotBlank() &&
                url.startsWith("http") &&
                !newHost.equals(tab.topLevelHost, ignoreCase = true) &&
                !newHost.endsWith(".${tab.topLevelHost}", ignoreCase = true) &&
                !tab.topLevelHost.endsWith(".$newHost", ignoreCase = true)
            ) {
                return
            }
            tab.url = url
            if (tab.title == "Home" || tab.title == "Loading…") {
                tab.title = newHost.ifBlank { url }
            }
            emitTabsChanged()
            if (url.startsWith("http")) {
                listener.onHistoryRecorded(tab.title, url)
            }
            if (tab.id == activeTabId) {
                emitUBlockState()
            }
        }

        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
            tab.canGoBack = canGoBack
            emitTabsChanged()
        }

        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
            tab.canGoForward = canGoForward
            emitTabsChanged()
        }

        override fun onLoadRequest(
            session: GeckoSession,
            request: GeckoSession.NavigationDelegate.LoadRequest,
        ): GeckoResult<AllowOrDeny> {
            val lower = request.uri.trim().lowercase()
            if (BLOCKED_SCHEMES.any { lower.startsWith(it) }) {
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            // Block automatic non-user-clicked popups, while allowing real user-clicked links
            if (blockUnrequestedPopups &&
                request.target == GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
                !request.hasUserGesture
            ) {
                return GeckoResult.fromValue(AllowOrDeny.DENY)
            }
            // Catch popup tabs opened as about:blank -> JS redirect or 302 ad redirect chain
            val opener = tab.openerUrl
            if (opener != null &&
                SystemClock.uptimeMillis() <= tab.popupGuardUntilMs &&
                request.target != GeckoSession.NavigationDelegate.TARGET_WINDOW_NEW &&
                request.uri.startsWith("http") &&
                (tab.url.isBlank() || tab.url == "about:blank" || request.isRedirect)
            ) {
                val res = GeckoResult<AllowOrDeny>()
                checkPopupWithUBlock(opener, request.uri) { block, reason ->
                    if (block) {
                        Log.i(TAG, "uBlock blocked popup redirect ${request.uri} ($reason)")
                        val host = UrlFormatter.extractDisplayHost(request.uri)
                        res.complete(AllowOrDeny.DENY)
                        mainHandler.post {
                            val returnTo = tab.openerTabId
                            closeTab(tab.id)
                            if (returnTo != null && tabs.any { it.id == returnTo }) {
                                switchToTab(returnTo)
                            }
                            if (host.isNotBlank()) {
                                listener.onStatusMessage("🛡 uBlock blocked popup ($host)")
                            }
                        }
                    } else {
                        res.complete(AllowOrDeny.ALLOW)
                    }
                }
                return res
            }
            return GeckoResult.fromValue(AllowOrDeny.ALLOW)
        }

        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
            val openerUrl = tab.url
            if (openerUrl.startsWith("http") && uri.startsWith("http")) {
                val res = GeckoResult<GeckoSession>()
                checkPopupWithUBlock(openerUrl, uri) { block, reason ->
                    if (block) {
                        Log.i(TAG, "uBlock blocked popup tab from ${tab.topLevelHost} -> $uri ($reason)")
                        val host = UrlFormatter.extractDisplayHost(uri)
                        if (host.isNotBlank()) {
                            listener.onStatusMessage("🛡 uBlock blocked popup ($host)")
                        }
                        res.complete(null)
                    } else {
                        val newSession = openSessionTabForGecko(
                            initialUrl = uri,
                            switchToIt = true,
                            openerTabId = tab.id,
                            openerUrl = openerUrl,
                        )
                        res.complete(newSession)
                    }
                }
                return res
            }
            val newSession = openSessionTabForGecko(
                initialUrl = uri,
                switchToIt = true,
                openerTabId = if (openerUrl.startsWith("http")) tab.id else null,
                openerUrl = openerUrl.takeIf { it.startsWith("http") },
            )
            return GeckoResult.fromValue(newSession)
        }

        override fun onLoadError(
            session: GeckoSession,
            uri: String?,
            error: WebRequestError,
        ): GeckoResult<String> {
            val targetUrl = uri?.takeIf { it.isNotBlank() } ?: tab.url
            if (targetUrl.startsWith("data:") || targetUrl.startsWith("about:")) {
                return GeckoResult.fromValue(null)
            }
            val info = describeLoadError(targetUrl, error)
            tab.lastError = info
            tab.isLoading = false
            tab.progress = 100
            if (tab.id == activeTabId) {
                listener.onActiveTabLoadingChanged(100, false)
                listener.onPageLoadError(info)
            }
            emitTabsChanged()
            // Return dark obsidian blank page so Gecko's default neterror never flashes behind our Rainmeter error card
            return GeckoResult.fromValue("data:text/html;charset=utf-8,%3Cbody%20style%3D'background%3A%23050508'%3E%3C%2Fbody%3E")
        }
    }

    private fun createProgressDelegate(tab: ManagedTab) = object : GeckoSession.ProgressDelegate {
        override fun onPageStart(session: GeckoSession, url: String) {
            if (url.startsWith("data:")) return
            if (tab.id == activeTabId) {
                activeVideoFitMode = VideoFitMode.NORMAL
            }
            if (url.isNotBlank() && url != "about:blank" && url != "about:srcdoc") {
                tab.url = url
                tab.lastError = null
                tab.topLevelHost = if (url.startsWith("http")) UrlFormatter.extractDisplayHost(url) else ""
                if (url.startsWith("http")) {
                    applySitePrefsToSession(session, url)
                }
                if (tab.title == "Home" || tab.title == "Loading…") {
                    tab.title = tab.topLevelHost.ifBlank { url }
                }
            }
            tab.isLoading = true
            tab.progress = 10
            if (tab.id == activeTabId) {
                listener.onPageLoadError(null)
                runtime.webExtensionController.setTabActive(session, true)
                listener.onActiveTabLoadingChanged(tab.progress, true)
            }
            emitTabsChanged()
        }

        override fun onProgressChange(session: GeckoSession, progress: Int) {
            tab.progress = progress
            tab.isLoading = progress in 1..99
            if (tab.id == activeTabId) {
                listener.onActiveTabLoadingChanged(progress, tab.isLoading)
            }
        }

        override fun onPageStop(session: GeckoSession, success: Boolean) {
            tab.isLoading = false
            tab.progress = 100
            if (success) {
                tab.consecutiveCrashes = 0
            }
            if (tab.id == activeTabId) {
                listener.onActiveTabLoadingChanged(100, false)
                if (tab.url.startsWith("http")) {
                    val savedZoom = sitePrefsStore.resolveZoomPercent(tab.url)
                    if (savedZoom != SitePrefs.DEFAULT_ZOOM_PERCENT) {
                        applyZoomToActiveTab(savedZoom)
                    }
                }
            }
            emitTabsChanged()
        }
    }

    private fun createMediaSessionDelegate(tab: ManagedTab) = object : MediaSession.Delegate {
        override fun onActivated(session: GeckoSession, mediaSession: MediaSession) {
            tab.mediaSession = mediaSession
            tab.mediaIsPlaying = true
            tab.isPlayingAudio = true
            tab.mediaPositionUpdatedAtMs = SystemClock.uptimeMillis()
            if (tab.id != activeTabId) {
                runCatching { mediaSession.pause() }
                tab.mediaIsPlaying = false
            } else {
                requestSystemAudioFocus()
                val muted = !autoUnmuteMedia
                runCatching { mediaSession.muteAudio(muted) }
                postControlsCommand("SET_MUTE", muted = muted)
                emitActiveMediaState()
            }
            emitTabsChanged()
        }

        override fun onDeactivated(session: GeckoSession, mediaSession: MediaSession) {
            if (tab.mediaSession == mediaSession) {
                tab.mediaSession = null
            }
            tab.mediaIsPlaying = false
            tab.mediaDurationSec = 0.0
            tab.mediaPositionSec = 0.0
            tab.mediaPositionUpdatedAtMs = 0L
            tab.mediaTitle = ""
            tab.isPlayingAudio = false
            if (tab.id == activeTabId) {
                abandonSystemAudioFocus()
                emitActiveMediaState()
            }
            emitTabsChanged()
        }

        override fun onMetadata(
            session: GeckoSession,
            mediaSession: MediaSession,
            meta: MediaSession.Metadata,
        ) {
            val t = meta.title?.trim().orEmpty()
            if (t.isNotEmpty()) {
                tab.mediaTitle = t
                if (tab.id == activeTabId) emitActiveMediaState()
            }
        }

        override fun onPositionState(
            session: GeckoSession,
            mediaSession: MediaSession,
            positionState: MediaSession.PositionState,
        ) {
            tab.mediaDurationSec = positionState.duration
            tab.mediaPositionSec = positionState.position
            tab.mediaPlaybackRate = positionState.playbackRate.takeIf { it > 0.0 } ?: 1.0
            tab.mediaPositionUpdatedAtMs = SystemClock.uptimeMillis()
            if (tab.id == activeTabId) emitActiveMediaState()
        }

        override fun onPlay(session: GeckoSession, mediaSession: MediaSession) {
            tab.mediaIsPlaying = true
            tab.isPlayingAudio = true
            tab.mediaPositionUpdatedAtMs = SystemClock.uptimeMillis()
            if (tab.id != activeTabId) {
                runCatching { mediaSession.pause() }
                tab.mediaIsPlaying = false
            } else {
                requestSystemAudioFocus()
                val muted = !autoUnmuteMedia
                runCatching { mediaSession.muteAudio(muted) }
                postControlsCommand("SET_MUTE", muted = muted)
                emitActiveMediaState()
            }
            emitTabsChanged()
        }

        override fun onPause(session: GeckoSession, mediaSession: MediaSession) {
            val snap = tab.toMediaSnapshot()
            tab.mediaPositionSec = snap.positionSec
            tab.mediaPositionUpdatedAtMs = SystemClock.uptimeMillis()
            tab.mediaIsPlaying = false
            tab.isPlayingAudio = false
            if (tab.id == activeTabId) emitActiveMediaState()
            emitTabsChanged()
        }

        override fun onStop(session: GeckoSession, mediaSession: MediaSession) {
            tab.mediaIsPlaying = false
            tab.isPlayingAudio = false
            if (tab.id == activeTabId) emitActiveMediaState()
            emitTabsChanged()
        }
    }

    private val permissionDelegate = object : GeckoSession.PermissionDelegate {
        override fun onContentPermissionRequest(
            session: GeckoSession,
            perm: GeckoSession.PermissionDelegate.ContentPermission,
        ): GeckoResult<Int> {
            return when (perm.permission) {
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_AUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_AUTOPLAY_INAUDIBLE,
                GeckoSession.PermissionDelegate.PERMISSION_MEDIA_KEY_SYSTEM_ACCESS,
                GeckoSession.PermissionDelegate.PERMISSION_STORAGE_ACCESS ->
                    GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_ALLOW)
                else ->
                    GeckoResult.fromValue(GeckoSession.PermissionDelegate.ContentPermission.VALUE_DENY)
            }
        }
    }

    private fun emitTabsChanged() {
        listener.onTabsChanged(getTabs(), activeTab()?.toInfo(activeTabId))
    }

    private fun emitActiveMediaState() {
        listener.onActiveMediaStateChanged(getActiveMediaSnapshot())
    }

    private fun emitUBlockState() {
        val badge = getMergedAction(UBLOCK_EXTENSION_ID)?.badgeText.orEmpty()
        listener.onUBlockStateChanged(uBlockReady, badge)
    }

    private fun emitExtensionsChanged() {
        listener.onExtensionsChanged(getExtensions())
    }

    companion object {
        private const val TAG = "BrowserEngine"
        private const val MAX_TABS = 5
        private const val MAX_AUTO_CRASH_RETRIES = 1
        private const val CRASH_WINDOW_MS = 30_000L
        const val UBLOCK_EXTENSION_ID = "uBlock0@raymondhill.net"
        private const val CHROME_DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

        fun describeLoadError(url: String, error: WebRequestError): PageErrorInfo {
            val isSsl = error.category == WebRequestError.ERROR_CATEGORY_SECURITY ||
                error.code == WebRequestError.ERROR_SECURITY_SSL ||
                error.code == WebRequestError.ERROR_SECURITY_BAD_CERT ||
                error.code == WebRequestError.ERROR_BAD_HSTS_CERT
            val (title, detail) = when {
                isSsl -> "SSL CERTIFICATE ERROR" to
                    "This site's HTTPS certificate is expired or misconfigured. Try an alternate mirror or reload."
                error.code == WebRequestError.ERROR_OFFLINE -> "NO INTERNET CONNECTION" to
                    "Your TV appears offline. Check Wi-Fi or Ethernet and try again."
                error.code == WebRequestError.ERROR_UNKNOWN_HOST -> "SITE UNREACHABLE" to
                    "Domain could not be resolved — this mirror may have moved or gone offline."
                error.code == WebRequestError.ERROR_NET_TIMEOUT -> "CONNECTION TIMED OUT" to
                    "The server took too long to respond. Try reloading or switching to a mirror."
                error.code == WebRequestError.ERROR_CONNECTION_REFUSED ||
                    error.code == WebRequestError.ERROR_NET_RESET -> "CONNECTION REFUSED" to
                    "The server rejected or dropped the connection. Try another mirror."
                else -> "PAGE FAILED TO LOAD" to
                    "Could not open this page (code ${error.code}). Try reloading or switching to a mirror."
            }
            return PageErrorInfo(url = url, title = title, detail = detail, isSslError = isSsl)
        }
        private const val UBLOCK_ASSET_URI = "resource://android/assets/ublock/"
        private const val UBLOCK_BRIDGE_NATIVE_APP = "gtv_ublock_bridge"
        private const val CONTROLS_EXTENSION_ID = "tvbrowser-controls@jzy.local"
        private const val CONTROLS_ASSET_URI = "resource://android/assets/player-controls/"
        private const val CONTROLS_NATIVE_APP = "tvbrowser_controls"
        private const val CONFIG_FILE_NAME = "geckoview-config.yaml"
        private val BLOCKED_SCHEMES = listOf("intent:", "market:", "tel:", "sms:", "mailto:")

        @Volatile
        private var sharedRuntime: GeckoRuntime? = null

        private fun getOrCreateRuntime(appContext: Context): GeckoRuntime {
            sharedRuntime?.let { return it }
            synchronized(this) {
                sharedRuntime?.let { return it }
                val blockWebRtcP2p = BrowserSettings(appContext).blockWebRtcP2p
                val configFile = copyConfigAsset(appContext, blockWebRtcP2p = blockWebRtcP2p)
                Log.i(TAG, "Creating GeckoRuntime (blockWebRtcP2p=$blockWebRtcP2p)")
                val builder = GeckoRuntimeSettings.Builder()
                    .consoleOutput(BuildConfig.DEBUG)
                    .debugLogging(BuildConfig.DEBUG)
                    // GeckoView 162 requires out-of-process WebExtensions so uBlock's blocking
                    // webRequest listeners never stall Gecko's parent/network thread.
                    .extensionsProcessEnabled(true)
                if (configFile != null) {
                    builder.configFilePath(configFile.absolutePath)
                }
                val created = GeckoRuntime.create(appContext, builder.build())
                sharedRuntime = created
                return created
            }
        }

        private fun copyConfigAsset(appContext: Context, blockWebRtcP2p: Boolean): File? {
            return try {
                val outFile = File(appContext.filesDir, CONFIG_FILE_NAME)
                val rawYaml = appContext.assets.open(CONFIG_FILE_NAME).bufferedReader().use { it.readText() }
                val effectiveYaml = rawYaml.replace(
                    Regex("""(?m)^(\s*media\.peerconnection\.enabled:\s*)(true|false)\s*$"""),
                    "$1${!blockWebRtcP2p}",
                )
                outFile.writeText(effectiveYaml)
                outFile
            } catch (e: Exception) {
                Log.w(TAG, "Failed to copy $CONFIG_FILE_NAME", e)
                null
            }
        }
    }
}
