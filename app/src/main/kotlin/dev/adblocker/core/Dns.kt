package dev.adblocker.core

import java.io.ByteArrayOutputStream

class DnsQuestion(
    val id: Int,
    val name: String,
    val type: Int,
    /** Offset just past the first question, i.e. the end of the part we copy into replies. */
    val end: Int,
)

/** Minimal DNS wire-format helpers: parse a query, build a "blocked" reply, read answer names. */
object Dns {
    const val TYPE_A = 1
    const val TYPE_CNAME = 5
    const val TYPE_AAAA = 28
    private const val BLOCK_TTL = 60

    fun parseQuestion(msg: ByteArray): DnsQuestion? {
        if (msg.size < 12) return null
        if ((msg[2].toInt() and 0x80) != 0) return null // QR bit set: a response, not a query
        if (u16(msg, 4) < 1) return null
        val (name, pos) = readName(msg, 12) ?: return null
        if (pos + 4 > msg.size) return null
        return DnsQuestion(u16(msg, 0), name, u16(msg, pos), pos + 4)
    }

    /**
     * Reply for a blocked domain: 0.0.0.0 for A, :: for AAAA, and an empty
     * NOERROR answer for other types (HTTPS, SVCB, ...). Apps fail fast instead
     * of retrying, which they tend to do on SERVFAIL.
     */
    fun blockedResponse(query: ByteArray, q: DnsQuestion): ByteArray {
        val out = ByteArrayOutputStream(q.end + 32)
        val flags1 = query[2].toInt() and 0xFF
        val opcode = (flags1 ushr 3) and 0x0F
        val rd = flags1 and 0x01
        val answer = when (q.type) {
            TYPE_A -> ByteArray(4)
            TYPE_AAAA -> ByteArray(16)
            else -> null
        }
        out.write(query[0].toInt())
        out.write(query[1].toInt())
        out.write(0x80 or (opcode shl 3) or rd) // QR=1, same opcode, RD copied
        out.write(0x80) // RA=1, RCODE=0
        out.write(0); out.write(1) // QDCOUNT
        out.write(0); out.write(if (answer != null) 1 else 0) // ANCOUNT
        out.write(0); out.write(0) // NSCOUNT
        out.write(0); out.write(0) // ARCOUNT
        out.write(query, 12, q.end - 12)
        if (answer != null) {
            out.write(0xC0); out.write(0x0C) // name: pointer to the question
            out.write(q.type ushr 8); out.write(q.type and 0xFF)
            out.write(0); out.write(1) // class IN
            out.write(0); out.write(0); out.write(BLOCK_TTL ushr 8); out.write(BLOCK_TTL and 0xFF)
            out.write(0); out.write(answer.size)
            out.write(answer)
        }
        return out.toByteArray()
    }

    /**
     * Owner names and CNAME targets in the answer section. Used to catch
     * "CNAME cloaking", where metrics.site.com is an alias for a tracker domain.
     */
    fun answerNames(msg: ByteArray): List<String> {
        val out = ArrayList<String>()
        if (msg.size < 12) return out
        val qd = u16(msg, 4)
        val an = u16(msg, 6)
        var pos = 12
        repeat(qd) {
            val r = readName(msg, pos) ?: return out
            pos = r.second + 4
        }
        repeat(an) {
            val r = readName(msg, pos) ?: return out
            out += r.first
            pos = r.second
            if (pos + 10 > msg.size) return out
            val type = u16(msg, pos)
            val rdLen = u16(msg, pos + 8)
            val rdata = pos + 10
            if (rdata + rdLen > msg.size) return out
            if (type == TYPE_CNAME) readName(msg, rdata)?.let { out += it.first }
            pos = rdata + rdLen
        }
        return out
    }

    /** Reads a (possibly compressed) name. Returns the lowercase name and the offset after it. */
    fun readName(msg: ByteArray, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var pos = start
        var end = -1
        var jumps = 0
        while (true) {
            if (pos >= msg.size) return null
            val len = msg[pos].toInt() and 0xFF
            when {
                len == 0 -> {
                    pos++
                    break
                }
                (len and 0xC0) == 0xC0 -> {
                    if (pos + 1 >= msg.size) return null
                    if (end < 0) end = pos + 2
                    if (++jumps > 32) return null
                    pos = ((len and 0x3F) shl 8) or (msg[pos + 1].toInt() and 0xFF)
                }
                (len and 0xC0) != 0 -> return null
                else -> {
                    if (pos + 1 + len > msg.size) return null
                    if (sb.isNotEmpty()) sb.append('.')
                    for (i in 1..len) sb.append((msg[pos + i].toInt() and 0xFF).toChar())
                    if (sb.length > 255) return null
                    pos += 1 + len
                }
            }
        }
        return sb.toString().lowercase() to (if (end >= 0) end else pos)
    }
}
