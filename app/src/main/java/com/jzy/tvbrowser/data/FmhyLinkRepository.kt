package com.jzy.tvbrowser.data

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.jzy.tvbrowser.browser.UrlFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

data class FmhyLink(
    val name: String,
    val url: String,
    val category: String = "Live TV",
    val isFavorite: Boolean = false,
    val mirrors: List<FmhyLink> = emptyList(),
)

/**
 * Lightweight, cached FMHY (Free Media Heck Yeah) starred Live TV & Live Sports scraper
 * unified with user Bookmarks/Favorites.
 * Groups all mirrors/secondary links cleanly inside their primary starred site entry.
 */
class FmhyLinkRepository(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var favoritesCache: List<FmhyLink>? = null
    private var discoverCache: List<FmhyLink>? = null
    private var lastUpdatedCache: Long? = null

    data class LinksSnapshot(
        val favorites: List<FmhyLink>,
        val discover: List<FmhyLink>,
        val lastUpdatedMs: Long,
        val fromCache: Boolean,
    )

    fun loadCachedSnapshot(): LinksSnapshot {
        val favorites = loadFavorites()
        val cachedDiscover = loadCachedDiscover()
            .filter { d -> favorites.none { f -> f.url.equals(d.url, ignoreCase = true) } }
        val lastUpdated = lastUpdatedCache ?: prefs.getLong(KEY_LAST_SCRAPED_MS, 0L).also { lastUpdatedCache = it }
        return LinksSnapshot(
            favorites = favorites,
            discover = cachedDiscover,
            lastUpdatedMs = lastUpdated,
            fromCache = true,
        )
    }

    /** Finds alternate mirrors for a given URL from cached FMHY entries & bookmarks (0 disk I/O). */
    fun findAlternateMirrorsForUrl(url: String): List<FmhyLink> {
        val targetHost = UrlFormatter.extractDisplayHost(url).lowercase().removePrefix("www.")
        if (targetHost.isEmpty()) return emptyList()
        val all = loadFavorites() + loadCachedDiscover()
        for (site in all) {
            val family = listOf(site) + site.mirrors
            val matches = family.any {
                UrlFormatter.extractDisplayHost(it.url).lowercase().removePrefix("www.") == targetHost
            }
            if (matches) {
                return family.filter {
                    val h = UrlFormatter.extractDisplayHost(it.url).lowercase().removePrefix("www.")
                    h != targetHost && !h.contains("discord.") && h != "t.me" && !h.contains("telegram.")
                }
            }
        }
        return emptyList()
    }

    fun isCacheStale(maxAgeMs: Long = CACHE_TTL_MS): Boolean {
        val schemaVersion = prefs.getInt(KEY_CACHE_SCHEMA_VERSION, 0)
        if (schemaVersion < CURRENT_CACHE_SCHEMA_VERSION) return true
        val lastUpdated = prefs.getLong(KEY_LAST_SCRAPED_MS, 0L)
        if (lastUpdated <= 0L) return true
        return (System.currentTimeMillis() - lastUpdated) > maxAgeMs
    }

    suspend fun refreshFromNetwork(): LinksSnapshot {
        val scraped = withContext(Dispatchers.IO) {
            withTimeoutOrNull(SCRAPE_TIMEOUT_MS) {
                scrapeFmhyVideoPage()
            }
        }

        var favorites = loadFavorites()
        return if (!scraped.isNullOrEmpty()) {
            // Reconcile category & mirrors for any previously bookmarked FMHY site (e.g. Live Sports sites tagged Live TV in v2 cache)
            val scrapedByUrl = scraped.associateBy { it.url.lowercase() }
            var favoritesUpdated = false
            val syncedFavorites = favorites.map { fav ->
                val match = scrapedByUrl[fav.url.lowercase()]
                if (match != null && (fav.category == "Live TV" || fav.category == "Live Sports") &&
                    (fav.category != match.category || fav.mirrors != match.mirrors)
                ) {
                    favoritesUpdated = true
                    fav.copy(category = match.category, mirrors = match.mirrors)
                } else {
                    fav
                }
            }
            if (favoritesUpdated) {
                favorites = syncedFavorites
                saveFavorites(favorites)
            }
            val now = System.currentTimeMillis()
            saveCachedDiscover(scraped, now)
            val discover = scraped.filter { d -> favorites.none { f -> f.url.equals(d.url, ignoreCase = true) } }
            LinksSnapshot(
                favorites = favorites,
                discover = discover,
                lastUpdatedMs = now,
                fromCache = false,
            )
        } else {
            loadCachedSnapshot()
        }
    }

    fun isBookmarked(url: String): Boolean {
        val normalized = normalizeUrl(url)
        return loadFavorites().any { it.url.equals(normalized, ignoreCase = true) }
    }

    /** Toggles bookmark status and returns (added, updatedSnapshot). */
    fun toggleFavorite(link: FmhyLink): Pair<Boolean, LinksSnapshot> {
        val normalized = normalizeUrl(link.url)
        val favorites = loadFavorites().toMutableList()
        val exists = favorites.any { it.url.equals(normalized, ignoreCase = true) }
        val added: Boolean
        if (exists) {
            favorites.removeAll { it.url.equals(normalized, ignoreCase = true) }
            added = false
        } else {
            favorites.add(0, link.copy(url = normalized, isFavorite = true))
            added = true
        }
        saveFavorites(favorites)
        return added to loadCachedSnapshot()
    }

    fun toggleBookmarkByUrl(name: String, rawUrl: String, category: String = "Bookmark"): Pair<Boolean, LinksSnapshot> {
        val normalized = normalizeUrl(rawUrl)
        val cleanName = name.trim().ifEmpty { normalized }
        return toggleFavorite(FmhyLink(cleanName, normalized, category, isFavorite = true))
    }

    fun addCustomFavorite(name: String, rawUrl: String): LinksSnapshot {
        val normalizedUrl = normalizeUrl(rawUrl)
        val cleanName = name.trim().ifEmpty { normalizedUrl }
        val favorites = loadFavorites().toMutableList()
        favorites.removeAll { it.url.equals(normalizedUrl, ignoreCase = true) }
        favorites.add(0, FmhyLink(cleanName, normalizedUrl, "Custom", isFavorite = true))
        saveFavorites(favorites)
        return loadCachedSnapshot()
    }

    fun renameFavorite(rawUrl: String, newName: String): LinksSnapshot {
        val updated = renameFavoriteInList(loadFavorites(), rawUrl, newName)
        saveFavorites(updated)
        return loadCachedSnapshot()
    }

    fun moveFavorite(rawUrl: String, delta: Int, categoryFilter: String? = null): LinksSnapshot {
        val updated = moveFavoriteInList(loadFavorites(), rawUrl, delta, categoryFilter)
        saveFavorites(updated)
        return loadCachedSnapshot()
    }

    fun exportFavoritesJsonArray(): JSONArray {
        val array = JSONArray()
        loadFavorites().forEach { array.put(encodeItem(it)) }
        return array
    }

    fun importFavoritesJsonArray(array: JSONArray): Int {
        val decoded = decodeList(array.toString(), isFavoriteDefault = true)
        saveFavorites(decoded)
        return decoded.size
    }

    fun resetFavorites(): LinksSnapshot {
        saveFavorites(emptyList())
        return loadCachedSnapshot()
    }

    fun loadFavorites(): List<FmhyLink> {
        favoritesCache?.let { return it }
        return decodeList(prefs.getString(KEY_FAVORITES, "[]") ?: "[]", isFavoriteDefault = true)
            .also { favoritesCache = it }
    }

    private fun saveFavorites(list: List<FmhyLink>) {
        favoritesCache = list.toList()
        prefs.edit { putString(KEY_FAVORITES, encodeList(list)) }
    }

    private fun loadCachedDiscover(): List<FmhyLink> {
        discoverCache?.let { return it }
        if (prefs.getInt(KEY_CACHE_SCHEMA_VERSION, 0) < CURRENT_CACHE_SCHEMA_VERSION) {
            return emptyList()
        }
        return decodeList(prefs.getString(KEY_CACHED_DISCOVER, "[]") ?: "[]", isFavoriteDefault = false)
            .also { discoverCache = it }
    }

    private fun saveCachedDiscover(list: List<FmhyLink>, timestampMs: Long) {
        discoverCache = list.toList()
        lastUpdatedCache = timestampMs
        prefs.edit {
            putString(KEY_CACHED_DISCOVER, encodeList(list))
            putLong(KEY_LAST_SCRAPED_MS, timestampMs)
            putInt(KEY_CACHE_SCHEMA_VERSION, CURRENT_CACHE_SCHEMA_VERSION)
        }
    }

    private fun scrapeFmhyVideoPage(): List<FmhyLink>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(FMHY_VIDEO_URL).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", SCRAPER_UA)
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
            }
            if (conn.responseCode !in 200..299) return null
            val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseFmhyHtml(html, FMHY_VIDEO_URL)
        } catch (e: Exception) {
            Log.e(TAG, "Failed scraping FMHY video page", e)
            null
        } finally {
            conn?.disconnect()
        }
    }

    companion object {
        private const val TAG = "FmhyLinkRepository"
        private const val PREFS_NAME = "gecko_tv_fmhy_prefs"
        private const val KEY_FAVORITES = "bookmarked_links"
        private const val KEY_CACHED_DISCOVER = "cached_fmhy_discover_links"
        private const val KEY_LAST_SCRAPED_MS = "last_scraped_ms"
        private const val KEY_CACHE_SCHEMA_VERSION = "cache_schema_version"
        private const val CURRENT_CACHE_SCHEMA_VERSION = 3
        private const val CACHE_TTL_MS = 15 * 60 * 1000L
        private const val SCRAPE_TIMEOUT_MS = 12_000L
        private const val FMHY_VIDEO_URL = "https://fmhy.net/video"
        private const val SCRAPER_UA =
            "Mozilla/5.0 (X11; Linux x86_64; rv:132.0) Gecko/20100101 Firefox/132.0"

        private val STAR_PREFIX_REGEX = Regex("^[⭐\u2B50\u2060🌟★?]+")
        private val STAR_ANY_REGEX = Regex("[⭐\u2B50\u2060🌟★?]+")
        private val DIGITS_ONLY_REGEX = Regex("\\d+")
        private val HEADING_REGEX = Regex("<h([1-6])\\b([^>]*)>(.*?)</h\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val LI_REGEX = Regex("<li\\b([^>]*)>(.*?)</li>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ANCHOR_REGEX = Regex("<a\\b([^>]*)>(.*?)</a>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val HREF_REGEX = Regex("href\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
        private val STARRED_ATTR_REGEX = Regex("class\\s*=\\s*[\"'][^\"']*\\bstarred\\b[^\"']*[\"']", RegexOption.IGNORE_CASE)
        private val TAG_STRIP_REGEX = Regex("<[^>]+>")

        fun normalizeUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim()
            return if (trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "https://$trimmed"
            }
        }

        fun renameFavoriteInList(
            favorites: List<FmhyLink>,
            rawUrl: String,
            newName: String,
        ): List<FmhyLink> {
            val trimmedName = newName.trim()
            if (trimmedName.isEmpty()) return favorites
            val normalizedUrl = normalizeUrl(rawUrl)
            return favorites.map { item ->
                if (item.url.equals(normalizedUrl, ignoreCase = true)) {
                    item.copy(name = trimmedName)
                } else {
                    item
                }
            }
        }

        fun moveFavoriteInList(
            favorites: List<FmhyLink>,
            rawUrl: String,
            delta: Int,
            categoryFilter: String? = null,
        ): List<FmhyLink> {
            if (delta == 0 || favorites.size <= 1) return favorites
            val normalizedUrl = normalizeUrl(rawUrl)
            val idx = favorites.indexOfFirst { it.url.equals(normalizedUrl, ignoreCase = true) }
            if (idx < 0) return favorites

            val step = if (delta < 0) -1 else 1
            var targetIdx = idx + step
            while (targetIdx in favorites.indices) {
                if (categoryFilter == null || favorites[targetIdx].category.equals(categoryFilter, ignoreCase = true)) {
                    val mutable = favorites.toMutableList()
                    val moved = mutable.removeAt(idx)
                    mutable.add(targetIdx, moved)
                    return mutable
                }
                targetIdx += step
            }
            return favorites
        }

        private fun decodeHtmlEntities(raw: String): String = raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("\u200B", "")

        private fun stripTags(htmlFragment: String): String =
            decodeHtmlEntities(TAG_STRIP_REGEX.replace(htmlFragment, " "))
                .replace(Regex("\\s+"), " ")
                .trim()

        private fun resolveHref(baseUri: String, rawHref: String): String {
            val cleaned = decodeHtmlEntities(rawHref).trim()
            if (cleaned.isEmpty() || cleaned.startsWith("#")) return ""
            if (cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true)) {
                return cleaned
            }
            return runCatching { URI(baseUri).resolve(cleaned).toString() }.getOrDefault("")
        }

        /**
         * Zero-dependency HTML parser strictly limited to FMHY's starred #live-tv & #live-sports sections.
         * Matches exact section heading IDs (never parent container headings like #live-tv-sports)
         * and stops at the very next heading so Sports Replays / IPTV Tools / IPTV Players are excluded.
         */
        fun parseFmhyHtml(html: String, baseUri: String = FMHY_VIDEO_URL): List<FmhyLink> {
            val result = mutableListOf<FmhyLink>()
            val seenUrls = HashSet<String>()
            val headings = HEADING_REGEX.findAll(html).toList()
            val sections = listOf("live-tv", "live-sports")

            for (sectionId in sections) {
                val headingIdx = headings.indexOfFirst { m ->
                    val attrs = m.groupValues[2]
                    attrs.contains("id=\"$sectionId\"", ignoreCase = true) ||
                        attrs.contains("id='$sectionId'", ignoreCase = true)
                }.takeIf { it >= 0 } ?: headings.indexOfFirst { m ->
                    // Exact title match fallback only (never substring, so "Live TV / Sports" never matches "Live TV")
                    stripTags(m.groupValues[3]).equals(sectionId.replace("-", " "), ignoreCase = true)
                }
                if (headingIdx < 0) continue

                val startMatch = headings[headingIdx]
                val sliceStart = startMatch.range.last + 1
                // Stop at the very next heading of any level so sibling or child subsections are never scraped
                val sliceEnd = headings
                    .getOrNull(headingIdx + 1)
                    ?.range?.first
                    ?: html.length

                if (sliceStart >= sliceEnd) continue
                val sectionHtml = html.substring(sliceStart, sliceEnd)
                val category = if (sectionId == "live-tv") "Live TV" else "Live Sports"

                for (liMatch in LI_REGEX.findAll(sectionHtml)) {
                    val liAttrs = liMatch.groupValues[1]
                    val liInner = liMatch.groupValues[2]
                    val hasStar = STARRED_ATTR_REGEX.containsMatchIn(liAttrs) ||
                        STARRED_ATTR_REGEX.containsMatchIn(liInner)
                    if (!hasStar) continue

                    val anchors = ANCHOR_REGEX.findAll(liInner).toList()
                    if (anchors.isEmpty()) continue

                    // Extract plain non-anchor text for fallback naming
                    val ownPlain = stripTags(ANCHOR_REGEX.replace(liInner, " "))
                    var baseName = ownPlain
                        .split(",")[0]
                        .split("-")[0]
                        .split("/")[0]
                        .trim()
                        .replace(STAR_PREFIX_REGEX, "")
                        .trim()

                    if (baseName.isEmpty()) {
                        baseName = stripTags(anchors.first().groupValues[2])
                            .replace(STAR_ANY_REGEX, "")
                            .trim()
                            .ifEmpty { "Unknown" }
                    }

                    var primary: FmhyLink? = null
                    val nestedMirrors = mutableListOf<FmhyLink>()

                    for (aMatch in anchors) {
                        val rawHref = HREF_REGEX.find(aMatch.groupValues[1])?.groupValues?.get(1).orEmpty()
                        val href = resolveHref(baseUri, rawHref)
                        if (href.isEmpty() || !href.startsWith("http")) continue
                        if (!seenUrls.add(href.lowercase())) continue

                        val linkText = stripTags(aMatch.groupValues[2])
                        if (primary == null) {
                            val primaryName = if (linkText.isEmpty() || DIGITS_ONLY_REGEX.matches(linkText)) {
                                baseName
                            } else {
                                linkText.replace(STAR_ANY_REGEX, "").trim().ifEmpty { baseName }
                            }
                            primary = FmhyLink(primaryName, href, category, isFavorite = false)
                        } else {
                            val mirrorLabel = formatMirrorLabel(linkText, href, nestedMirrors.size + 2)
                            nestedMirrors.add(
                                FmhyLink(
                                    name = mirrorLabel,
                                    url = href,
                                    category = category,
                                    isFavorite = false,
                                )
                            )
                        }
                    }

                    if (primary != null) {
                        result.add(primary.copy(mirrors = nestedMirrors))
                    }
                }
            }
            return result
        }

        private fun formatMirrorLabel(rawLinkText: String, href: String, fallbackNum: Int): String {
            val host = UrlFormatter.extractDisplayHost(href).lowercase()
            val cleaned = rawLinkText.replace(STAR_ANY_REGEX, "").trim()
            return when {
                host == "discord.gg" || host.endsWith("discord.com") -> "Discord"
                host == "t.me" || host.contains("telegram.") -> "Telegram"
                cleaned.isEmpty() -> "Mirror $fallbackNum"
                DIGITS_ONLY_REGEX.matches(cleaned) -> "Mirror $cleaned"
                cleaned.equals("mirrors", ignoreCase = true) ||
                    cleaned.equals("mirror", ignoreCase = true) -> "Mirror $fallbackNum"
                else -> cleaned
            }
        }

        private fun encodeItem(item: FmhyLink): JSONObject = JSONObject().apply {
            put("name", item.name)
            put("url", item.url)
            put("category", item.category)
            if (item.mirrors.isNotEmpty()) {
                val arr = JSONArray()
                item.mirrors.forEach { m ->
                    arr.put(
                        JSONObject().apply {
                            put("name", m.name)
                            put("url", m.url)
                            put("category", m.category)
                        }
                    )
                }
                put("mirrors", arr)
            }
        }

        private fun encodeList(list: List<FmhyLink>): String {
            val array = JSONArray()
            list.forEach { array.put(encodeItem(it)) }
            return array.toString()
        }

        private fun decodeList(json: String, isFavoriteDefault: Boolean): List<FmhyLink> {
            val list = mutableListOf<FmhyLink>()
            try {
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val url = obj.optString("url")
                    if (url.isNotEmpty()) {
                        val mirrorsList = mutableListOf<FmhyLink>()
                        val mirrorsArr = obj.optJSONArray("mirrors")
                        if (mirrorsArr != null) {
                            for (j in 0 until mirrorsArr.length()) {
                                val mObj = mirrorsArr.optJSONObject(j) ?: continue
                                val mUrl = mObj.optString("url")
                                if (mUrl.isNotEmpty()) {
                                    mirrorsList.add(
                                        FmhyLink(
                                            name = mObj.optString("name", mUrl),
                                            url = mUrl,
                                            category = mObj.optString("category", "Live TV"),
                                            isFavorite = false,
                                        )
                                    )
                                }
                            }
                        }
                        list.add(
                            FmhyLink(
                                name = obj.optString("name", url),
                                url = url,
                                category = obj.optString("category", "Live TV"),
                                isFavorite = isFavoriteDefault,
                                mirrors = mirrorsList,
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed decoding cached FMHY links", e)
            }
            return list
        }
    }
}
