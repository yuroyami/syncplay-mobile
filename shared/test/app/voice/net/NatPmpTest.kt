package app.voice.net

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** NAT-PMP, RFC 6886: the byte layouts of section 3.2 and 3.3. */
class NatPmpTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test
    fun theAddressRequestIsTwoBytes() {
        assertContentEquals(bytes(0, 0), NatPmp.addressRequest())
    }

    @Test
    fun theMappingRequestHoldsThePortsAndTheLifetime() {
        assertContentEquals(
            bytes(0, 1, 0, 0, 0xC3, 0x50, 0xC3, 0x50, 0, 0, 0x1C, 0x20),
            NatPmp.mapRequest(internalPort = 50_000, externalPort = 50_000, lifetimeSeconds = 7_200),
        )
    }

    @Test
    fun anAddressAnswerGivesTheExternalAddress() {
        val answer = bytes(0, 128, 0, 0, 0, 0, 0, 9, 203, 0, 113, 7)
        assertContentEquals(bytes(203, 0, 113, 7), NatPmp.readAddress(answer, answer.size))
    }

    @Test
    fun aMappingAnswerGivesTheExternalPortAndTheLifetime() {
        val answer = bytes(0, 129, 0, 0, 0, 0, 0, 9, 0xC3, 0x50, 0xC3, 0x51, 0, 0, 0x1C, 0x20)
        assertEquals(NatPmp.Mapping(internalPort = 50_000, externalPort = 50_001, lifetimeSeconds = 7_200), NatPmp.readMapping(answer, answer.size))
    }

    @Test
    fun anErrorAnswerIsRefused() {
        val answer = bytes(0, 129, 0, 3, 0, 0, 0, 9, 0xC3, 0x50, 0, 0, 0, 0, 0, 0)
        assertNull(NatPmp.readMapping(answer, answer.size))
        assertNull(NatPmp.readAddress(bytes(0, 128, 0, 2), 4))
    }

    @Test
    fun theGatewayGuessIsTheFirstAddressOfTheLocalNetwork() {
        assertContentEquals(bytes(192, 168, 1, 1), NatPmp.gatewayGuess(bytes(192, 168, 1, 20)))
    }

    @Test
    fun onlyAnAnswerFromTheGatewayPortLooksLikeNatPmp() {
        assertEquals(true, NatPmp.looksLikeAnswer(bytes(0, 129, 0, 0), 4, fromPort = 5351))
        assertEquals(false, NatPmp.looksLikeAnswer(bytes(0, 129, 0, 0), 4, fromPort = 5352))
        assertEquals(false, NatPmp.looksLikeAnswer(bytes(1, 129, 0, 0), 4, fromPort = 5351))
    }
}
