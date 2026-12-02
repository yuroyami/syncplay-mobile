package app.voice.protocol

/** The version of the voice protocol. Every voice token starts with it. */
const val VOICE_VERSION: Int = 1

/** The length of an X25519 public or private key. */
const val KEY_BYTES: Int = 32

/**
 * The voice entry of a client: the `voice` key of its `Hello` features. It says that the client can
 * do voice and gives its X25519 public key for this server connection. It holds no address.
 */
class VoiceEntry(val publicKey: ByteArray) {
    init {
        require(publicKey.size == KEY_BYTES) { "a public key has $KEY_BYTES bytes" }
    }

    /** The version byte and the key, as 44 characters of base64url. */
    fun encode(): String = Base64Url.encode(byteArrayOf(VOICE_VERSION.toByte()) + publicKey)

    override fun equals(other: Any?) = other is VoiceEntry && publicKey.contentEquals(other.publicKey)
    override fun hashCode() = publicKey.contentHashCode()
    override fun toString() = "VoiceEntry(${Base64Url.encode(publicKey)})"

    companion object {
        /** Null for a text of another version or length. */
        fun decode(text: String): VoiceEntry? {
            val bytes = Base64Url.decode(text) ?: return null
            if (bytes.size != 1 + KEY_BYTES || bytes[0].toInt() != VOICE_VERSION) return null
            return VoiceEntry(bytes.copyOfRange(1, bytes.size))
        }
    }
}
