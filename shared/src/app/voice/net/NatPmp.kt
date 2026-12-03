package app.voice.net

import app.voice.protocol.BigEndian

/**
 * NAT-PMP (RFC 6886): asks the home router for a public port that leads to the voice socket. A
 * mapped port works where the router would block a direct path. The router listens on UDP port
 * 5351 of the gateway. Only the byte layouts live here. A [MappingRequest] tries PCP first.
 */
object NatPmp {
    const val PORT = 5351
    const val LIFETIME_SECONDS = 7_200

    private const val VERSION = 0
    private const val OP_ADDRESS = 0
    private const val OP_MAP_UDP = 1
    private const val ANSWER = 128
    private const val UNSUPPORTED_VERSION = 1L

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

    /** Removes the UDP mapping of [internalPort] (section 3.4): no suggested port and a lifetime of 0. */
    fun removeRequest(internalPort: Int) = mapRequest(internalPort, externalPort = 0, lifetimeSeconds = 0)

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
            // The field is unsigned. A value past the Int range is cut down, not read as a negative number.
            lifetimeSeconds = minOf(BigEndian.get(bytes, 12, 4), Int.MAX_VALUE.toLong()).toInt(),
        )
    }

    /**
     * True for the answer of a NAT-PMP router to a request of another version, such as PCP (section 3.5).
     * The RFC puts opcode 0 in it and some routers the request opcode plus 128, so the opcode is not checked.
     */
    fun isUnsupportedVersion(bytes: ByteArray, length: Int) =
        length >= 4 && bytes[0].toInt() == VERSION && BigEndian.get(bytes, 2, 2) == UNSUPPORTED_VERSION

    /** Most home routers sit at the first address of their /24 network. */
    fun gatewayGuess(localIpv4: ByteArray): ByteArray = localIpv4.copyOf().also { it[3] = 1 }

    private fun isAnswer(bytes: ByteArray, length: Int, op: Int, size: Int) =
        length >= size && bytes[0].toInt() == VERSION && (bytes[1].toInt() and 0xFF) == ANSWER + op &&
            BigEndian.get(bytes, 2, 2) == 0L
}
