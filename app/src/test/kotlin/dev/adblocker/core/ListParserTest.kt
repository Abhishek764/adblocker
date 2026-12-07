package dev.adblocker.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListParserTest {
    private fun build(vararg lines: String): DomainMatcher {
        val b = DomainMatcher.Builder()
        lines.forEach { ListParser.parseLine(it, b) }
        return b.build()
    }

    @Test
    fun hostsFormat() {
        val m = build(
            "# comment",
            "127.0.0.1 localhost",
            "0.0.0.0 0.0.0.0",
            "0.0.0.0 ads.one.com ads.two.com # trailing comment",
            "::1 ip6-localhost",
        )
        assertTrue(m.isBlocked("ads.one.com"))
        assertTrue(m.isBlocked("ads.two.com"))
        assertFalse(m.isBlocked("localhost"))
    }

    @Test
    fun adblockFormat() {
        val m = build(
            "! Title: test",
            "[Adblock Plus 2.0]",
            "||tracker.net^",
            "||important.net^\$important",
            "||ok.net^ \$important , third-party".replace(" ", ""),
            "||scoped.net^\$domain=foo.com",
            "||wild*.net^",
            "||path.net/ads^",
            "@@||good.tracker.net^",
            "example.org##.banner",
        )
        assertTrue(m.isBlocked("x.tracker.net"))
        assertTrue(m.isBlocked("important.net"))
        assertTrue(m.isBlocked("ok.net"))
        assertFalse(m.isBlocked("scoped.net"))
        assertFalse(m.isBlocked("good.tracker.net"))
        assertFalse(m.isBlocked("example.org"))
    }

    @Test
    fun plainDomainsAndCustomAllow() {
        val m = build("ads.example.com", "@@safe.ads.example.com")
        assertTrue(m.isBlocked("x.ads.example.com"))
        assertFalse(m.isBlocked("safe.ads.example.com"))
    }

    @Test
    fun abpDomainRejectsNarrowRules() {
        assertNull(ListParser.abpDomain("a.com^\$script"))
        assertNull(ListParser.abpDomain("^"))
        assertTrue(ListParser.abpDomain("a.com^|") == "a.com")
    }
}
