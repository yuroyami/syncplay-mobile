package app.voice.crypto

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

actual fun platformVoiceCrypto(): VoiceCrypto? = JcaVoiceCrypto

/**
 * Voice crypto through the Java crypto API: the JDK on desktop, Conscrypt on Android (the app
 * installs it as the first provider). Raw X25519 keys pass through their fixed X.509 and PKCS#8
 * prefixes, so the code needs no key spec class that old Android versions lack.
 */
internal object JcaVoiceCrypto : VoiceCrypto {
    private val X509_PREFIX = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x03, 0x21, 0x00)
    private val PKCS8_PREFIX = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x04, 0x22, 0x04, 0x20)

    /** The u-coordinate 9, the base point of X25519. Agreeing with it gives the public key. */
    private val BASE_POINT = ByteArray(32).also { it[0] = 9 }

    private fun <T> firstOf(names: List<String>, make: (String) -> T): T {
        var last: GeneralSecurityException? = null
        for (name in names) {
            try {
                return make(name)
            } catch (e: GeneralSecurityException) {
                last = e
            }
        }
        throw last ?: GeneralSecurityException("no provider")
    }

    private val curveNames = listOf("X25519", "XDH")
    private val aeadNames = listOf("ChaCha20-Poly1305", "ChaCha20/Poly1305/NoPadding")

    private fun keyFactory() = firstOf(curveNames) { KeyFactory.getInstance(it) }

    override fun newKeyPair(): VoiceKeyPair {
        val pair = firstOf(curveNames) { KeyPairGenerator.getInstance(it) }.generateKeyPair()
        return VoiceKeyPair(rawPrivate(pair.private.encoded), rawPublic(pair.public.encoded))
    }

    private fun rawPublic(encoded: ByteArray): ByteArray {
        check(encoded.size == X509_PREFIX.size + 32) { "unexpected public key encoding" }
        return encoded.copyOfRange(X509_PREFIX.size, encoded.size)
    }

    private fun rawPrivate(encoded: ByteArray): ByteArray {
        // Some providers add the public key after the private key, so read the 32 bytes after the prefix.
        check(encoded.size >= PKCS8_PREFIX.size + 32) { "unexpected private key encoding" }
        return encoded.copyOfRange(PKCS8_PREFIX.size, PKCS8_PREFIX.size + 32)
    }

    override fun publicKeyOf(privateKey: ByteArray): ByteArray = agree(privateKey, BASE_POINT)

    override fun agree(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        require(privateKey.size == 32 && peerPublicKey.size == 32) { "X25519 keys have 32 bytes" }
        val factory = keyFactory()
        val private = factory.generatePrivate(PKCS8EncodedKeySpec(PKCS8_PREFIX + privateKey))
        val public = factory.generatePublic(X509EncodedKeySpec(X509_PREFIX + peerPublicKey))
        val agreement = firstOf(curveNames) { KeyAgreement.getInstance(it) }
        agreement.init(private)
        agreement.doPhase(public, true)
        return agreement.generateSecret()
    }

    override fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    // A new cipher for each call: the JDK refuses a second encryption with the same key and nonce
    // on one instance, and the voice code never reuses a nonce anyway.
    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, aad: ByteArray): Cipher =
        firstOf(aeadNames) { Cipher.getInstance(it) }.apply {
            init(mode, SecretKeySpec(key, "ChaCha20"), IvParameterSpec(nonce))
            updateAAD(aad)
        }

    override fun seal(key: ByteArray, nonce: ByteArray, aad: ByteArray, plain: ByteArray): ByteArray =
        cipher(Cipher.ENCRYPT_MODE, key, nonce, aad).doFinal(plain)

    override fun open(key: ByteArray, nonce: ByteArray, aad: ByteArray, sealed: ByteArray): ByteArray? {
        if (sealed.size < 16) return null
        return try {
            cipher(Cipher.DECRYPT_MODE, key, nonce, aad).doFinal(sealed)
        } catch (_: AEADBadTagException) {
            null
        }
    }
}
