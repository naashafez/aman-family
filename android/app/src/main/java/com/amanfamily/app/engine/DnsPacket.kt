package com.amanfamily.app.engine

/**
 * Minimal IPv4/UDP/DNS handling for the local DNS filter. Only DNS traffic is routed into the
 * VPN interface, so only those packets are parsed. Pure Kotlin, unit-tested.
 */
object DnsPacket {
    const val TYPE_A = 1
    const val TYPE_AAAA = 28

    class Query(
        val srcIp: ByteArray, val dstIp: ByteArray, val srcPort: Int, val dstPort: Int,
        val dns: ByteArray, val name: String, val qtype: Int, val questionEnd: Int,
    )

    /** Parses an IPv4 UDP packet to port 53 carrying a single-question DNS query; null otherwise. */
    fun parse(packet: ByteArray, length: Int): Query? {
        if (length < 28) return null
        val version = (packet[0].toInt() ushr 4) and 0xF
        if (version != 4) return null
        val ihl = (packet[0].toInt() and 0xF) * 4
        if (ihl < 20 || length < ihl + 8) return null
        if (packet[9].toInt() and 0xFF != 17) return null
        val total = u16(packet, 2).coerceAtMost(length)
        val udp = ihl
        val srcPort = u16(packet, udp)
        val dstPort = u16(packet, udp + 2)
        if (dstPort != 53) return null
        val dnsStart = udp + 8
        if (total <= dnsStart + 12) return null
        val dns = packet.copyOfRange(dnsStart, total)
        if (dns[2].toInt() and 0x80 != 0) return null // a response, not a query
        if (u16(dns, 4) != 1) return null
        val (name, end) = readName(dns, 12) ?: return null
        if (end + 4 > dns.size) return null
        val qtype = u16(dns, end)
        return Query(packet.copyOfRange(12, 16), packet.copyOfRange(16, 20), srcPort, dstPort, dns, name, qtype, end + 4)
    }

    private fun readName(dns: ByteArray, start: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var i = start
        var guard = 0
        while (i < dns.size && guard++ < 128) {
            val len = dns[i].toInt() and 0xFF
            if (len == 0) return (if (sb.isEmpty()) "." else sb.toString()) to (i + 1)
            if (len and 0xC0 != 0) return null // compression is not used in questions
            if (i + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            for (k in 1..len) sb.append((dns[i + k].toInt() and 0xFF).toChar())
            i += 1 + len
        }
        return null
    }

    /** DNS answer for [q]: NXDOMAIN when [ipv4] is null, otherwise an A record (or empty for AAAA). */
    fun answer(q: Query, ipv4: ByteArray?): ByteArray {
        val question = q.dns.copyOfRange(12, q.questionEnd)
        val withRecord = ipv4 != null && q.qtype == TYPE_A
        val out = java.io.ByteArrayOutputStream()
        out.write(q.dns, 0, 2) // id
        val rd = q.dns[2].toInt() and 0x01
        out.write(0x80 or rd) // QR + RD
        out.write(0x80 or if (ipv4 == null) 3 else 0) // RA + rcode
        out.write(byteArrayOf(0, 1, 0, if (withRecord) 1 else 0, 0, 0, 0, 0))
        out.write(question)
        if (withRecord) {
            out.write(byteArrayOf(0xC0.toByte(), 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4))
            out.write(ipv4!!)
        }
        return out.toByteArray()
    }

    /** Wraps a DNS payload in an IPv4/UDP packet going back to the query's sender. */
    fun wrap(q: Query, payload: ByteArray): ByteArray {
        val total = 20 + 8 + payload.size
        val p = ByteArray(total)
        p[0] = 0x45
        put16(p, 2, total)
        p[6] = 0x40 // don't fragment
        p[8] = 64
        p[9] = 17
        System.arraycopy(q.dstIp, 0, p, 12, 4)
        System.arraycopy(q.srcIp, 0, p, 16, 4)
        put16(p, 10, checksum(p, 0, 20))
        put16(p, 20, q.dstPort)
        put16(p, 22, q.srcPort)
        put16(p, 24, 8 + payload.size)
        // UDP checksum 0 = not computed (valid for IPv4)
        System.arraycopy(payload, 0, p, 28, payload.size)
        return p
    }

    fun checksum(b: ByteArray, off: Int, len: Int): Int {
        var sum = 0L
        var i = off
        while (i < off + len - 1) { sum += u16(b, i); i += 2 }
        if (len % 2 == 1) sum += (b[off + len - 1].toInt() and 0xFF) shl 8
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return sum.inv().toInt() and 0xFFFF
    }

    fun u16(b: ByteArray, i: Int) = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun put16(b: ByteArray, i: Int, v: Int) { b[i] = (v ushr 8).toByte(); b[i + 1] = v.toByte() }
}
