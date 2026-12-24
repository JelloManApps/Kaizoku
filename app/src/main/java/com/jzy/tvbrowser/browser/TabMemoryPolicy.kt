package com.jzy.tvbrowser.browser

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context

/**
 * RAM-aware background tab memory policy inspired by TV Bro.
 * Prevents low-RAM Android TVs (like 2 GB Hisense 65A65K) from hitting Android's LMK
 * by keeping only a bounded number of GeckoSessions hot while sleeping older tabs in the strip.
 */
object TabMemoryPolicy {
    private const val GIB = 1024L * 1024L * 1024L

    /** Maximum total live GeckoSessions (including the active tab) for this device's RAM. */
    fun maxLiveSessions(context: Context): Int {
        val am = context.getSystemService(ActivityManager::class.java) ?: return maxLiveSessions(false, 0L)
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return maxLiveSessions(am.isLowRamDevice, info.totalMem)
    }

    fun maxLiveSessions(lowRamDevice: Boolean, totalMemoryBytes: Long): Int = when {
        // Hisense 65A65K reports 1.78 GB RAM with ro.config.low_ram=false; cap <=2.5 GiB at 1 live tab
        // so background streaming pages never compete with active playback or hit LMK.
        lowRamDevice || (totalMemoryBytes in 1L until (5L * GIB / 2L)) -> 1
        totalMemoryBytes == 0L || totalMemoryBytes < (7L * GIB / 2L) -> 2
        else -> 4
    }

    /** True when Android signals memory pressure and all non-active tabs should be slept immediately. */
    @Suppress("DEPRECATION")
    fun shouldSleepAllBackgroundTabs(trimLevel: Int): Boolean =
        trimLevel == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            trimLevel == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            trimLevel >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
}
