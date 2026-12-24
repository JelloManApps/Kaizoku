package com.jzy.tvbrowser.browser

import com.jzy.tvbrowser.data.SearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlFormatterTest {

    @Test
    fun resolvesBareDomainToHttps() {
        assertEquals(
            "https://sportsbite.org/channels",
            UrlFormatter.resolveInputToUrl("sportsbite.org/channels", SearchEngine.GOOGLE),
        )
    }

    @Test
    fun preservesExplicitScheme() {
        assertEquals(
            "http://192.168.1.10:8080/live",
            UrlFormatter.resolveInputToUrl("http://192.168.1.10:8080/live", SearchEngine.GOOGLE),
        )
    }

    @Test
    fun convertsMultiWordQueryToSearchUrl() {
        assertEquals(
            "https://duckduckgo.com/?q=nba+live+scores",
            UrlFormatter.resolveInputToUrl("nba live scores", SearchEngine.DUCKDUCKGO),
        )
    }

    @Test
    fun extractsCleanDisplayHost() {
        assertEquals("youtube.com", UrlFormatter.extractDisplayHost("https://www.youtube.com/watch?v=1"))
        assertEquals("Extension", UrlFormatter.extractDisplayHost("moz-extension://abc-123/dashboard.html"))
    }

    @Test
    fun resolvesAmoListingAndSlugToXpiUrl() {
        assertEquals(
            "https://addons.mozilla.org/firefox/downloads/latest/darkreader/latest.xpi",
            UrlFormatter.resolveAddonInstallUrl("https://addons.mozilla.org/en-US/firefox/addon/darkreader/"),
        )
        assertEquals(
            "https://addons.mozilla.org/firefox/downloads/latest/sponsorblock/latest.xpi",
            UrlFormatter.resolveAddonInstallUrl("sponsorblock"),
        )
    }

    @Test
    fun detectsXpiDownloadsByContentTypeOrExtension() {
        assertTrue(UrlFormatter.isXpiDownload("https://addons.mozilla.org/files/test.xpi?src=dp", null))
        assertTrue(UrlFormatter.isXpiDownload("https://example.com/download", "application/x-xpinstall"))
        assertFalse(UrlFormatter.isXpiDownload("https://example.com/video.mp4", "video/mp4"))
    }
}
