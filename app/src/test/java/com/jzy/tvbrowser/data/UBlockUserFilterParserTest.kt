package com.jzy.tvbrowser.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UBlockUserFilterParserTest {

    @Test
    fun parseSkipsCommentsAndExtractsCosmeticAndNetworkRules() {
        val raw = """
            ! Dec 23, 2026 https://sportsbite.org
            sportsbite.org##div.discord-modal
            www.thedaddy.to##.chat-banner
            ||ads.tracker.net/banner.js${'$'}script,domain=sportsbite.org|live.sportsbite.org
            ##.global-annoyance
            ! another comment
            example.com#@#.keep-me
        """.trimIndent()

        val rules = UBlockUserFilterParser.parse(raw)
        assertEquals(5, rules.size)

        assertEquals("sportsbite.org##div.discord-modal", rules[0].rawLine)
        assertEquals(listOf("sportsbite.org"), rules[0].domains)
        assertEquals("##div.discord-modal", rules[0].displayTarget)
        assertEquals("Element", rules[0].kindLabel)

        assertEquals(listOf("thedaddy.to"), rules[1].domains)
        assertEquals("Element", rules[1].kindLabel)

        assertTrue(rules[2].domains.contains("sportsbite.org"))
        assertTrue(rules[2].domains.contains("live.sportsbite.org"))
        assertEquals("Network", rules[2].kindLabel)

        assertTrue(rules[3].domains.isEmpty())
        assertEquals("Global rule", rules[3].domainSummary)

        assertEquals("Exception", rules[4].kindLabel)
    }

    @Test
    fun filterForSiteMatchesExactWwwAndSubdomains() {
        val raw = """
            sportsbite.org##div.discord-popup
            www.sportsbite.org##footer.promo
            thedaddy.li##.overlay
            ##.global-rule
        """.trimIndent()

        val all = UBlockUserFilterParser.parse(raw)
        val matched = UBlockUserFilterParser.filterForSite(all, "https://www.sportsbite.org/live/nba-tv")

        assertEquals(2, matched.size)
        assertEquals("sportsbite.org##div.discord-popup", matched[0].rawLine)
        assertEquals("www.sportsbite.org##footer.promo", matched[1].rawLine)

        val subMatched = UBlockUserFilterParser.filterForSite(all, "https://stream.sportsbite.org/ch1")
        assertEquals(2, subMatched.size)

        assertFalse(UBlockUserFilterParser.matchesSite(all[2], "https://sportsbite.org"))
        assertFalse(UBlockUserFilterParser.matchesSite(all[3], "https://sportsbite.org"))
    }
}
