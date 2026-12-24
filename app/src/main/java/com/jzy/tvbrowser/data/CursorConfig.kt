package com.jzy.tvbrowser.data

enum class CursorSize(val id: String, val label: String, val sizeDp: Int) {
    SMALL("small", "Small (18 dp)", 18),
    MEDIUM("medium", "Medium (22 dp)", 22),
    LARGE("large", "Large (28 dp)", 28);

    companion object {
        fun fromId(id: String?): CursorSize = entries.firstOrNull { it.id == id } ?: MEDIUM
    }
}

enum class CursorClickMode(val id: String, val label: String) {
    TOUCH_TAP("touch", "Touch Tap"),
    MOUSE_CLICK("mouse", "Mouse Click");

    companion object {
        fun fromId(id: String?): CursorClickMode = entries.firstOrNull { it.id == id } ?: TOUCH_TAP
    }
}

enum class CursorPreset(
    val id: String,
    val label: String,
    val tapStepDp: Int,
    val holdDelayMs: Int,
    val holdBaseSpeedDp: Int,
    val holdMaxSpeedDp: Int,
) {
    FINE_PRECISION("fine", "Fine Precision", 4, 240, 120, 620),
    BALANCED("balanced", "Balanced", 8, 180, 200, 920),
    FAST("fast", "Fast", 14, 140, 320, 1300),
    CUSTOM("custom", "Custom", 8, 180, 200, 920);
}

data class CursorConfig(
    val tapStepDp: Int = CursorPreset.BALANCED.tapStepDp,
    val holdDelayMs: Int = CursorPreset.BALANCED.holdDelayMs,
    val holdBaseSpeedDp: Int = CursorPreset.BALANCED.holdBaseSpeedDp,
    val holdMaxSpeedDp: Int = CursorPreset.BALANCED.holdMaxSpeedDp,
    val cursorSize: CursorSize = CursorSize.MEDIUM,
    val edgeAutoScroll: Boolean = true,
    val clickMode: CursorClickMode = CursorClickMode.TOUCH_TAP,
)
