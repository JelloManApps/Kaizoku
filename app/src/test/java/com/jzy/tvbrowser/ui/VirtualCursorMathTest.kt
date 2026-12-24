package com.jzy.tvbrowser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualCursorMathTest {

    @Test
    fun tapStepScalesWithDensity() {
        assertEquals(16f, VirtualCursorController.computeTapStepPx(8, 2.0f), 0.01f)
        assertEquals(1f, VirtualCursorController.computeTapStepPx(0, 1.0f), 0.01f)
    }

    @Test
    fun glideSpeedAcceleratesSmoothlyFromBaseToMax() {
        val start = VirtualCursorController.computeGlideSpeedDpPerSec(0f, 160, 900)
        val mid = VirtualCursorController.computeGlideSpeedDpPerSec(0.375f, 160, 900)
        val end = VirtualCursorController.computeGlideSpeedDpPerSec(1.0f, 160, 900)
        assertEquals(160f, start, 0.01f)
        assertTrue(mid > start && mid < end)
        assertEquals(900f, end, 0.01f)
    }

    @Test
    fun edgeScrollTriggersOnlyAtAbsoluteTopOrBottomEdge() {
        val maxY = 1058f
        // Mid-screen and near-edge (40px away) must NOT trigger scrolling
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(40f, maxY, -1, true))
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(maxY - 40f, maxY, 1, true))
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(10f, maxY, -1, true))
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(maxY - 10f, maxY, 1, true))

        // Absolute top & bottom edges MUST trigger in matching direction only
        assertEquals(-1, VirtualCursorController.computeEdgeScrollDirection(0f, maxY, -1, true))
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(0f, maxY, 1, true))
        assertEquals(1, VirtualCursorController.computeEdgeScrollDirection(maxY, maxY, 1, true))
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(maxY, maxY, -1, true))

        // Disabled toggle suppresses all edge scrolling
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(0f, maxY, -1, false))
        assertEquals(0, VirtualCursorController.computeEdgeScrollDirection(maxY, maxY, 1, false))
    }
}
