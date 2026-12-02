package app.voice.protocol

/** Where a candidate address comes from. The value is the high half of the kind byte. */
enum class CandidateOrigin(val code: Int) {
    /** An address of the device itself, such as a global IPv6 address. */
    Host(0),

    /** The public address that a STUN server saw. */
    Reflexive(1),

    /** An address that the router maps to the device. */
    Mapped(2),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/**
 * One address where a client can receive voice packets. [address] has 4 bytes (IPv4) or 16
 * bytes (IPv6). On the wire: a kind byte (origin in the high half, 4 or 6 in the low half), the
 * address, then the port in 2 bytes.
 */
class Candidate(val origin: CandidateOrigin, val address: ByteArray, val port: Int) {
    init {
        require(address.size == 4 || address.size == 16) { "an address has 4 or 16 bytes" }
        require(port in 0..0xFFFF) { "a port has 16 bits" }
    }

    val isIpv4 get() = address.size == 4
    val wireSize get() = 3 + address.size

    fun copy(origin: CandidateOrigin = this.origin, address: ByteArray = this.address, port: Int = this.port) =
        Candidate(origin, address, port)

    fun toBytes(): ByteArray = ByteWriter(wireSize).also { write(it) }.toByteArray()

    internal fun write(w: ByteWriter) {
        w.byte((origin.code shl 4) or (if (isIpv4) 4 else 6))
        w.bytes(address)
        w.number(port.toLong(), 2)
    }

    override fun equals(other: Any?) =
        other is Candidate && origin == other.origin && port == other.port && address.contentEquals(other.address)

    override fun hashCode() = (origin.hashCode() * 31 + address.contentHashCode()) * 31 + port
    override fun toString() = "Candidate($origin, ${address.joinToString(".") { (it.toInt() and 0xFF).toString() }}, $port)"
}

/**
 * The voice descriptor: what a client sends so that the others can reach it. [session] counts the
 * voice sessions of the server connection, [sequence] counts the descriptors of one session. Both
 * have 16 bits and never wrap.
 */
data class Descriptor(
    val request: Boolean,
    val full: Boolean = false,
    val session: Int,
    val sequence: Int,
    val candidates: List<Candidate>,
) {
    init {
        require(session in 0..0xFFFF && sequence in 0..0xFFFF) { "the numbers have 16 bits" }
    }

    fun toBytes(): ByteArray {
        val w = ByteWriter(HEADER + candidates.sumOf { it.wireSize })
        w.byte(VOICE_VERSION)
        w.byte((if (request) FLAG_REQUEST else 0) or (if (full) FLAG_FULL else 0))
        w.number(session.toLong(), 2)
        w.number(sequence.toLong(), 2)
        candidates.forEach { it.write(w) }
        return w.toByteArray()
    }

    companion object {
        const val HEADER = 6
        private const val FLAG_REQUEST = 1
        private const val FLAG_FULL = 2

        /**
         * Null for bytes of another version, a cut header or a cut candidate. A candidate of an
         * unknown origin is skipped. A candidate of an unknown family makes the whole token unreadable.
         */
        fun read(bytes: ByteArray): Descriptor? {
            val r = ByteReader(bytes, 0, bytes.size)
            if (r.number(1)?.toInt() != VOICE_VERSION) return null
            val flags = r.number(1)?.toInt() ?: return null
            val session = r.number(2)?.toInt() ?: return null
            val sequence = r.number(2)?.toInt() ?: return null
            val candidates = mutableListOf<Candidate>()
            while (r.remaining > 0) {
                val kind = r.number(1)!!.toInt()
                val size = when (kind and 0x0F) {
                    4 -> 4
                    6 -> 16
                    else -> return null
                }
                val address = r.bytes(size) ?: return null
                val port = r.number(2)?.toInt() ?: return null
                val origin = CandidateOrigin.of(kind ushr 4) ?: continue
                candidates += Candidate(origin, address, port)
            }
            return Descriptor(flags and FLAG_REQUEST != 0, flags and FLAG_FULL != 0, session, sequence, candidates)
        }
    }
}

/** A chat line that carries a voice descriptor: `[voice] ` and the descriptor in base64url. */
object ControlLine {
    const val PREFIX = "[voice] "

    fun encode(descriptor: Descriptor): String = PREFIX + Base64Url.encode(descriptor.toBytes())

    /** The descriptor of [line], or null when [line] is not exactly a control line. */
    fun parse(line: String): Descriptor? {
        if (!line.startsWith(PREFIX)) return null
        val token = line.substring(PREFIX.length)
        if (token.isEmpty() || token.any { !it.isLetterOrDigit() && it != '-' && it != '_' }) return null
        val bytes = Base64Url.decode(token) ?: return null
        return Descriptor.read(bytes)
    }

    /** The length of a control line for a descriptor of [bytes] bytes. */
    fun lengthFor(bytes: Int): Int = PREFIX.length + (bytes * 4 + 2) / 3

    /** What [fit] sends, and the candidates that did not fit, in their order. */
    data class Fit(val sent: Descriptor, val leftOut: List<Candidate>)

    /**
     * Keeps the candidates of [descriptor] in their order while the line stays within [maxLength]
     * characters (the chat limit of the server). The first candidate that does not fit ends the list.
     */
    fun fit(descriptor: Descriptor, maxLength: Int): Fit {
        var bytes = Descriptor.HEADER
        var count = 0
        for (candidate in descriptor.candidates) {
            if (lengthFor(bytes + candidate.wireSize) > maxLength) break
            bytes += candidate.wireSize
            count++
        }
        return Fit(descriptor.copy(candidates = descriptor.candidates.take(count)), descriptor.candidates.drop(count))
    }
}
