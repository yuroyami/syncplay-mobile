package app.voice.net

import app.voice.protocol.BigEndian

/** A UDP address: 4 bytes (IPv4) or 16 bytes (IPv6), and a port. */
class UdpAddress(val ip: ByteArray, val port: Int) {
    val isIpv4 get() = ip.size == 4

    override fun equals(other: Any?) = other is UdpAddress && port == other.port && ip.contentEquals(other.ip)
    override fun hashCode() = ip.contentHashCode() * 31 + port

    override fun toString(): String {
        val host = if (isIpv4) {
            ip.joinToString(".") { (it.toInt() and 0xFF).toString() }
        } else {
            (0 until 8).joinToString(":") { BigEndian.get(ip, it * 2, 2).toString(16) }
        }
        return if (isIpv4) "$host:$port" else "[$host]:$port"
    }
}

/** The STUN binding request and its answer (RFC 8489), the only part of STUN that voice uses. */
object Stun {
    const val DEFAULT_PORT = 3478
    private const val COOKIE = 0x2112A442L
    private const val BINDING_REQUEST = 0x0001
    private const val BINDING_SUCCESS = 0x0101
    private const val MAPPED_ADDRESS = 0x0001
    private const val XOR_MAPPED_ADDRESS = 0x0020
    private const val HEADER = 20

    fun bindingRequest(transaction: ByteArray): ByteArray {
        require(transaction.size == 12) { "a transaction id has 12 bytes" }
        val out = ByteArray(HEADER)
        BigEndian.put(out, 0, BINDING_REQUEST.toLong(), 2)
        BigEndian.put(out, 4, COOKIE, 4)
        transaction.copyInto(out, 8)
        return out
    }

    /** True when a datagram has the STUN header shape, so the voice socket hands it to STUN and not to a link. */
    fun looksLikeStun(bytes: ByteArray, length: Int): Boolean =
        length >= HEADER && (bytes[0].toInt() and 0xC0) == 0 && BigEndian.get(bytes, 4, 4) == COOKIE

    /** The address that the server saw, from a success answer to [transaction], or null. */
    fun mappedAddress(bytes: ByteArray, length: Int, transaction: ByteArray): UdpAddress? {
        if (!looksLikeStun(bytes, length)) return null
        if (BigEndian.get(bytes, 0, 2).toInt() != BINDING_SUCCESS) return null
        val bodyLength = BigEndian.get(bytes, 2, 2).toInt()
        if (HEADER + bodyLength > length) return null
        if (!bytes.copyOfRange(8, 20).contentEquals(transaction)) return null
        var at = HEADER
        var plain: UdpAddress? = null
        while (at + 4 <= HEADER + bodyLength) {
            val type = BigEndian.get(bytes, at, 2).toInt()
            val size = BigEndian.get(bytes, at + 2, 2).toInt()
            val value = at + 4
            if (value + size > HEADER + bodyLength) return null
            when (type) {
                XOR_MAPPED_ADDRESS -> return address(bytes, value, size, xorWith = bytes.copyOfRange(4, 20))
                MAPPED_ADDRESS -> plain = address(bytes, value, size, xorWith = null)
            }
            at = value + ((size + 3) and 3.inv())
        }
        return plain
    }

    private fun address(bytes: ByteArray, at: Int, size: Int, xorWith: ByteArray?): UdpAddress? {
        val ipSize = when (bytes[at + 1].toInt()) {
            1 -> 4
            2 -> 16
            else -> return null
        }
        if (size < 4 + ipSize) return null
        var port = BigEndian.get(bytes, at + 2, 2).toInt()
        val ip = bytes.copyOfRange(at + 4, at + 4 + ipSize)
        if (xorWith != null) {
            port = port xor 0x2112
            for (i in ip.indices) ip[i] = (ip[i].toInt() xor xorWith[i].toInt()).toByte()
        }
        return UdpAddress(ip, port)
    }

    /** `host` or `host:port` from the settings, or null for a broken entry. */
    fun parseServer(text: String): Pair<String, Int>? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(':')
        return when (parts.size) {
            1 -> trimmed to DEFAULT_PORT
            2 -> parts[1].toIntOrNull()?.takeIf { it in 1..0xFFFF }?.let { parts[0] to it }
            else -> null
        }
    }

    /** The default STUN servers. The user can edit the list. */
    val DEFAULT_SERVERS = listOf("stun.l.google.com:19302", "stun.cloudflare.com:3478")
}
