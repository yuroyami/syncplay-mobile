package app.voice.lab

/**
 * The packets of the voice lab. Byte 0 is the type. A sound packet carries a 4-byte big-endian
 * sample timestamp, then the Opus bytes. A ping or pong carries an 8-byte big-endian clock value
 * in microseconds. This is a test format only, with no encryption and no signalling.
 */
sealed interface LabPacket {

    /** Writes this packet into [out] and returns its length. */
    fun write(out: ByteArray): Int

    data class Sound(val timestamp: Long, val payload: ByteArray) : LabPacket {
        override fun write(out: ByteArray) = writeSound(out, timestamp, payload, payload.size)
        override fun equals(other: Any?) = other is Sound && timestamp == other.timestamp && payload.contentEquals(other.payload)
        override fun hashCode() = 31 * timestamp.hashCode() + payload.contentHashCode()
    }

    data object TalkEnd : LabPacket {
        override fun write(out: ByteArray): Int {
            out[0] = TALK_END
            return 1
        }
    }

    data class Ping(val micros: Long) : LabPacket {
        override fun write(out: ByteArray) = writeClock(out, PING, micros)
    }

    data class Pong(val micros: Long) : LabPacket {
        override fun write(out: ByteArray) = writeClock(out, PONG, micros)
    }

    companion object {
        private const val SOUND: Byte = 1
        private const val TALK_END: Byte = 2
        private const val PING: Byte = 3
        private const val PONG: Byte = 4
        private const val SOUND_HEADER = 5
        private const val CLOCK_BYTES = 9

        /** The largest Opus packet is 1275 bytes. */
        const val MAX_BYTES = SOUND_HEADER + 1275

        /** Enough for a talk end, a ping or a pong. */
        const val CONTROL_BYTES = CLOCK_BYTES

        /** Writes a sound packet from the first [length] bytes of [opus], without a copy of its own. */
        fun writeSound(out: ByteArray, timestamp: Long, opus: ByteArray, length: Int): Int {
            out[0] = SOUND
            for (i in 0 until 4) out[1 + i] = (timestamp ushr (24 - 8 * i)).toByte()
            opus.copyInto(out, SOUND_HEADER, 0, length)
            return SOUND_HEADER + length
        }

        /** Null for a packet that is too short or of an unknown type. */
        fun read(bytes: ByteArray, length: Int): LabPacket? {
            if (length < 1) return null
            return when (bytes[0]) {
                SOUND -> if (length <= SOUND_HEADER) null else Sound(readNumber(bytes, 4), bytes.copyOfRange(SOUND_HEADER, length))
                TALK_END -> TalkEnd
                PING -> if (length < CLOCK_BYTES) null else Ping(readNumber(bytes, 8))
                PONG -> if (length < CLOCK_BYTES) null else Pong(readNumber(bytes, 8))
                else -> null
            }
        }

        private fun writeClock(out: ByteArray, type: Byte, micros: Long): Int {
            out[0] = type
            for (i in 0 until 8) out[1 + i] = (micros ushr (56 - 8 * i)).toByte()
            return CLOCK_BYTES
        }

        // Big endian from byte 1. Four bytes give an unsigned value.
        private fun readNumber(bytes: ByteArray, count: Int): Long {
            var value = 0L
            for (i in 0 until count) value = (value shl 8) or (bytes[1 + i].toLong() and 0xFF)
            return value
        }
    }
}
