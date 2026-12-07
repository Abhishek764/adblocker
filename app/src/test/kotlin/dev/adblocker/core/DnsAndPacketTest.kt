package dev.adblocker.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DnsAndPacketTest {

    private fun ByteArrayOutputStream.name(n: String) {
        n.split('.').forEach { write(it.length); write(it.toByteArray()) }
        write(0)
    }

    private fun ByteArrayOutputStream.u16(v: Int) {
        write(v ushr 8); write(v and 0xFF)
    }

    private fun query(name: String, type: Int): ByteArray = ByteArrayOutputStream().apply {
        u16(0x1234); u16(0x0100); u16(1); u16(0); u16(0); u16(0)
        name(name); u16(type); u16(1)
    }.toByteArray()

    @Test
    fun parsesQuestion() {
        val q = Dns.parseQuestion(query("Ads.Example.COM", Dns.TYPE_A))
        assertNotNull(q)
        assertEquals(0x1234, q!!.id)
        assertEquals("ads.example.com", q.name)
        assertEquals(Dns.TYPE_A, q.type)
    }

    @Test
    fun ignoresResponsesAndJunk() {
        val resp = query("a.com", 1).also { it[2] = 0x81.toByte() }
        assertNull(Dns.parseQuestion(resp))
        assertNull(Dns.parseQuestion(ByteArray(5)))
    }

    @Test
    fun blockedResponseForA() {
        val raw = query("ads.example.com", Dns.TYPE_A)
        val q = Dns.parseQuestion(raw)!!
        val r = Dns.blockedResponse(raw, q)
        assertEquals(0x12, r[0].toInt()); assertEquals(0x34, r[1].toInt())
        assertEquals(0x81, r[2].toInt() and 0xFF) // QR + RD
        assertEquals(0x80, r[3].toInt() and 0xFF) // RA, NOERROR
        assertEquals(1, u16(r, 6)) // one answer
        assertEquals(raw.size + 16, r.size)
        assertArrayEquals(ByteArray(4), r.copyOfRange(r.size - 4, r.size))
        // our reply must itself parse as a valid message with the same question
        assertEquals(listOf("ads.example.com"), Dns.answerNames(r))
    }

    @Test
    fun blockedResponseForAaaaAndOther() {
        val raw6 = query("ads.example.com", Dns.TYPE_AAAA)
        assertEquals(raw6.size + 28, Dns.blockedResponse(raw6, Dns.parseQuestion(raw6)!!).size)
        val rawHttps = query("ads.example.com", 65)
        val r = Dns.blockedResponse(rawHttps, Dns.parseQuestion(rawHttps)!!)
        assertEquals(0, u16(r, 6))
        assertEquals(rawHttps.size, r.size)
    }

    @Test
    fun answerNamesFollowsCnameWithCompression() {
        val out = ByteArrayOutputStream()
        out.u16(1); out.u16(0x8180); out.u16(1); out.u16(2); out.u16(0); out.u16(0)
        out.name("metrics.site.com"); out.u16(1); out.u16(1)
        // answer 1: metrics.site.com CNAME ads.tracker.net
        out.write(0xC0); out.write(12); out.u16(Dns.TYPE_CNAME); out.u16(1); out.u16(0); out.u16(60)
        val target = ByteArrayOutputStream().apply { name("ads.tracker.net") }.toByteArray()
        out.u16(target.size)
        val targetOffset = out.size()
        out.write(target)
        // answer 2: ads.tracker.net A 1.2.3.4 (name is a pointer to the CNAME target)
        out.write(0xC0); out.write(targetOffset); out.u16(Dns.TYPE_A); out.u16(1); out.u16(0); out.u16(60)
        out.u16(4); out.write(byteArrayOf(1, 2, 3, 4))

        val names = Dns.answerNames(out.toByteArray())
        assertEquals(listOf("metrics.site.com", "ads.tracker.net", "ads.tracker.net"), names)
    }

    @Test
    fun pointerLoopIsRejected() {
        val msg = ByteArray(14).also { it[12] = 0xC0.toByte(); it[13] = 12 }
        assertNull(Dns.readName(msg, 12))
    }

    @Test
    fun ipv4UdpRoundTrip() {
        val src = byteArrayOf(10, 111, 222.toByte(), 2)
        val dst = byteArrayOf(10, 111, 222.toByte(), 1)
        val payload = "hello dns".toByteArray()
        val pkt = IpPacket.buildUdp(src, dst, 53, 40000, payload)

        assertEquals(0, IpPacket.checksum(pkt, 0, 20, 0L)) // header checksum verifies

        val parsed = IpPacket.parseUdp(pkt, pkt.size)!!
        assertArrayEquals(src, parsed.srcIp)
        assertArrayEquals(dst, parsed.dstIp)
        assertEquals(53, parsed.srcPort)
        assertEquals(40000, parsed.dstPort)
        assertArrayEquals(payload, parsed.payload)

        // UDP checksum verifies over pseudo-header + segment
        var pseudo = 0L
        for (i in 12 until 20 step 2) pseudo += u16(pkt, i)
        pseudo += 17 + (8 + payload.size)
        assertEquals(0, IpPacket.checksum(pkt, 20, 8 + payload.size, pseudo))
    }

    @Test
    fun nonUdpIgnored() {
        val pkt = IpPacket.buildUdp(ByteArray(4), ByteArray(4), 1, 2, ByteArray(4))
        pkt[9] = 6 // TCP
        assertNull(IpPacket.parseUdp(pkt, pkt.size))
        assertTrue(IpPacket.parseUdp(ByteArray(10), 10) == null)
    }
}
