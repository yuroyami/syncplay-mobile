package app.voice.protocol

/** The type byte of a voice packet. */
enum class PacketType(val code: Int) {
    Probe(1),
    ProbeReply(2),
    Sound(3),
    State(4),
    Relay(5),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/**
 * The clear header of a voice packet: type (1 byte), link id (4 bytes) and counter (8 bytes). The
 * link id only helps the receiver find the key. The header is the associated data of the
 * encryption, so a changed header fails authentication.
 */
data class PacketHeader(val type: PacketType, val linkId: Int, val counter: Long) {
    fun write(out: ByteArray, at: Int) {
        out[at] = type.code.toByte()
        BigEndian.put(out, at + 1, linkId.toLong(), 4)
        BigEndian.put(out, at + 5, counter, 8)
    }

    companion object {
        const val SIZE = 13

        fun read(bytes: ByteArray, at: Int, length: Int): PacketHeader? {
            if (length < SIZE) return null
            val type = PacketType.of(bytes[at].toInt() and 0xFF) ?: return null
            return PacketHeader(type, BigEndian.get(bytes, at + 1, 4).toInt(), BigEndian.get(bytes, at + 5, 8))
        }
    }
}

/** The voice mode of a client. The value is its byte in a state packet. */
enum class VoiceMode(val code: Int) {
    Off(0), Hear(1), Speak(2);

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/** What a state packet announces, besides the mode and the loss numbers. */
enum class StateEvent(val code: Int) {
    /** A keepalive or a loss report. */
    None(0),
    TalkStart(1),

    /** The talk ended. The timestamp is the one that follows the last sound frame. */
    TalkEnd(2),

    /** The sender closes the link. */
    Goodbye(3),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/** What a relay packet does with a sealed descriptor. */
enum class RelayKind(val code: Int) {
    /** Author to carrier: forward [Body.Relay.blob] to the user [Body.Relay.user]. */
    ForwardRequest(1),

    /** Carrier to newcomer: the sealed descriptor of the author [Body.Relay.user]. */
    Forward(2),

    /** Newcomer to carrier: the descriptor of [Body.Relay.user] was opened. */
    Delivered(3),

    /** Carrier to author: the newcomer [Body.Relay.user] opened the descriptor. */
    DeliveryReport(4),
    ;

    companion object {
        fun of(code: Int) = entries.firstOrNull { it.code == code }
    }
}

/** The clear body of a voice packet, before encryption and after decryption. */
sealed interface Body {
    val type: PacketType
    fun toBytes(): ByteArray

    /** [nominate]: side A picks the path of this probe for the link. */
    data class Probe(val probeId: Long, val nominate: Boolean) : Body {
        override val type get() = PacketType.Probe
        override fun toBytes() = ByteWriter(5).apply { number(probeId, 4); byte(if (nominate) 1 else 0) }.toByteArray()
    }

    data class ProbeReply(val probeId: Long) : Body {
        override val type get() = PacketType.ProbeReply
        override fun toBytes() = ByteWriter(4).apply { number(probeId, 4) }.toByteArray()
    }

    /** One Opus frame. [timestamp] counts samples at 48 kHz and wraps at 32 bits. */
    class Sound(val timestamp: Long, val opus: ByteArray) : Body {
        override val type get() = PacketType.Sound
        override fun toBytes() = ByteWriter(4 + opus.size).apply { number(timestamp, 4); bytes(opus) }.toByteArray()
        override fun equals(other: Any?) = other is Sound && timestamp == other.timestamp && opus.contentEquals(other.opus)
        override fun hashCode() = timestamp.hashCode() * 31 + opus.contentHashCode()
        override fun toString() = "Sound($timestamp, ${opus.size} bytes)"
    }

    /** [received] and [lost] count the sound packets of the last report period (2 seconds). */
    data class State(val mode: VoiceMode, val event: StateEvent, val timestamp: Long, val received: Int, val lost: Int) : Body {
        override val type get() = PacketType.State
        override fun toBytes() = ByteWriter(STATE_SIZE).apply {
            byte(mode.code)
            byte(event.code)
            number(timestamp, 4)
            number(received.toLong(), 2)
            number(lost.toLong(), 2)
        }.toByteArray()
    }

    /** [user] is a user name, at most 255 UTF-8 bytes. [blob] is a sealed descriptor, or empty. */
    class Relay(val kind: RelayKind, val user: String, val session: Int, val sequence: Int, val blob: ByteArray) : Body {
        override val type get() = PacketType.Relay
        override fun toBytes(): ByteArray {
            val name = user.encodeToByteArray()
            require(name.size <= 255) { "a user name has at most 255 bytes" }
            return ByteWriter(6 + name.size + blob.size).apply {
                byte(kind.code)
                byte(name.size)
                bytes(name)
                number(session.toLong(), 2)
                number(sequence.toLong(), 2)
                bytes(blob)
            }.toByteArray()
        }

        override fun equals(other: Any?) = other is Relay && kind == other.kind && user == other.user &&
            session == other.session && sequence == other.sequence && blob.contentEquals(other.blob)

        override fun hashCode() = listOf(kind, user, session, sequence, blob.contentHashCode()).hashCode()
        override fun toString() = "Relay($kind, $user, $session, $sequence, ${blob.size} bytes)"
    }

    companion object {
        const val STATE_SIZE = 10

        /** Null for a body that is too short, cut, or holds an unknown value. */
        fun read(type: PacketType, bytes: ByteArray, offset: Int, length: Int): Body? {
            val r = ByteReader(bytes, offset, length)
            return when (type) {
                PacketType.Probe -> {
                    if (length != 5) return null
                    Probe(r.number(4)!!, r.number(1)!! == 1L)
                }
                PacketType.ProbeReply -> if (length != 4) null else ProbeReply(r.number(4)!!)
                PacketType.Sound -> if (length < 5) null else Sound(r.number(4)!!, r.rest())
                PacketType.State -> {
                    if (length != STATE_SIZE) return null
                    val mode = VoiceMode.of(r.number(1)!!.toInt()) ?: return null
                    val event = StateEvent.of(r.number(1)!!.toInt()) ?: return null
                    State(mode, event, r.number(4)!!, r.number(2)!!.toInt(), r.number(2)!!.toInt())
                }
                PacketType.Relay -> {
                    val kind = r.number(1)?.toInt()?.let(RelayKind::of) ?: return null
                    val nameSize = r.number(1)?.toInt() ?: return null
                    val name = r.bytes(nameSize) ?: return null
                    val session = r.number(2)?.toInt() ?: return null
                    val sequence = r.number(2)?.toInt() ?: return null
                    Relay(kind, name.decodeToString(), session, sequence, r.rest())
                }
            }
        }
    }
}
