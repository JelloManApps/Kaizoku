package com.jzy.tvbrowser.browser

import com.jzy.tvbrowser.data.FmhyLink
import com.jzy.tvbrowser.data.SearchEngine

data class AddressSuggestion(
    val title: String,
    val subtitle: String,
    val targetUrl: String,
    val badge: String,
)

/**
 * Instant (<1 ms) local address bar autocomplete combining Bookmarks, FMHY Starred sites + mirrors,
 * and visited session URLs — zero network requests, zero lag while typing on TV remotes.
 */
object AddressSuggestionEngine {

    fun suggest(
        rawQuery: String,
        favorites: List<FmhyLink>,
        discover: List<FmhyLink>,
        recentUrls: List<Pair<String, String>>,
        searchEngine: SearchEngine,
        maxResults: Int = 5,
    ): List<AddressSuggestion> {
        val q = rawQuery.trim()
        if (q.isEmpty()) return emptyList()
        val lower = q.lowercase()
        val results = mutableListOf<AddressSuggestion>()
        val seen = HashSet<String>()

        fun addCandidate(title: String, url: String, badge: String, scoreBoost: Int, out: MutableList<Pair<Int, AddressSuggestion>>) {
            val normUrl = url.trim()
            if (normUrl.isEmpty() || !seen.add(normUrl.lowercase())) return
            val host = UrlFormatter.extractDisplayHost(normUrl)
            val titleLower = title.lowercase()
            val hostLower = host.lowercase()
            val urlLower = normUrl.lowercase()

            val matchScore = when {
                titleLower.startsWith(lower) || hostLower.startsWith(lower) -> 100 + scoreBoost
                titleLower.contains(lower) || hostLower.contains(lower) -> 60 + scoreBoost
                urlLower.contains(lower) -> 30 + scoreBoost
                else -> return
            }
            out.add(
                matchScore to AddressSuggestion(
                    title = title.ifBlank { host.ifBlank { normUrl } },
                    subtitle = host.ifBlank { normUrl },
                    targetUrl = normUrl,
                    badge = badge,
                )
            )
        }

        val scored = mutableListOf<Pair<Int, AddressSuggestion>>()
        for (fav in favorites) {
            addCandidate(fav.name, fav.url, "★", 30, scored)
            for (m in fav.mirrors) {
                addCandidate("${fav.name} (${m.name})", m.url, "MIRROR", 18, scored)
            }
        }
        for (item in discover) {
            addCandidate(item.name, item.url, "FMHY", 20, scored)
            for (m in item.mirrors) {
                addCandidate("${item.name} (${m.name})", m.url, "MIRROR", 12, scored)
            }
        }
        for ((title, url) in recentUrls) {
            addCandidate(title, url, "RECENT", 15, scored)
        }

        scored.sortByDescending { it.first }
        for ((_, item) in scored.take(maxResults)) {
            results.add(item)
        }

        // Always append a direct search/go suggestion if there's room and it doesn't duplicate
        if (results.size < maxResults) {
            val resolved = UrlFormatter.resolveInputToUrl(q, searchEngine)
            if (resolved.isNotBlank() && seen.add(resolved.lowercase())) {
                val isDirectUrl = !resolved.contains("?q=")
                results.add(
                    AddressSuggestion(
                        title = if (isDirectUrl) "Open $q" else "Search ${searchEngine.label} for \"$q\"",
                        subtitle = if (isDirectUrl) resolved else searchEngine.label,
                        targetUrl = resolved,
                        badge = if (isDirectUrl) "GO" else "SEARCH",
                    )
                )
            }
        }
        return results
    }
}
