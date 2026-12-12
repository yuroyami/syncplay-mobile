package app.voice.net

import app.voice.protocol.BigEndian
import kotlinx.coroutines.runBlocking
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The voice socket against a fake PCP router on the loopback address: the grant, the renewal and the removal. */
class VoiceNetworkRouterTest {

    private val loopback = byteArrayOf(127, 0, 0, 1)
    private val granted = UdpAddress(byteArrayOf(203.toByte(), 0, 113, 9), 40_000)

    /**
     * A PCP router that grants [granted] for [lifetime] seconds and keeps each request. Before each
     * grant, a stranger on another port sends a forged grant of port 50001 with the right nonce.
     */
    private inner class FakeRouter(private val lifetime: Long) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getLoopbackAddress())
        val requests = LinkedBlockingQueue<ByteArray>()
        private val stranger = DatagramSocket(0, InetAddress.getLoopbackAddress())

        init {
            thread(isDaemon = true) {
                val buffer = ByteArray(1_100)
                while (true) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    runCatching { socket.receive(packet) }.onFailure { return@thread }
                    val request = packet.data.copyOf(packet.length)
                    requests += request
                    if (request[0].toInt() != 2 || BigEndian.get(request, 4, 4) == 0L) continue
                    val _ = runCatching {
                        stranger.send(DatagramPacket(grant(request, 50_001), 60, packet.socketAddress))
                        Thread.sleep(50)
                        socket.send(DatagramPacket(grant(request, granted.port), 60, packet.socketAddress))
                    }
                }
            }
        }

        val address get() = UdpAddress(loopback, socket.localPort)

        private fun grant(request: ByteArray, port: Int): ByteArray {
            val out = ByteArray(60)
            out[0] = 2
            out[1] = 0x81.toByte()
            BigEndian.put(out, 4, lifetime, 4)
            request.copyInto(out, 24, 24, 42)
            BigEndian.put(out, 42, port.toLong(), 2)
            out[54] = -1
            out[55] = -1
            granted.ip.copyInto(out, 56)
            return out
        }

        override fun close() {
            socket.close()
            stranger.close()
        }
    }

    private companion object {
        /** Longer than the app's own wait, so a busy test machine does not miss the grant. */
        const val MAP_WAIT_MS = 10_000L
    }

    @Test
    fun theMappingIsRenewedBeforeItsLifetimeEnds() = runBlocking {
        FakeRouter(lifetime = 8).use { router ->
            val network = VoiceNetwork()
            try {
                network.open()
                assertEquals(granted, network.mapPort(router.address, client = loopback, timeoutMs = MAP_WAIT_MS), "the router's grant, not the forged one")
                val first = router.requests.take()
                val renewal = assertNotNull(router.requests.poll(7, TimeUnit.SECONDS), "a renewal before an 8-second grant ends")
                assertContentEquals(first.copyOfRange(24, 36), renewal.copyOfRange(24, 36), "the same nonce")
                assertEquals(7_200L, BigEndian.get(renewal, 4, 4), "the full lifetime again")
                assertEquals(granted.port.toLong(), BigEndian.get(renewal, 42, 2), "the granted port")
            } finally {
                network.close()
            }
        }
    }

    @Test
    fun closingRemovesTheMapping() = runBlocking {
        FakeRouter(lifetime = 7_200).use { router ->
            val network = VoiceNetwork()
            network.open()
            assertEquals(granted, network.mapPort(router.address, client = loopback, timeoutMs = MAP_WAIT_MS))
            val first = router.requests.take()
            network.close()
            val removal = assertNotNull(router.requests.poll(3, TimeUnit.SECONDS), "a removal after the close")
            assertContentEquals(first.copyOfRange(24, 36), removal.copyOfRange(24, 36), "the same nonce")
            assertEquals(0L, BigEndian.get(removal, 4, 4), "a lifetime of 0")
            assertEquals(0L, BigEndian.get(removal, 42, 2), "no suggested port")
        }
    }
}
