package com.jzy.tvbrowser

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.jzy.tvbrowser.browser.AddressSuggestionEngine
import com.jzy.tvbrowser.browser.BrowserEngine
import com.jzy.tvbrowser.browser.TabMemoryPolicy
import com.jzy.tvbrowser.browser.UrlFormatter
import com.jzy.tvbrowser.data.BrowserSettings
import com.jzy.tvbrowser.data.ChannelKeyAction
import com.jzy.tvbrowser.data.FmhyLink
import com.jzy.tvbrowser.data.FmhyLinkRepository
import com.jzy.tvbrowser.data.HistoryEntry
import com.jzy.tvbrowser.data.HistoryStore
import com.jzy.tvbrowser.data.KaizokuBackupCodec
import com.jzy.tvbrowser.data.SitePrefsStore
import com.jzy.tvbrowser.databinding.ActivityMainBinding
import com.jzy.tvbrowser.databinding.DialogRenameBookmarkBinding
import com.jzy.tvbrowser.databinding.DialogUrlBarBinding
import com.jzy.tvbrowser.ui.BlockedElementsDialogController
import com.jzy.tvbrowser.ui.ElementBlockerDialogController
import com.jzy.tvbrowser.ui.ExtensionsDialogController
import com.jzy.tvbrowser.ui.FmhyLinksAdapter
import com.jzy.tvbrowser.ui.HistoryDialogController
import com.jzy.tvbrowser.ui.PageToolsDialogController
import com.jzy.tvbrowser.ui.PhoneSendDialogController
import com.jzy.tvbrowser.ui.SettingsDialogController
import com.jzy.tvbrowser.ui.TabStripAdapter
import com.jzy.tvbrowser.ui.VideoRemoteModeController
import com.jzy.tvbrowser.ui.VirtualCursorController
import com.jzy.tvbrowser.ui.WebPromptDialogController
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

class MainActivity : FragmentActivity() {

    private enum class CategoryFilter { ALL, LIVE_TV, LIVE_SPORTS }

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: BrowserSettings
    private lateinit var sitePrefsStore: SitePrefsStore
    private lateinit var fmhyRepository: FmhyLinkRepository
    private lateinit var historyStore: HistoryStore
    private lateinit var engine: BrowserEngine
    private lateinit var cursorController: VirtualCursorController
    private lateinit var videoRemoteModeController: VideoRemoteModeController
    private lateinit var tabStripAdapter: TabStripAdapter
    private lateinit var favoritesAdapter: FmhyLinksAdapter
    private lateinit var discoverAdapter: FmhyLinksAdapter
    private lateinit var extensionsDialog: ExtensionsDialogController
    private lateinit var settingsDialog: SettingsDialogController
    private lateinit var blockedElementsDialog: BlockedElementsDialogController
    private lateinit var elementBlockerDialog: ElementBlockerDialogController
    private lateinit var historyDialog: HistoryDialogController
    private lateinit var phoneSendDialog: PhoneSendDialogController
    private lateinit var pageToolsDialog: PageToolsDialogController
    private lateinit var webPromptDialog: WebPromptDialogController

    private var urlDialog: Dialog? = null
    private var activeTabInfo: BrowserEngine.TabInfo? = null
    private var wasOnStartPage: Boolean = true
    private var currentErrorMirrors: List<FmhyLink> = emptyList()
    private var latestSnapshot: FmhyLinkRepository.LinksSnapshot? = null
    private var categoryFilter: CategoryFilter = CategoryFilter.ALL
    private var isFullScreenVideo = false
    private var openPopupExtId: String = BrowserEngine.UBLOCK_EXTENSION_ID
    private var sleepTimerDeadlineMs: Long = 0L
    private var sleepTimerMinutes: Int = 0

