package dev.adblocker.core

/**
 * Reads one line of a filter list into a [DomainMatcher.Builder].
 *
 * Understands the three formats DNS blocklists come in:
 *  - hosts:        `0.0.0.0 ads.example.com`
 *  - plain domain: `ads.example.com`
 *  - adblock:      `||ads.example.com^`  and allow rules `@@||cdn.example.com^`
 *
 * Browser-only rules (URL paths, cosmetic `##` rules, wildcards, rules with
 * modifiers that limit them to some pages) are skipped: DNS sees only the hostname.
 */
object ListParser {
    private val HOSTS_IGNORE = setOf(
        "localhost", "localhost.localdomain", "local", "broadcasthost",
        "ip6-localhost", "ip6-loopback", "ip6-localnet", "ip6-mcastprefix",
        "ip6-allnodes", "ip6-allrouters", "ip6-allhosts",
    )

    /** Modifiers that don't narrow a `||domain^` rule, so it is still a whole-domain block. */
    private val SAFE_MODIFIERS = setOf("important", "all", "third-party", "3p", "document", "doc", "popup")

    /** Returns true if the line added at least one rule. */
    fun parseLine(raw: String, out: DomainMatcher.Builder): Boolean {
        val line = raw.trim()
        if (line.isEmpty()) return false
        when (line[0]) {
            '!', '#', '[' -> return false
        }
        if (line.startsWith("@@||")) return abpDomain(line.substring(4))?.let(out::allow) ?: false
        if (line.startsWith("@@")) return out.allow(line.substring(2)) // plain-domain allow (custom rules)
        if (line.startsWith("||")) return abpDomain(line.substring(2))?.let(out::block) ?: false

        val content = stripInlineComment(line)
        // Fast path: most list lines are a single domain with no whitespace.
        if (content.none { it.isWhitespace() }) return !isIp(content) && out.block(content)

        // hosts format: first token is the IP, the rest are hostnames
        val parts = tokens(content)
        var added = false
        for (i in 1 until parts.size) {
            val d = parts[i]
            if (d !in HOSTS_IGNORE && !isIp(d) && out.block(d)) added = true
        }
        return added
    }

    /** Cuts a trailing "# comment" (a '#' preceded by whitespace). Regex-free: lists run to 300k+ lines. */
    private fun stripInlineComment(line: String): String {
        var i = line.indexOf('#')
        while (i > 0) {
            if (line[i - 1].isWhitespace()) return line.substring(0, i).trimEnd()
            i = line.indexOf('#', i + 1)
        }
        return line
    }

    private fun tokens(s: String): List<String> {
        val out = ArrayList<String>(3)
        var i = 0
        while (i < s.length) {
            while (i < s.length && s[i].isWhitespace()) i++
            val start = i
            while (i < s.length && !s[i].isWhitespace()) i++
            if (i > start) out.add(s.substring(start, i))
        }
        return out
    }

    /** "ads.example.com^$important" -> "ads.example.com"; null if the rule isn't a whole-domain rule. */
    internal fun abpDomain(rest: String): String? {
        val caret = rest.indexOf('^')
        if (caret <= 0) return null
        val domain = rest.substring(0, caret)
        val tail = rest.substring(caret + 1)
        val tailOk = tail.isEmpty() || tail == "|" ||
            (tail.startsWith("$") && tail.substring(1).split(',').all { it.trim() in SAFE_MODIFIERS })
        if (!tailOk) return null
        if (domain.contains('*') || domain.contains('/')) return null
        return domain
    }

    private fun isIp(s: String): Boolean = s.contains(':') || s.all { it.isDigit() || it == '.' }
}
