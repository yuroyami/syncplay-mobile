package app.voice.protocol

import app.voice.crypto.hex
import app.voice.crypto.platformVoiceCrypto
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinkCryptoTest {

    private val crypto = assertNotNull(platformVoiceCrypto())
    private val alicePrivate = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
    private val bobPrivate = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
    private val alicePublic = hex("8520f0098930a754748b7ddcb43ef75a0dbf3a0d26381af4eba4a98eaa9b4e6a")
    private val bobPublic = hex("de9edb7d7b7dc1b4d35b61c2ece435373f8343c85b78674dadfc7e146f882b4f")

    private fun aliceLink(aliceSession: Int = 1, bobSession: Int = 1) =
        assertNotNull(KeySchedule.link(crypto, alicePrivate, alicePublic, aliceSession, bobPublic, bobSession))

    private fun bobLink(aliceSession: Int = 1, bobSession: Int = 1) =
        assertNotNull(KeySchedule.link(crypto, bobPrivate, bobPublic, bobSession, alicePublic, aliceSession))

    @Test
    fun theSmallerKeyIsSideA() {
        // 0x85.. is smaller than 0xde.. as an unsigned byte string.
        assertTrue(aliceLink().isSideA)
        assertTrue(!bobLink().isSideA)
    }

    @Test
    fun bothSidesDeriveTheSameKeys() {
        val alice = aliceLink()
        val bob = bobLink()
        assertContentEquals(alice.sendKey, bob.receiveKey)
        assertContentEquals(alice.receiveKey, bob.sendKey)
        assertEquals(alice.sendLinkId, bob.receiveLinkId)
        assertEquals(alice.receiveLinkId, bob.sendLinkId)
        assertNotEquals(alice.sendLinkId, alice.receiveLinkId)
    }

    @Test
    fun aNewSessionGivesNewKeys() {
        assertNotEquals(aliceLink().sendKey.toList(), aliceLink(aliceSession = 2).sendKey.toList())
        assertNotEquals(aliceLink().sendKey.toList(), aliceLink(bobSession = 2).sendKey.toList())
    }

    @Test
    fun aBadPeerKeyIsRefused() {
        assertNull(KeySchedule.link(crypto, alicePrivate, alicePublic, 1, ByteArray(32), 1), "an all-zero secret")
        assertNull(KeySchedule.link(crypto, alicePrivate, alicePublic, 1, alicePublic, 1), "equal public keys")
    }

    @Test
    fun aPacketCrossesTheLink() {
        val alice = aliceLink()
        val bob = bobLink()
        val body = Body.Sound(960, byteArrayOf(1, 2, 3, 4))
        val packet = alice.seal(body)
        assertEquals(PacketHeader.SIZE + 4 + 4 + 16, packet.size)
        assertEquals(0L, PacketHeader.read(packet, 0, packet.size)?.counter)
        assertEquals(body, bob.open(packet, packet.size))
        assertNull(bob.open(packet, packet.size), "a replay")
        assertEquals(1L, PacketHeader.read(alice.seal(body), 0, 50)?.counter)
    }

    @Test
    fun aChangedHeaderOrBodyIsRefusedAndLeavesNoMark() {
        val alice = aliceLink()
        val bob = bobLink()
        val packet = alice.seal(Body.State(VoiceMode.Speak, StateEvent.TalkStart, 0, 0, 0))
        val otherType = packet.copyOf().also { it[0] = PacketType.Probe.code.toByte() }
        assertNull(bob.open(otherType, otherType.size))
        val otherBody = packet.copyOf().also { it[PacketHeader.SIZE] = (it[PacketHeader.SIZE] + 1).toByte() }
        assertNull(bob.open(otherBody, otherBody.size))
        assertNotNull(bob.open(packet, packet.size), "the real packet still passes")
    }

    @Test
    fun aPacketForAnotherLinkIsIgnored() {
        val packet = aliceLink().seal(Body.ProbeReply(1))
        assertNull(aliceLink().open(packet, packet.size), "own direction")
    }

    @Test
    fun theCountersBelongToTheKeyContext() {
        val context = KeyContext()
        val first = assertNotNull(KeySchedule.link(crypto, alicePrivate, alicePublic, 1, bobPublic, 1, context))
        first.seal(Body.ProbeReply(1))
        first.seal(Body.ProbeReply(2))
        val again = assertNotNull(KeySchedule.link(crypto, alicePrivate, alicePublic, 1, bobPublic, 1, context))
        assertEquals(2L, PacketHeader.read(again.seal(Body.ProbeReply(3)), 0, 40)?.counter, "a link found again goes on counting")
    }

    @Test
    fun aSealedDescriptorOpensOnlyForTheNewcomer() {
        val descriptor = Descriptor(request = false, session = 3, sequence = 2, candidates = listOf(
            Candidate(CandidateOrigin.Reflexive, byteArrayOf(198.toByte(), 51, 100, 9), 40_000),
        ))
        val blob = assertNotNull(SealedDescriptor.seal(crypto, alicePrivate, alicePublic, "Alice", bobPublic, "Bob", newcomerSession = 5, descriptor))
        val opened = SealedDescriptor.open(crypto, bobPrivate, bobPublic, "Bob", 5, alicePublic, "Alice", blob)
        assertEquals(descriptor.copy(request = false), opened)
        assertNull(SealedDescriptor.open(crypto, bobPrivate, bobPublic, "Bob", 6, alicePublic, "Alice", blob), "another newcomer session")
        assertNull(SealedDescriptor.open(crypto, bobPrivate, bobPublic, "Bob", 5, alicePublic, "Mallory", blob), "another author name")
        val changed = blob.copyOf().also { it[2] = 9 }
        assertNull(SealedDescriptor.open(crypto, bobPrivate, bobPublic, "Bob", 5, alicePublic, "Alice", changed), "a changed session number")
    }
}
