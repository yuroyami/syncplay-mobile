package app.voice.protocol

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** Base64url without padding (RFC 4648, section 5), the text form of every voice token. */
@OptIn(ExperimentalEncodingApi::class)
object Base64Url {
    private val codec = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

    fun encode(bytes: ByteArray): String = codec.encode(bytes)

    /** Null when [text] is not base64url without padding. */
    fun decode(text: String): ByteArray? = runCatching { codec.decode(text) }.getOrNull()
}

/** Big-endian writes and reads. Every number on the voice wire is big-endian and unsigned. */
internal object BigEndian {
    fun put(out: ByteArray, at: Int, value: Long, size: Int) {
        for (i in 0 until size) out[at + i] = (value ushr (8 * (size - 1 - i))).toByte()
    }

    fun get(bytes: ByteArray, at: Int, size: Int): Long {
        var value = 0L
        for (i in 0 until size) value = (value shl 8) or (bytes[at + i].toLong() and 0xFF)
        return value
    }
}

/** A growing byte buffer for the encoders. */
internal class ByteWriter(capacity: Int = 64) {
    private var bytes = ByteArray(capacity)
    var size = 0
        private set

    private fun room(count: Int) {
        if (size + count > bytes.size) bytes = bytes.copyOf(maxOf(bytes.size * 2, size + count))
    }

    fun byte(value: Int) = number(value.toLong(), 1)

    fun number(value: Long, count: Int) {
        room(count)
        BigEndian.put(bytes, size, value, count)
        size += count
    }

    fun bytes(value: ByteArray) {
        room(value.size)
        value.copyInto(bytes, size)
        size += value.size
    }

    fun toByteArray(): ByteArray = bytes.copyOf(size)
}

/** Reads [length] bytes of [bytes] from [offset]. Each read returns null once the bytes run out. */
internal class ByteReader(private val bytes: ByteArray, offset: Int, length: Int) {
    private var at = offset
    private val end = offset + length

    val remaining get() = end - at

    fun number(count: Int): Long? {
        if (remaining < count) return null
        return BigEndian.get(bytes, at, count).also { at += count }
    }

    fun bytes(count: Int): ByteArray? {
        if (count < 0 || remaining < count) return null
        return bytes.copyOfRange(at, at + count).also { at += count }
    }

    fun rest(): ByteArray = bytes.copyOfRange(at, end).also { at = end }
}
