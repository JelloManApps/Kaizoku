package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.browser.BrowserEngine
import com.jzy.tvbrowser.browser.UrlFormatter
import com.jzy.tvbrowser.data.FmhyLink
import com.jzy.tvbrowser.data.SitePrefs
import com.jzy.tvbrowser.databinding.DialogPageToolsBinding

/**
 * Compact Rainmeter Page Tools popover keeping the top bar minimal while giving 1-click access to:
 * Switch Mirror, Video Screen Fit, Per-Site Page Zoom, User-Agent, uBlock Undo, Grab-Scroll,
 * Recent History, Couch Sleep Timer, Phone Companion (QR & Backup), and Voice Search.
 */
class PageToolsDialogController(
    private val context: Context,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun getActiveSiteLabel(): String
        fun isOnWebPage(): Boolean
        fun getAlternateMirrors(): List<FmhyLink>
        fun onSwitchToNextMirror()
        fun getVideoFitMode(): BrowserEngine.VideoFitMode
        fun onCycleVideoFitMode(delta: Int): BrowserEngine.VideoFitMode
        fun getCurrentZoom(): Int
        fun onSetZoom(newZoomPercent: Int): Int
        fun isChromeUaEnabled(): Boolean
        fun onToggleChromeUa(): Boolean
        fun onOpenBlockedElements()
        fun isGrabScrollActive(): Boolean
        fun onToggleGrabScroll()
        fun getRecentHistoryCount(): Int
        fun onOpenRecentHistory()
        fun getSleepTimerLabel(): Pair<String, Boolean>
        fun onCycleSleepTimer(delta: Int)
        fun onOpenPhoneSend()
        fun onOpenVoiceSearch()
        fun onDismissed()
    }

    private var dialog: Dialog? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show() {
        if (isShowing) return
        val binding = DialogPageToolsBinding.inflate(LayoutInflater.from(context))

        val dlg = object : Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN &&
                    (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                ) {
                    val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                    when (currentFocus?.id) {
                        R.id.rowPageZoom, R.id.btnZoomOut, R.id.btnZoomIn -> {
                            stepZoom(delta, binding)
                            return true
                        }
                        R.id.rowVideoFit -> {
                            if (callbacks.isOnWebPage()) {
                                callbacks.onCycleVideoFitMode(delta)
                                refreshUi(binding)
                            }
                            return true
                        }
                        R.id.rowSleepTimer -> {
                            callbacks.onCycleSleepTimer(delta)
                            refreshUi(binding)
                            return true
                        }
                    }
                }
                return super.dispatchKeyEvent(event)
            }
        }

        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dlg.setContentView(binding.root)
        dlg.setOnDismissListener {
            dialog = null
            callbacks.onDismissed()
        }

        refreshUi(binding)

        binding.rowSwitchMirror.setOnClickListener {
            dlg.dismiss()
            callbacks.onSwitchToNextMirror()
        }

        binding.rowVideoFit.setOnClickListener {
            if (!callbacks.isOnWebPage()) return@setOnClickListener
            callbacks.onCycleVideoFitMode(1)
            refreshUi(binding)
        }

        binding.btnZoomOut.setOnClickListener { stepZoom(-1, binding) }
        binding.btnZoomIn.setOnClickListener { stepZoom(1, binding) }
        binding.rowPageZoom.setOnClickListener {
            val cur = callbacks.getCurrentZoom()
            val next = if (cur != SitePrefs.DEFAULT_ZOOM_PERCENT) {
                SitePrefs.DEFAULT_ZOOM_PERCENT
            } else {
                SitePrefs.stepZoom(cur, 1)
            }
            callbacks.onSetZoom(next)
            refreshUi(binding)
        }

        binding.rowUserAgent.setOnClickListener {
            if (!callbacks.isOnWebPage()) return@setOnClickListener
            callbacks.onToggleChromeUa()
            dlg.dismiss()
        }

        binding.rowSiteBlockedElements.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenBlockedElements()
        }

        binding.rowGrabScroll.setOnClickListener {
            dlg.dismiss()
            callbacks.onToggleGrabScroll()
        }
        binding.rowRecentHistory.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenRecentHistory()
        }
        binding.rowSleepTimer.setOnClickListener {
            callbacks.onCycleSleepTimer(1)
            refreshUi(binding)
        }
        binding.rowSendFromPhone.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenPhoneSend()
        }
        binding.rowVoiceSearch.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenVoiceSearch()
        }
        binding.btnClosePageTools.setOnClickListener { dlg.dismiss() }

        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.54f).toInt().coerceAtLeast((460 * dm.density).toInt()),
                (dm.heightPixels * 0.88f).toInt(),
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        if (binding.rowSwitchMirror.visibility == View.VISIBLE) {
            binding.rowSwitchMirror.requestFocus()
        } else {
            binding.rowVideoFit.requestFocus()
        }
        dialog = dlg
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private fun stepZoom(delta: Int, binding: DialogPageToolsBinding) {
        if (!callbacks.isOnWebPage()) return
        val next = SitePrefs.stepZoom(callbacks.getCurrentZoom(), delta)
        callbacks.onSetZoom(next)
        refreshUi(binding)
    }

    private fun refreshUi(b: DialogPageToolsBinding) {
        val onPage = callbacks.isOnWebPage()
        b.tvToolsSiteLabel.text = callbacks.getActiveSiteLabel()

        val mirrors = if (onPage) callbacks.getAlternateMirrors() else emptyList()
        if (mirrors.isNotEmpty()) {
            val next = mirrors.first()
            val host = UrlFormatter.extractDisplayHost(next.url).ifBlank { next.url }
            val extra = if (mirrors.size > 1) " (+${mirrors.size - 1} more)" else ""
            b.rowSwitchMirror.visibility = View.VISIBLE
            b.tvSwitchMirrorHint.text = "Next: ${next.name} · $host$extra"
        } else {
            b.rowSwitchMirror.visibility = View.GONE
        }

        val fit = callbacks.getVideoFitMode()
        b.rowVideoFit.alpha = if (onPage) 1.0f else 0.45f
        b.valVideoFit.text = "◄ ${fit.shortLabel} ►"
        b.valVideoFit.setTextColor(
            context.getColor(
                if (fit == BrowserEngine.VideoFitMode.NORMAL) R.color.fx_accent else R.color.fx_accent_magenta
            )
        )

        b.rowPageZoom.alpha = if (onPage) 1.0f else 0.45f
        b.tvZoomValue.text = "${callbacks.getCurrentZoom()}%"
        b.rowUserAgent.alpha = if (onPage) 1.0f else 0.45f
        val chromeUa = callbacks.isChromeUaEnabled()
        b.valUserAgent.text = if (chromeUa) "● Chrome" else "Firefox"
        b.valUserAgent.setTextColor(
            context.getColor(if (chromeUa) R.color.fx_accent_magenta else R.color.fx_accent)
        )
        val grabOn = callbacks.isGrabScrollActive()
        b.valGrabScroll.text = if (grabOn) "● ON" else "○ OFF"
        b.valGrabScroll.setTextColor(
            context.getColor(if (grabOn) R.color.fx_accent_magenta else R.color.fx_text_secondary)
        )

        val histCount = callbacks.getRecentHistoryCount()
        b.valRecentHistoryCount.text = if (histCount > 0) "$histCount saved ▸" else "Empty"

        val (sleepLabel, sleepActive) = callbacks.getSleepTimerLabel()
        b.valSleepTimer.text = sleepLabel
        b.valSleepTimer.setTextColor(
            context.getColor(if (sleepActive) R.color.fx_success else R.color.fx_text_secondary)
        )
    }
}
