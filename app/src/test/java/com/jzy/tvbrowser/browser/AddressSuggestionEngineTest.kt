package com.jzy.tvbrowser.browser

import com.jzy.tvbrowser.data.FmhyLink
import com.jzy.tvbrowser.data.SearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressSuggestionEngineTest {

    private val favorites = listOf(
        FmhyLink(name = "SportsBite", url = "https://sportsbite.org/", category = "Live Sports", isFavorite = true),
    )

    private val discover = listOf(
        FmhyLink(
            name = "DaddyLive",
            url = "https://daddylive.dad/",
            category = "Live TV",
            mirrors = listOf(
                FmhyLink(name = "Mirror 2", url = "https://dlstreams.pk/", category = "Live TV"),
            ),
        ),
        FmhyLink(name = "NTV", url = "https://ntv.st/", category = "Live TV"),
    )

    private val recent = listOf(
        "Watch ESPN" to "https://espn.com/",
    )

    @Test
    fun ranksBookmarksFirstAndMatchesNestedMirrors() {
        val sportResults = AddressSuggestionEngine.suggest("sport", favorites, discover, recent, SearchEngine.GOOGLE)
        assertTrue(sportResults.isNotEmpty())
        assertEquals("★", sportResults.first().badge)
        assertEquals("https://sportsbite.org/", sportResults.first().targetUrl)

        val mirrorResults = AddressSuggestionEngine.suggest("dlstreams", favorites, discover, recent, SearchEngine.GOOGLE)
        assertTrue(mirrorResults.any { it.badge == "MIRROR" && it.targetUrl == "https://dlstreams.pk/" })
    }

    @Test
    fun fallsBackToDirectUrlOrSearchWhenNoLocalMatches() {
        val domainResults = AddressSuggestionEngine.suggest("example.org", favorites, discover, recent, SearchEngine.GOOGLE)
        assertEquals(1, domainResults.size)
        assertEquals("GO", domainResults.first().badge)
        assertEquals("https://example.org", domainResults.first().targetUrl)

        val searchResults = AddressSuggestionEngine.suggest("nba playoffs", favorites, discover, recent, SearchEngine.DUCKDUCKGO)
        assertEquals(1, searchResults.size)
        assertEquals("SEARCH", searchResults.first().badge)
        assertTrue(searchResults.first().targetUrl.contains("duckduckgo.com"))
    }
}
