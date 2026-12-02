package app.voice.crypto

/** An X25519 key pair, both keys in their raw 32-byte form. */
class VoiceKeyPair(val privateKey: ByteArray, val publicKey: ByteArray)

/**
 * The crypto primitives that voice needs. Each platform takes them from its own crypto library:
 * the JDK on desktop, Conscrypt on Android, CryptoKit on iOS. No primitive is written here.
 */
interface VoiceCrypto {
    fun newKeyPair(): VoiceKeyPair

    /** The public key of a raw X25519 [privateKey]. */
    fun publicKeyOf(privateKey: ByteArray): ByteArray

    /** The X25519 shared secret. It can be all zero for a bad [peerPublicKey]; the caller checks. */
    fun agree(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray

    /** ChaCha20-Poly1305 (RFC 8439): the cipher text followed by the 16-byte tag. */
    fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray

    /** The clear text, or null when authentication fails. */
    fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray?
}

/** The crypto of this platform, or null where voice does not exist (the web) or is not set up yet. */
expect fun platformVoiceCrypto(): VoiceCrypto?

/** HKDF with SHA-256 (RFC 5869), built on the platform HMAC. */
object Hkdf {
    fun extract(crypto: VoiceCrypto, salt: ByteArray, ikm: ByteArray): ByteArray = crypto.hmacSha256(salt, ikm)

    fun expand(crypto: VoiceCrypto, prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32) { "HKDF gives at most 8160 bytes" }
        val out = ByteArray(length)
        var block = ByteArray(0)
        var done = 0
        var counter = 1
        while (done < length) {
            block = crypto.hmacSha256(prk, block + info + byteArrayOf(counter.toByte()))
            val count = minOf(block.size, length - done)
            block.copyInto(out, done, 0, count)
            done += count
            counter++
        }
        return out
    }

    fun derive(crypto: VoiceCrypto, salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray =
        expand(crypto, extract(crypto, salt, ikm), info, length)
}
