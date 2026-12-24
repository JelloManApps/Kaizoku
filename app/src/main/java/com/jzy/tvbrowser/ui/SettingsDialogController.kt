package com.jzy.tvbrowser.ui

import android.app.Dialog
import android.content.Context
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.Window
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.data.BrowserSettings
import com.jzy.tvbrowser.data.ChannelKeyAction
import com.jzy.tvbrowser.data.CursorClickMode
import com.jzy.tvbrowser.data.CursorPreset
import com.jzy.tvbrowser.data.CursorSize
import com.jzy.tvbrowser.data.DohProvider
import com.jzy.tvbrowser.data.SearchEngine
import com.jzy.tvbrowser.databinding.DialogSettingsBinding

class SettingsDialogController(
    private val context: Context,
    private val settings: BrowserSettings,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun onSettingsChanged(desktopModeChanged: Boolean)
        fun onClearDataNow()
        fun onManageBlockedElements()
        fun onDismissed()
    }

    private var dialog: Dialog? = null

    val isShowing: Boolean
        get() = dialog?.isShowing == true

    fun show() {
        if (isShowing) return
        val binding = DialogSettingsBinding.inflate(LayoutInflater.from(context))

        val dlg = object : Dialog(context, R.style.Theme_GeckoTVBrowser_Dialog) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN &&
                    (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                ) {
                    val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) 1 else -1
                    if (adjustFocusedRow(currentFocus?.id ?: -1, delta, binding)) {
                        return true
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

        refreshLabels(binding)

        binding.rowDesktopMode.setOnClickListener { toggleDesktopMode(binding) }
        binding.rowAutoHideBar.setOnClickListener { toggleAutoHideBar(binding) }
        binding.rowRightScrollbar.setOnClickListener { toggleRightScrollbar(binding) }
        binding.rowBlockPopups.setOnClickListener { toggleBlockPopups(binding) }
        binding.rowBlockWebRtcP2p.setOnClickListener { toggleBlockWebRtcP2p(binding) }
        binding.rowSearchEngine.setOnClickListener { cycleSearchEngine(1, binding) }
        binding.rowChannelKeyAction.setOnClickListener { cycleChannelKeyAction(1, binding) }
        binding.rowDohProvider.setOnClickListener { cycleDohProvider(1, binding) }

        binding.rowEdgeAutoScroll.setOnClickListener { toggleEdgeAutoScroll(binding) }
        binding.rowCursorPreset.setOnClickListener { cycleCursorPreset(1, binding) }
        binding.rowCursorTapStep.setOnClickListener { stepTapStep(1, wrap = true, binding) }
        binding.rowCursorHoldDelay.setOnClickListener { stepHoldDelay(1, wrap = true, binding) }
        binding.rowCursorBaseSpeed.setOnClickListener { stepBaseSpeed(1, wrap = true, binding) }
        binding.rowCursorMaxSpeed.setOnClickListener { stepMaxSpeed(1, wrap = true, binding) }
        binding.rowCursorSize.setOnClickListener { cycleCursorSize(1, binding) }
        binding.rowCursorClickMode.setOnClickListener { cycleCursorClickMode(1, binding) }

        binding.rowClearOnExit.setOnClickListener { toggleClearOnExit(binding) }
        binding.rowManageBlockedElements.setOnClickListener { callbacks.onManageBlockedElements() }
        binding.rowClearDataNow.setOnClickListener {
            callbacks.onClearDataNow()
            Toast.makeText(context, "Browser cache & cookies cleared", Toast.LENGTH_SHORT).show()
        }
        binding.btnCloseSettings.setOnClickListener { dlg.dismiss() }

        dlg.show()
        dlg.window?.let { win ->
            val dm = context.resources.displayMetrics
            win.setLayout(
                (dm.widthPixels * 0.68f).toInt(),
                (dm.heightPixels * 0.88f).toInt(),
            )
            win.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        }
        binding.rowDesktopMode.requestFocus()
        dialog = dlg
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private fun adjustFocusedRow(id: Int, delta: Int, b: DialogSettingsBinding): Boolean = when (id) {
        R.id.rowDesktopMode -> { toggleDesktopMode(b); true }
        R.id.rowAutoHideBar -> { toggleAutoHideBar(b); true }
        R.id.rowRightScrollbar -> { toggleRightScrollbar(b); true }
        R.id.rowBlockPopups -> { toggleBlockPopups(b); true }
        R.id.rowBlockWebRtcP2p -> { toggleBlockWebRtcP2p(b); true }
        R.id.rowSearchEngine -> { cycleSearchEngine(delta, b); true }
        R.id.rowChannelKeyAction -> { cycleChannelKeyAction(delta, b); true }
        R.id.rowDohProvider -> { cycleDohProvider(delta, b); true }
        R.id.rowEdgeAutoScroll -> { toggleEdgeAutoScroll(b); true }
        R.id.rowCursorPreset -> { cycleCursorPreset(delta, b); true }
        R.id.rowCursorTapStep -> { stepTapStep(delta, wrap = false, b); true }
        R.id.rowCursorHoldDelay -> { stepHoldDelay(delta, wrap = false, b); true }
        R.id.rowCursorBaseSpeed -> { stepBaseSpeed(delta, wrap = false, b); true }
        R.id.rowCursorMaxSpeed -> { stepMaxSpeed(delta, wrap = false, b); true }
        R.id.rowCursorSize -> { cycleCursorSize(delta, b); true }
        R.id.rowCursorClickMode -> { cycleCursorClickMode(delta, b); true }
        R.id.rowClearOnExit -> { toggleClearOnExit(b); true }
        else -> false
    }

    private fun toggleDesktopMode(b: DialogSettingsBinding) {
        settings.desktopMode = !settings.desktopMode
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = true)
    }

    private fun toggleAutoHideBar(b: DialogSettingsBinding) {
        settings.autoHideTopBar = !settings.autoHideTopBar
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun toggleRightScrollbar(b: DialogSettingsBinding) {
        settings.rightEdgeScrollbar = !settings.rightEdgeScrollbar
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun toggleEdgeAutoScroll(b: DialogSettingsBinding) {
        settings.edgeAutoScroll = !settings.edgeAutoScroll
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun toggleBlockPopups(b: DialogSettingsBinding) {
        settings.blockUnrequestedPopups = !settings.blockUnrequestedPopups
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun toggleBlockWebRtcP2p(b: DialogSettingsBinding) {
        settings.blockWebRtcP2p = !settings.blockWebRtcP2p
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
        Toast.makeText(
            context,
            if (settings.blockWebRtcP2p) "WebRTC P2P blocked (applies on next app restart)"
            else "WebRTC P2P allowed (applies on next app restart)",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun toggleClearOnExit(b: DialogSettingsBinding) {
        settings.clearDataOnExit = !settings.clearDataOnExit
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun cycleSearchEngine(delta: Int, b: DialogSettingsBinding) {
        val list = SearchEngine.entries
        val next = list[(list.indexOf(settings.searchEngine) + delta + list.size) % list.size]
        settings.searchEngine = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun cycleChannelKeyAction(delta: Int, b: DialogSettingsBinding) {
        val list = ChannelKeyAction.entries
        val next = list[(list.indexOf(settings.channelKeyAction) + delta + list.size) % list.size]
        settings.channelKeyAction = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun cycleDohProvider(delta: Int, b: DialogSettingsBinding) {
        val list = DohProvider.entries
        val next = list[(list.indexOf(settings.dohProvider) + delta + list.size) % list.size]
        settings.dohProvider = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun cycleCursorClickMode(delta: Int, b: DialogSettingsBinding) {
        val list = CursorClickMode.entries
        val next = list[(list.indexOf(settings.cursorClickMode) + delta + list.size) % list.size]
        settings.cursorClickMode = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun cycleCursorPreset(delta: Int, b: DialogSettingsBinding) {
        val presets = listOf(CursorPreset.FINE_PRECISION, CursorPreset.BALANCED, CursorPreset.FAST)
        val idx = presets.indexOf(settings.detectCursorPreset()).takeIf { it >= 0 } ?: 1
        settings.applyCursorPreset(presets[(idx + delta + presets.size) % presets.size])
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun stepTapStep(delta: Int, wrap: Boolean, b: DialogSettingsBinding) {
        val cur = settings.cursorTapStepDp
        val next = if (wrap && cur + delta > BrowserSettings.MAX_TAP_STEP_DP) {
            BrowserSettings.MIN_TAP_STEP_DP
        } else {
            (cur + delta).coerceIn(BrowserSettings.MIN_TAP_STEP_DP, BrowserSettings.MAX_TAP_STEP_DP)
        }
        settings.cursorTapStepDp = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun stepHoldDelay(delta: Int, wrap: Boolean, b: DialogSettingsBinding) {
        val step = 20
        val cur = settings.cursorHoldDelayMs
        val next = if (wrap && cur + delta * step > BrowserSettings.MAX_HOLD_DELAY_MS) {
            BrowserSettings.MIN_HOLD_DELAY_MS
        } else {
            (cur + delta * step).coerceIn(BrowserSettings.MIN_HOLD_DELAY_MS, BrowserSettings.MAX_HOLD_DELAY_MS)
        }
        settings.cursorHoldDelayMs = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun stepBaseSpeed(delta: Int, wrap: Boolean, b: DialogSettingsBinding) {
        val step = 20
        val cur = settings.cursorHoldBaseSpeedDp
        val next = if (wrap && cur + delta * step > BrowserSettings.MAX_HOLD_BASE_SPEED_DP) {
            BrowserSettings.MIN_HOLD_BASE_SPEED_DP
        } else {
            (cur + delta * step).coerceIn(
                BrowserSettings.MIN_HOLD_BASE_SPEED_DP,
                BrowserSettings.MAX_HOLD_BASE_SPEED_DP,
            )
        }
        settings.cursorHoldBaseSpeedDp = next
        if (settings.cursorHoldMaxSpeedDp < next) {
            settings.cursorHoldMaxSpeedDp = next
        }
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun stepMaxSpeed(delta: Int, wrap: Boolean, b: DialogSettingsBinding) {
        val step = 100
        val cur = settings.cursorHoldMaxSpeedDp
        val minAllowed = settings.cursorHoldBaseSpeedDp.coerceAtLeast(BrowserSettings.MIN_HOLD_MAX_SPEED_DP)
        val next = if (wrap && cur + delta * step > BrowserSettings.MAX_HOLD_MAX_SPEED_DP) {
            minAllowed
        } else {
            (cur + delta * step).coerceIn(minAllowed, BrowserSettings.MAX_HOLD_MAX_SPEED_DP)
        }
        settings.cursorHoldMaxSpeedDp = next
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun cycleCursorSize(delta: Int, b: DialogSettingsBinding) {
        val sizes = CursorSize.entries
        settings.cursorSize = sizes[(sizes.indexOf(settings.cursorSize) + delta + sizes.size) % sizes.size]
        refreshLabels(b)
        callbacks.onSettingsChanged(desktopModeChanged = false)
    }

    private fun applyToggle(view: TextView, enabled: Boolean) {
        view.text = if (enabled) "● ON" else "○ OFF"
        view.setTextColor(context.getColor(if (enabled) R.color.fx_success else R.color.fx_danger))
    }

    private fun refreshLabels(b: DialogSettingsBinding) {
        applyToggle(b.valDesktopMode, settings.desktopMode)
        applyToggle(b.valAutoHideBar, settings.autoHideTopBar)
        applyToggle(b.valRightScrollbar, settings.rightEdgeScrollbar)
        applyToggle(b.valBlockPopups, settings.blockUnrequestedPopups)
        applyToggle(b.valBlockWebRtcP2p, settings.blockWebRtcP2p)
        b.valSearchEngine.text = "◄  ${settings.searchEngine.label}  ►"
        b.valChannelKeyAction.text = "◄  ${settings.channelKeyAction.label}  ►"
        b.valDohProvider.text = "◄  ${settings.dohProvider.label}  ►"

        applyToggle(b.valEdgeAutoScroll, settings.edgeAutoScroll)
        b.valCursorPreset.text = "◄  ${settings.detectCursorPreset().label}  ►"
        b.valCursorTapStep.text = "◄  ${settings.cursorTapStepDp} dp  ►"
        b.valCursorHoldDelay.text = "◄  ${settings.cursorHoldDelayMs} ms  ►"
        b.valCursorBaseSpeed.text = "◄  ${settings.cursorHoldBaseSpeedDp} dp/s  ►"
        b.valCursorMaxSpeed.text = "◄  ${settings.cursorHoldMaxSpeedDp} dp/s  ►"
        b.valCursorSize.text = "◄  ${settings.cursorSize.label}  ►"
        b.valCursorClickMode.text = "◄  ${settings.cursorClickMode.label}  ►"

        applyToggle(b.valClearOnExit, settings.clearDataOnExit)
        b.valManageBlockedElements.text = "Manage ▸"
    }
}
