package com.jzy.tvbrowser.data

import com.jzy.tvbrowser.browser.UrlFormatter

/**
 * Parses uBlock Origin's native "My filters" text into individual filter rules
 * and matches them to the currently visited website for 1-click removal.
 */
object UBlockUserFilterParser {

    data class UserFilterRule(
        val rawLine: String,
        val domains: List<String>,
        val displayTarget: String,
        val kindLabel: String,
    ) {
        val domainSummary: String
            get() = when {
                domains.isEmpty() -> "Global rule"
                domains.size == 1 -> domains[0]
                else -> "${domains[0]} +${domains.size - 1}"
            }
    }

    private val COSMETIC_SEPARATORS = listOf(
        "#@\$?#", "#@\$#", "#\$?#", "#\$#", "#@#", "#?#", "##",
    )

    private val DOMAIN_OPTION_REGEX = Regex("""(?:^|[$,])domain=([^,$]+)""", RegexOption.IGNORE_CASE)
    private val NETWORK_HOST_REGEX = Regex("""^(?:@@)?(?:\|\||https?://)([a-z0-9.-]+\.[a-z]{2,})""", RegexOption.IGNORE_CASE)

    fun parse(rawContent: String): List<UserFilterRule> {
        if (rawContent.isBlank()) return emptyList()
        val rules = mutableListOf<UserFilterRule>()
        for (line in rawContent.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("!") || trimmed.startsWith("[")) continue
            // Ignore plain `# comment` lines, but keep cosmetic rules like `##.ad` or `#@#.ad`
            if (trimmed.startsWith("#") && !trimmed.startsWith("##") && !trimmed.startsWith("#@") && !trimmed.startsWith("#?") && !trimmed.startsWith("#$")) {
                continue
            }
            rules.add(parseSingleLine(trimmed))
        }
        return rules
    }

    fun normalizeHost(hostOrUrl: String?): String {
        val raw = hostOrUrl?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val host = if (raw.contains("://")) {
            UrlFormatter.extractDisplayHost(raw)
        } else {
            raw.substringBefore('/').substringBefore(':').lowercase()
        }
        return host.lowercase().removePrefix("www.").trim('.')
    }

    fun matchesSite(rule: UserFilterRule, siteHostOrUrl: String?): Boolean {
        val siteHost = normalizeHost(siteHostOrUrl)
        if (siteHost.isEmpty() || rule.domains.isEmpty()) return false
        return rule.domains.any { d -> hostsMatch(d, siteHost) }
    }

    fun filterForSite(rules: List<UserFilterRule>, siteHostOrUrl: String?): List<UserFilterRule> {
        val siteHost = normalizeHost(siteHostOrUrl)
        if (siteHost.isEmpty()) return emptyList()
        return rules.filter { matchesSite(it, siteHost) }
    }

    private fun hostsMatch(ruleDomain: String, siteHost: String): Boolean {
        val d = normalizeHost(ruleDomain)
        if (d.isEmpty()) return false
        if (d == siteHost) return true
        if (siteHost.endsWith(".$d")) return true
        if (d.endsWith(".$siteHost")) return true
        return false
    }

    private fun parseSingleLine(line: String): UserFilterRule {
        for (sep in COSMETIC_SEPARATORS) {
            val idx = line.indexOf(sep)
            if (idx >= 0) {
                val left = line.substring(0, idx).trim()
                val right = line.substring(idx + sep.length).trim()
                val domains = if (left.isEmpty()) {
                    emptyList()
                } else {
                    left.split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("~") }
                        .map { normalizeHost(it) }
                        .filter { it.isNotEmpty() }
                        .distinct()
                }
                val isException = sep.contains("@")
                val target = if (right.isNotEmpty()) "$sep$right" else line
                return UserFilterRule(
                    rawLine = line,
                    domains = domains,
                    displayTarget = target,
                    kindLabel = if (isException) "Exception" else "Element",
                )
            }
        }

        // Network filter rule
        val domains = mutableListOf<String>()
        val domainOptMatch = DOMAIN_OPTION_REGEX.find(line)
        if (domainOptMatch != null) {
            domainOptMatch.groupValues[1]
                .split('|')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("~") }
                .map { normalizeHost(it) }
                .filter { it.isNotEmpty() }
                .forEach { if (it !in domains) domains.add(it) }
        }
        val netHostMatch = NETWORK_HOST_REGEX.find(line)
        if (netHostMatch != null) {
            val h = normalizeHost(netHostMatch.groupValues[1])
            if (h.isNotEmpty() && h !in domains) {
                domains.add(h)
            }
        }
        val isAllow = line.startsWith("@@")
        return UserFilterRule(
            rawLine = line,
            domains = domains,
            displayTarget = line,
            kindLabel = if (isAllow) "Allow" else "Network",
        )
    }
}
