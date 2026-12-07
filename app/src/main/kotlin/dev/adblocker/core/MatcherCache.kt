package dev.adblocker.core

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Saves a built [DomainMatcher] as raw sorted hashes, so the next start reads ~3 MB in one
 * bulk copy instead of re-parsing 10 MB of list text. That is the difference between
 * milliseconds and half a minute on a 2014 phone.
 *
 * Layout (big-endian): magic:int, reserved:int, key:long, blocked:int, allowed:int, then the longs.
 * [key] fingerprints everything the matcher was built from; a mismatch means "rebuild".
 */
object MatcherCache {
    private const val MAGIC = 0x41444231 // "ADB1"
    private const val HEADER = 24
    private const val MAX_BYTES = 64L * 1024 * 1024 // ~8M rules: far above any real list set

    fun write(file: File, key: Long, matcher: DomainMatcher) {
        val b = matcher.blockedHashes
        val a = matcher.allowedHashes
        val buf = ByteBuffer.allocate(HEADER + 8 * (b.size + a.size))
        buf.putInt(MAGIC).putInt(0).putLong(key).putInt(b.size).putInt(a.size)
        val longs = buf.asLongBuffer()
        longs.put(b)
        longs.put(a)
        val tmp = File(file.absoluteFile.parentFile, file.name + ".tmp")
        FileOutputStream(tmp).use { it.write(buf.array()) }
        if (!tmp.renameTo(file)) {
            tmp.delete()
            throw java.io.IOException("Could not replace ${file.name}")
        }
    }

    /** Returns null if the file is missing, damaged, or was built from different inputs. */
    fun read(file: File, key: Long): DomainMatcher? {
        if (!file.isFile || file.length() < HEADER || file.length() > MAX_BYTES) return null
        return try {
            val bytes = file.readBytes()
            val buf = ByteBuffer.wrap(bytes)
            if (buf.getInt() != MAGIC) return null
            buf.getInt()
            if (buf.getLong() != key) return null
            val nb = buf.getInt()
            val na = buf.getInt()
            if (nb < 0 || na < 0 || bytes.size.toLong() != HEADER + 8L * (nb + na)) return null
            val longs = buf.asLongBuffer()
            val blocked = LongArray(nb).also { longs.get(it) }
            val allowed = LongArray(na).also { longs.get(it) }
            DomainMatcher.fromSortedHashes(blocked, allowed)
        } catch (e: Exception) {
            null
        }
    }
}
