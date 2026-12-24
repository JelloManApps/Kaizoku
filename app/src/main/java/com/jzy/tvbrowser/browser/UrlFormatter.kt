package com.jzy.tvbrowser.browser

import com.jzy.tvbrowser.data.SearchEngine
import java.net.URI
import java.net.URLEncoder

data class CuratedAddon(
    val name: String,
    val slug: String,
    val description: String,
    val xpiUrl: String = "https://addons.mozilla.org/firefox/downloads/latest/$slug/latest.xpi",
)

object UrlFormatter {

    val CURATED_ADDONS = listOf(
        CuratedAddon(
            name = "SponsorBlock for YouTube",
            slug = "sponsorblock",
            description = "Automatically skips sponsors, intros, and outros on YouTube",
        ),
        CuratedAddon(
            name = "Dark Reader",
            slug = "darkreader",
            description = "Dark mode for bright websites (great on a living-room TV)",
        ),
        CuratedAddon(
            name = "I Still Don't Care About Cookies",
            slug = "istilldontcareaboutcookies",
            description = "Automatically dismisses annoying cookie consent banners",
        ),
        CuratedAddon(
            name = "Privacy Badger",
            slug = "privacy-badger17",
            description = "Automatically learns to block invisible trackers",
        ),
    )

    private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:.*")
    private val DOMAIN_LIKE_REGEX = Regex("^[^\\s]+\\.[^\\s]{2,}(/.*)?$")
    private val LOCAL_HOST_REGEX = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3})(:\\d+)?(/.*)?$", RegexOption.IGNORE_CASE)

    fun resolveInputToUrl(rawInput: String, searchEngine: SearchEngine): String {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return ""

        if (SCHEME_REGEX.matches(trimmed)) {
            return trimmed
        }
        if (LOCAL_HOST_REGEX.matches(trimmed)) {
            return "http://$trimmed"
        }
        if (!trimmed.contains(" ") && DOMAIN_LIKE_REGEX.matches(trimmed)) {
            return "https://$trimmed"
        }
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        return String.format(searchEngine.queryUrlTemplate, encoded)
    }

    fun extractDisplayHost(url: String): String {
        if (url.isBlank()) return ""
        if (url.startsWith("moz-extension://")) return "Extension"
        if (url.startsWith("about:")) return url
        return try {
            val host = URI(url).host?.removePrefix("www.").orEmpty()
            host.ifBlank { url }
        } catch (_: Exception) {
            url
        }
    }

    fun resolveAddonInstallUrl(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.endsWith(".xpi", ignoreCase = true) && trimmed.startsWith("http")) {
            return trimmed
        }
        // Extract slug from an addons.mozilla.org listing URL, e.g. .../addon/darkreader/
        val amoRegex = Regex("addons\\.mozilla\\.org/(?:[^/]+/)?(?:firefox|android)/addon/([^/?#]+)", RegexOption.IGNORE_CASE)
        val match = amoRegex.find(trimmed)
        if (match != null) {
            val slug = match.groupValues[1]
            return "https://addons.mozilla.org/firefox/downloads/latest/$slug/latest.xpi"
        }
        if (!trimmed.contains("/") && !trimmed.contains(" ") && !trimmed.contains(".")) {
            return "https://addons.mozilla.org/firefox/downloads/latest/$trimmed/latest.xpi"
        }
        return trimmed
    }

    fun isXpiDownload(uri: String, contentType: String?): Boolean {
        val ct = contentType?.lowercase().orEmpty()
        if (ct.contains("application/x-xpinstall")) return true
        val path = uri.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".xpi")
    }
}
