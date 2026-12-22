package app.protocol.wire

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * File metadata exchanged in `Set.file` (client to server) and inside [UserSetData] broadcasts
 * (server to client).
 *
 * `size` is polymorphic on the wire: the reference Python client sends a JSON **number** at
 * default privacy (raw byte count), a **string** when hashed, and `0` (number) when hidden.
 * [FileSize] keeps which of the two it was.
 */
@Serializable
data class FileData(
    val name: String? = null,
    val duration: Double? = null,
    val size: FileSize? = null
)

/**
 * A file size on the wire: a byte count, or a privacy hash when [isHash]. The characters cannot
 * tell them apart, because about one hash in 300 is all digits (#317).
 */
@Serializable(with = FileSizeSerializer::class)
data class FileSize(val text: String, val isHash: Boolean) {
    /** The bare value, as the log and the recorded sessions show it. */
    override fun toString(): String = text

    companion object {
        fun bytes(count: String) = FileSize(count, isHash = false)
        fun hash(hash: String) = FileSize(hash, isHash = true)
    }
}

/** Accepts a JSON number or string for `size`, and writes back the same kind. See [FileSize]. */
internal object FileSizeSerializer : KSerializer<FileSize> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("FileSize", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): FileSize {
        if (decoder !is JsonDecoder) {
            // SerializationException, not require(): it is the one type that both inbound paths
            // catch (the client skips the line, the server drops the peer with an error).
            throw SerializationException("FileSizeSerializer requires a JSON decoder")
        }
        val element = decoder.decodeJsonElement()
        // SerializationException again, not error() or IllegalStateException: the server relays
        // file dicts from other clients verbatim, so a malformed `size` from any peer must fail
        // as a parse error that both inbound paths handle.
        return (element as? JsonPrimitive)?.let { FileSize(it.content, isHash = it.isString) }
            ?: throw SerializationException("Expected JSON primitive for FileData.size, got: $element")
    }

    override fun serialize(encoder: Encoder, value: FileSize) {
        // The Python wire shape: a byte count (and the hidden-size value 0) is a JSON number.
        val count = value.text.toLongOrNull().takeIf { !value.isHash }
        if (encoder is JsonEncoder && count != null) {
            encoder.encodeJsonElement(JsonPrimitive(count))
        } else {
            encoder.encodeString(value.text)
        }
    }
}
