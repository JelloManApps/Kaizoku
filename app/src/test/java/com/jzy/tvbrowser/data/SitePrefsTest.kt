package com.jzy.tvbrowser.data

import com.jzy.tvbrowser.browser.BrowserEngine
import com.jzy.tvbrowser.ui.VideoRemoteModeController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozilla.geckoview.WebRequestError

class SitePrefsTest {

    @Test
    fun zoomStepsClampAndStepCleanly() {
        assertEquals(75, SitePrefs.clampZoom(50))
        assertEquals(100, SitePrefs.clampZoom(100))
        assertEquals(125, SitePrefs.clampZoom(122))
        assertEquals(150, SitePrefs.clampZoom(200))

        assertEquals(115, SitePrefs.stepZoom(100, +1))
        assertEquals(90, SitePrefs.stepZoom(100, -1))
        assertEquals(75, SitePrefs.stepZoom(75, -1))
        assertEquals(150, SitePrefs.stepZoom(150, +1))
    }

    @Test
    fun videoOsdTimeFormattingHandlesMinutesAndHours() {
        assertEquals("0:00", VideoRemoteModeController.formatTime(0.0))
        assertEquals("1:05", VideoRemoteModeController.formatTime(65.0))
        assertEquals("1:02:09", VideoRemoteModeController.formatTime(3729.0))
    }

    @Test
    fun sitePrefsDefaultsAndChromeUaFlagWork() {
        val def = SitePrefs()
        assertFalse(def.chromeUa)
        assertEquals(100, def.zoomPercent)
        assertTrue(def.copy(chromeUa = true).chromeUa)
    }

    @Test
    fun loadErrorDescriptionsDistinguishSslAndHostErrors() {
        val ssl = BrowserEngine.describeLoadError(
            "https://badssl.example/",
            WebRequestError(WebRequestError.ERROR_SECURITY_BAD_CERT, WebRequestError.ERROR_CATEGORY_SECURITY),
        )
        assertTrue(ssl.isSslError)
        assertEquals("SSL CERTIFICATE ERROR", ssl.title)

        val host = BrowserEngine.describeLoadError(
            "https://offline.invalid/",
            WebRequestError(WebRequestError.ERROR_UNKNOWN_HOST, WebRequestError.ERROR_CATEGORY_NETWORK),
        )
        assertFalse(host.isSslError)
        assertEquals("SITE UNREACHABLE", host.title)
    }

    @Test
    fun dohProvidersAndCursorClickModesResolveCleanly() {
        assertEquals(DohProvider.SYSTEM, DohProvider.fromId(null))
        assertEquals(DohProvider.CLOUDFLARE, DohProvider.fromId("cloudflare"))
        assertTrue(DohProvider.ADGUARD.trrUri.startsWith("https://"))
        assertEquals(CursorClickMode.TOUCH_TAP, CursorClickMode.fromId("unknown"))
        assertEquals(CursorClickMode.MOUSE_CLICK, CursorClickMode.fromId("mouse"))
    }
}
