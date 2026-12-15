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
import app.voice.net.SendLevel
import app.voice.net.UdpAddress
import app.voice.protocol.Candidate
import app.voice.protocol.CandidateOrigin
import app.voice.protocol.VoiceMode
import app.voice.ui.applyHearLevel
import app.voice.ui.applySpeakLevel
import app.voice.ui.hearLevel
import app.voice.ui.pickVoiceMode
import app.voice.ui.speakLevel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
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
class VoiceRegressionTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.roomVoiceEnabled = true }


    private class Encoder : VoiceEncoder {
        override var bitrate = 32_000

        /** The loudest sample of the last frame that went to the encoder. */
        var lastPeak = 0f
        override fun encode(frame: FloatArray, out: ByteArray): Int { lastPeak = frame.max(); out[0] = 7; return 1 }
    }

    private val encoders = mutableMapOf<String, Encoder>()

    private class Decoder : VoiceDecoder {
        override fun decode(packet: ByteArray, length: Int, out: FloatArray) = out.fill(0.1f)
        override fun conceal(out: FloatArray) = out.fill(0f)
    }

    private class Capture : VoiceCapture {
        var onFrame: ((FloatArray) -> Unit)? = null
        override fun start(source: MicSource, onLost: (String) -> Unit, onFrame: (FloatArray) -> Unit) { this.onFrame = onFrame }
        override fun stop() { onFrame = null }
    }

    private val streams = mutableMapOf<String, Playout>()
    private class Playout : VoicePlayout {
        var sink: ((FloatArray) -> Unit)? = null
        override fun start(pull: (FloatArray) -> Unit, onLost: () -> Unit) { sink = pull }
        override fun stop() { sink = null }
    }

    /** Delivers datagrams between the clients' addresses. A blocked client gets nothing. */
    private inner class Network {
        val ends = mutableMapOf<UdpAddress, Transport>()
        val blocked = mutableSetOf<UdpAddress>()

        /** Every n-th datagram to an address is lost. */
        val loseEvery = mutableMapOf<UdpAddress, Int>()
        val sentTo = mutableMapOf<UdpAddress, Int>()

        /** How many more address lookups of a client find nothing. */
        val noAddresses = mutableMapOf<UdpAddress, Int>()
    }

    private inner class Transport(private val net: Network, private val address: UdpAddress) : VoiceTransport {
        override var onDatagram: ((UdpAddress, ByteArray, Int) -> Unit)? = null
        override suspend fun open() { net.ends[address] = this }
        override suspend fun candidates(): Pair<List<Candidate>, Boolean> {
            val left = net.noAddresses[address] ?: 0
            if (left > 0) {
                net.noAddresses[address] = left - 1
                return emptyList<Candidate>() to false
            }
            return listOf(Candidate(CandidateOrigin.Reflexive, address.ip, address.port)) to false
        }
        override fun send(to: UdpAddress, bytes: ByteArray) {
            if (to in net.blocked) return
            val count = (net.sentTo[to] ?: 0) + 1
            net.sentTo[to] = count
            val every = net.loseEvery[to]
            if (every != null && count % every == 0) return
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

    /** The voice log lines of each client. */
    private val logs = mutableMapOf<String, MutableList<String>>()

    /** The check that each client handed over with each control line, in order. The real writer runs it before the write. */
    private val lineChecks = mutableMapOf<String, MutableList<() -> Boolean>>()

    private fun addressOf(last: Int) = UdpAddress(byteArrayOf(203.toByte(), 0, 113, last.toByte()), 50_000)

    private fun TestScope.client(name: String, last: Int): VoiceController {
        val address = addressOf(last)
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
                VoiceSoundCore(backgroundScope, Encoder().also { encoders[name] = it }, { Decoder() }, capture, Playout().also { streams[name] = it }, MovieSilence { null }, {}, { testScheduler.currentTime * 1000 }, out, dropped)
            },
            clock = { testScheduler.currentTime },
            log = { logs.getOrPut(name) { mutableListOf() } += it },
        )
        room.members[name] = c
        room.entries[name] = c.newConnection()
        c.onLoggedIn(name, chat = true, maxChatLength = 150)
        return c
    }

    private fun TestScope.call(): Pair<VoiceController, VoiceController> {
        val a = client("alice", 1)
        val b = client("bob", 2)
        room.list()
        a.setRoute(OutputRoute.WiredHeadphones)
        a.setMode(VoiceMode.Speak)
        b.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000)
        assertEquals(LinkState.Connected, b.members.value["alice"]?.link)
        return a to b
    }

    private fun pullFirstAudio(): Float {
        repeat(4) { captures.getValue("alice").onFrame!!(FloatArray(960) { 0.5f }) }
        val samples = FloatArray(960)
        streams.getValue("bob").sink!!(samples)
        return samples.max()
    }

    @Test
    fun mutingBeforeTheFirstPacketMustSilenceTheSpeaker() = runTest {
        val (_, b) = call()
        b.setMuted("alice", true)
        assertTrue(b.members.value.getValue("alice").muted)
        assertEquals(0f, pullFirstAudio())
    }

    @Test
    fun perMemberVolumeBeforeTheFirstPacketMustApply() = runTest {
        val (_, b) = call()
        b.setVolume("alice", 25)
        assertEquals(0.025f, pullFirstAudio(), 0.0001f)
    }

    @Test
    fun aReconnectedListenerNeedsAnOutput() = runTest {
        val (_, b) = call()
        b.onDisconnected()
        room.entries["bob"] = b.newConnection()
        b.onLoggedIn("bob", true, 150)
        room.list()
        advanceTimeBy(3_000)
        assertEquals(LinkState.Connected, b.members.value["alice"]?.link)
        assertEquals(VoiceMode.Hear, b.mode.value)
        assertNotNull(streams.getValue("bob").sink)
    }

    /** Before the fix the sound core forgot it at the reconnect, and the voices played while the Hear slider showed 0. */
    @Test
    fun hearingNobodyStaysAfterAReconnect() = runTest {
        val (_, b) = call()
        b.setRoute(OutputRoute.WiredHeadphones)
        b.setMode(VoiceMode.Speak)
        b.setHearNobody(true)
        b.onDisconnected()
        room.entries["bob"] = b.newConnection()
        b.onLoggedIn("bob", true, 150)
        room.list()
        advanceTimeBy(3_000)
        assertEquals(LinkState.Connected, b.members.value["alice"]?.link)
        assertTrue(b.hearNobody.value)
        assertEquals(0f, pullFirstAudio(), "the Hear slider is still at 0")
    }

    /** The count line is what a failed phone test is read from, so its numbers must be right. */
    @Test
    fun theLogCountsWhatEachSideSentAndGot() = runTest {
        call()
        talk(25_000, "bob")
        val tenSeconds = 499..501
        val sender = logs.getValue("alice").last { "microphone" in it }
        val sent = assertNotNull(Regex("Speak, OpenMicrophone, send level Full: microphone (\\d+) frames, sent (\\d+),").find(sender), sender)
        assertTrue(sent.groupValues[1].toInt() in tenSeconds && sent.groupValues[2].toInt() in tenSeconds, sender)
        val listener = logs.getValue("bob").last { "microphone" in it }
        val got = assertNotNull(Regex("with a voice (\\d+) \\| alice: Connected, -?\\d+ ms, got (\\d+), lost 0,").find(listener), listener)
        assertTrue(got.groupValues[1].toInt() in tenSeconds && got.groupValues[2].toInt() in tenSeconds, listener)
        assertTrue("mode Off -> Hear" in logs.getValue("bob"))
        assertTrue(logs.getValue("bob").any { it.startsWith("link to alice: ") && it.endsWith("-> Connected") }, logs.getValue("bob").toString())
    }

    @Test
    fun aDefaultListenerSelectedBeforeHelloNeedsAnOutput() = runTest {
        val b = client("bob", 2)
        b.onDisconnected()
        b.setMode(VoiceMode.Hear)
        room.entries["bob"] = b.newConnection()
        b.onLoggedIn("bob", true, 150)
        room.list()
        advanceTimeBy(2_000)
        assertEquals(VoiceMode.Hear, b.mode.value)
        assertNotNull(streams.getValue("bob").sink)
    }

    @Test
    fun aVoiceSlotIsReusableWhenTheFifthMemberTurnsVoiceOff() = runTest {
        val all = (1..5).map { client("user$it", it) }
        room.list()
        all.forEach {
            it.setMode(VoiceMode.Hear)
            advanceTimeBy(1_500)
        }
        advanceTimeBy(70_000)
        assertTrue(all.all { it.members.value.size == 4 })
        all.last().setMode(VoiceMode.Off)
        advanceTimeBy(2_000)
        val sixth = client("user6", 6)
        room.list()
        sixth.setMode(VoiceMode.Hear)
        advanceTimeBy(30_000)
        assertEquals(4, sixth.members.value.size, "Current status is ${sixth.unavailable.value}")
    }

    @Test
    fun aNewTalkSpurtCanStartBetweenOldFrameBoundaries() {
        val buffer = app.voice.audio.JitterBuffer()
        repeat(3) { buffer.push(it * 960L, byteArrayOf(1)) }
        buffer.pop()
        buffer.talkEnded()
        // The capture clock advances by an extra 10 ms during a quick release and re-press.
        repeat(3) { buffer.push(3_360L + it * 960L, byteArrayOf(2)) }
        val played = List(12) { buffer.pop() }
        assertTrue(played.any { it is app.voice.audio.Playout.Packet && it.bytes.first().toInt() == 2 }, played.toString())
    }

    /** Alice talks with an open microphone while bob and carol play, for [ms] milliseconds. */
    private fun TestScope.talk(ms: Int, vararg listeners: String) {
        repeat(ms / 20) {
            captures.getValue("alice").onFrame?.invoke(FloatArray(960) { 0.5f })
            listeners.forEach { streams.getValue(it).sink?.invoke(FloatArray(960)) }
            advanceTimeBy(20)
        }
    }

    private fun lastHeard(name: String): Float = FloatArray(960).also { streams.getValue(name).sink!!(it) }.max()

    private fun TestScope.trio(): Triple<VoiceController, VoiceController, VoiceController> {
        val a = client("alice", 1)
        val b = client("bob", 2)
        val c = client("carol", 3)
        room.list()
        a.setRoute(OutputRoute.WiredHeadphones)
        a.setMode(VoiceMode.Speak)
        b.setMode(VoiceMode.Hear)
        c.setMode(VoiceMode.Hear)
        advanceTimeBy(5_000)
        assertEquals(LinkState.Connected, b.members.value["alice"]?.link)
        assertEquals(LinkState.Connected, c.members.value["alice"]?.link)
        return Triple(a, b, c)
    }

    @Test
    fun aListenerWithAWeakLinkGetsNoSoundButTheOthersStillDo() = runTest {
        val (a, _, _) = trio()
        net.loseEvery[addressOf(3)] = 2
        talk(14_000, "bob", "carol")
        assertEquals(SendLevel.Full, a.details().sending, "carol's weak link must not silence alice for bob")
        assertEquals(0.1f, lastHeard("bob"), 0.0001f)
        assertEquals(0f, lastHeard("carol"), "carol's own link is too weak for sound")
    }

    @Test
    fun theSendLevelRisesAtOnceWhenTheWeakestListenerLeaves() = runTest {
        val (a, _, c) = trio()
        net.loseEvery[addressOf(3)] = 4
        talk(9_000, "bob", "carol")
        assertEquals(SendLevel.Reduced, a.details().sending, "a quarter of carol's sound is lost")
        c.setMode(VoiceMode.Off)
        runCurrent()
        assertEquals(SendLevel.Full, a.details().sending, "only bob is left, and his link is good")
    }

    @Test
    fun voiceLooksForItsAddressesAgainAfterItFoundNone() = runTest {
        net.noAddresses[addressOf(2)] = 1
        val a = client("alice", 1)
        val b = client("bob", 2)
        room.list()
        a.setMode(VoiceMode.Hear)
        b.setMode(VoiceMode.Hear)
        advanceTimeBy(2_000)
        assertEquals(VoiceUnavailable.NetworkBlocked, b.unavailable.value)
        advanceTimeBy(16_000)
        assertNull(b.unavailable.value)
        assertEquals(LinkState.Connected, b.members.value["alice"]?.link)
    }

    @Test
    fun holdToTalkEndsWhenTheWindowLosesFocus() = runTest {
        val a = client("alice", 1)
        a.setMode(VoiceMode.Speak)
        a.setTalkHeld(true)
        advanceTimeBy(200)
        assertNotNull(captures.getValue("alice").onFrame, "the held key opens the microphone")
        a.windowFocusChanged(false)
        assertNull(captures.getValue("alice").onFrame, "the key release went to another window, so focus loss closes the microphone")
    }

    @Test
    fun aLateMicrophoneAnswerDoesNotUndoALaterChoice() = runTest {
        val b = client("bob", 2)
        b.setMode(VoiceMode.Hear)
        val answer = CompletableDeferred<Boolean>()
        val voice = RoomVoice(b, MutableStateFlow(OutputRoute.Unknown), askMicrophone = { answer.await() }, release = {})
        backgroundScope.launch {
            pickVoiceMode(voice, VoiceMode.Speak, consented = { true }, onScreen = { true }, askConsent = {}, refused = {})
        }
        runCurrent()
        // The system question is open, and the notification turns voice off.
        b.setMode(VoiceMode.Off)
        answer.complete(true)
        runCurrent()
        assertEquals(VoiceMode.Off, b.mode.value)
    }

    @Test
    fun aMicrophoneAnswerThatComesAwayFromTheScreenChangesNothing() = runTest {
        val b = client("bob", 2)
        b.setMode(VoiceMode.Hear)
        val voice = RoomVoice(b, MutableStateFlow(OutputRoute.Unknown), askMicrophone = { true }, release = {})
        pickVoiceMode(voice, VoiceMode.Speak, consented = { true }, onScreen = { false }, askConsent = {}, refused = {})
        assertEquals(VoiceMode.Hear, b.mode.value)
    }

    // ---- The voice panel ----

    private fun TestScope.panelVoice(c: VoiceController) =
        RoomVoice(c, MutableStateFlow(OutputRoute.WiredHeadphones), askMicrophone = { true }, release = {})

    private suspend fun pickFor(voice: RoomVoice, next: VoiceMode) =
        pickVoiceMode(voice, next, consented = { true }, onScreen = { true }, askConsent = {}, refused = {})

    @Test
    fun speakingWhileHearingNobodyPlaysTheVoicesSilent() = runTest {
        val (_, b) = call()
        b.setRoute(OutputRoute.WiredHeadphones)
        b.setMode(VoiceMode.Speak)
        b.setHearNobody(true)
        assertTrue(b.hearNobody.value)
        assertEquals(0f, pullFirstAudio(), "the Hear slider at 0 silences the voices")
        b.setMode(VoiceMode.Hear)
        assertFalse(b.hearNobody.value, "only speak mode can hear nobody")
    }

    @Test
    fun hearNobodyNeedsSpeakMode() = runTest {
        val b = client("bob", 2)
        b.setMode(VoiceMode.Hear)
        b.setHearNobody(true)
        assertFalse(b.hearNobody.value)
    }

    @Test
    fun theSlidersSetTheVoiceMode() = runTest {
        val a = client("alice", 1)
        val voice = panelVoice(a)
        val saved = mutableListOf<Int>()
        // Speak from off: the microphone opens, and the Hear slider stays at 0.
        applySpeakLevel(a, 80, { saved += it }, { pickFor(voice, it) })
        assertEquals(VoiceMode.Speak, a.mode.value)
        assertTrue(a.hearNobody.value)
        assertEquals(0, hearLevel(a.mode.value, a.hearNobody.value, 100))
        assertEquals(80, speakLevel(a.mode.value, 80))
        // Hear above 0 while speaking: the voices play again, at the new volume.
        applyHearLevel(a, 60, { saved += it }, { pickFor(voice, it) })
        assertEquals(VoiceMode.Speak, a.mode.value)
        assertFalse(a.hearNobody.value)
        assertEquals(60, a.voiceVolume)
        // Speak to 0: the microphone closes, hearing stays.
        applySpeakLevel(a, 0, { saved += it }, { pickFor(voice, it) })
        assertEquals(VoiceMode.Hear, a.mode.value)
        // Hear to 0 without speak: voice turns off.
        applyHearLevel(a, 0, { saved += it }, { pickFor(voice, it) })
        assertEquals(VoiceMode.Off, a.mode.value)
        assertEquals(listOf(80, 60), saved, "a 0 is never saved as a level")
    }

    @Test
    fun bothSlidersAtZeroTurnVoiceOff() = runTest {
        val a = client("alice", 1)
        val voice = panelVoice(a)
        applySpeakLevel(a, 50, {}, { pickFor(voice, it) })
        assertTrue(a.hearNobody.value)
        applySpeakLevel(a, 0, {}, { pickFor(voice, it) })
        assertEquals(VoiceMode.Off, a.mode.value, "speak at 0 while hearing nobody leaves both at 0")
    }

    @Test
    fun hearAboveZeroFromOffStartsHearMode() = runTest {
        val a = client("alice", 1)
        val voice = panelVoice(a)
        applyHearLevel(a, 120, {}, { pickFor(voice, it) })
        assertEquals(VoiceMode.Hear, a.mode.value)
        assertEquals(120, a.voiceVolume)
    }

    @Test
    fun theMicrophoneLevelScalesWhatIsSent() = runTest {
        val (a, _) = call()
        a.setMicGain(50)
        repeat(4) { captures.getValue("alice").onFrame!!(FloatArray(960) { 0.5f }) }
        assertEquals(0.25f, encoders.getValue("alice").lastPeak, 0.0001f)
    }

    @Test
    fun aLevelAbove100IsClippedToTheSampleRange() {
        val frame = floatArrayOf(0.5f, -0.8f, 0.1f)
        VoiceSoundCore.applyGain(frame, 200)
        assertEquals(listOf(1f, -1f, 0.2f), frame.toList())
    }
}
