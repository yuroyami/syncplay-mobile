package app.voice.net

import app.voice.crypto.hexOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StunTest {

    private val transaction = hexOf("b7e7a701bc34d686fa87dfae")

    @Test
    fun aBindingRequestIs20Bytes() {
        val request = Stun.bindingRequest(transaction)
        assertContentEquals(hexOf("000100002112a442b7e7a701bc34d686fa87dfae"), request)
    }

    @Test
    fun theXorMappedIpv4AddressOfRfc5769IsRead() {
        // RFC 5769, 2.2: 192.0.2.1 port 32853, with only the XOR-MAPPED-ADDRESS attribute kept.
        val response = hexOf("0101000c2112a442b7e7a701bc34d686fa87dfae" + "0020000800" + "01a147e112a643")
        val mapped = Stun.mappedAddress(response, response.size, transaction)
        assertEquals(UdpAddress(hexOf("c0000201"), 32853), mapped)
    }

    @Test
    fun theXorMappedIpv6AddressIsRead() {
        // RFC 5769, 2.3: 2001:db8:1234:5678:11:2233:4455:6677 port 32853.
        val response = hexOf(
            "010100182112a442b7e7a701bc34d686fa87dfae" + "00200014" + "0002a147" +
                "0113a9faa5d3f179bc25f4b5bed2b9d9",
        )
        val mapped = Stun.mappedAddress(response, response.size, transaction)
        assertEquals(UdpAddress(hexOf("20010db8123456780011223344556677"), 32853), mapped)
    }

    @Test
    fun anotherTransactionOrABrokenMessageIsIgnored() {
        val response = hexOf("0101000c2112a442b7e7a701bc34d686fa87dfae" + "0020000800" + "01a147e112a643")
        assertNull(Stun.mappedAddress(response, response.size, hexOf("000000000000000000000000")))
        assertNull(Stun.mappedAddress(response, 30, transaction))
        assertTrue(Stun.looksLikeStun(response, response.size))
        assertTrue(!Stun.looksLikeStun(ByteArray(40) { 1 }, 40))
    }

    @Test
    fun aServerAddressIsParsed() {
        assertEquals("stun.example.org" to 3478, Stun.parseServer("stun.example.org"))
        assertEquals("stun.example.org" to 19302, Stun.parseServer(" stun.example.org:19302 "))
        assertNull(Stun.parseServer("bad:port:x"))
        assertNull(Stun.parseServer(""))
    }
}
