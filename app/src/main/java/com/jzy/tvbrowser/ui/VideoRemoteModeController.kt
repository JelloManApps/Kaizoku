package com.jzy.tvbrowser.ui

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.browser.BrowserEngine
import kotlin.math.roundToInt

/**
 * TV Bro-inspired Fullscreen Video Remote Mode with minimalist Rainmeter neon OSD.
 * Zero idle CPU: only schedules a 1-second progress refresh during the 2.8s window the OSD is visible.
 */
class VideoRemoteModeController(
    private val osdContainer: View,
    private val ivPlayPause: ImageView,
    private val tvTitle: TextView,
    private val tvTime: TextView,
    private val tvSeekDelta: TextView,
    private val progressBar: ProgressBar,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun getMediaSnapshot(): BrowserEngine.MediaStateSnapshot
        fun onTogglePlayPause(): Boolean
        fun onSeekBy(deltaSec: Double)
        fun onWakeCursorFromVideoMode()
        fun onHideCursorInVideoMode()
        fun isCursorVisible(): Boolean
    }

    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var cursorTemporarilyShown = false
    private var latestSnapshot = BrowserEngine.MediaStateSnapshot(
        hasMedia = false,
        isPlaying = true,
        positionSec = 0.0,
        durationSec = 0.0,
        title = "",
        isLive = true,
    )

    private val hideOsdRunnable = Runnable { hideOsdNow() }
    private val tickOsdRunnable = object : Runnable {
        override fun run() {
            if (osdContainer.visibility == View.VISIBLE) {
                renderSnapshot(callbacks.getMediaSnapshot(), seekDeltaLabel = null)
                handler.postDelayed(this, 1_000L)
            }
        }
    }

    val isActive: Boolean
        get() = active

    val isCursorOverridden: Boolean
        get() = active && !cursorTemporarilyShown

    fun enterFullscreenMode(snapshot: BrowserEngine.MediaStateSnapshot) {
        active = true
        cursorTemporarilyShown = false
        latestSnapshot = snapshot
        callbacks.onHideCursorInVideoMode()
        showOsd(snapshot, seekDeltaLabel = null)
    }

    fun exitFullscreenMode() {
        active = false
        cursorTemporarilyShown = false
        hideOsdNow()
    }

    fun onMediaStateUpdated(snapshot: BrowserEngine.MediaStateSnapshot) {
        latestSnapshot = snapshot
        if (osdContainer.visibility == View.VISIBLE) {
            renderSnapshot(snapshot, seekDeltaLabel = null)
        }
    }

    fun showOsdForExternalAction(snapshot: BrowserEngine.MediaStateSnapshot, deltaLabel: String? = null) {
        latestSnapshot = snapshot
        showOsd(snapshot, seekDeltaLabel = deltaLabel)
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!active || cursorTemporarilyShown) return false

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    val nowPlaying = callbacks.onTogglePlayPause()
                    val snap = callbacks.getMediaSnapshot().copy(isPlaying = nowPlaying)
                    showOsd(snap, seekDeltaLabel = if (nowPlaying) "PLAY" else "PAUSE")
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val step = if (event.repeatCount >= 4) 30.0 else 10.0
                    val delta = if (event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) step else -step
                    callbacks.onSeekBy(delta)
                    val label = if (delta > 0) "+${delta.roundToInt()}s" else "${delta.roundToInt()}s"
                    showOsd(callbacks.getMediaSnapshot(), seekDeltaLabel = label)
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    cursorTemporarilyShown = true
                    hideOsdNow()
                    callbacks.onWakeCursorFromVideoMode()
                }
                return true
            }
        }
        return false
    }

    /** Returns true if Back was consumed to re-hide the temporarily woken cursor. */
    fun consumeBackIfCursorWoken(): Boolean {
        if (active && cursorTemporarilyShown) {
            cursorTemporarilyShown = false
            callbacks.onHideCursorInVideoMode()
            showOsd(callbacks.getMediaSnapshot(), seekDeltaLabel = "VIDEO MODE")
            return true
        }
        return false
    }

    private fun showOsd(snapshot: BrowserEngine.MediaStateSnapshot, seekDeltaLabel: String?) {
        handler.removeCallbacks(hideOsdRunnable)
        handler.removeCallbacks(tickOsdRunnable)
        osdContainer.animate().cancel()
        osdContainer.visibility = View.VISIBLE
        osdContainer.alpha = 1f
        renderSnapshot(snapshot, seekDeltaLabel)
        handler.postDelayed(hideOsdRunnable, OSD_AUTO_HIDE_MS)
        if (!snapshot.isLive && snapshot.isPlaying) {
            handler.postDelayed(tickOsdRunnable, 1_000L)
        }
    }

    private fun renderSnapshot(snapshot: BrowserEngine.MediaStateSnapshot, seekDeltaLabel: String?) {
        ivPlayPause.setImageResource(if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        tvTitle.text = snapshot.title.ifBlank { "FULLSCREEN VIDEO" }

        if (snapshot.isLive || snapshot.durationSec <= 0.0) {
            tvTime.text = "● LIVE"
            progressBar.max = 100
            progressBar.progress = 100
        } else {
            val pos = formatTime(snapshot.positionSec)
            val dur = formatTime(snapshot.durationSec)
            tvTime.text = "$pos / $dur"
            progressBar.max = 1000
            progressBar.progress = ((snapshot.positionSec / snapshot.durationSec) * 1000.0)
                .roundToInt().coerceIn(0, 1000)
        }

        if (!seekDeltaLabel.isNullOrBlank()) {
            tvSeekDelta.text = seekDeltaLabel
            tvSeekDelta.visibility = View.VISIBLE
        } else {
            tvSeekDelta.visibility = View.GONE
        }
    }

    private fun hideOsdNow() {
        handler.removeCallbacks(hideOsdRunnable)
        handler.removeCallbacks(tickOsdRunnable)
        if (osdContainer.visibility == View.VISIBLE) {
            osdContainer.animate()
                .alpha(0f)
                .setDuration(180L)
                .withEndAction { osdContainer.visibility = View.GONE }
                .start()
        }
    }

    fun destroy() {
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        private const val OSD_AUTO_HIDE_MS = 2_800L

        fun formatTime(seconds: Double): String {
            val total = seconds.roundToInt().coerceAtLeast(0)
            val h = total / 3600
            val m = (total % 3600) / 60
            val s = total % 60
            return if (h > 0) {
                String.format("%d:%02d:%02d", h, m, s)
            } else {
                String.format("%d:%02d", m, s)
            }
        }
    }
}
