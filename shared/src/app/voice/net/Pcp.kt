package app.voice.net

import app.voice.protocol.BigEndian

/**
 * PCP (RFC 6887), the successor of NAT-PMP on the same router port: a MAP request asks the router
 * for a public UDP port that leads to the voice socket. Only the byte layouts live here.
 */
object Pcp {
    const val NONCE_SIZE = 12

    private const val VERSION = 2
    private const val OP_MAP = 1
    private const val RESPONSE = 0x80
    private const val UDP = 17
    private const val MAP_SIZE = 60
    private const val MAX_SIZE = 1_100

    /** What a router answered to a MAP request. */
    sealed interface Answer {
        /** The router maps [external] to the internal port for [lifetimeSeconds]. */
        class Granted(val external: UdpAddress, val lifetimeSeconds: Long) : Answer

        /** The router speaks PCP and says no, with the result [code] of section 7.4. */
        class Refused(val code: Int) : Answer
    }

    /**
     * A MAP request for a UDP mapping of [internalPort] (sections 7.1 and 11.1). [client] is the own
     * IPv4 address. [nonce] is 12 random bytes that stay the same for each renewal and the removal.
     * [suggestedIp] null asks for no address in particular. A lifetime of 0 removes the mapping.
     */
    fun mapRequest(
        client: ByteArray,
        nonce: ByteArray,
        internalPort: Int,
        suggestedPort: Int,
        suggestedIp: ByteArray?,
        lifetimeSeconds: Int,
    ): ByteArray {
        require(client.size == 4 && nonce.size == NONCE_SIZE) { "an IPv4 address and a 12-byte nonce" }
        val out = ByteArray(MAP_SIZE)
        out[0] = VERSION.toByte()
        out[1] = OP_MAP.toByte()
        BigEndian.put(out, 4, lifetimeSeconds.toLong(), 4)
        ipv4Mapped(client).copyInto(out, 8)
        nonce.copyInto(out, 24)
        out[36] = UDP.toByte()
        BigEndian.put(out, 40, internalPort.toLong(), 2)
        BigEndian.put(out, 42, suggestedPort.toLong(), 2)
        ipv4Mapped(suggestedIp ?: ByteArray(4)).copyInto(out, 44)
        return out
    }

    /**
     * Reads the answer to the MAP request with [nonce] for [internalPort] (sections 8.3 and 11.4).
     * Null for an answer to another request, a grant of an IPv6 address, or a broken answer.
     */
    fun readMapAnswer(bytes: ByteArray, length: Int, nonce: ByteArray, internalPort: Int): Answer? {
        if (length !in MAP_SIZE..MAX_SIZE || length % 4 != 0) return null
        if (bytes[0].toInt() != VERSION || (bytes[1].toInt() and 0xFF) != RESPONSE + OP_MAP) return null
        if (!bytes.copyOfRange(24, 36).contentEquals(nonce) || bytes[36].toInt() != UDP) return null
        if (BigEndian.get(bytes, 40, 2).toInt() != internalPort) return null
        val code = bytes[3].toInt() and 0xFF
        if (code != 0) return Answer.Refused(code)
        val ip = ipv4Of(bytes.copyOfRange(44, 60)) ?: return null
        return Answer.Granted(UdpAddress(ip, BigEndian.get(bytes, 42, 2).toInt()), BigEndian.get(bytes, 4, 4))
    }

    /** An IPv4 address in the form ::ffff:a.b.c.d that PCP uses for it (section 5). */
    private fun ipv4Mapped(ipv4: ByteArray) = ByteArray(16).also {
        it[10] = 0xFF.toByte()
        it[11] = 0xFF.toByte()
        ipv4.copyInto(it, 12)
    }

    private fun ipv4Of(address: ByteArray): ByteArray? =
        address.copyOfRange(12, 16).takeIf { ipv4Mapped(it).contentEquals(address) }
}
