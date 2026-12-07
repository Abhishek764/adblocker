package dev.adblocker.core

class UdpPacket(
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val srcPort: Int,
    val dstPort: Int,
    val payload: ByteArray,
)

/** IPv4 + UDP parsing and building for packets read from / written to the TUN device. */
object IpPacket {
    private const val PROTO_UDP = 17

    /** Returns null for anything that isn't an unfragmented IPv4 UDP packet. */
    fun parseUdp(buf: ByteArray, len: Int): UdpPacket? {
        if (len < 28) return null
        val b0 = buf[0].toInt() and 0xFF
        if (b0 ushr 4 != 4) return null
        val ihl = (b0 and 0x0F) * 4
        if (ihl < 20 || len < ihl + 8) return null
        if ((buf[9].toInt() and 0xFF) != PROTO_UDP) return null
        val frag = u16(buf, 6)
        if ((frag and 0x2000) != 0 || (frag and 0x1FFF) != 0) return null
        val total = minOf(u16(buf, 2), len)
        val start = ihl + 8
        val end = minOf(ihl + u16(buf, ihl + 4), total)
        if (end < start) return null
        return UdpPacket(
            srcIp = buf.copyOfRange(12, 16),
            dstIp = buf.copyOfRange(16, 20),
            srcPort = u16(buf, ihl),
            dstPort = u16(buf, ihl + 2),
            payload = buf.copyOfRange(start, end),
        )
    }

    fun buildUdp(srcIp: ByteArray, dstIp: ByteArray, srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        require(srcIp.size == 4 && dstIp.size == 4) { "IPv4 addresses must be 4 bytes" }
        require(payload.size <= 65_507) { "UDP payload too large" }
        val udpLen = 8 + payload.size
        val total = 20 + udpLen
        val p = ByteArray(total)
        p[0] = 0x45
        put16(p, 2, total)
        p[6] = 0x40 // don't fragment
        p[8] = 64 // TTL
        p[9] = PROTO_UDP.toByte()
        System.arraycopy(srcIp, 0, p, 12, 4)
        System.arraycopy(dstIp, 0, p, 16, 4)
        put16(p, 10, checksum(p, 0, 20, 0L))

        put16(p, 20, srcPort)
        put16(p, 22, dstPort)
        put16(p, 24, udpLen)
        System.arraycopy(payload, 0, p, 28, payload.size)

        // UDP checksum over the IPv4 pseudo-header + UDP header + payload
        var pseudo = 0L
        for (i in 12 until 20 step 2) pseudo += u16(p, i)
        pseudo += PROTO_UDP + udpLen
        val udpSum = checksum(p, 20, udpLen, pseudo)
        put16(p, 26, if (udpSum == 0) 0xFFFF else udpSum)
        return p
    }

    fun checksum(b: ByteArray, off: Int, len: Int, initial: Long): Int {
        var sum = initial
        var i = off
        val end = off + len
        while (i + 1 < end) {
            sum += u16(b, i)
            i += 2
        }
        if (i < end) sum += (b[i].toInt() and 0xFF) shl 8
        while (sum ushr 16 != 0L) sum = (sum and 0xFFFF) + (sum ushr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }
}
