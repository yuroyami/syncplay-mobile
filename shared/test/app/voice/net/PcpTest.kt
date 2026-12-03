package app.voice.net

import app.voice.protocol.BigEndian
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** PCP, RFC 6887: the MAP request and the checks on its answer (sections 7, 8.3 and 11). */
class PcpTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val nonce = ByteArray(12) { (it + 1).toByte() }

    /** A MAP answer as a router sends it. */
    private fun answer(
        code: Int = 0,
        lifetime: Long = 7_200,
        nonce: ByteArray = this.nonce,
        internalPort: Int = 50_000,
        externalPort: Int = 40_000,
        opcode: Int = 0x81,
    ): ByteArray {
        val out = ByteArray(60)
        out[0] = 2
        out[1] = opcode.toByte()
        out[3] = code.toByte()
        BigEndian.put(out, 4, lifetime, 4)
        nonce.copyInto(out, 24)
        out[36] = 17
        BigEndian.put(out, 40, internalPort.toLong(), 2)
        BigEndian.put(out, 42, externalPort.toLong(), 2)
        bytes(0xFF, 0xFF, 203, 0, 113, 9).copyInto(out, 54)
        return out
    }

    @Test
    fun theMapRequestHoldsTheClientTheNonceAndThePorts() {
        val request = Pcp.mapRequest(
            client = bytes(192, 168, 1, 20),
            nonce = nonce,
            internalPort = 50_000,
            suggestedPort = 50_000,
            suggestedIp = null,
            lifetimeSeconds = 7_200,
        )
        val expected = bytes(
            2, 1, 0, 0, 0, 0, 0x1C, 0x20,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 192, 168, 1, 20,
            1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12,
            17, 0, 0, 0,
            0xC3, 0x50, 0xC3, 0x50,
            0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 0, 0, 0, 0,
        )
        assertContentEquals(expected, request)
    }

    @Test
    fun aGrantGivesThePublicAddressAndTheLifetime() {
        val granted = assertIs<Pcp.Answer.Granted>(Pcp.readMapAnswer(answer(), 60, nonce, internalPort = 50_000))
        assertEquals(UdpAddress(bytes(203, 0, 113, 9), 40_000), granted.external)
        assertEquals(7_200L, granted.lifetimeSeconds)
    }

    @Test
    fun anAnswerToAnotherRequestIsIgnored() {
        assertNull(Pcp.readMapAnswer(answer(nonce = ByteArray(12)), 60, nonce, 50_000), "another nonce")
        assertNull(Pcp.readMapAnswer(answer(internalPort = 50_001), 60, nonce, 50_000), "another internal port")
        assertNull(Pcp.readMapAnswer(answer(opcode = 0x01), 60, nonce, 50_000), "a request, not an answer")
        assertNull(Pcp.readMapAnswer(answer(), 56, nonce, 50_000), "too short")
        assertNull(Pcp.readMapAnswer(answer() + ByteArray(2), 62, nonce, 50_000), "not a multiple of 4 bytes")
    }

    @Test
    fun anErrorAnswerIsARefusal() {
        val refused = assertIs<Pcp.Answer.Refused>(Pcp.readMapAnswer(answer(code = 2), 60, nonce, 50_000))
        assertEquals(2, refused.code)
    }
}
