package app.voice.net

import app.voice.protocol.BigEndian
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The router mapping: PCP first, the NAT-PMP fallback, the renewal, the removal and the renewal times. */
class PortMappingTest {

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    private val mapping = RouterMapping(client = bytes(192, 168, 1, 20), internalPort = 50_000, nonce = ByteArray(12) { (it + 1).toByte() })

    /** A PCP grant of 203.0.113.9:[port], as the router sends it. */
    private fun pcpAnswer(port: Int = 40_000, lifetime: Long = 7_200, code: Int = 0): ByteArray {
        val out = ByteArray(60)
        out[0] = 2
        out[1] = 0x81.toByte()
        out[3] = code.toByte()
        BigEndian.put(out, 4, lifetime, 4)
        mapping.nonce.copyInto(out, 24)
        out[36] = 17
        BigEndian.put(out, 40, 50_000, 2)
        BigEndian.put(out, 42, port.toLong(), 2)
        bytes(0xFF, 0xFF, 203, 0, 113, 9).copyInto(out, 54)
        return out
    }

    private val natPmpOnly = bytes(0, 0, 0, 1, 0, 0, 0, 9)
    private val natPmpAddress = bytes(0, 128, 0, 0, 0, 0, 0, 9, 203, 0, 113, 7)
    private val natPmpMapping = bytes(0, 129, 0, 0, 0, 0, 0, 9, 0xC3, 0x50, 0xC3, 0x51, 0, 0, 0x0E, 0x10)

    private fun versions(datagrams: List<ByteArray>) = datagrams.map { it[0].toInt() }

    @Test
    fun theFirstTryIsPcpAndALaterTryAddsNatPmp() {
        val request = mapping.request()
        assertEquals(listOf(2), versions(request.nextTry()), "PCP first")
        assertEquals(listOf(2, 0, 0), versions(request.nextTry()), "after a silent try, PCP and both NAT-PMP requests")
    }

    @Test
    fun aNatPmpRouterGetsTheRequestAgainInNatPmpForm() {
        val request = mapping.request()
        request.nextTry()
        assertEquals(MappingResult.TryNatPmp, request.read(natPmpOnly, natPmpOnly.size))
        assertEquals(listOf(0, 0), versions(request.nextTry()))
        assertNull(request.read(natPmpAddress, natPmpAddress.size), "the mapping answer is still missing")
        val grant = assertIs<MappingResult.Granted>(request.read(natPmpMapping, natPmpMapping.size)).grant
        assertEquals(UdpAddress(bytes(203, 0, 113, 7), 50_001), grant.external)
        assertEquals(3_600, grant.lifetimeSeconds)
        assertFalse(grant.pcp)
    }

    @Test
    fun aPcpGrantOrRefusalEndsTheRequest() {
        val grant = assertIs<MappingResult.Granted>(mapping.request().read(pcpAnswer(), 60)).grant
        assertEquals(UdpAddress(bytes(203, 0, 113, 9), 40_000), grant.external)
        assertTrue(grant.pcp)
        assertEquals(MappingResult.Refused, mapping.request().read(pcpAnswer(code = 2), 60))
        assertEquals(MappingResult.Refused, mapping.request().read(pcpAnswer(lifetime = 0), 60), "a grant for no time is no grant")
    }

    @Test
    fun anAbsurdLifetimeCountsAsADay() {
        val grant = assertIs<MappingResult.Granted>(mapping.request().read(pcpAnswer(lifetime = 0xFFFF_FFFF), 60)).grant
        assertEquals(86_400, grant.lifetimeSeconds)
    }

    @Test
    fun aPcpRenewalAsksForTheGrantedAddressAndTheRemovalForNothing() {
        mapping.grant = Grant(UdpAddress(bytes(203, 0, 113, 9), 40_000), 7_200, pcp = true)
        val renewal = mapping.request().nextTry().single()
        assertContentEquals(mapping.nonce, renewal.copyOfRange(24, 36), "the same nonce")
        assertEquals(40_000L, BigEndian.get(renewal, 42, 2), "the granted port")
        assertContentEquals(bytes(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xFF, 0xFF, 203, 0, 113, 9), renewal.copyOfRange(44, 60), "the granted address")

        val removal = assertNotNull(mapping.removal())
        assertContentEquals(mapping.nonce, removal.copyOfRange(24, 36), "the same nonce")
        assertEquals(0L, BigEndian.get(removal, 4, 4), "a lifetime of 0")
        assertEquals(0L, BigEndian.get(removal, 42, 2), "no suggested port")
    }

    @Test
    fun aNatPmpRenewalAsksForTheGrantedPortAndTheRemovalStaysNatPmp() {
        mapping.grant = Grant(UdpAddress(bytes(203, 0, 113, 7), 50_001), 3_600, pcp = false)
        val request = mapping.request()
        request.nextTry()
        request.read(natPmpOnly, natPmpOnly.size)
        val map = request.nextTry().last()
        assertEquals(50_001L, BigEndian.get(map, 6, 2), "the granted port")
        assertContentEquals(NatPmp.removeRequest(50_000), mapping.removal())
    }

    @Test
    fun theFirstRenewalFallsBetweenHalfAndFiveEighthsOfTheLifetime() {
        assertEquals(3_600_000L, renewalAtMs(7_200_000, attempt = 0, random = 0.0, lastRequestMs = 0))
        assertEquals(4_499_999L, renewalAtMs(7_200_000, attempt = 0, random = 0.999_999_9, lastRequestMs = 0))
    }

    @Test
    fun aMissedRenewalMovesCloserToTheEnd() {
        assertEquals(5_400_000L, renewalAtMs(7_200_000, attempt = 1, random = 0.0, lastRequestMs = 3_600_000))
        assertEquals(6_300_000L, renewalAtMs(7_200_000, attempt = 2, random = 0.0, lastRequestMs = 5_400_000))
    }

    @Test
    fun renewalsStayFourSecondsApartAndStopAtTheEnd() {
        assertEquals(48_000L, renewalAtMs(60_000, attempt = 1, random = 0.0, lastRequestMs = 44_000))
        assertNull(renewalAtMs(8_000, attempt = 1, random = 0.0, lastRequestMs = 4_500), "the gap reaches past the end")
    }
}
