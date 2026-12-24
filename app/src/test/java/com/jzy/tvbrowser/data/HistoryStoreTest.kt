package com.jzy.tvbrowser.data

import com.jzy.tvbrowser.browser.BrowserEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class HistoryStoreTest {

    @Test
    fun addsNewestFirstDeduplicatesAndCapsAtMaxEntries() {
        var list = emptyList<HistoryEntry>()
        list = HistoryStore.addOrMoveToTop(list, "NTV", "https://ntv.st/", nowMs = 100L, maxEntries = 3)
        list = HistoryStore.addOrMoveToTop(list, "SportsBite", "https://sportsbite.org/", nowMs = 200L, maxEntries = 3)
        list = HistoryStore.addOrMoveToTop(list, "PPV", "https://ppv.st/", nowMs = 300L, maxEntries = 3)
        list = HistoryStore.addOrMoveToTop(list, "Aura", "https://aurasports.live/", nowMs = 400L, maxEntries = 3)

        assertEquals(3, list.size)
        assertEquals("https://aurasports.live/", list[0].url)
        assertEquals("https://ppv.st/", list[1].url)
        assertEquals("https://sportsbite.org/", list[2].url)

        // Revisiting an older URL moves it to the top without duplicating
        list = HistoryStore.addOrMoveToTop(list, "SportsBite HD", "https://sportsbite.org/", nowMs = 500L, maxEntries = 3)
        assertEquals(3, list.size)
        assertEquals("https://sportsbite.org/", list[0].url)
        assertEquals("SportsBite HD", list[0].title)

        // Identical top entry returns the same instance (no redundant disk write)
        val same = HistoryStore.addOrMoveToTop(list, "SportsBite HD", "https://sportsbite.org/", nowMs = 600L, maxEntries = 3)
        assertSame(list, same)
    }

    @Test
    fun ignoresNonHttpUrlsAndCyclesVideoFitModesCleanly() {
        val list = HistoryStore.addOrMoveToTop(emptyList(), "Extension", "moz-extension://abc/dashboard.html")
        assertEquals(0, list.size)

        assertEquals(BrowserEngine.VideoFitMode.FILL, BrowserEngine.VideoFitMode.NORMAL.step(1))
        assertEquals(BrowserEngine.VideoFitMode.ZOOM, BrowserEngine.VideoFitMode.FILL.step(1))
        assertEquals(BrowserEngine.VideoFitMode.NORMAL, BrowserEngine.VideoFitMode.ZOOM.step(1))
        assertEquals(BrowserEngine.VideoFitMode.ZOOM, BrowserEngine.VideoFitMode.NORMAL.step(-1))

        assertNull(KaizokuBackupCodec.parseBackupRoot("not json"))
        assertNull(KaizokuBackupCodec.parseBackupRoot(""))
    }
}
