package app.voice.net

import app.voice.crypto.hex
import app.voice.crypto.platformVoiceCrypto
import app.voice.protocol.Body
import app.voice.protocol.KeySchedule
import app.voice.protocol.PacketHeader
import app.voice.protocol.PacketType
import app.voice.protocol.StateEvent
import app.voice.protocol.VoiceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeerLinkTest {

    private val crypto = assertNotNull(platformVoiceCrypto())
    private val alicePrivate = hex("77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a")
    private val bobPrivate = hex("5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb")
    private val alicePublic = crypto.publicKeyOf(alicePrivate)
    private val bobPublic = crypto.publicKeyOf(bobPrivate)

    private val aliceAddress = UdpAddress(byteArrayOf(203.toByte(), 0, 113, 10), 50_000)
    private val bobAddress = UdpAddress(byteArrayOf(198.toByte(), 51, 100, 20), 40_000)
    private val deadAddress = UdpAddress(byteArrayOf(192.toByte(), 0, 2, 99), 1)

    private var now = 0L
    private val sent = mutableListOf<Triple<String, UdpAddress, ByteArray>>()
    private val bodies = mutableMapOf<String, MutableList<Body>>()
    private val noPath = mutableListOf<String>()
    private var aliceSent = 0
    private val budget = ProbeBudget(clock = { now })

    private fun peer(name: String, own: ByteArray, ownPublic: ByteArray, other: ByteArray) = PeerLink(
        peer = name,
        link = KeySchedule.link(crypto, own, ownPublic, 1, other, 1)!!,
        clock = { now },
        budget = budget,
        send = { to, bytes -> sent += Triple(name, to, bytes); if (name == "a") aliceSent++ },
        onBody = { bodies.getOrPut(name) { mutableListOf() } += it },
        keepalive = { Body.State(VoiceMode.Hear, StateEvent.None, 0, 0, 0) },
        onNoPath = { noPath += name },
    )

    /** Alice's link to Bob and Bob's link to Alice. Packets from "a" arrive from Alice's address. */
    private val a = peer("a", alicePrivate, alicePublic, bobPublic)
    private val b = peer("b", bobPrivate, bobPublic, alicePublic)

    /** Where each one's packets come from and arrive now. A test changes one to move that side to a new address. */
    private var aliceNow = aliceAddress
    private var bobNow = bobAddress

    /** True while nothing that side A sends arrives. */
    private var aliceUnheard = false

    /** Delivers what was sent to a live address, and drops the rest. */
    private fun deliver(drop: (ByteArray) -> Boolean = { false }) {
        while (sent.isNotEmpty()) {
            val (from, to, bytes) = sent.removeAt(0)
            if (drop(bytes) || (from == "a" && aliceUnheard)) continue
            when {
                from == "a" && to == bobNow -> b.onDatagram(aliceNow, bytes, bytes.size)
                from == "b" && to == aliceNow -> a.onDatagram(bobNow, bytes, bytes.size)
            }
        }
    }

    /** Both sides send a state every 2 seconds, as the loss reports of the controller do. */
    private fun runWithReports(untilMs: Long) {
        while (now < untilMs) {
            now += 50
            a.tick(); b.tick()
            if (now % 2_000 == 0L) {
                val _ = a.send(Body.State(VoiceMode.Hear, StateEvent.None, 0, 0, 0))
                val _ = b.send(Body.State(VoiceMode.Hear, StateEvent.None, 0, 0, 0))
            }
            deliver()
        }
    }

    private fun run(untilMs: Long, step: Long = 50, drop: (ByteArray) -> Boolean = { false }) {
        while (now < untilMs) {
            now += step
            a.tick(); b.tick()
            deliver(drop)
        }
    }

    @Test
    fun bothSidesFindThePathAndSoundPasses() {
        a.setCandidates(listOf(deadAddress, bobAddress))
        b.setCandidates(listOf(aliceAddress))
        run(1_000)
        assertEquals(LinkState.Connected, a.state)
        assertEquals(LinkState.Connected, b.state)
        assertEquals(bobAddress, a.path)
        assertEquals(aliceAddress, b.path)
        assertTrue(a.isSideA)
        assertTrue(a.send(Body.Sound(0, byteArrayOf(1))))
        deliver()
        assertEquals(Body.Sound(0, byteArrayOf(1)), bodies["b"]?.last())
    }

    @Test
    fun noPathAfterTenSecondsMeansCannotConnect() {
        a.setCandidates(listOf(deadAddress))
        run(9_950)
        assertEquals(LinkState.Connecting, a.state)
        val fast = aliceSent
        run(10_050)
        assertEquals(LinkState.CannotConnect, a.state)
        assertTrue("a" in noPath)
        assertTrue(fast in 45..55, "5 probes a second: $fast")
        val before = aliceSent
        run(40_050)
        assertEquals(2, aliceSent - before, "then one probe every 15 seconds")
        assertNull(a.path)
        assertTrue(!a.send(Body.Sound(0, byteArrayOf(1))))
    }

    @Test
    fun allProbesOfTheDeviceStayUnder20ASecond() {
        val many = (1..10).map { UdpAddress(byteArrayOf(192.toByte(), 0, 2, it.toByte()), 9) }
        a.setCandidates(many)
        run(1_000)
        assertTrue(aliceSent <= 20, "$aliceSent probes in one second")
    }

    @Test
    fun aSilentLinkIsLostAfter45SecondsAndProbesAgain() {
        a.setCandidates(listOf(bobAddress))
        b.setCandidates(listOf(aliceAddress))
        run(1_000)
        assertEquals(LinkState.Connected, a.state)
        run(60_000, drop = { true })
        assertTrue(a.state != LinkState.Connected)
        assertNull(a.path)
        run(80_000)
        assertEquals(LinkState.Connected, a.state, "found again by the slow probes")
    }

    @Test
    fun sideAFollowsAMemberThatMovedToANewAddress() {
        a.setCandidates(listOf(bobAddress))
        b.setCandidates(listOf(aliceAddress))
        runWithReports(3_000)
        assertTrue(a.isSideA)
        // The network of side B gives it a new address. Its packets still reach side A.
        bobNow = UdpAddress(byteArrayOf(198.toByte(), 51, 100, 21), 40_001)
        runWithReports(8_000)
        assertEquals(bobNow, a.path, "side A sends to the address that the member's packets come from")
        bodies.clear()
        assertTrue(a.send(Body.Sound(0, byteArrayOf(1))))
        deliver()
        assertEquals(Body.Sound(0, byteArrayOf(1)), bodies["b"]?.last())
    }

    @Test
    fun sideBGetsANewPathWhenSideAMoved() {
        a.setCandidates(listOf(bobAddress))
        b.setCandidates(listOf(aliceAddress))
        runWithReports(3_000)
        // The network of side A gives it a new address. Its packets still reach side B.
        aliceNow = UdpAddress(byteArrayOf(203.toByte(), 0, 113, 11), 50_001)
        runWithReports(8_000)
        assertEquals(aliceNow, b.path, "side B sends to the address that side A named again")
        bodies.clear()
        assertTrue(b.send(Body.Sound(0, byteArrayOf(2))))
        deliver()
        assertEquals(Body.Sound(0, byteArrayOf(2)), bodies["a"]?.last())
    }

    /** Side B lost its path and came back at a new address. Before the fix it never got a path again. */
    @Test
    fun aMemberThatLostItsPathAndMovedIsFoundAgain() {
        a.setCandidates(listOf(bobAddress))
        b.setCandidates(listOf(aliceAddress))
        run(3_000)
        // Nothing from side A arrives for a minute, and side B still reaches side A.
        aliceUnheard = true
        run(63_000)
        assertNull(b.path, "side B lost its path")
        assertEquals(LinkState.Connected, a.state, "side A still hears side B, so it keeps its path")
        // The network of side B works again, with a new address.
        aliceUnheard = false
        bobNow = UdpAddress(byteArrayOf(198.toByte(), 51, 100, 21), 40_001)
        run(80_000)
        assertEquals(LinkState.Connected, b.state)
        assertEquals(bobNow, a.path, "side A probed the address of the member's new probes")
        bodies.clear()
        assertTrue(a.send(Body.Sound(0, byteArrayOf(3))))
        assertTrue(b.send(Body.Sound(0, byteArrayOf(4))))
        deliver()
        assertEquals(Body.Sound(0, byteArrayOf(3)), bodies["b"]?.last())
        assertEquals(Body.Sound(0, byteArrayOf(4)), bodies["a"]?.last())
    }

    @Test
    fun aKeepaliveGoesOutEvery15Seconds() {
        a.setCandidates(listOf(bobAddress))
        b.setCandidates(listOf(aliceAddress))
        run(1_000)
        bodies.clear()
        run(31_000)
        val states = bodies["b"].orEmpty().filterIsInstance<Body.State>()
        assertEquals(2, states.size)
        assertEquals(LinkState.Connected, b.state)
    }

    @Test
    fun foreignOrBrokenDatagramsAreIgnored() {
        a.setCandidates(listOf(bobAddress))
        assertTrue(!b.onDatagram(aliceAddress, ByteArray(40), 40))
        val header = ByteArray(PacketHeader.SIZE + 20)
        PacketHeader(PacketType.Sound, 1234, 0).write(header, 0)
        assertTrue(!b.onDatagram(aliceAddress, header, header.size))
        assertNull(b.path)
    }

    @Test
    fun closeSaysGoodbye() {
        a.setCandidates(listOf(bobAddress))
        b.setCandidates(listOf(aliceAddress))
        run(1_000)
        a.close()
        deliver()
        val last = bodies["b"]?.last() as Body.State
        assertEquals(StateEvent.Goodbye, last.event)
        assertEquals(LinkState.Closed, b.state)
    }
}
