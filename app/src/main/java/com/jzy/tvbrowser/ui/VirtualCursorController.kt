package com.jzy.tvbrowser.ui

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.jzy.tvbrowser.R
import com.jzy.tvbrowser.data.CursorClickMode
import com.jzy.tvbrowser.data.CursorConfig
import kotlin.math.roundToInt

/**
 * Precision TV remote & keyboard virtual cursor.
 * Single-tap D-pad moves a fine precision step; holding glides with smooth acceleration.
 * Also supports PC mouse hover/click and dispatches native scroll wheel events at cursor (x, y).
 */
class VirtualCursorController(
    private val rootContainer: ViewGroup,
    private val cursorView: View,
    private val listener: Listener,
) {

    interface Listener {
        fun onCursorMoved(x: Float, y: Float)
        fun onCursorEdgeScroll(direction: Int, x: Float, y: Float)
        fun onCursorClick(x: Float, y: Float)
        fun onCursorLongClick(x: Float, y: Float)
        fun onCursorGrabDrag(dirX: Int, dirY: Int, x: Float, y: Float) {}
        fun onGrabModeExited() {}
    }

    private val density = rootContainer.resources.displayMetrics.density

    private val mainHandler = Handler(Looper.getMainLooper())
    private val choreographer = Choreographer.getInstance()

    private var config = CursorConfig()
    private var enabled = true
    private var grabMode = false
    private var cursorX = 0f
    private var cursorY = 0f
    private var initialized = false

    private var dirX = 0
    private var dirY = 0
    private var glideElapsedSec = 0f
    private var lastFrameNanos = 0L
    private var frameLoopActive = false
    private var lastScrollTimeMs = 0L
    private var lastHoverDispatchMs = 0L
    private var lastGrabDragMs = 0L
    private var centerPressed = false
    private var longPressTriggered = false

    private val longPressRunnable = Runnable {
        if (enabled && centerPressed) {
            longPressTriggered = true
            ensureCentered()
            showCursorNow()
            scheduleAutoHide()
            val half = cursorSizePx() * 0.5f
            listener.onCursorLongClick(cursorX + half, cursorY + half)
        }
    }

    private val hideRunnable = Runnable {
        if (enabled) {
            cursorView.animate().alpha(0f).setDuration(250).start()
        }
    }

    private val startGlideRunnable = Runnable {
        if (enabled && (dirX != 0 || dirY != 0)) {
            startFrameLoop()
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!enabled || (dirX == 0 && dirY == 0)) {
                frameLoopActive = false
                return
            }

            val dtSec = if (lastFrameNanos == 0L) {
                1f / 60f
            } else {
                ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.004f, 0.05f)
            }
            lastFrameNanos = frameTimeNanos
            glideElapsedSec += dtSec

            val speedDpPerSec = computeGlideSpeedDpPerSec(
                glideElapsedSec = glideElapsedSec,
                baseSpeedDp = config.holdBaseSpeedDp,
                maxSpeedDp = config.holdMaxSpeedDp,
            )
            val stepPx = speedDpPerSec * density * dtSec

            val maxX = (rootContainer.width - cursorSizePx()).coerceAtLeast(1).toFloat()
            val maxY = (rootContainer.height - cursorSizePx()).coerceAtLeast(1).toFloat()

            cursorX = (cursorX + dirX * stepPx).coerceIn(0f, maxX)
            cursorY = (cursorY + dirY * stepPx).coerceIn(0f, maxY)
            applyCursorCoordinates()

            val now = SystemClock.uptimeMillis()
            if (now - lastScrollTimeMs >= EDGE_SCROLL_INTERVAL_MS) {
                val scrollDir = computeEdgeScrollDirection(
                    cursorY = cursorY,
                    maxY = maxY,
                    dirY = dirY,
                    edgeAutoScrollEnabled = config.edgeAutoScroll,
                )
                if (scrollDir != 0) {
                    lastScrollTimeMs = now
                    val half = cursorSizePx() * 0.5f
                    listener.onCursorEdgeScroll(scrollDir, cursorX + half, cursorY + half)
                }
            }

            choreographer.postFrameCallback(this)
        }
    }

    fun updateConfig(newConfig: CursorConfig) {
        config = newConfig
        val targetPx = cursorSizePx()
        val lp = cursorView.layoutParams
        if (lp != null && (lp.width != targetPx || lp.height != targetPx)) {
            lp.width = targetPx
            lp.height = targetPx
            cursorView.layoutParams = lp
        }
    }

    fun setEnabled(enable: Boolean) {
        if (enabled == enable) {
            if (enable) {
                ensureCentered()
                showCursorNow()
                scheduleAutoHide()
            }
            return
        }
        enabled = enable
        stopMovement()
        mainHandler.removeCallbacks(hideRunnable)

        if (enable) {
            cursorView.visibility = View.VISIBLE
            cursorView.alpha = 1f
            ensureCentered()
            scheduleAutoHide()
        } else {
            cursorView.animate().cancel()
            cursorView.visibility = View.GONE
        }
    }

    fun isEnabled(): Boolean = enabled

    fun isGrabMode(): Boolean = grabMode

    fun setGrabMode(active: Boolean) {
        if (grabMode == active) return
        grabMode = active
        stopMovement()
        if (active) {
            setEnabled(true)
            mainHandler.removeCallbacks(hideRunnable)
            cursorView.setBackgroundResource(R.drawable.cursor_grab)
            showCursorNow()
        } else {
            cursorView.setBackgroundResource(R.drawable.cursor_pointer)
            if (enabled) scheduleAutoHide()
        }
    }

    fun currentPoint(): Pair<Float, Float> {
        ensureCentered()
        val half = cursorSizePx() * 0.5f
        return (cursorX + half) to (cursorY + half)
    }

    fun moveToScreenPoint(screenX: Float, screenY: Float) {
        if (!enabled) return
        val half = cursorSizePx() * 0.5f
        val maxX = (rootContainer.width - cursorSizePx()).coerceAtLeast(1).toFloat()
        val maxY = (rootContainer.height - cursorSizePx()).coerceAtLeast(1).toFloat()
        cursorX = (screenX - half).coerceIn(0f, maxX)
        cursorY = (screenY - half).coerceIn(0f, maxY)
        initialized = true
        showCursorNow()
        applyCursorCoordinates()
        scheduleAutoHide()
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (!enabled) return false

        if (grabMode) {
            return handleGrabModeKeyEvent(event)
        }

        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) {
                        ensureCentered()
                        showCursorNow()
                        when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> dirX = -1
                            KeyEvent.KEYCODE_DPAD_RIGHT -> dirX = 1
                            KeyEvent.KEYCODE_DPAD_UP -> dirY = -1
                            KeyEvent.KEYCODE_DPAD_DOWN -> dirY = 1
                        }
                        val maxY = (rootContainer.height - cursorSizePx()).coerceAtLeast(1).toFloat()
                        val wasAtEdgeDir = computeEdgeScrollDirection(
                            cursorY = cursorY,
                            maxY = maxY,
                            dirY = dirY,
                            edgeAutoScrollEnabled = config.edgeAutoScroll,
                        )
                        val stepPx = computeTapStepPx(config.tapStepDp, density)
                        nudge(dirX * stepPx, dirY * stepPx)

                        // If already pinned at the absolute top or bottom edge, a tap gently scrolls one slow step
                        if (wasAtEdgeDir != 0) {
                            val now = SystemClock.uptimeMillis()
                            if (now - lastScrollTimeMs >= EDGE_SCROLL_INTERVAL_MS) {
                                lastScrollTimeMs = now
                                val half = cursorSizePx() * 0.5f
                                listener.onCursorEdgeScroll(wasAtEdgeDir, cursorX + half, cursorY + half)
                            }
                        }

                        mainHandler.removeCallbacks(startGlideRunnable)
                        mainHandler.postDelayed(startGlideRunnable, config.holdDelayMs.toLong())
                    }
                    scheduleAutoHide()
                    return true
                } else if (event.action == KeyEvent.ACTION_UP) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DPAD_LEFT -> if (dirX < 0) dirX = 0
                        KeyEvent.KEYCODE_DPAD_RIGHT -> if (dirX > 0) dirX = 0
                        KeyEvent.KEYCODE_DPAD_UP -> if (dirY < 0) dirY = 0
                        KeyEvent.KEYCODE_DPAD_DOWN -> if (dirY > 0) dirY = 0
                    }
                    if (dirX == 0 && dirY == 0) {
                        stopMovement()
                    }
                    scheduleAutoHide()
                    return true
                }
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (event.repeatCount == 0) {
                        centerPressed = true
                        longPressTriggered = false
                        mainHandler.removeCallbacks(longPressRunnable)
                        mainHandler.postDelayed(longPressRunnable, LONG_PRESS_DURATION_MS)
                    } else if (event.isLongPress && centerPressed && !longPressTriggered) {
                        mainHandler.removeCallbacks(longPressRunnable)
                        longPressRunnable.run()
                    }
                    return true
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    mainHandler.removeCallbacks(longPressRunnable)
                    val wasLong = longPressTriggered
                    centerPressed = false
                    longPressTriggered = false
                    if (!wasLong) {
                        ensureCentered()
                        showCursorNow()
                        scheduleAutoHide()
                        val half = cursorSizePx() * 0.5f
                        listener.onCursorClick(cursorX + half, cursorY + half)
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun handleGrabModeKeyEvent(event: KeyEvent): Boolean {
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val now = SystemClock.uptimeMillis()
                    if (event.repeatCount == 0 || now - lastGrabDragMs >= GRAB_DRAG_INTERVAL_MS) {
                        lastGrabDragMs = now
                        val gx = when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_LEFT -> -1
                            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                            else -> 0
                        }
                        val gy = when (event.keyCode) {
                            KeyEvent.KEYCODE_DPAD_UP -> -1
                            KeyEvent.KEYCODE_DPAD_DOWN -> 1
                            else -> 0
                        }
                        val half = cursorSizePx() * 0.5f
                        listener.onCursorGrabDrag(gx, gy, cursorX + half, cursorY + half)
                    }
                }
                return true
            }

            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.action == KeyEvent.ACTION_UP) {
                    setGrabMode(false)
                    listener.onGrabModeExited()
                }
                return true
            }
        }
        return false
    }

    fun dispatchDragToView(
        targetView: View,
        screenX: Float,
        screenY: Float,
        dxPx: Float,
        dyPx: Float,
    ) {
        val location = IntArray(2)
        targetView.getLocationOnScreen(location)
        val maxW = (targetView.width - 2).coerceAtLeast(1).toFloat()
        val maxH = (targetView.height - 2).coerceAtLeast(1).toFloat()
        val startX = (screenX - location[0]).coerceIn(2f, maxW)
        val startY = (screenY - location[1]).coerceIn(2f, maxH)
        val endX = (startX + dxPx).coerceIn(2f, maxW)
        val endY = (startY + dyPx).coerceIn(2f, maxH)

        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, startX, startY, 0)
        targetView.dispatchTouchEvent(down)
        down.recycle()

        val steps = 6
        val totalDurationMs = 110L
        for (i in 1..steps) {
            val fraction = i.toFloat() / steps.toFloat()
            val curX = startX + (endX - startX) * fraction
            val curY = startY + (endY - startY) * fraction
            val delay = (totalDurationMs * i) / steps
            mainHandler.postDelayed({
                val now = SystemClock.uptimeMillis()
                val move = MotionEvent.obtain(downTime, now, MotionEvent.ACTION_MOVE, curX, curY, 0)
                targetView.dispatchTouchEvent(move)
                move.recycle()
                if (i == steps) {
                    val up = MotionEvent.obtain(downTime, now + 8L, MotionEvent.ACTION_UP, endX, endY, 0)
                    targetView.dispatchTouchEvent(up)
                    up.recycle()
                }
            }, delay)
        }
    }

    fun dispatchHoverToView(targetView: View, screenX: Float, screenY: Float, force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastHoverDispatchMs < HOVER_THROTTLE_MS) return
        lastHoverDispatchMs = now

        val location = IntArray(2)
        targetView.getLocationOnScreen(location)
        val localX = screenX - location[0]
        val localY = screenY - location[1]
        if (localX < 0f || localY < 0f || localX > targetView.width || localY > targetView.height) {
            return
        }

        val pp = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val pc = MotionEvent.PointerCoords().apply {
            x = localX
            y = localY
        }
        val hoverEvent = MotionEvent.obtain(
            now,
            now,
            MotionEvent.ACTION_HOVER_MOVE,
            1,
            arrayOf(pp),
            arrayOf(pc),
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
        targetView.dispatchGenericMotionEvent(hoverEvent)
        hoverEvent.recycle()
    }

    fun dispatchTapToView(targetView: View, screenX: Float, screenY: Float) {
        val location = IntArray(2)
        targetView.getLocationOnScreen(location)
        val localX = (screenX - location[0]).coerceIn(0f, targetView.width.toFloat())
        val localY = (screenY - location[1]).coerceIn(0f, targetView.height.toFloat())

        val downTime = SystemClock.uptimeMillis()
        if (config.clickMode == CursorClickMode.MOUSE_CLICK) {
            val pp = MotionEvent.PointerProperties().apply {
                id = 0
                toolType = MotionEvent.TOOL_TYPE_MOUSE
            }
            val pc = MotionEvent.PointerCoords().apply {
                x = localX
                y = localY
                pressure = 1.0f
            }
            val down = MotionEvent.obtain(
                downTime, downTime, MotionEvent.ACTION_DOWN,
                1, arrayOf(pp), arrayOf(pc),
                0, MotionEvent.BUTTON_PRIMARY, 1.0f, 1.0f, 0, 0,
                InputDevice.SOURCE_MOUSE, 0,
            )
            val up = MotionEvent.obtain(
                downTime, downTime + 45L, MotionEvent.ACTION_UP,
                1, arrayOf(pp), arrayOf(pc),
                0, 0, 1.0f, 1.0f, 0, 0,
                InputDevice.SOURCE_MOUSE, 0,
            )
            targetView.dispatchTouchEvent(down)
            targetView.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        } else {
            val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, localX, localY, 0)
            val up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, localX, localY, 0)
            targetView.dispatchTouchEvent(down)
            targetView.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        }
    }

    fun dispatchScrollToView(
        targetView: View,
        direction: Int,
        screenX: Float? = null,
        screenY: Float? = null,
        amount: Float = 2.8f,
    ) {
        val location = IntArray(2)
        targetView.getLocationOnScreen(location)
        val localX = if (screenX != null) {
            (screenX - location[0]).coerceIn(1f, (targetView.width - 1).coerceAtLeast(1).toFloat())
        } else {
            targetView.width * 0.5f
        }
        val localY = if (screenY != null) {
            (screenY - location[1]).coerceIn(1f, (targetView.height - 1).coerceAtLeast(1).toFloat())
        } else {
            targetView.height * 0.5f
        }

        val now = SystemClock.uptimeMillis()
        val pp = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val pc = MotionEvent.PointerCoords().apply {
            x = localX
            y = localY
            setAxisValue(MotionEvent.AXIS_VSCROLL, if (direction > 0) -amount else amount)
        }
        val scrollEvent = MotionEvent.obtain(
            now,
            now,
            MotionEvent.ACTION_SCROLL,
            1,
            arrayOf(pp),
            arrayOf(pc),
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_MOUSE,
            0,
        )
        targetView.dispatchGenericMotionEvent(scrollEvent)
        scrollEvent.recycle()
    }

    fun destroy() {
        stopMovement()
        mainHandler.removeCallbacksAndMessages(null)
    }

    private fun cursorSizePx(): Int =
        (config.cursorSize.sizeDp * density).roundToInt().coerceAtLeast(16)

    private fun ensureCentered() {
        if (initialized) return
        if (rootContainer.width > 0 && rootContainer.height > 0) {
            val size = cursorSizePx()
            cursorX = (rootContainer.width - size) * 0.5f
            cursorY = (rootContainer.height - size) * 0.5f
            initialized = true
            applyCursorCoordinates()
        } else {
            rootContainer.post {
                if (!initialized && rootContainer.width > 0 && rootContainer.height > 0) {
                    val size = cursorSizePx()
                    cursorX = (rootContainer.width - size) * 0.5f
                    cursorY = (rootContainer.height - size) * 0.5f
                    initialized = true
                    applyCursorCoordinates()
                }
            }
        }
    }

    private fun nudge(dx: Float, dy: Float) {
        val maxX = (rootContainer.width - cursorSizePx()).coerceAtLeast(1).toFloat()
        val maxY = (rootContainer.height - cursorSizePx()).coerceAtLeast(1).toFloat()
        cursorX = (cursorX + dx).coerceIn(0f, maxX)
        cursorY = (cursorY + dy).coerceIn(0f, maxY)
        applyCursorCoordinates()
    }

    private fun applyCursorCoordinates() {
        cursorView.translationX = cursorX
        cursorView.translationY = cursorY
        val half = cursorSizePx() * 0.5f
        listener.onCursorMoved(cursorX + half, cursorY + half)
    }

    private fun startFrameLoop() {
        if (frameLoopActive) return
        frameLoopActive = true
        glideElapsedSec = 0f
        lastFrameNanos = 0L
        choreographer.postFrameCallback(frameCallback)
    }

    private fun stopMovement() {
        mainHandler.removeCallbacks(startGlideRunnable)
        mainHandler.removeCallbacks(longPressRunnable)
        centerPressed = false
        longPressTriggered = false
        dirX = 0
        dirY = 0
        glideElapsedSec = 0f
        lastFrameNanos = 0L
        if (frameLoopActive) {
            choreographer.removeFrameCallback(frameCallback)
            frameLoopActive = false
        }
    }

    private fun showCursorNow() {
        cursorView.animate().cancel()
        cursorView.visibility = View.VISIBLE
        cursorView.alpha = 1f
    }

    private fun scheduleAutoHide() {
        mainHandler.removeCallbacks(hideRunnable)
        mainHandler.postDelayed(hideRunnable, AUTO_HIDE_DELAY_MS)
    }

    companion object {
        private const val AUTO_HIDE_DELAY_MS = 6_000L
        private const val ACCEL_RAMP_SECONDS = 0.75f
        private const val LONG_PRESS_DURATION_MS = 420L
        private const val EDGE_SCROLL_INTERVAL_MS = 220L
        private const val HOVER_THROTTLE_MS = 33L
        private const val GRAB_DRAG_INTERVAL_MS = 140L
        private const val MAX_EDGE_TOLERANCE_PX = 1.5f
        const val SLOW_EDGE_SCROLL_AMOUNT = 0.85f

        fun computeTapStepPx(tapStepDp: Int, density: Float): Float =
            (tapStepDp.coerceAtLeast(1) * density).coerceAtLeast(1f)

        /**
         * Returns -1 (scroll up), +1 (scroll down), or 0 (no scroll).
         * Triggers ONLY when edge auto-scroll is enabled AND the cursor has reached
         * the exact maximum top or bottom edge of the screen.
         */
        fun computeEdgeScrollDirection(
            cursorY: Float,
            maxY: Float,
            dirY: Int,
            edgeAutoScrollEnabled: Boolean,
        ): Int {
            if (!edgeAutoScrollEnabled || dirY == 0) return 0
            return when {
                dirY < 0 && cursorY <= MAX_EDGE_TOLERANCE_PX -> -1
                dirY > 0 && cursorY >= maxY - MAX_EDGE_TOLERANCE_PX -> 1
                else -> 0
            }
        }

        fun computeGlideSpeedDpPerSec(
            glideElapsedSec: Float,
            baseSpeedDp: Int,
            maxSpeedDp: Int,
        ): Float {
            val safeBase = baseSpeedDp.coerceAtLeast(20).toFloat()
            val safeMax = maxSpeedDp.coerceAtLeast(baseSpeedDp).toFloat()
            val t = (glideElapsedSec / ACCEL_RAMP_SECONDS).coerceIn(0f, 1f)
            val eased = t * t
            return safeBase + (safeMax - safeBase) * eased
        }
    }
}
