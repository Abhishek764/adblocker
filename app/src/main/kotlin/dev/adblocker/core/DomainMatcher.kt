package dev.adblocker.core

import java.util.Arrays

/**
 * Block and allow sets of domains, stored as sorted 64-bit hashes so that
 * several hundred thousand rules fit in a few MB.
 *
 * A rule for "example.com" also matches every subdomain ("ads.example.com").
 * Allow rules always win over block rules.
 */
class DomainMatcher private constructor(
    private val blocked: LongArray,
    private val allowed: LongArray,
) {
    val blockedCount: Int get() = blocked.size
    val allowedCount: Int get() = allowed.size

    /** Sorted, unique hashes, exposed for [MatcherCache]. Callers must not modify them. */
    internal val blockedHashes: LongArray get() = blocked
    internal val allowedHashes: LongArray get() = allowed

    fun isBlocked(domain: String): Boolean {
        val d = normalize(domain) ?: return false
        return !matches(allowed, d) && matches(blocked, d)
    }

    /** Checks the domain and each parent domain: a.b.c.com, b.c.com, c.com, com. */
    private fun matches(set: LongArray, d: String): Boolean {
        if (set.isEmpty()) return false
        var start = 0
        while (true) {
            if (Arrays.binarySearch(set, hash(d, start)) >= 0) return true
            val dot = d.indexOf('.', start)
            if (dot < 0) return false
            start = dot + 1
        }
    }

    class Builder {
        private val block = LongList()
        private val allow = LongList()

        fun block(domain: String): Boolean = add(block, domain)
        fun allow(domain: String): Boolean = add(allow, domain)

        private fun add(list: LongList, domain: String): Boolean {
            val d = normalize(domain) ?: return false
            if (!d.contains('.')) return false // never accept bare labels like "com" or "localhost"
            list.add(hash(d))
            return true
        }

        fun build(): DomainMatcher = DomainMatcher(block.sortedUnique(), allow.sortedUnique())
    }

    companion object {
        val EMPTY = DomainMatcher(LongArray(0), LongArray(0))

        /** Rebuilds a matcher from hashes that are already sorted and unique (as [MatcherCache] stores them). */
        internal fun fromSortedHashes(blocked: LongArray, allowed: LongArray) = DomainMatcher(blocked, allowed)

        // FNV-1a 64-bit
        private const val FNV_OFFSET = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        private const val FNV_PRIME = 0x100000001b3L

        fun hash(s: String, start: Int = 0): Long {
            var h = FNV_OFFSET
            for (i in start until s.length) {
                h = h xor s[i].code.toLong()
                h *= FNV_PRIME
            }
            return h
        }

        /** Lowercases, strips a trailing dot, and rejects anything that is not a hostname. */
        fun normalize(raw: String): String? {
            val s = raw.trim().lowercase().trimEnd('.')
            if (s.isEmpty() || s.length > 253) return null
            if (s[0] == '.' || s[0] == '-' || s.contains("..")) return null
            for (c in s) {
                val ok = c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.'
                if (!ok) return null
            }
            return s
        }
    }
}

internal class LongList {
    private var data = LongArray(1024)
    var size = 0
        private set

    fun add(v: Long) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }

    fun sortedUnique(): LongArray {
        val a = data.copyOf(size)
        a.sort()
        var n = 0
        for (i in a.indices) {
            if (i == 0 || a[i] != a[i - 1]) a[n++] = a[i]
        }
        return a.copyOf(n)
    }
}
