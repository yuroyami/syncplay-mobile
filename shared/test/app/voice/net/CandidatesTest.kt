package app.voice.net

import app.voice.protocol.CandidateOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CandidatesTest {

    private fun v4(a: Int, b: Int, c: Int, d: Int) = byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte())

    @Test
    fun privateIpv4RangesAreKnown() {
        assertTrue(isPrivateIpv4(v4(10, 1, 2, 3)))
        assertTrue(isPrivateIpv4(v4(172, 16, 0, 1)))
        assertTrue(isPrivateIpv4(v4(172, 31, 255, 1)))
        assertTrue(isPrivateIpv4(v4(192, 168, 1, 20)))
        assertFalse(isPrivateIpv4(v4(172, 32, 0, 1)))
        assertFalse(isPrivateIpv4(v4(203, 0, 113, 1)))
        assertFalse(isPrivateIpv4(v4(127, 0, 0, 1)))
        assertFalse(isPrivateIpv4(ByteArray(16)))
    }

    @Test
    fun theCarrierNatRangeIsKnown() {
        assertTrue(isSharedIpv4(v4(100, 64, 0, 1)))
        assertTrue(isSharedIpv4(v4(100, 127, 255, 1)))
        assertFalse(isSharedIpv4(v4(100, 128, 0, 1)))
        assertFalse(isSharedIpv4(v4(100, 63, 0, 1)))
    }

    @Test
    fun theListKeepsPublicFirstThenIpv6ThenTheLocalNetwork() {
        val list = candidateList(
            publicIpv4 = UdpAddress(v4(203, 0, 113, 1), 40_000),
            mapped = UdpAddress(v4(203, 0, 113, 1), 41_000),
            ipv6 = listOf(ByteArray(16) { 0x20 }),
            ipv6Port = 50_006,
            local = listOf(v4(192, 168, 1, 20)),
            ipv4Port = 50_004,
        )
        assertEquals(
            listOf(CandidateOrigin.Mapped, CandidateOrigin.Reflexive, CandidateOrigin.Host, CandidateOrigin.Host),
            list.map { it.origin },
        )
        assertEquals(listOf(41_000, 40_000, 50_006, 50_004), list.map { it.port })
    }

    @Test
    fun aMappedPortEqualToTheStunPortIsNotRepeated() {
        val stun = UdpAddress(v4(203, 0, 113, 1), 40_000)
        val list = candidateList(stun, mapped = stun, ipv6 = emptyList(), ipv6Port = 0, local = emptyList(), ipv4Port = 0)
        assertEquals(1, list.size)
    }
}
