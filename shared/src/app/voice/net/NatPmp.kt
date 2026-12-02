package app.voice.net

import app.voice.protocol.BigEndian

/**
 * NAT-PMP (RFC 6886): asks the home router for a public port that leads to the voice socket. A
 * mapped port works where the router would block a direct path. The router listens on UDP port
 * 5351 of the gateway. Only the byte layouts live here. The voice socket sends and receives them.
 */
object NatPmp {
    const val PORT = 5351
    const val LIFETIME_SECONDS = 7_200

    private const val VERSION = 0
    private const val OP_ADDRESS = 0
    private const val OP_MAP_UDP = 1
    private const val ANSWER = 128

    /** A port mapping as the router granted it. */
    data class Mapping(val internalPort: Int, val externalPort: Int, val lifetimeSeconds: Int)

    /** Asks for the public address of the router (section 3.2). */
    fun addressRequest() = byteArrayOf(VERSION.toByte(), OP_ADDRESS.toByte())

    /** Asks for a UDP mapping (section 3.3). A lifetime of 0 removes the mapping. */
    fun mapRequest(internalPort: Int, externalPort: Int, lifetimeSeconds: Int): ByteArray {
        val out = ByteArray(12)
        out[1] = OP_MAP_UDP.toByte()
        BigEndian.put(out, 4, internalPort.toLong(), 2)
        BigEndian.put(out, 6, externalPort.toLong(), 2)
        BigEndian.put(out, 8, lifetimeSeconds.toLong(), 4)
        return out
    }

    /** The public IPv4 address from an address answer, or null for an error or a broken answer. */
    fun readAddress(bytes: ByteArray, length: Int): ByteArray? {
        if (!isAnswer(bytes, length, OP_ADDRESS, 12)) return null
        return bytes.copyOfRange(8, 12)
    }

    /** The mapping from a mapping answer, or null for an error or a broken answer. */
    fun readMapping(bytes: ByteArray, length: Int): Mapping? {
        if (!isAnswer(bytes, length, OP_MAP_UDP, 16)) return null
        return Mapping(
            internalPort = BigEndian.get(bytes, 8, 2).toInt(),
            externalPort = BigEndian.get(bytes, 10, 2).toInt(),
            lifetimeSeconds = BigEndian.get(bytes, 12, 4).toInt(),
        )
    }

    /** True when a datagram from [fromPort] is a NAT-PMP answer, so the voice socket keeps it from the links. */
    fun looksLikeAnswer(bytes: ByteArray, length: Int, fromPort: Int) =
        fromPort == PORT && length >= 4 && bytes[0].toInt() == VERSION && (bytes[1].toInt() and 0xFF) >= ANSWER

    /** Most home routers sit at the first address of their /24 network. */
    fun gatewayGuess(localIpv4: ByteArray): ByteArray = localIpv4.copyOf().also { it[3] = 1 }

    private fun isAnswer(bytes: ByteArray, length: Int, op: Int, size: Int) =
        length >= size && bytes[0].toInt() == VERSION && (bytes[1].toInt() and 0xFF) == ANSWER + op &&
            BigEndian.get(bytes, 2, 2) == 0L
}
