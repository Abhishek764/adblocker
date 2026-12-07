package dev.adblocker.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MatcherCacheTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun sample(): DomainMatcher = DomainMatcher.Builder().apply {
        block("doubleclick.net")
        block("ads.example.com")
        allow("good.doubleclick.net")
    }.build()

    @Test
    fun roundTripKeepsRules() {
        val file = tmp.newFile("rules.bin")
        MatcherCache.write(file, 42L, sample())
        val m = MatcherCache.read(file, 42L)
        assertNotNull(m)
        m!!
        assertEquals(2, m.blockedCount)
        assertEquals(1, m.allowedCount)
        assertTrue(m.isBlocked("x.doubleclick.net"))
        assertTrue(m.isBlocked("ads.example.com"))
        assertFalse(m.isBlocked("good.doubleclick.net"))
        assertFalse(m.isBlocked("example.com"))
    }

    @Test
    fun differentInputsKeyIsRejected() {
        val file = tmp.newFile("rules.bin")
        MatcherCache.write(file, 42L, sample())
        assertNull(MatcherCache.read(file, 43L))
    }

    @Test
    fun damagedFileIsRejected() {
        val file = tmp.newFile("rules.bin")
        MatcherCache.write(file, 42L, sample())
        file.writeBytes(file.readBytes().copyOf(30)) // truncated
        assertNull(MatcherCache.read(file, 42L))
        assertNull(MatcherCache.read(tmp.root.resolve("missing.bin"), 42L))
    }
}
