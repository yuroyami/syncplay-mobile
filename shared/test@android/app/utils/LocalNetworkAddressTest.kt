package app.utils

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkAddressTest {
    // An address literal needs no name lookup.
    private fun private(address: String) = isPrivateAddress(InetAddress.getByName(address))

    @Test
    fun theHomeAndOfficeRangesAreLocal() {
        listOf("192.168.1.20", "10.0.0.5", "172.16.4.1", "172.31.255.254").forEach { assertTrue(private(it), it) }
    }

    @Test
    fun theLinkLocalSharedAndMulticastRangesAreLocal() {
        listOf("169.254.10.1", "100.64.0.1", "100.127.255.254", "224.0.0.251").forEach { assertTrue(private(it), it) }
    }

    @Test
    fun theIpv6LocalRangesAreLocal() {
        listOf("fe80::1", "fd12:3456:789a::1", "fc00::1", "ff02::fb").forEach { assertTrue(private(it), it) }
    }

    @Test
    fun thisDeviceIsNotTheLocalNetwork() {
        listOf("127.0.0.1", "::1", "0.0.0.0").forEach { assertFalse(private(it), it) }
    }

    @Test
    fun aPublicAddressIsNotLocal() {
        listOf("8.8.8.8", "100.63.255.255", "100.128.0.1", "172.32.0.1", "2001:4860:4860::8888").forEach { assertFalse(private(it), it) }
    }
}