    private val voiceSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                val resolved = UrlFormatter.resolveInputToUrl(spoken, settings.searchEngine)
                if (resolved.isNotBlank()) {
                    urlDialog?.dismiss()
                    engine.navigateActiveTab(resolved)
                }
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideScrollRailRunnable = Runnable {
        binding.scrollRail.animate()
            .alpha(0f)
            .setDuration(200L)
            .withEndAction { binding.scrollRail.visibility = View.GONE }
            .start()
    }
    private val autoHideChromeRunnable = Runnable {
        if ((isFullScreenVideo || settings.autoHideTopBar) &&
            !engine.isExtensionPopupOpen &&
            activeTabInfo?.isStartPage == false
        ) {
            binding.topChromeContainer.visibility = View.GONE
        }
    }
    private val sleepTimerRunnable = Runnable {
        sleepTimerDeadlineMs = 0L
        sleepTimerMinutes = 0
        if (isFullScreenVideo) {
            engine.exitFullScreen()
            isFullScreenVideo = false
            videoRemoteModeController.exitFullscreenMode()
            updateFullscreenButton()
        }
        engine.pauseAllMedia()
        engine.showStartPageInActiveTab()
        Toast.makeText(this, "Sleep timer ended — playback paused", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyImmersiveSystemUi()

        settings = BrowserSettings(this)
        sitePrefsStore = SitePrefsStore(this)
        fmhyRepository = FmhyLinkRepository(this)
        historyStore = HistoryStore(this)

        setupToolbarAndTabs()
        setupFmhyHomepage()
        setupCursor()
        setupVideoRemoteMode()
        setupDialogs()
        setupEngine()

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    handleContextualBack()
                }
            },
        )

        // Render cached FMHY links immediately (0 ms) and refresh once in background if stale
        renderFmhySnapshot(fmhyRepository.loadCachedSnapshot())
        updateResumeLastPill()
        if (fmhyRepository.isCacheStale() || latestSnapshot?.discover.isNullOrEmpty()) {
            refreshFmhyFromNetwork(silent = false)
        }
    }

    private fun setupToolbarAndTabs() {
        tabStripAdapter = TabStripAdapter(
            onSelectTab = { tabId -> engine.switchToTab(tabId) },
            onCloseTab = { tabId -> engine.closeTab(tabId) },
        )
        binding.tabStripRecycler.layoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.tabStripRecycler.adapter = tabStripAdapter

        binding.btnNewTab.setOnClickListener { engine.openNewTab(url = null, switchToIt = true) }
        binding.btnCloseOtherTabs.setOnClickListener {
            engine.closeOtherTabs()
            Toast.makeText(this, "Closed other tabs", Toast.LENGTH_SHORT).show()
        }

        binding.btnBack.setOnClickListener { engine.goBack() }
        binding.btnForward.setOnClickListener { engine.goForward() }
        binding.btnReload.setOnClickListener { engine.reloadOrStop() }
        binding.btnHomeStart.setOnClickListener { engine.showStartPageInActiveTab() }
        binding.urlBarContainer.setOnClickListener { showUrlBarDialog() }

        binding.btnFullscreen.setOnClickListener { toggleFullScreenVideo() }

        binding.btnAudioMute.setOnClickListener { toggleAudioMute() }

        binding.btnBookmark.setOnClickListener { toggleCurrentPageBookmark() }
        binding.btnUblock.setOnClickListener {
            openPopupExtId = BrowserEngine.UBLOCK_EXTENSION_ID
            engine.toggleUBlockPopup()
        }
        binding.btnExtensions.setOnClickListener { extensionsDialog.show() }
        binding.btnDesktopMode.setOnClickListener {
            val next = !engine.getEffectiveDesktopModeForActiveTab()
            if (activeTabInfo?.isStartPage != false) {
                settings.desktopMode = next
                engine.setDesktopMode(next)
            } else {
                engine.setDesktopModeForActiveSite(next)
            }
            updateDesktopModeButton(next)
            Toast.makeText(
                this,
                if (next) "Desktop site mode ON (saved for site)" else "Mobile site mode ON (saved for site)",
                Toast.LENGTH_SHORT,
            ).show()
        }
        binding.btnPageTools.setOnClickListener { pageToolsDialog.show() }
        binding.btnSettings.setOnClickListener { settingsDialog.show() }

        binding.btnClosePopup.setOnClickListener { engine.closeExtensionPopup() }
        binding.btnPopupOpenDashboard.setOnClickListener {
            engine.openExtensionOptionsInTab(openPopupExtId)
        }

        binding.btnScrollUp.setOnClickListener {
            scrollActiveContent(-1)
            scheduleScrollRailHide()
        }
        binding.btnScrollDown.setOnClickListener {
            scrollActiveContent(1)
            scheduleScrollRailHide()
        }
        binding.btnScrollTop.setOnClickListener {
            repeat(5) { scrollActiveContent(-1, amount = 6.0f) }
            scheduleScrollRailHide()
        }

        binding.btnErrorReload.setOnClickListener { engine.reloadOrStop() }
        binding.btnErrorHome.setOnClickListener { engine.showStartPageInActiveTab() }
        binding.btnErrorTryMirror.setOnClickListener {
            val nextMirror = currentErrorMirrors.firstOrNull() ?: return@setOnClickListener
            Toast.makeText(this, "Switching to ${nextMirror.name}…", Toast.LENGTH_SHORT).show()
            engine.navigateActiveTab(nextMirror.url)
        }

        updateDesktopModeButton()
        updateFullscreenButton()
        updateAudioMuteButton()
    }

    private fun setupFmhyHomepage() {
        favoritesAdapter = FmhyLinksAdapter(
            isFavoriteList = true,
            isUrlBookmarked = { url -> fmhyRepository.isBookmarked(url) },
            onOpenLink = { link -> engine.navigateActiveTab(link.url) },
            onToggleFavorite = { link -> handleToggleFmhyFavorite(link) },
            onEditFavorite = { link -> showRenameBookmarkDialog(link) },
        )
        discoverAdapter = FmhyLinksAdapter(
            isFavoriteList = false,
            isUrlBookmarked = { url -> fmhyRepository.isBookmarked(url) },
            onOpenLink = { link -> engine.navigateActiveTab(link.url) },
            onToggleFavorite = { link -> handleToggleFmhyFavorite(link) },
        )

        binding.favoritesRecycler.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = favoritesAdapter
            itemAnimator = null
        }
        binding.discoverRecycler.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = discoverAdapter
            itemAnimator = null
        }

        binding.chipAll.setOnClickListener { setCategoryFilter(CategoryFilter.ALL) }
        binding.chipLiveTv.setOnClickListener { setCategoryFilter(CategoryFilter.LIVE_TV) }
        binding.chipLiveSports.setOnClickListener { setCategoryFilter(CategoryFilter.LIVE_SPORTS) }
        binding.btnResumeLast.setOnClickListener {
            val latest = historyStore.latest() ?: return@setOnClickListener
            engine.navigateActiveTab(latest.url)
        }
        updateCategoryChipSelection()

        binding.btnHomeAddUrl.setOnClickListener { showAddBookmarkDialog() }
        binding.btnHomeRefresh.setOnClickListener {
            Toast.makeText(this, "Refreshing FMHY starred links…", Toast.LENGTH_SHORT).show()
            refreshFmhyFromNetwork(silent = false)
        }
        binding.btnClearFavorites.setOnClickListener {
            renderFmhySnapshot(fmhyRepository.resetFavorites())
            updateBookmarkStar()
            Toast.makeText(this, "Bookmarks cleared", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleToggleFmhyFavorite(link: FmhyLink) {
        val (added, snapshot) = fmhyRepository.toggleFavorite(link)
        renderFmhySnapshot(snapshot)
        discoverAdapter.notifyDataSetChanged()
        favoritesAdapter.notifyDataSetChanged()
        updateBookmarkStar()
        Toast.makeText(
            this,
            if (added) "★ Bookmarked ${link.name}" else "Removed bookmark: ${link.name}",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun setCategoryFilter(filter: CategoryFilter) {
        categoryFilter = filter
        updateCategoryChipSelection()
        latestSnapshot?.let { renderFmhySnapshot(it) }
    }

    private fun updateCategoryChipSelection() {
        val activeColor = getColor(R.color.fx_text_primary)
        val inactiveColor = getColor(R.color.fx_text_secondary)

        val allActive = categoryFilter == CategoryFilter.ALL
        val tvActive = categoryFilter == CategoryFilter.LIVE_TV
        val sportsActive = categoryFilter == CategoryFilter.LIVE_SPORTS

        binding.chipAll.setTextColor(if (allActive) activeColor else inactiveColor)
        binding.chipAll.setBackgroundResource(if (allActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)

        binding.chipLiveTv.setTextColor(if (tvActive) activeColor else inactiveColor)
        binding.chipLiveTv.setBackgroundResource(if (tvActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)

        binding.chipLiveSports.setTextColor(if (sportsActive) activeColor else inactiveColor)
        binding.chipLiveSports.setBackgroundResource(if (sportsActive) R.drawable.bg_chip_active else R.drawable.bg_chip_inactive)
    }

    private fun refreshFmhyFromNetwork(silent: Boolean) {
        if (!silent) {
            binding.homeLoadingSpinner.visibility = View.VISIBLE
        }
        lifecycleScope.launch {
            val snapshot = fmhyRepository.refreshFromNetwork()
            binding.homeLoadingSpinner.visibility = View.GONE
            renderFmhySnapshot(snapshot)
        }
    }

    private fun renderFmhySnapshot(snapshot: FmhyLinkRepository.LinksSnapshot) {
        latestSnapshot = snapshot
        val filterFn: (FmhyLink) -> Boolean = when (categoryFilter) {
            CategoryFilter.ALL -> { _ -> true }
            CategoryFilter.LIVE_TV -> { link -> link.category.equals("Live TV", ignoreCase = true) }
            CategoryFilter.LIVE_SPORTS -> { link -> link.category.equals("Live Sports", ignoreCase = true) }
        }

        val filteredFavs = snapshot.favorites.filter(filterFn)
        val filteredDiscover = snapshot.discover.filter(filterFn)

        favoritesAdapter.submitList(filteredFavs)
        discoverAdapter.submitList(filteredDiscover)

        binding.tvFavoritesHeader.text = "BOOKMARKS  (${filteredFavs.size})"
        binding.tvDiscoverHeader.text = "DISCOVER  ·  FMHY  (${filteredDiscover.size})"

        binding.tvEmptyFavorites.visibility = if (filteredFavs.isEmpty()) View.VISIBLE else View.GONE
        binding.tvEmptyDiscover.visibility = if (filteredDiscover.isEmpty()) View.VISIBLE else View.GONE
        binding.btnClearFavorites.visibility = if (snapshot.favorites.isNotEmpty()) View.VISIBLE else View.GONE

        binding.tvLastUpdated.text = if (snapshot.lastUpdatedMs > 0L) {
            val formatted = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(snapshot.lastUpdatedMs))
            "SYNCED $formatted"
        } else {
            getString(R.string.home_last_updated_never)
        }
    }

    private fun setupCursor() {
        cursorController = VirtualCursorController(
            rootContainer = binding.rootContainer,
            cursorView = binding.virtualCursor,
            listener = object : VirtualCursorController.Listener {
                override fun onCursorMoved(x: Float, y: Float) {
                    if (y <= 6f && binding.topChromeContainer.visibility != View.VISIBLE) {
                        revealTopChrome(autoHide = isFullScreenVideo || settings.autoHideTopBar)
                    }
                    // Forward lightweight mouse hover to GeckoView so uBlock Element Zapper & Picker
                    // (plus site menus & video player OSD) highlight live as you move the D-pad!
                    if (binding.extensionPopupContainer.visibility == View.VISIBLE &&
                        isPointInView(binding.popupGeckoView, x.toInt(), y.toInt())
                    ) {
                        cursorController.dispatchHoverToView(binding.popupGeckoView, x, y)
                    } else if (binding.geckoView.visibility == View.VISIBLE &&
                        isPointInView(binding.geckoView, x.toInt(), y.toInt())
                    ) {
                        cursorController.dispatchHoverToView(binding.geckoView, x, y)
                    }
                    if (settings.rightEdgeScrollbar &&
                        !isFullScreenVideo &&
                        activeTabInfo?.isStartPage == false &&
                        !engine.isExtensionPopupOpen &&
                        x >= binding.rootContainer.width - (52f * resources.displayMetrics.density)
                    ) {
                        showScrollRail()
                    }
                }

                override fun onCursorEdgeScroll(direction: Int, x: Float, y: Float) {
                    scrollActiveContent(
                        direction = direction,
                        x = x,
                        y = null, // Target viewport center so top-edge (y=0) scrolls the webpage cleanly
                        amount = VirtualCursorController.SLOW_EDGE_SCROLL_AMOUNT,
                        isEdgeAutoScroll = true,
                    )
                }

                override fun onCursorClick(x: Float, y: Float) {
                    handleVirtualCursorClick(x, y)
                }

                override fun onCursorLongClick(x: Float, y: Float) {
                    handleVirtualCursorLongClick(x, y)
                }

                override fun onCursorGrabDrag(dirX: Int, dirY: Int, x: Float, y: Float) {
                    val dragPx = 150f * resources.displayMetrics.density
                    // Drag opposite to D-pad direction so Right reveals right items & Down scrolls down
                    val target = when {
                        binding.extensionPopupContainer.visibility == View.VISIBLE -> binding.popupGeckoView
                        binding.geckoView.visibility == View.VISIBLE -> binding.geckoView
                        else -> null
                    }
                    if (target != null) {
                        cursorController.dispatchDragToView(target, x, y, -dirX * dragPx, -dirY * dragPx)
                    } else if (binding.startPageContainer.visibility == View.VISIBLE && dirY != 0) {
                        scrollActiveContent(dirY, x, y)
                    }
                }

                override fun onGrabModeExited() {
                    binding.grabModeBanner.visibility = View.GONE
                    Toast.makeText(this@MainActivity, "Grab-Scroll Mode OFF", Toast.LENGTH_SHORT).show()
                }
            },
        )
        cursorController.updateConfig(settings.getCursorConfig())
        cursorController.setEnabled(true)
    }

    private fun setupVideoRemoteMode() {
        videoRemoteModeController = VideoRemoteModeController(
            osdContainer = binding.videoOsdOverlay,
            ivPlayPause = binding.ivOsdPlayPause,
            tvTitle = binding.tvOsdTitle,
            tvTime = binding.tvOsdTime,
            tvSeekDelta = binding.tvOsdSeekDelta,
            progressBar = binding.osdProgressBar,
            callbacks = object : VideoRemoteModeController.Callbacks {
                override fun getMediaSnapshot(): BrowserEngine.MediaStateSnapshot =
                    engine.getActiveMediaSnapshot()

                override fun onTogglePlayPause(): Boolean = engine.toggleActiveMediaPlayPause()

                override fun onSeekBy(deltaSec: Double) = engine.seekActiveMediaBy(deltaSec)

                override fun onWakeCursorFromVideoMode() {
                    cursorController.setEnabled(true)
                }

                override fun onHideCursorInVideoMode() {
                    cursorController.setGrabMode(false)
                    binding.grabModeBanner.visibility = View.GONE
                    cursorController.setEnabled(false)
                }

                override fun isCursorVisible(): Boolean = cursorController.isEnabled()
            },
        )
    }

    private fun setupDialogs() {
        extensionsDialog = ExtensionsDialogController(
            context = this,
            callbacks = object : ExtensionsDialogController.Callbacks {
                override fun getExtensions(): List<BrowserEngine.ExtensionInfo> = engine.getExtensions()

                override fun onOpenPopup(extId: String) {
                    openPopupExtId = extId
                    engine.openExtensionPopup(extId)
                }

                override fun onOpenOptions(extId: String) {
                    engine.openExtensionOptionsInTab(extId)
                }

                override fun onToggleEnabled(extId: String, enabled: Boolean) {
                    engine.setExtensionEnabled(extId, enabled)
                }

                override fun onUninstall(extId: String) {
                    engine.uninstallExtension(extId)
                }

                override fun onInstallFromUrl(urlOrSlug: String) {
                    engine.installAddonFromUrl(urlOrSlug)
                }

                override fun onBrowseAmo() {
                    engine.openNewTab("https://addons.mozilla.org/en-US/firefox/", switchToIt = true)
                }

                override fun onDismissed() {
                    cursorController.setEnabled(true)
                }
            },
        )

        settingsDialog = SettingsDialogController(
            context = this,
            settings = settings,
            callbacks = object : SettingsDialogController.Callbacks {
                override fun onSettingsChanged(desktopModeChanged: Boolean) {
                    cursorController.updateConfig(settings.getCursorConfig())
                    engine.blockUnrequestedPopups = settings.blockUnrequestedPopups
                    engine.setDohProvider(settings.dohProvider)
                    if (desktopModeChanged) {
                        engine.setDesktopMode(settings.desktopMode)
                    }
                    updateDesktopModeButton(engine.getEffectiveDesktopModeForActiveTab())
                    if (!settings.rightEdgeScrollbar) {
                        mainHandler.removeCallbacks(hideScrollRailRunnable)
                        binding.scrollRail.visibility = View.GONE
                    }
                    if (!settings.autoHideTopBar && !isFullScreenVideo) {
                        mainHandler.removeCallbacks(autoHideChromeRunnable)
                        binding.topChromeContainer.visibility = View.VISIBLE
                    }
                }

                override fun onClearDataNow() {
                    engine.clearBrowsingData()
                }

                override fun onManageBlockedElements() {
                    settingsDialog.dismiss()
                    blockedElementsDialog.show(activeTabInfo?.url)
                }

                override fun onDismissed() {
                    cursorController.setEnabled(true)
                }
            },
        )

        blockedElementsDialog = BlockedElementsDialogController(
            context = this,
            callbacks = object : BlockedElementsDialogController.Callbacks {
                override fun onLoadFilters(onLoaded: (ok: Boolean, rawContent: String) -> Unit) {
                    engine.requestUBlockUserFilters { ok, rawContent ->
                        runOnUiThread { onLoaded(ok, rawContent) }
                    }
                }

                override fun onRemoveFilter(
                    rawRuleLine: String,
                    docUrl: String?,
                    onDone: (ok: Boolean, updatedContent: String, error: String) -> Unit,
                ) {
                    engine.removeRuleFromUBlockMyFilters(rawRuleLine, docUrl) { ok, updated, error ->
                        runOnUiThread {
                            onDone(ok, updated, error)
                            if (ok && activeTabInfo?.isStartPage == false &&
                                !docUrl.isNullOrBlank() && activeTabInfo?.url == docUrl
                            ) {
                                engine.reloadActiveTab()
                            }
                        }
                    }
                }

                override fun onOpenUBlockEditor() {
                    engine.openUBlockMyFiltersTab()
                }

                override fun onDismissed() {
                    if (!videoRemoteModeController.isCursorOverridden) {
                        cursorController.setEnabled(true)
                    }
                }
            },
        )

        elementBlockerDialog = ElementBlockerDialogController(
            context = this,
            callbacks = object : ElementBlockerDialogController.Callbacks {
                override fun onHighlightCandidate(index: Int) {
                    engine.highlightPickerCandidate(index)
                }

                override fun onOpenLinkInNewTab(url: String) {
                    engine.openNewTab(url, switchToIt = true)
                }

                override fun onBlockPermanently(index: Int, ublockRule: String) {
                    engine.hidePickerCandidateNow(index)
                    engine.addRuleToUBlockMyFilters(ublockRule, activeTabInfo?.url)
                }

                override fun onHideOnce(index: Int) {
                    engine.hidePickerCandidateNow(index)
                    Toast.makeText(this@MainActivity, "Hidden for this visit", Toast.LENGTH_SHORT).show()
                }

                override fun onCancel() {
                    engine.cancelElementPicker()
                }
            },
        )

        historyDialog = HistoryDialogController(
            context = this,
            callbacks = object : HistoryDialogController.Callbacks {
                override fun getHistoryEntries(): List<HistoryEntry> = historyStore.getEntries()

                override fun onOpenUrl(url: String) {
                    engine.navigateActiveTab(url)
                }

                override fun onClearHistory() {
                    historyStore.clear()
                    updateResumeLastPill()
                }

                override fun onDismissed() {
                    if (!videoRemoteModeController.isCursorOverridden) {
                        cursorController.setEnabled(true)
                    }
                }
            },
        )

        phoneSendDialog = PhoneSendDialogController(
            context = this,
            onUrlReceived = { rawUrl ->
                val resolved = UrlFormatter.resolveInputToUrl(rawUrl, settings.searchEngine)
                if (resolved.isNotBlank()) {
                    engine.openNewTab(resolved, switchToIt = true)
                    Toast.makeText(this@MainActivity, "Opened link from phone", Toast.LENGTH_SHORT).show()
                }
            },
            onBackupExportRequested = {
                KaizokuBackupCodec.exportAll(settings, fmhyRepository, sitePrefsStore, historyStore)
            },
            onBackupImportReceived = { rawJson ->
                val result = KaizokuBackupCodec.importAll(rawJson, settings, fmhyRepository, sitePrefsStore, historyStore)
                if (result.ok) {
                    runOnUiThread {
                        cursorController.updateConfig(settings.getCursorConfig())
                        engine.blockUnrequestedPopups = settings.blockUnrequestedPopups
                        engine.setDohProvider(settings.dohProvider)
                        engine.setDesktopMode(settings.desktopMode)
                        updateDesktopModeButton(engine.getEffectiveDesktopModeForActiveTab())
                        updateAudioMuteButton()
                        renderFmhySnapshot(fmhyRepository.loadCachedSnapshot())
                        updateResumeLastPill()
                        updateBookmarkStar()
                    }
                }
                result.ok to result.message
            },
            onDismissed = {
                if (!videoRemoteModeController.isCursorOverridden) {
                    cursorController.setEnabled(true)
                }
            },
        )

        pageToolsDialog = PageToolsDialogController(
            context = this,
            callbacks = object : PageToolsDialogController.Callbacks {
                override fun getActiveSiteLabel(): String {
                    val url = activeTabInfo?.url.orEmpty()
                    return if (url.startsWith("http")) {
                        UrlFormatter.extractDisplayHost(url).ifBlank { url }
                    } else {
                        "Kaizoku Home"
                    }
                }

                override fun isOnWebPage(): Boolean =
                    activeTabInfo?.isStartPage == false && activeTabInfo?.url?.startsWith("http") == true

                override fun getAlternateMirrors(): List<FmhyLink> {
                    val url = activeTabInfo?.url.orEmpty()
                    return if (url.startsWith("http")) fmhyRepository.findAlternateMirrorsForUrl(url) else emptyList()
                }

                override fun onSwitchToNextMirror() {
                    val next = getAlternateMirrors().firstOrNull() ?: return
                    val host = UrlFormatter.extractDisplayHost(next.url).ifBlank { next.name }
                    Toast.makeText(this@MainActivity, "Switching mirror → $host", Toast.LENGTH_SHORT).show()
                    engine.navigateActiveTab(next.url)
                }

                override fun getVideoFitMode(): BrowserEngine.VideoFitMode = engine.activeVideoFitMode

                override fun onCycleVideoFitMode(delta: Int): BrowserEngine.VideoFitMode {
                    val next = engine.cycleVideoFitMode(delta)
                    Toast.makeText(this@MainActivity, next.toastLabel, Toast.LENGTH_SHORT).show()
                    return next
                }

                override fun getCurrentZoom(): Int = engine.getZoomForActiveSite()

                override fun onSetZoom(newZoomPercent: Int): Int {
                    val applied = engine.setZoomForActiveSite(newZoomPercent)
                    Toast.makeText(this@MainActivity, "Zoom: $applied%", Toast.LENGTH_SHORT).show()
                    return applied
                }

                override fun isChromeUaEnabled(): Boolean = engine.isChromeUaForActiveSite()

                override fun onToggleChromeUa(): Boolean {
                    val next = !engine.isChromeUaForActiveSite()
                    engine.setChromeUaForActiveSite(next)
                    Toast.makeText(
                        this@MainActivity,
                        if (next) "User-Agent: Chrome Desktop (saved for site)" else "User-Agent: Firefox Desktop",
                        Toast.LENGTH_SHORT,
                    ).show()
                    return next
                }

                override fun onOpenBlockedElements() {
                    blockedElementsDialog.show(activeTabInfo?.url)
                }

                override fun isGrabScrollActive(): Boolean = cursorController.isGrabMode()

                override fun onToggleGrabScroll() = toggleGrabScrollMode()

                override fun getRecentHistoryCount(): Int = historyStore.getEntries().size

                override fun onOpenRecentHistory() = historyDialog.show()

                override fun getSleepTimerLabel(): Pair<String, Boolean> = formatSleepTimerStatus()

                override fun onCycleSleepTimer(delta: Int) = cycleSleepTimer(delta)

                override fun onOpenPhoneSend() = phoneSendDialog.show()

                override fun onOpenVoiceSearch() = launchVoiceSearch()

                override fun onDismissed() {
                    if (!videoRemoteModeController.isCursorOverridden) {
                        cursorController.setEnabled(true)
                    }
                }
            },
        )

        webPromptDialog = WebPromptDialogController(
            context = this,
            onDialogStateChanged = { showing ->
                if (!showing && !videoRemoteModeController.isCursorOverridden) {
                    cursorController.setEnabled(true)
                }
            },
        )
    }

    private fun setupEngine() {
        engine = BrowserEngine(
            context = this,
            mainGeckoView = binding.geckoView,
            popupGeckoView = binding.popupGeckoView,
            sitePrefsStore = sitePrefsStore,
            webPromptDelegate = webPromptDialog,
            listener = object : BrowserEngine.Listener {
                override fun onTabsChanged(
                    tabs: List<BrowserEngine.TabInfo>,
                    activeTab: BrowserEngine.TabInfo?,
                ) {
                    runOnUiThread {
                        activeTabInfo = activeTab
                        tabStripAdapter.submitList(tabs)
                        binding.btnCloseOtherTabs.visibility =
                            if (tabs.size > 1) View.VISIBLE else View.GONE

                        val onStartPage = activeTab == null || activeTab.isStartPage
                        binding.startPageContainer.visibility = if (onStartPage) View.VISIBLE else View.GONE
                        binding.geckoView.visibility = if (onStartPage) View.GONE else View.VISIBLE

                        if (onStartPage) {
                            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            binding.scrollRail.visibility = View.GONE
                            binding.pageErrorOverlay.visibility = View.GONE
                            isFullScreenVideo = false
                            binding.topChromeContainer.visibility = View.VISIBLE
                            binding.ivSecurityIcon.setImageResource(R.drawable.ic_search)
                            binding.tvUrlDisplay.text = getString(R.string.url_bar_hint)
                            binding.tvUrlDisplay.setTextColor(getColor(R.color.fx_text_secondary))
                            if (!wasOnStartPage) {
                                renderFmhySnapshot(fmhyRepository.loadCachedSnapshot())
                                if (fmhyRepository.isCacheStale()) {
                                    refreshFmhyFromNetwork(silent = true)
                                }
                            }
                        } else {
                            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            val url = activeTab.url
                            binding.ivSecurityIcon.setImageResource(
                                when {
                                    url.startsWith("https://") -> R.drawable.ic_lock
                                    url.startsWith("moz-extension://") -> R.drawable.ic_puzzle_addons
                                    else -> R.drawable.ic_globe
                                }
                            )
                            binding.tvUrlDisplay.text = url.ifBlank { getString(R.string.url_bar_hint) }
                            binding.tvUrlDisplay.setTextColor(getColor(R.color.fx_text_primary))
                        }
                        wasOnStartPage = onStartPage

                        binding.btnBack.alpha = if (activeTab?.canGoBack == true) 1f else 0.30f
                        binding.btnForward.alpha = if (activeTab?.canGoForward == true) 1f else 0.30f
                        binding.btnReload.setImageResource(
                            if (activeTab?.isLoading == true) R.drawable.ic_close else R.drawable.ic_nav_reload
                        )
                        updateDesktopModeButton(engine.getEffectiveDesktopModeForActiveTab())
                        updateFullscreenButton()
                        updateBookmarkStar()
                    }
                }

                override fun onActiveTabLoadingChanged(progress: Int, isLoading: Boolean) {
                    runOnUiThread {
                        binding.btnReload.setImageResource(
                            if (isLoading) R.drawable.ic_close else R.drawable.ic_nav_reload
                        )
                        if (isLoading && progress in 1..99) {
                            binding.pageProgressBar.visibility = View.VISIBLE
                            binding.pageProgressBar.progress = progress
                        } else {
                            binding.pageProgressBar.visibility = View.GONE
                        }
                    }
                }

                override fun onActiveMediaStateChanged(state: BrowserEngine.MediaStateSnapshot) {
                    runOnUiThread {
                        videoRemoteModeController.onMediaStateUpdated(state)
                    }
                }

                override fun onPageLoadError(error: BrowserEngine.PageErrorInfo?) {
                    runOnUiThread {
                        if (error == null) {
                            currentErrorMirrors = emptyList()
                            binding.pageErrorOverlay.visibility = View.GONE
                        } else {
                            binding.tvErrorTitle.text = error.title
                            binding.tvErrorUrl.text = error.url
                            binding.tvErrorDetail.text = error.detail
                            currentErrorMirrors = fmhyRepository.findAlternateMirrorsForUrl(error.url)
                            val firstMirror = currentErrorMirrors.firstOrNull()
                            if (firstMirror != null) {
                                binding.btnErrorTryMirror.text = "Try ${firstMirror.name} ▸"
                                binding.btnErrorTryMirror.visibility = View.VISIBLE
                            } else {
                                binding.btnErrorTryMirror.visibility = View.GONE
                            }
                            binding.pageErrorOverlay.visibility = View.VISIBLE
                        }
                    }
                }

                override fun onFullScreenChanged(fullScreen: Boolean) {
                    runOnUiThread {
                        isFullScreenVideo = fullScreen
                        updateFullscreenButton()
                        applyImmersiveSystemUi()
                        if (fullScreen) {
                            engine.closeExtensionPopup()
                            mainHandler.removeCallbacks(autoHideChromeRunnable)
                            binding.topChromeContainer.visibility = View.GONE
                            binding.scrollRail.visibility = View.GONE
                            videoRemoteModeController.enterFullscreenMode(engine.getActiveMediaSnapshot())
                        } else {
                            videoRemoteModeController.exitFullscreenMode()
                            binding.topChromeContainer.visibility = View.VISIBLE
                            cursorController.setEnabled(true)
                        }
                    }
                }

                override fun onUBlockStateChanged(ready: Boolean, badgeText: String) {
                    runOnUiThread {
                        if (ready) {
                            binding.tvStartUblockStatus.text = "UBLOCK ACTIVE"
                            binding.tvStartUblockStatus.setTextColor(getColor(R.color.fx_success))
                        } else {
                            binding.tvStartUblockStatus.text = "UBLOCK LOADING"
                            binding.tvStartUblockStatus.setTextColor(getColor(R.color.fx_warning))
                        }
                        if (badgeText.isNotBlank()) {
                            binding.tvUblockBadge.text = badgeText
                            binding.tvUblockBadge.visibility = View.VISIBLE
                        } else {
                            binding.tvUblockBadge.visibility = View.GONE
                        }
                    }
                }

                override fun onExtensionsChanged(extensions: List<BrowserEngine.ExtensionInfo>) {
                    runOnUiThread {
                        if (extensionsDialog.isShowing) {
                            extensionsDialog.refresh()
                        }
                    }
                }

                override fun onExtensionPopupChanged(open: Boolean, title: String) {
                    runOnUiThread {
                        if (open) {
                            mainHandler.removeCallbacks(autoHideChromeRunnable)
                            binding.topChromeContainer.visibility = View.VISIBLE
                            binding.tvPopupTitle.text = title.ifBlank { "Extension" }
                            binding.extensionPopupContainer.visibility = View.VISIBLE
                        } else {
                            binding.extensionPopupContainer.visibility = View.GONE
                        }
                    }
                }

                override fun onHistoryRecorded(title: String, url: String) {
                    if (url.startsWith("http")) {
                        historyStore.record(title, url)
                        runOnUiThread { updateResumeLastPill() }
                    }
                }

                override fun onXpiInstallRequested(xpiUrl: String) {
                    runOnUiThread {
                        showConfirmXpiInstallDialog(xpiUrl)
                    }
                }

                override fun onElementPicked(
                    candidates: List<BrowserEngine.ElementPickCandidate>,
                    defaultIndex: Int,
                    linkUrl: String?,
                    linkLabel: String?,
                ) {
                    runOnUiThread {
                        elementBlockerDialog.show(candidates, defaultIndex, linkUrl, linkLabel)
                    }
                }

                override fun onUBlockFilterSaved(success: Boolean, filter: String, error: String) {
                    runOnUiThread {
                        Toast.makeText(
                            this@MainActivity,
                            if (success) "✓ Saved permanently to uBlock My filters"
                            else "Could not save to uBlock ($error)",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }

                override fun onStatusMessage(message: String) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )

        engine.initialize(
            desktopMode = settings.desktopMode,
            autoUnmuteMedia = settings.autoUnmuteMedia,
            blockUnrequestedPopups = settings.blockUnrequestedPopups,
            dohProvider = settings.dohProvider,
        )
    }

    private fun toggleFullScreenVideo() {
        if (activeTabInfo?.isStartPage != false) {
            Toast.makeText(this, "Open a streaming video page first", Toast.LENGTH_SHORT).show()
            return
        }
        if (isFullScreenVideo) {
            engine.exitFullScreen()
            isFullScreenVideo = false
            videoRemoteModeController.exitFullscreenMode()
            binding.topChromeContainer.visibility = View.VISIBLE
            cursorController.setEnabled(true)
            updateFullscreenButton()
        } else {
            engine.enterNativeVideoFullScreen()
        }
    }

    private fun toggleAudioMute() {
        val nextUnmuted = !settings.autoUnmuteMedia
        settings.autoUnmuteMedia = nextUnmuted
        engine.setAudioUnmuted(nextUnmuted)
        updateAudioMuteButton()
        Toast.makeText(
            this,
            if (nextUnmuted) "Audio Unmuted (Auto-Unmute ON)" else "Audio Muted",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun toggleGrabScrollMode() {
        if (activeTabInfo?.isStartPage != false && !cursorController.isGrabMode()) {
            Toast.makeText(this, "Open a website first to use Grab-Scroll", Toast.LENGTH_SHORT).show()
            return
        }
        val next = !cursorController.isGrabMode()
        cursorController.setGrabMode(next)
        binding.grabModeBanner.visibility = if (next) View.VISIBLE else View.GONE
        Toast.makeText(
            this,
            if (next) "Grab-Scroll ON • D-pad drags page/carousel, OK to exit" else "Grab-Scroll OFF",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun launchVoiceSearch() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a website or search query…")
        }
        runCatching { voiceSearchLauncher.launch(intent) }.onFailure {
            Toast.makeText(this, "Voice search unavailable on this device", Toast.LENGTH_SHORT).show()
            showUrlBarDialog()
        }
    }

    private fun updateDesktopModeButton(desktop: Boolean = settings.desktopMode) {
        if (desktop) {
            binding.ivDesktopMode.setImageResource(R.drawable.ic_desktop)
            binding.tvDesktopMode.text = "Desktop"
            binding.tvDesktopMode.setTextColor(getColor(R.color.fx_accent))
        } else {
            binding.ivDesktopMode.setImageResource(R.drawable.ic_mobile)
            binding.tvDesktopMode.text = "Mobile"
            binding.tvDesktopMode.setTextColor(getColor(R.color.fx_text_secondary))
        }
    }

    private fun updateFullscreenButton() {
        val onStartPage = activeTabInfo?.isStartPage != false
        binding.btnFullscreen.alpha = if (onStartPage) 0.30f else 1f
        binding.btnFullscreen.setImageResource(
            if (isFullScreenVideo) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen_enter
        )
    }

    private fun updateAudioMuteButton() {
        binding.btnAudioMute.setImageResource(
            if (settings.autoUnmuteMedia) R.drawable.ic_volume_on else R.drawable.ic_volume_off
        )
    }

    private fun updateBookmarkStar() {
        val url = activeTabInfo?.url.orEmpty()
        val bookmarked = url.startsWith("http") && fmhyRepository.isBookmarked(url)
        binding.btnBookmark.setImageResource(
            if (bookmarked) R.drawable.ic_star_filled else R.drawable.ic_star_outline
        )
    }

    private fun toggleCurrentPageBookmark() {
        val tab = activeTabInfo
        if (tab == null || tab.isStartPage || !tab.url.startsWith("http")) {
            showAddBookmarkDialog()
            return
        }
        val (added, snapshot) = fmhyRepository.toggleBookmarkByUrl(tab.title, tab.url)
        renderFmhySnapshot(snapshot)
        updateBookmarkStar()
        Toast.makeText(
            this,
            if (added) "★ Bookmarked ${tab.title}" else "Removed bookmark",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun showUrlBarDialog() {
        if (urlDialog?.isShowing == true) return
        engine.closeExtensionPopup()
        val b = DialogUrlBarBinding.inflate(LayoutInflater.from(this))
        val curUrl = activeTabInfo?.url.orEmpty()
        b.etUrlInput.setSelectAllOnFocus(true)
        if (curUrl.startsWith("http")) {
            b.etUrlInput.setText(curUrl)
        }

        val dlg = Dialog(this, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(b.root)
            setOnDismissListener {
                urlDialog = null
                cursorController.setEnabled(true)
            }
        }

        val submit = {
            val raw = b.etUrlInput.text?.toString().orEmpty()
            val resolved = UrlFormatter.resolveInputToUrl(raw, settings.searchEngine)
            if (resolved.isNotBlank()) {
                dlg.dismiss()
                engine.navigateActiveTab(resolved)
            }
        }

        fun renderSuggestions(query: String) {
            b.suggestionsContainer.removeAllViews()
            val snapshot = latestSnapshot ?: fmhyRepository.loadCachedSnapshot()
            val suggestions = AddressSuggestionEngine.suggest(
                rawQuery = query,
                favorites = snapshot.favorites,
                discover = snapshot.discover,
                recentUrls = historyStore.asTitleUrlPairs(),
                searchEngine = settings.searchEngine,
                maxResults = 4,
            )
            if (suggestions.isEmpty()) {
                b.suggestionsContainer.visibility = View.GONE
                return
            }
            b.suggestionsContainer.visibility = View.VISIBLE
            val inflater = LayoutInflater.from(this)
            for (item in suggestions) {
                val row = inflater.inflate(R.layout.item_address_suggestion, b.suggestionsContainer, false)
                val badge = row.findViewById<TextView>(R.id.tvSuggestionBadge)
                badge.text = item.badge
                badge.setTextColor(
                    getColor(
                        when (item.badge) {
                            "★" -> R.color.fx_warning
                            "MIRROR" -> R.color.fx_accent_magenta
                            "GO", "SEARCH" -> R.color.fx_success
                            else -> R.color.fx_accent
                        }
                    )
                )
                row.findViewById<TextView>(R.id.tvSuggestionTitle).text = item.title
                row.findViewById<TextView>(R.id.tvSuggestionSubtitle).text = item.subtitle
                row.setOnClickListener {
                    dlg.dismiss()
                    engine.navigateActiveTab(item.targetUrl)
                }
                b.suggestionsContainer.addView(row)
            }
        }

        b.etUrlInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                renderSuggestions(s?.toString().orEmpty())
            }
        })

        b.btnUrlVoice.setOnClickListener {
            dlg.dismiss()
            launchVoiceSearch()
        }
        b.btnUrlQrSend.setOnClickListener {
            dlg.dismiss()
            phoneSendDialog.show()
        }
        b.chipDotCom.setOnClickListener { b.etUrlInput.append(".com") }
        b.chipDotOrg.setOnClickListener { b.etUrlInput.append(".org") }
        b.chipDotNet.setOnClickListener { b.etUrlInput.append(".net") }
        b.chipClearUrl.setOnClickListener { b.etUrlInput.setText("") }
        b.btnUrlGo.setOnClickListener { submit() }
        b.btnUrlCancel.setOnClickListener { dlg.dismiss() }
        b.etUrlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }

        if (curUrl.startsWith("http")) {
            renderSuggestions(curUrl)
        }

        dlg.show()
        dlg.window?.let { win ->
            val dm = resources.displayMetrics
            win.setLayout((dm.widthPixels * 0.62f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            win.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            win.attributes = win.attributes.apply {
                y = (28 * dm.density).toInt()
            }
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        b.etUrlInput.requestFocus()
        b.etUrlInput.post { b.etUrlInput.selectAll() }
        urlDialog = dlg
    }

    private fun showAddBookmarkDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (18 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        val titleInput = EditText(this).apply {
            hint = "Site Name (e.g. SportsBite)"
            setSingleLine(true)
        }
        val urlInput = EditText(this).apply {
            hint = "Website URL (e.g. sportsbite.org)"
            setSingleLine(true)
        }
        container.addView(titleInput)
        container.addView(urlInput)

        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle("Add Bookmark / URL")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val rawUrl = urlInput.text?.toString().orEmpty().trim()
                val resolved = UrlFormatter.resolveInputToUrl(rawUrl, settings.searchEngine)
                if (resolved.startsWith("http")) {
                    val label = titleInput.text?.toString().orEmpty().trim()
                        .ifBlank { UrlFormatter.extractDisplayHost(resolved) }
                    renderFmhySnapshot(fmhyRepository.addCustomFavorite(label, resolved))
                    updateBookmarkStar()
                    Toast.makeText(this, "★ Bookmarked $label", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun updateResumeLastPill() {
        val latest = historyStore.latest()
        if (latest == null) {
            binding.btnResumeLast.visibility = View.GONE
            return
        }
        val cleanTitle = latest.title
            .substringBefore(" - Watch Live")
            .substringBefore(" | ")
            .trim()
            .ifBlank { UrlFormatter.extractDisplayHost(latest.url) }
        binding.btnResumeLast.text = "↺ Resume: $cleanTitle"
        binding.btnResumeLast.visibility = View.VISIBLE
    }

    private fun formatSleepTimerStatus(): Pair<String, Boolean> {
        if (sleepTimerDeadlineMs <= 0L) return "○ OFF" to false
        val remainingMs = sleepTimerDeadlineMs - System.currentTimeMillis()
        if (remainingMs <= 0L) {
            sleepTimerDeadlineMs = 0L
            sleepTimerMinutes = 0
            return "○ OFF" to false
        }
        val minsLeft = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
        return "● ${minsLeft}m left" to true
    }

    private fun cycleSleepTimer(delta: Int) {
        val options = SLEEP_TIMER_OPTIONS_MIN
        val currentIdx = options.indexOf(sleepTimerMinutes).takeIf { it >= 0 } ?: 0
        val nextMin = options[(currentIdx + delta + options.size) % options.size]
        mainHandler.removeCallbacks(sleepTimerRunnable)
        sleepTimerMinutes = nextMin
        if (nextMin <= 0) {
            sleepTimerDeadlineMs = 0L
            Toast.makeText(this, "Sleep timer OFF", Toast.LENGTH_SHORT).show()
        } else {
            val delayMs = nextMin * 60_000L
            sleepTimerDeadlineMs = System.currentTimeMillis() + delayMs
            mainHandler.postDelayed(sleepTimerRunnable, delayMs)
            Toast.makeText(this, "Sleep timer set for $nextMin minutes", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRenameBookmarkDialog(link: FmhyLink) {
        val b = DialogRenameBookmarkBinding.inflate(LayoutInflater.from(this))
        b.tvRenameBookmarkUrl.text = link.url
        b.etBookmarkName.setText(link.name)
        b.etBookmarkName.setSelectAllOnFocus(true)

        val activeCatName = when (categoryFilter) {
            CategoryFilter.ALL -> null
            CategoryFilter.LIVE_TV -> "Live TV"
            CategoryFilter.LIVE_SPORTS -> "Live Sports"
        }

        fun updateOrderControls() {
            val visibleFavs = fmhyRepository.loadFavorites().filter { fav ->
                activeCatName == null || fav.category.equals(activeCatName, ignoreCase = true)
            }
            val pos = visibleFavs.indexOfFirst { it.url.equals(link.url, ignoreCase = true) }
            val total = visibleFavs.size
            b.tvBookmarkPosition.text = if (pos >= 0) "ORDER  ·  #${pos + 1} OF $total" else "ORDER"
            val canUp = pos > 0
            val canDown = pos in 0 until (total - 1)
            b.btnBookmarkMoveUp.isEnabled = canUp
            b.btnBookmarkMoveUp.alpha = if (canUp) 1.0f else 0.35f
            b.btnBookmarkMoveDown.isEnabled = canDown
            b.btnBookmarkMoveDown.alpha = if (canDown) 1.0f else 0.35f
        }
        updateOrderControls()

        val dlg = Dialog(this, R.style.Theme_GeckoTVBrowser_Dialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(b.root)
            setOnDismissListener { cursorController.setEnabled(true) }
        }

        val submit = {
            val trimmed = b.etBookmarkName.text?.toString().orEmpty().trim()
            if (trimmed.isNotEmpty()) {
                renderFmhySnapshot(fmhyRepository.renameFavorite(link.url, trimmed))
                dlg.dismiss()
                Toast.makeText(this, "Renamed bookmark to $trimmed", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Bookmark name cannot be empty", Toast.LENGTH_SHORT).show()
            }
        }

        b.btnBookmarkMoveUp.setOnClickListener {
            renderFmhySnapshot(fmhyRepository.moveFavorite(link.url, delta = -1, categoryFilter = activeCatName))
            updateOrderControls()
        }
        b.btnBookmarkMoveDown.setOnClickListener {
            renderFmhySnapshot(fmhyRepository.moveFavorite(link.url, delta = 1, categoryFilter = activeCatName))
            updateOrderControls()
        }
        b.btnRenameClear.setOnClickListener {
            b.etBookmarkName.setText("")
            b.etBookmarkName.requestFocus()
        }
        b.btnRenameCancel.setOnClickListener { dlg.dismiss() }
        b.btnRenameSave.setOnClickListener { submit() }
        b.etBookmarkName.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO) {
                submit()
                true
            } else {
                false
            }
        }

        dlg.show()
        dlg.window?.let { win ->
            val dm = resources.displayMetrics
            win.setLayout((dm.widthPixels * 0.56f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            win.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            win.attributes = win.attributes.apply {
                y = (42 * dm.density).toInt()
            }
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
        b.etBookmarkName.requestFocus()
        b.etBookmarkName.post { b.etBookmarkName.selectAll() }
    }

    private fun showConfirmXpiInstallDialog(xpiUrl: String) {
        val fileName = xpiUrl.substringAfterLast('/').substringBefore('?').ifBlank { "Firefox Add-on" }
        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle("Install Firefox Add-on?")
            .setMessage("Install $fileName into Kaizoku?\n\n$xpiUrl")
            .setPositiveButton(R.string.btn_install) { _, _ ->
                engine.installAddonFromUrl(xpiUrl)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showExitDialog() {
        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(R.string.exit_title)
            .setMessage(R.string.exit_message)
            .setPositiveButton(R.string.exit_positive) { _, _ -> finishAffinity() }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    // --- Virtual Cursor Click, Long-Press & Scroll Routing ---

    private fun handleVirtualCursorClick(x: Float, y: Float) {
        val ix = x.toInt()
        val iy = y.toInt()

        // 1. Anchored Extension Popup (e.g. real uBlock Origin popup + Element Picker launcher)
        if (binding.extensionPopupContainer.visibility == View.VISIBLE) {
            if (isPointInView(binding.extensionPopupContainer, ix, iy)) {
                if (hitTestAndClick(binding.btnClosePopup, ix, iy)) return
                if (hitTestAndClick(binding.btnPopupOpenDashboard, ix, iy)) return
                if (isPointInView(binding.popupGeckoView, ix, iy)) {
                    cursorController.dispatchTapToView(binding.popupGeckoView, x, y)
                    return
                }
                return
            } else {
                engine.closeExtensionPopup()
                if (isPointInView(binding.btnUblock, ix, iy)) return
            }
        }

        // 2. Right-edge Scroll Rail
        if (binding.scrollRail.visibility == View.VISIBLE && isPointInView(binding.scrollRail, ix, iy)) {
            if (clickDeepestViewAt(binding.scrollRail, ix, iy)) return
        }

        // 3. Top Desktop Chrome (Tab Strip + Navigation Toolbar)
        if (binding.topChromeContainer.visibility == View.VISIBLE &&
            isPointInView(binding.topChromeContainer, ix, iy)
        ) {
            if (clickDeepestViewAt(binding.topChromeContainer, ix, iy)) {
                if (isFullScreenVideo || settings.autoHideTopBar) {
                    scheduleAutoHideChrome()
                }
                return
            }
        }

        // 4. Page Load Error Overlay (Reload / Try Mirror / Home)
        if (binding.pageErrorOverlay.visibility == View.VISIBLE) {
            if (clickDeepestViewAt(binding.pageErrorOverlay, ix, iy)) return
        }

        // 5. FMHY Starred Homepage (Bookmarks & Discover)
        if (binding.startPageContainer.visibility == View.VISIBLE) {
            if (clickDeepestViewAt(binding.startPageContainer, ix, iy)) return
        }

        // 6. Web Content (GeckoView)
        if (binding.geckoView.visibility == View.VISIBLE) {
            cursorController.dispatchTapToView(binding.geckoView, x, y)
        }
    }

    private fun handleVirtualCursorLongClick(x: Float, y: Float) {
        val ix = x.toInt()
        val iy = y.toInt()

        // 1. On FMHY Homepage: Long-pressing any link card toggles its Bookmark status (unchanged!)
        if (binding.startPageContainer.visibility == View.VISIBLE &&
            binding.extensionPopupContainer.visibility != View.VISIBLE
        ) {
            if (longClickDeepestViewAt(binding.startPageContainer, ix, iy)) return
        }

        // 2. On Webpages: Long-pressing any element opens the zero-overhead Element Blocker
        if (binding.geckoView.visibility == View.VISIBLE &&
            binding.extensionPopupContainer.visibility != View.VISIBLE &&
            isPointInView(binding.geckoView, ix, iy)
        ) {
            val loc = IntArray(2)
            binding.geckoView.getLocationOnScreen(loc)
            val w = binding.geckoView.width.coerceAtLeast(1)
            val h = binding.geckoView.height.coerceAtLeast(1)
            val normX = ((x - loc[0]) / w.toFloat()).coerceIn(0f, 1f)
            val normY = ((y - loc[1]) / h.toFloat()).coerceIn(0f, 1f)
            engine.inspectElementAtNormalizedPoint(normX, normY)
        }
    }

    private fun scrollActiveContent(
        direction: Int,
        x: Float? = null,
        y: Float? = null,
        amount: Float = 2.8f,
        isEdgeAutoScroll: Boolean = false,
    ) {
        if (binding.extensionPopupContainer.visibility == View.VISIBLE) {
            cursorController.dispatchScrollToView(binding.popupGeckoView, direction, x, y, amount)
            return
        }
        if (binding.startPageContainer.visibility == View.VISIBLE) {
            val stepDp = if (isEdgeAutoScroll) 48f else 140f
            val dy = (direction * stepDp * resources.displayMetrics.density).toInt()
            val curX = x ?: cursorController.currentPoint().first
            val targetRecycler = if (curX < binding.rootContainer.width * 0.5f) {
                binding.favoritesRecycler
            } else {
                binding.discoverRecycler
            }
            targetRecycler.scrollBy(0, dy)
            return
        }
        if (binding.geckoView.visibility == View.VISIBLE) {
            cursorController.dispatchScrollToView(binding.geckoView, direction, x, y, amount)
        }
    }

    private fun revealTopChrome(autoHide: Boolean) {
        mainHandler.removeCallbacks(autoHideChromeRunnable)
        binding.topChromeContainer.visibility = View.VISIBLE
        if (autoHide) {
            scheduleAutoHideChrome()
        }
    }

    private fun scheduleAutoHideChrome() {
        mainHandler.removeCallbacks(autoHideChromeRunnable)
        mainHandler.postDelayed(autoHideChromeRunnable, CHROME_AUTO_HIDE_MS)
    }

    private fun showScrollRail() {
        mainHandler.removeCallbacks(hideScrollRailRunnable)
        binding.scrollRail.animate().cancel()
        binding.scrollRail.visibility = View.VISIBLE
        binding.scrollRail.alpha = 1f
        scheduleScrollRailHide()
    }

    private fun scheduleScrollRailHide() {
        mainHandler.removeCallbacks(hideScrollRailRunnable)
        mainHandler.postDelayed(hideScrollRailRunnable, SCROLL_RAIL_HIDE_MS)
    }

    private fun isPointInView(view: View, screenX: Int, screenY: Int): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val loc = IntArray(2)
        view.getLocationOnScreen(loc)
        val rect = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
        return rect.contains(screenX, screenY)
    }

    private fun hitTestAndClick(view: View, screenX: Int, screenY: Int): Boolean {
        if (!isPointInView(view, screenX, screenY)) return false
        view.performClick()
        return true
    }

    private fun clickDeepestViewAt(root: View, screenX: Int, screenY: Int): Boolean {
        if (!isPointInView(root, screenX, screenY)) return false
        if (root is ViewGroup) {
            for (i in root.childCount - 1 downTo 0) {
                val child = root.getChildAt(i)
                if (clickDeepestViewAt(child, screenX, screenY)) return true
            }
        }
        if (root.isClickable && root.isEnabled) {
            root.performClick()
            return true
        }
        return false
    }

    private fun longClickDeepestViewAt(root: View, screenX: Int, screenY: Int): Boolean {
        if (!isPointInView(root, screenX, screenY)) return false
        if (root is ViewGroup) {
            for (i in root.childCount - 1 downTo 0) {
                val child = root.getChildAt(i)
                if (longClickDeepestViewAt(child, screenX, screenY)) return true
            }
        }
        if (root.isLongClickable && root.isEnabled) {
            return root.performLongClick()
        }
        return false
    }

    // --- Input Handling (TV Remote, Keyboard, Mouse) ---

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_BUTTON_PRESS &&
            event.actionButton == MotionEvent.BUTTON_SECONDARY
        ) {
            handleContextualBack()
            return true
        }
        if (event.action == MotionEvent.ACTION_HOVER_MOVE && cursorController.isEnabled()) {
            cursorController.moveToScreenPoint(event.x, event.y)
            return true
        }
        if (event.action == MotionEvent.ACTION_SCROLL) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vScroll != 0f) {
                scrollActiveContent(if (vScroll < 0f) 1 else -1, event.x, event.y)
                return true
            }
        }
        return super.onGenericMotionEvent(event)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val focused = currentFocus
        if (focused is EditText) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                focused.clearFocus()
                getSystemService(InputMethodManager::class.java)
                    ?.hideSoftInputFromWindow(focused.windowToken, 0)
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        if (settingsDialog.isShowing ||
            blockedElementsDialog.isShowing ||
            historyDialog.isShowing ||
            extensionsDialog.isShowing ||
            elementBlockerDialog.isShowing ||
            phoneSendDialog.isShowing ||
            pageToolsDialog.isShowing ||
            webPromptDialog.isShowing ||
            urlDialog?.isShowing == true
        ) {
            return super.dispatchKeyEvent(event)
        }

        // Hardware Media Keys (work in both Fullscreen Video & normal page view)
        when (event.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    val playing = engine.toggleActiveMediaPlayPause()
                    videoRemoteModeController.showOsdForExternalAction(
                        engine.getActiveMediaSnapshot().copy(isPlaying = playing),
                        if (playing) "PLAY" else "PAUSE",
                    )
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    engine.playActiveMedia()
                    videoRemoteModeController.showOsdForExternalAction(
                        engine.getActiveMediaSnapshot().copy(isPlaying = true),
                        "PLAY",
                    )
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    engine.pauseActiveMedia()
                    videoRemoteModeController.showOsdForExternalAction(
                        engine.getActiveMediaSnapshot().copy(isPlaying = false),
                        "PAUSE",
                    )
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_STOP -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    engine.stopActiveMedia()
                    videoRemoteModeController.showOsdForExternalAction(
                        engine.getActiveMediaSnapshot().copy(isPlaying = false),
                        "STOP",
                    )
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    engine.seekActiveMediaBy(-10.0)
                    videoRemoteModeController.showOsdForExternalAction(engine.getActiveMediaSnapshot(), "-10s")
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    engine.seekActiveMediaBy(10.0)
                    videoRemoteModeController.showOsdForExternalAction(engine.getActiveMediaSnapshot(), "+10s")
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (event.action == KeyEvent.ACTION_UP) engine.switchToAdjacentTab(-1)
                return true
            }
            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (event.action == KeyEvent.ACTION_UP) engine.switchToAdjacentTab(1)
                return true
            }
            KeyEvent.KEYCODE_TAB -> {
                if (event.isCtrlPressed && event.action == KeyEvent.ACTION_DOWN) {
                    engine.switchToAdjacentTab(if (event.isShiftPressed) -1 else 1)
                    return true
                }
            }
            KeyEvent.KEYCODE_SEARCH, KeyEvent.KEYCODE_VOICE_ASSIST -> {
                if (event.action == KeyEvent.ACTION_UP) launchVoiceSearch()
                return true
            }
            KeyEvent.KEYCODE_PROG_RED -> {
                if (event.action == KeyEvent.ACTION_UP) toggleFullScreenVideo()
                return true
            }
            KeyEvent.KEYCODE_PROG_GREEN -> {
                if (event.action == KeyEvent.ACTION_UP) toggleAudioMute()
                return true
            }
            KeyEvent.KEYCODE_PROG_YELLOW, KeyEvent.KEYCODE_BOOKMARK -> {
                if (event.action == KeyEvent.ACTION_UP) toggleCurrentPageBookmark()
                return true
            }
            KeyEvent.KEYCODE_PROG_BLUE -> {
                if (event.action == KeyEvent.ACTION_UP) toggleGrabScrollMode()
                return true
            }
            KeyEvent.KEYCODE_INFO, KeyEvent.KEYCODE_GUIDE -> {
                if (event.action == KeyEvent.ACTION_UP) pageToolsDialog.show()
                return true
            }
        }

        // Menu key toggles the Desktop Top Chrome bar cleanly anytime (especially useful during fullscreen video!)
        if (event.keyCode == KeyEvent.KEYCODE_MENU && event.action == KeyEvent.ACTION_UP) {
            if (binding.topChromeContainer.visibility == View.VISIBLE) {
                if (isFullScreenVideo || settings.autoHideTopBar) {
                    mainHandler.removeCallbacks(autoHideChromeRunnable)
                    binding.topChromeContainer.visibility = View.GONE
                } else {
                    engine.closeExtensionPopup()
                }
            } else {
                revealTopChrome(autoHide = isFullScreenVideo || settings.autoHideTopBar)
            }
            return true
        }

        // Page Up / Page Down scroll; Channel Up / Channel Down follow Settings (Scroll Page vs Switch Tabs)
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_PAGE_DOWN -> {
                    val (cx, cy) = cursorController.currentPoint()
                    scrollActiveContent(1, cx, cy, amount = 4.5f)
                    return true
                }
                KeyEvent.KEYCODE_PAGE_UP -> {
                    val (cx, cy) = cursorController.currentPoint()
                    scrollActiveContent(-1, cx, cy, amount = 4.5f)
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (settings.channelKeyAction == ChannelKeyAction.SWITCH_TABS) {
                        if (event.repeatCount == 0) engine.switchToAdjacentTab(-1)
                    } else {
                        val (cx, cy) = cursorController.currentPoint()
                        scrollActiveContent(1, cx, cy, amount = 4.5f)
                    }
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (settings.channelKeyAction == ChannelKeyAction.SWITCH_TABS) {
                        if (event.repeatCount == 0) engine.switchToAdjacentTab(1)
                    } else {
                        val (cx, cy) = cursorController.currentPoint()
                        scrollActiveContent(-1, cx, cy, amount = 4.5f)
                    }
                    return true
                }
            }
        }

        // Fullscreen Video Remote Mode intercepts D-pad OK (Play/Pause), Left/Right (Seek), Up/Down (Wake Cursor)
        if (videoRemoteModeController.handleKeyEvent(event)) {
            return true
        }

        if (cursorController.handleKeyEvent(event)) {
            return true
        }

        return super.dispatchKeyEvent(event)
    }

    private fun handleContextualBack() {
        if (urlDialog?.isShowing == true) {
            urlDialog?.dismiss()
            return
        }
        if (phoneSendDialog.isShowing) {
            phoneSendDialog.dismiss()
            return
        }
        if (pageToolsDialog.isShowing) {
            pageToolsDialog.dismiss()
            return
        }
        if (webPromptDialog.isShowing) {
            webPromptDialog.dismissActive()
            return
        }
        if (settingsDialog.isShowing) {
            settingsDialog.dismiss()
            return
        }
        if (blockedElementsDialog.isShowing) {
            blockedElementsDialog.dismiss()
            return
        }
        if (extensionsDialog.isShowing) {
            extensionsDialog.dismiss()
            return
        }
        if (elementBlockerDialog.isShowing) {
            elementBlockerDialog.dismiss()
            return
        }
        if (historyDialog.isShowing) {
            historyDialog.dismiss()
            return
        }
        if (cursorController.isGrabMode()) {
            cursorController.setGrabMode(false)
            binding.grabModeBanner.visibility = View.GONE
            Toast.makeText(this, "Grab-Scroll OFF", Toast.LENGTH_SHORT).show()
            return
        }
        if (engine.isExtensionPopupOpen) {
            engine.closeExtensionPopup()
            return
        }
        if (isFullScreenVideo) {
            if (videoRemoteModeController.consumeBackIfCursorWoken()) {
                if (binding.topChromeContainer.visibility == View.VISIBLE) {
                    binding.topChromeContainer.visibility = View.GONE
                }
                return
            }
            engine.exitFullScreen()
            isFullScreenVideo = false
            videoRemoteModeController.exitFullscreenMode()
            updateFullscreenButton()
            binding.topChromeContainer.visibility = View.VISIBLE
            cursorController.setEnabled(true)
            return
        }
        if (engine.goBack()) {
            return
        }
        val active = activeTabInfo
        if (active != null && engine.tabCount > 1) {
            engine.closeTab(active.id)
            return
        }
        if (active != null && !active.isStartPage) {
            engine.showStartPageInActiveTab()
            return
        }
        showExitDialog()
    }

    private fun applyImmersiveSystemUi() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onPause() {
        super.onPause()
        engine.pauseAllMedia()
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveSystemUi()
        if (::fmhyRepository.isInitialized && activeTabInfo?.isStartPage != false && fmhyRepository.isCacheStale()) {
            refreshFmhyFromNetwork(silent = true)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (::engine.isInitialized && TabMemoryPolicy.shouldSleepAllBackgroundTabs(level)) {
            engine.sleepAllBackgroundTabs()
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        urlDialog?.dismiss()
        phoneSendDialog.dismiss()
        pageToolsDialog.dismiss()
        historyDialog.dismiss()
        webPromptDialog.dismissActive()
        settingsDialog.dismiss()
        blockedElementsDialog.dismiss()
        extensionsDialog.dismiss()
        elementBlockerDialog.dismiss()
        videoRemoteModeController.destroy()
        cursorController.destroy()
        engine.release(clearDataOnExit = settings.clearDataOnExit)
        super.onDestroy()
    }

    companion object {
        private const val CHROME_AUTO_HIDE_MS = 4_500L
        private const val SCROLL_RAIL_HIDE_MS = 3_200L
        private val SLEEP_TIMER_OPTIONS_MIN = listOf(0, 30, 60, 90)
    }
}
