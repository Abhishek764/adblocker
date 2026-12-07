package dev.adblocker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainMatcherTest {
    private fun matcher(block: List<String>, allow: List<String> = emptyList()): DomainMatcher {
        val b = DomainMatcher.Builder()
        block.forEach { b.block(it) }
        allow.forEach { b.allow(it) }
        return b.build()
    }

    @Test
    fun blocksDomainAndSubdomains() {
        val m = matcher(listOf("doubleclick.net"))
        assertTrue(m.isBlocked("doubleclick.net"))
        assertTrue(m.isBlocked("googleads.g.doubleclick.net"))
        assertFalse(m.isBlocked("notdoubleclick.net"))
        assertFalse(m.isBlocked("example.com"))
    }

    @Test
    fun caseAndTrailingDotIgnored() {
        val m = matcher(listOf("Ads.Example.com."))
        assertTrue(m.isBlocked("ADS.example.COM"))
        assertTrue(m.isBlocked("x.ads.example.com."))
    }

    @Test
    fun allowWinsOverBlock() {
        val m = matcher(listOf("example.com"), allow = listOf("cdn.example.com"))
        assertTrue(m.isBlocked("ads.example.com"))
        assertFalse(m.isBlocked("cdn.example.com"))
        assertFalse(m.isBlocked("img.cdn.example.com"))
    }

    @Test
    fun rejectsBareLabelsAndJunk() {
        val b = DomainMatcher.Builder()
        assertFalse(b.block("com"))
        assertFalse(b.block("localhost"))
        assertFalse(b.block("bad domain.com"))
        assertFalse(b.block("/ads/banner.js"))
        assertTrue(b.block("ok.example.com"))
        assertEquals(1, b.build().blockedCount)
    }

    @Test
    fun duplicatesCollapse() {
        assertEquals(1, matcher(listOf("a.com", "A.com", "a.com.")).blockedCount)
    }
}
