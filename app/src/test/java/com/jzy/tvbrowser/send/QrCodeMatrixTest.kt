package com.jzy.tvbrowser.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeMatrixTest {

    @Test
    fun encodesStandardLanUrlIntoValidVersion2Matrix() {
        val url = "http://192.168.1.42:8765"
        val matrix = QrCodeMatrix.encode(url)
        // 24 UTF-8 bytes + 2 header bytes = 26 -> Version 2 (25x25)
        assertEquals(25, matrix.size)
        assertEquals(25 * 25, matrix.modules.size)

        // Verify top-left 7x7 finder outer ring and 3x3 center block
        for (i in 0..6) {
            assertTrue(matrix.get(i, 0))
            assertTrue(matrix.get(i, 6))
            assertTrue(matrix.get(0, i))
            assertTrue(matrix.get(6, i))
        }
        assertFalse(matrix.get(1, 1))
        assertTrue(matrix.get(3, 3))

        // Verify dark module at (8, size - 8)
        assertTrue(matrix.get(8, matrix.size - 8))
    }

    @Test
    fun encodesLongerUrlsUpToVersion6() {
        val url = "http://192.168.100.245:54321/kaizoku-send-endpoint?token=abcdef123456"
        val matrix = QrCodeMatrix.encode(url)
        assertTrue(matrix.size in setOf(29, 33, 37, 41))
        // Top-right finder center
        assertTrue(matrix.get(matrix.size - 4, 3))
        // Bottom-left finder center
        assertTrue(matrix.get(3, matrix.size - 4))
    }
}
