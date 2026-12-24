package com.jzy.tvbrowser.browser

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabMemoryPolicyTest {

    private val gib = 1024L * 1024L * 1024L

    @Test
    fun lowRamOrTwoGigHisenseTvAllowsSingleLiveSession() {
        assertEquals(1, TabMemoryPolicy.maxLiveSessions(lowRamDevice = true, totalMemoryBytes = 2L * gib))
        assertEquals(1, TabMemoryPolicy.maxLiveSessions(lowRamDevice = false, totalMemoryBytes = 1L * gib))
        assertEquals(1, TabMemoryPolicy.maxLiveSessions(lowRamDevice = false, totalMemoryBytes = 2L * gib))
    }

    @Test
    fun threeGigTvAllowsTwoLiveSessions() {
        assertEquals(2, TabMemoryPolicy.maxLiveSessions(lowRamDevice = false, totalMemoryBytes = 3L * gib))
        assertEquals(2, TabMemoryPolicy.maxLiveSessions(lowRamDevice = false, totalMemoryBytes = 0L))
    }

    @Test
    fun higherRamTvAllowsFourLiveSessions() {
        assertEquals(4, TabMemoryPolicy.maxLiveSessions(lowRamDevice = false, totalMemoryBytes = 4L * gib))
    }

    @Test
    @Suppress("DEPRECATION")
    fun trimMemoryTriggersBackgroundSleepOnPressure() {
        assertFalse(TabMemoryPolicy.shouldSleepAllBackgroundTabs(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertTrue(TabMemoryPolicy.shouldSleepAllBackgroundTabs(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertTrue(TabMemoryPolicy.shouldSleepAllBackgroundTabs(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertTrue(TabMemoryPolicy.shouldSleepAllBackgroundTabs(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
    }
}
