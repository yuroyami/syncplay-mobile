package app.voice.crypto

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** Checks the platform primitives against the published test vectors. */
class VoiceCryptoTest {

    private val crypto = assertNotNull(platformVoiceCrypto(), "this platform has voice crypto")

    @Test
    fun x25519MatchesRfc7748() {
        val alicePrivate = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
        val bobPrivate = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
        val alicePublic = hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
        val bobPublic = hex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")
        assertContentEquals(alicePublic, crypto.publicKeyOf(alicePrivate))
        assertContentEquals(bobPublic, crypto.publicKeyOf(bobPrivate))
        val shared = hex("4a5d9d5ba4ce2de1728e3bf480350f25e07e21c947d19e3376f09b3c1e161742")
        assertContentEquals(shared, crypto.agree(alicePrivate, bobPublic))
        assertContentEquals(shared, crypto.agree(bobPrivate, alicePublic))
    }

    @Test
    fun aNewKeyPairAgreesWithItself() {
        val a = crypto.newKeyPair()
        val b = crypto.newKeyPair()
        assertEquals(32, a.publicKey.size)
        assertContentEquals(a.publicKey, crypto.publicKeyOf(a.privateKey))
        assertContentEquals(crypto.agree(a.privateKey, b.publicKey), crypto.agree(b.privateKey, a.publicKey))
    }

    @Test
    fun hmacMatchesRfc4231() {
        val mac = crypto.hmacSha256("Jefe".encodeToByteArray(), "what do ya want for nothing?".encodeToByteArray())
        assertContentEquals(hex("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843"), mac)
    }

    @Test
    fun hkdfMatchesRfc5869() {
        val okm = Hkdf.derive(
            crypto,
            salt = hex("000102030405060708090a0b0c"),
            ikm = ByteArray(22) { 0x0b },
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertContentEquals(hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    private val aeadKey = hex("808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f")
    private val aeadNonce = hex("070000004041424344454647")
    private val aeadAad = hex("50515253c0c1c2c3c4c5c6c7")
    private val sunscreen =
        "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."

    @Test
    fun chachaPolyMatchesRfc8439() {
        val sealed = crypto.seal(aeadKey, aeadNonce, aeadAad, sunscreen.encodeToByteArray())
        assertEquals(sunscreen.length + 16, sealed.size)
        assertContentEquals(hex("d31a8d34648e60db7b86afbc53ef7ec2"), sealed.copyOfRange(0, 16))
        assertContentEquals(hex("1ae10b594f09e26a7e902ecbd0600691"), sealed.copyOfRange(sealed.size - 16, sealed.size))
        assertEquals(sunscreen, crypto.open(aeadKey, aeadNonce, aeadAad, sealed)?.decodeToString())
    }

    @Test
    fun aChangedByteFailsAuthentication() {
        val sealed = crypto.seal(aeadKey, aeadNonce, aeadAad, sunscreen.encodeToByteArray())
        val broken = sealed.copyOf().also { it[3] = (it[3] + 1).toByte() }
        assertNull(crypto.open(aeadKey, aeadNonce, aeadAad, broken))
        val otherAad = aeadAad.copyOf().also { it[0] = 0 }
        assertNull(crypto.open(aeadKey, aeadNonce, otherAad, sealed))
        assertNull(crypto.open(aeadKey, aeadNonce, aeadAad, sealed.copyOf(10)))
    }
}

fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
