package com.jzy.tvbrowser.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FmhyParserTest {

    @Test
    fun parsesOnlyStarredLiveTvAndLiveSportsAndNestsMirrorsUnderPrimarySite() {
        val html = """
            <html><body>
              <h2 id="live-tv">Live TV</h2>
              <ul>
                <li class="starred">⭐ <a href="https://ntv.st/">NTV</a> / <a href="https://ntvs.cx/">2</a> / <a href="https://ntvx.link/">mirrors</a> / <a href="https://discord.gg/abc">4</a></li>
                <li><a href="https://unstarred.example.org">Unstarred Site</a></li>
              </ul>
              <h2 id="live-sports">Live Sports</h2>
              <ul>
                <li><span class="starred">⭐</span> <a href="https://dlstreams.pk/">DaddyLive</a></li>
              </ul>
              <h2 id="other">Other</h2>
              <ul>
                <li class="starred">⭐ <a href="https://ignored.example.org">Ignored</a></li>
              </ul>
            </body></html>
        """.trimIndent()

        val parsed = FmhyLinkRepository.parseFmhyHtml(html)
        assertEquals(2, parsed.size)

        val ntv = parsed[0]
        assertEquals("NTV", ntv.name)
        assertEquals("Live TV", ntv.category)
        assertEquals(3, ntv.mirrors.size)
        assertEquals("Mirror 2", ntv.mirrors[0].name)
        assertEquals("https://ntvs.cx/", ntv.mirrors[0].url)
        assertEquals("Mirror 3", ntv.mirrors[1].name)
        assertEquals("Discord", ntv.mirrors[2].name)

        val daddy = parsed[1]
        assertEquals("DaddyLive", daddy.name)
        assertEquals("Live Sports", daddy.category)
        assertEquals(0, daddy.mirrors.size)
    }

    @Test
    fun parsesRealVitePressFmhyMarkupWithoutJsoup() {
        val html = """
            <h3 id="live-tv" tabindex="-1">Live TV <a class="header-anchor" href="#live-tv">&#8203;</a></h3>
            <ul>
              <li class="index"><span class="i-twemoji-globe"></span> <a href="https://tvcl.example/">TVCL</a></li>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://thedaddy.li/" target="_blank">DaddyLive TV</a></strong>, <a href="https://daddylive.pk/">2</a> - TV / <a href="https://t.me/abc"><span class="icon"></span></a></li>
            </ul>
            <h3 id="live-sports" tabindex="-1">Live Sports</h3>
            <div class="tip"><p>Tip text <a href="/privacy/">adblocker</a></p></div>
            <ul>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://tim-streams.com/">TimStreams</a></strong>, <a href="https://timstreams.co.rw/">2</a></li>
            </ul>
            <h3 id="next-section">Next</h3>
            <ul><li class="starred"><a href="https://other.example/">Other</a></li></ul>
        """.trimIndent()

        val parsed = FmhyLinkRepository.parseFmhyHtml(html)
        assertEquals(2, parsed.size)
        assertEquals("DaddyLive TV", parsed[0].name)
        assertEquals(2, parsed[0].mirrors.size)
        assertEquals("Mirror 2", parsed[0].mirrors[0].name)
        assertEquals("Telegram", parsed[0].mirrors[1].name)

        assertEquals("TimStreams", parsed[1].name)
        assertEquals("Live Sports", parsed[1].category)
        assertEquals(1, parsed[1].mirrors.size)
    }

    @Test
    fun ignoresParentLiveTvSportsHeadingAndExcludesReplaysAndIptvSubsections() {
        val html = """
            <h2 id="live-tv-sports" tabindex="-1">Live TV / Sports <a class="header-anchor" href="#live-tv-sports">&#8203;</a></h2>
            <h3 id="live-tv" tabindex="-1">Live TV <a class="header-anchor" href="#live-tv">&#8203;</a></h3>
            <ul>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://ntv.st/">NTV</a></strong></li>
              <li><a href="https://unstarred-tv.example/">Unstarred TV</a></li>
            </ul>
            <h3 id="live-sports" tabindex="-1">Live Sports <a class="header-anchor" href="#live-sports">&#8203;</a></h3>
            <ul>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://sportsbite.org/">SportsBite</a></strong></li>
              <li><a href="https://unstarred-sports.example/">Unstarred Sports</a></li>
            </ul>
            <h3 id="sports-replays" tabindex="-1">Sports Replays</h3>
            <ul>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://replays.example/">FullMatch</a></strong></li>
            </ul>
            <h3 id="iptv-tools" tabindex="-1">IPTV Tools</h3>
            <ul>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://iptv-tools.example/">IPTV Tool</a></strong></li>
            </ul>
            <h3 id="iptv-players" tabindex="-1">IPTV Players</h3>
            <ul>
              <li class="starred"><span class="i-twemoji-star starred"></span> <strong><a href="https://tivimate.example/">TiviMate</a></strong></li>
            </ul>
            <h2 id="download-sites">Download Sites</h2>
        """.trimIndent()

        val parsed = FmhyLinkRepository.parseFmhyHtml(html)
        assertEquals(2, parsed.size)
        assertEquals("NTV", parsed[0].name)
        assertEquals("Live TV", parsed[0].category)
        assertEquals("SportsBite", parsed[1].name)
        assertEquals("Live Sports", parsed[1].category)
    }

    @Test
    fun renamesOnlyMatchingBookmarkUrlAndPreservesOtherBookmarksOnSameDomain() {
        val mirror = FmhyLink("Mirror 2", "https://timstreams.co.rw/", "Live Sports", isFavorite = false)
        val initial = listOf(
            FmhyLink("TimStreams", "https://tim-streams.com/nba", "Live Sports", isFavorite = true, mirrors = listOf(mirror)),
            FmhyLink("TimStreams", "https://tim-streams.com/nfl", "Live Sports", isFavorite = true),
        )

        val renamed = FmhyLinkRepository.renameFavoriteInList(initial, "https://tim-streams.com/nba", "  TimStreams NBA  ")
        assertEquals("TimStreams NBA", renamed[0].name)
        assertEquals("Live Sports", renamed[0].category)
        assertEquals(1, renamed[0].mirrors.size)
        assertEquals("TimStreams", renamed[1].name)

        // Blank names are ignored safely
        val unchanged = FmhyLinkRepository.renameFavoriteInList(renamed, "https://tim-streams.com/nba", "   ")
        assertEquals("TimStreams NBA", unchanged[0].name)
    }

    @Test
    fun movesBookmarkUpAndDownRespectingBoundsAndCategoryFilter() {
        val list = listOf(
            FmhyLink("NTV", "https://ntv.st/", "Live TV", isFavorite = true),
            FmhyLink("TimStreams", "https://tim-streams.com/", "Live Sports", isFavorite = true),
            FmhyLink("SportsBite", "https://sportsbite.org/", "Live Sports", isFavorite = true),
        )

        val movedUp = FmhyLinkRepository.moveFavoriteInList(list, "https://sportsbite.org/", delta = -1)
        assertEquals(listOf("NTV", "SportsBite", "TimStreams"), movedUp.map { it.name })

        // Moving top item up is a safe no-op
        val atTop = FmhyLinkRepository.moveFavoriteInList(movedUp, "https://ntv.st/", delta = -1)
        assertEquals(listOf("NTV", "SportsBite", "TimStreams"), atTop.map { it.name })

        // Moving within a category filter skips other categories cleanly
        val catList = listOf(
            FmhyLink("TimStreams", "https://tim-streams.com/", "Live Sports", isFavorite = true),
            FmhyLink("NTV", "https://ntv.st/", "Live TV", isFavorite = true),
            FmhyLink("SportsBite", "https://sportsbite.org/", "Live Sports", isFavorite = true),
        )
        val sportsMovedUp = FmhyLinkRepository.moveFavoriteInList(
            catList,
            "https://sportsbite.org/",
            delta = -1,
            categoryFilter = "Live Sports",
        )
        assertEquals(listOf("SportsBite", "TimStreams", "NTV"), sportsMovedUp.map { it.name })
    }
}
