package app.voice

import app.voice.crypto.platformVoiceCrypto
import app.voice.engine.SoundOut
import app.voice.engine.VoiceDecoder
import app.voice.engine.VoiceEncoder
import app.voice.engine.VoiceSoundCore
import app.voice.audio.VoiceCapture
import app.voice.audio.VoicePlayout
import app.voice.audio.MicSource
import app.voice.net.LinkState
import app.voice.net.UdpAddress
import app.voice.protocol.Candidate
import app.voice.protocol.CandidateOrigin
import app.voice.protocol.ControlLine
import app.voice.protocol.VoiceMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Two clients in one room: chat goes through a fake server, datagrams through a fake network. */
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceControllerTest {

    private class Encoder : VoiceEncoder {
        override var bitrate = 32_000
        override fun encode(frame: FloatArray, out: ByteArray): Int { out[0] = 7; return 1 }
    }

    private class Decoder : VoiceDecoder {
        override fun decode(packet: ByteArray, length: Int, out: FloatArray) = out.fill(0.1f)
        override fun conceal(out: FloatArray) = out.fill(0f)
    }

    private class Capture : VoiceCapture {
        var onFrame: ((FloatArray) -> Unit)? = null
        override fun start(source: MicSource, onLost: (String) -> Unit, onFrame: (FloatArray) -> Unit) { this.onFrame = onFrame }
        override fun stop() { onFrame = null }
    }

    private class Playout : VoicePlayout {
        override fun start(pull: (FloatArray) -> Unit, onLost: () -> Unit) {}
        override fun stop() {}
    }

    /** Delivers datagrams between the clients' addresses. A blocked client gets nothing. */
    private inner class Network {
        val ends = mutableMapOf<UdpAddress, Transport>()
        val blocked = mutableSetOf<UdpAddress>()
    }

    private inner class Transport(private val net: Network, private val address: UdpAddress) : VoiceTransport {
        override var onDatagram: ((UdpAddress, ByteArray, Int) -> Unit)? = null
        override suspend fun open() { net.ends[address] = this }
        override suspend fun candidates() = listOf(Candidate(CandidateOrigin.Reflexive, address.ip, address.port)) to false
        override fun send(to: UdpAddress, bytes: ByteArray) {
            if (to in net.blocked) return
            net.ends[to]?.onDatagram?.invoke(address, bytes, bytes.size)
        }
        override fun close() { net.ends.remove(address) }
    }

    /** A room on a fake server: every chat line goes to every member, the sender included. */
    private class Room {
        val members = mutableMapOf<String, VoiceController>()
        val entries = mutableMapOf<String, String?>()
        val chat = mutableListOf<Pair<String, String>>()
        var dropLines = 0

        fun say(sender: String, text: String) {
            if (dropLines > 0) { dropLines--; return }
            chat += sender to text
            members.forEach { (_, c) -> c.onChat(sender, text) }
        }

        fun list() = members.values.forEach { it.onList(entries.toMap()) }
    }

    private val crypto = assertNotNull(platformVoiceCrypto())
    private val net = Network()
    private val room = Room()
    private val captures = mutableMapOf<String, Capture>()

    /** The check that each client handed over with each control line, in order. The real writer runs it before the write. */
    private val lineChecks = mutableMapOf<String, MutableList<() -> Boolean>>()

    private fun TestScope.client(name: String, last: Int): VoiceController {
        val address = UdpAddress(byteArrayOf(203.toByte(), 0, 113, last.toByte()), 50_000)
        val capture = Capture().also { captures[name] = it }
        val c = VoiceController(
            scope = backgroundScope,
            crypto = crypto,
            room = object : VoiceRoom {
                override fun sendControlLine(text: String, stillValid: () -> Boolean) {
                    lineChecks.getOrPut(name) { mutableListOf() } += stillValid
                    room.say(name, text)
                }
                override fun requestList() = room.list()
            },
            newTransport = { Transport(net, address) },
            newSound = { out: SoundOut, dropped: (VoiceMode) -> Unit ->
                VoiceSoundCore(backgroundScope, Encoder(), { Decoder() }, capture, Playout(), MovieSilence { null }, {}, { testScheduler.currentTime * 1000 }, out, dropped)
            },
            clock = { testScheduler.currentTime },
        )
        room.members[name] = c
        room.entries[name] = c.newConnection()
        c.onLoggedIn(name, chat = true, maxChatLength = 150)
        return c
    }

    @Test
    fun twoUsersConnectAndHearEachOther() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(LinkState.Connected, alice.members.value["bob"]?.link)
        assertEquals(LinkState.Connected, bob.members.value["alice"]?.link)
        assertTrue(room.chat.all { ControlLine.parse(it.second) != null }, "only control lines went through the chat")
        assertTrue(room.chat.size <= 4, "a request and an answer each, plus their echoes: ${room.chat.size}")

        alice.setRoute(OutputRoute.WiredHeadphones)
        alice.setMode(VoiceMode.Speak)
        captures.getValue("alice").onFrame?.invoke(FloatArray(960) { 0.5f })
        assertEquals(setOf("alice"), bob.talkers.value)
    }

    @Test
    fun aQueuedLineGoesStaleWhenItsSessionEnds() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000); runCurrent()
        val aliceLine = lineChecks.getValue("alice").last()
        val bobLine = lineChecks.getValue("bob").last()
        assertTrue(aliceLine(), "a line of the live session is still worth writing")
        assertTrue(bobLine(), "a line of the live session is still worth writing")

        alice.onRoomSwitch()
        bob.setMode(VoiceMode.Off)
        assertFalse(aliceLine(), "a room switch ends the session, so a line still in the queue must not reach the new room")
        assertFalse(bobLine(), "voice off ends the session, so a line still in the queue must not go out")
    }

    /** A join or a leave that every client learns at once, before the next `List` reply. */
    private fun Room.joinOrLeave() = members.values.forEach { it.onMembers(entries.toMap()) }

    @Test
    fun aMemberWithoutVoiceStopsEveryLineUntilItLeaves() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.entries["pat"] = null
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(15_000); runCurrent()
        assertEquals(emptyList(), room.chat, "no control line reaches the chat of pat")
        assertEquals(VoiceUnavailable.MembersWithoutVoice, alice.unavailable.value)
        assertEquals(listOf("pat"), alice.waitingFor.value)

        room.entries.remove("pat")
        room.joinOrLeave()
        advanceTimeBy(2_000); runCurrent()
        assertEquals(LinkState.Connected, alice.members.value["bob"]?.link)
        assertEquals(LinkState.Connected, bob.members.value["alice"]?.link)
        assertNull(alice.unavailable.value)
        assertEquals(emptyList(), alice.waitingFor.value)
    }

    @Test
    fun aLinkThatIsUpStaysUpWhenAMemberWithoutVoiceJoins() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000); runCurrent()
        val lines = room.chat.size

        room.entries["pat"] = null
        room.joinOrLeave()
        room.list()
        advanceTimeBy(30_000); runCurrent()
        assertEquals(LinkState.Connected, alice.members.value["bob"]?.link)
        assertEquals(lines, room.chat.size, "no new line while pat is in the room")
        assertNull(alice.unavailable.value, "voice works fully, so nothing waits")
    }

    @Test
    fun aLostControlLineIsSentAgain() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.list()
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(500); runCurrent()
        room.dropLines = 1
        alice.setMode(VoiceMode.Hear)
        advanceTimeBy(6_000); runCurrent()
        assertEquals(LinkState.Connected, alice.members.value["bob"]?.link)
        assertNull(alice.unavailable.value)
    }

    @Test
    fun noDirectPathShowsCannotConnect() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        net.blocked += UdpAddress(byteArrayOf(203.toByte(), 0, 113, 2), 50_000)
        net.blocked += UdpAddress(byteArrayOf(203.toByte(), 0, 113, 1), 50_000)
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(11_000); runCurrent()
        assertEquals(LinkState.CannotConnect, alice.members.value["bob"]?.link)
    }

    @Test
    fun aServerThatDropsTheEntryIsReported() = runTest {
        val alice = client("alice", 1)
        client("bob", 2)
        room.entries.keys.forEach { room.entries[it] = null }
        alice.setMode(VoiceMode.Hear)
        room.list()
        advanceTimeBy(100); runCurrent()
        assertEquals(VoiceUnavailable.HostTooOld, alice.unavailable.value)
    }

    @Test
    fun voiceOffClosesTheLinkOnBothSides() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000); runCurrent()
        alice.setMode(VoiceMode.Off)
        runCurrent()
        assertTrue(alice.members.value.isEmpty())
        assertTrue(bob.members.value["alice"] == null, "the goodbye closed it")
    }

    @Test
    fun aNewcomerReachesAGroupWithOneChatAnswer() = runTest {
        val amy = client("amy", 1)
        val bob = client("bob", 2)
        val cid = client("cid", 3)
        room.list()
        listOf(amy, bob, cid).forEach { it.setMode(VoiceMode.Hear) }
        advanceTimeBy(20_000); runCurrent()
        assertEquals(LinkState.Connected, cid.members.value["amy"]?.link)
        assertEquals(LinkState.Connected, cid.members.value["bob"]?.link)

        val dan = client("dan", 4)
        room.list()
        room.chat.clear()
        dan.setMode(VoiceMode.Hear)
        advanceTimeBy(15_000); runCurrent()
        listOf("amy", "bob", "cid").forEach { assertEquals(LinkState.Connected, dan.members.value[it]?.link, it) }
        val senders = room.chat.map { it.first }
        assertEquals(listOf("dan", "amy"), senders, "a request and one answer: ${room.chat}")
    }

    @Test
    fun aSixthVoiceUserIsToldThatVoiceIsFull() = runTest {
        val all = (1..6).map { client("user$it", it) }
        room.list()
        all.forEach {
            it.setMode(VoiceMode.Hear)
            advanceTimeBy(1_000); runCurrent()
        }
        advanceTimeBy(30_000); runCurrent()
        assertNull(all[4].unavailable.value, "five users fit")
        assertEquals(VoiceUnavailable.Full, all.last().unavailable.value)
    }

    @Test
    fun theDetailsShowThePathAndTheOwnAddress() = runTest {
        val alice = client("alice", 1)
        val bob = client("bob", 2)
        room.list()
        alice.setMode(VoiceMode.Hear)
        bob.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000); runCurrent()
        val details = alice.details()
        assertEquals(listOf("203.0.113.1:50000"), details.addresses)
        val member = details.members.single()
        assertEquals("bob", member.name)
        assertEquals(LinkState.Connected, member.link)
        assertEquals("203.0.113.2:50000", member.path)
        assertTrue(member.roundTripMs >= 0)
    }
}
