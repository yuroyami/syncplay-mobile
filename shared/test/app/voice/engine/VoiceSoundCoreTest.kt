package app.voice.engine

import app.voice.EngineGain
import app.voice.MovieSilence
import app.voice.OutputRoute
import app.voice.SpeakStyle
import app.voice.audio.VoiceCapture
import app.voice.audio.VoicePlayout
import app.voice.audio.MicSource
import app.voice.net.SendLevel
import app.voice.protocol.StateEvent
import app.voice.protocol.VoiceMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceSoundCoreTest {

    /** Writes the first sample as 4 bytes and decodes it to a flat frame. */
    private class FakeEncoder : VoiceEncoder {
        override var bitrate = 32_000
        override fun encode(frame: FloatArray, out: ByteArray): Int {
            val bits = frame[0].toRawBits()
            for (i in 0 until 4) out[i] = (bits ushr (24 - 8 * i)).toByte()
            return 4
        }
    }

    private class FakeDecoder : VoiceDecoder {
        override fun decode(packet: ByteArray, length: Int, out: FloatArray) {
            var bits = 0
            for (i in 0 until 4) bits = (bits shl 8) or (packet[i].toInt() and 0xFF)
            out.fill(Float.fromBits(bits))
        }
        override fun conceal(out: FloatArray) = out.fill(0f)
    }

    private class FakeCapture : VoiceCapture {
        var open = false
        private var onFrame: ((FloatArray) -> Unit)? = null
        private var onLost: ((String) -> Unit)? = null
        var fails = false

        /** How many more starts fail. */
        var failsLeft = 0
        var starts = 0
        val sources = mutableListOf<MicSource>()
        override fun start(source: MicSource, onLost: (String) -> Unit, onFrame: (FloatArray) -> Unit) {
            starts++
            if (fails || failsLeft-- > 0) throw IllegalStateException("The microphone is taken")
            sources += source
            open = true
            this.onFrame = onFrame
            this.onLost = onLost
        }
        override fun stop() { open = false; onFrame = null; onLost = null }
        override fun close() = stop()
        fun emit(level: Float) = onFrame?.invoke(FloatArray(960) { level })

        /** The system ends the stream, as at an audio session change of iOS. */
        fun lose() {
            val told = onLost
            stop()
            told?.invoke("the system ended the stream")
        }
    }

    private class FakePlayout : VoicePlayout {
        private var pull: ((FloatArray) -> Unit)? = null
        var fails = false
        var starts = 0
        var lost: (() -> Unit)? = null
        override fun start(pull: (FloatArray) -> Unit, onLost: () -> Unit) {
            starts++
            if (fails) throw IllegalStateException("The output is taken")
            this.pull = pull
            lost = onLost
        }
        override fun stop() { pull = null }
        fun next(): FloatArray = FloatArray(960).also { pull?.invoke(it) }
    }

    private class FakeGain(var level: Int) : EngineGain {
        override fun get() = level
        override fun set(percent: Int) { level = percent }
    }

    private class Out : SoundOut {
        val sounds = mutableListOf<Long>()
        val events = mutableListOf<StateEvent>()
        override fun sendSound(timestamp: Long, opus: ByteArray, length: Int) { sounds += timestamp }
        override fun sendState(event: StateEvent, timestamp: Long) { events += event }
    }

    private val capture = FakeCapture()
    private val playout = FakePlayout()
    private val gain = FakeGain(80)
    private val out = Out()
    private val modes = mutableListOf<VoiceMode>()

    /** Each change of the audio session: true asks for recording, false gives it back. */
    private val session = mutableListOf<Boolean>()

    private fun TestScope.core(
        micDispatcher: CoroutineDispatcher? = null,
        bluetoothRawMic: Boolean = false,
        startMicros: Long = 0,
    ): VoiceSoundCore = VoiceSoundCore(
        scope = backgroundScope,
        encoder = FakeEncoder(),
        newDecoder = { FakeDecoder() },
        capture = capture,
        playout = playout,
        silence = MovieSilence { gain },
        microphoneOpen = { session += it },
        nowMicros = { startMicros + testScheduler.currentTime * 1000 },
        out = out,
        onModeDropped = { modes += it },
        micDispatcher = micDispatcher,
        bluetoothRawMic = bluetoothRawMic,
    )

    /** Longer than all the waits between the starts of a microphone that fails. */
    private val allMicTries = VoiceSoundCore.MIC_RETRY_MS.sum() + 100

    private fun VoiceSoundCore.peerSays(peer: String, level: Float, frames: Int, from: Long = 0) =
        repeat(frames) { receiveSound(peer, from + it * 960L, FakeEncoder().let { e -> ByteArray(4).also { b -> e.encode(FloatArray(960) { level }, b) } }) }

    @Test
    fun holdToTalkSilencesTheMovieAndOpensTheMicAfterTheGuard() = runTest {
        val c = core()
        c.setRoute(OutputRoute.Loudspeaker)
        c.setMode(VoiceMode.Speak)
        c.setTalkHeld(true)
        assertEquals(0, gain.level)
        assertFalse(capture.open)
        advanceTimeBy(101); runCurrent()
        assertTrue(capture.open)
        capture.emit(0.5f)
        capture.emit(0.5f)
        assertEquals(listOf(StateEvent.TalkStart), out.events)
        assertEquals(2, out.sounds.size)
        c.setTalkHeld(false)
        assertFalse(capture.open)
        assertEquals(StateEvent.TalkEnd, out.events.last())
        assertEquals(80, gain.level)
    }

    @Test
    fun incomingVoicesAreSilentWhileTheButtonIsDown() = runTest {
        val c = core()
        c.setRoute(OutputRoute.Loudspeaker)
        c.setMode(VoiceMode.Speak)
        c.peerSays("bob", 0.25f, 5)
        repeat(3) { playout.next() }
        assertEquals(0.25f, playout.next()[0])
        c.setTalkHeld(true)
        assertEquals(0f, playout.next()[0])
    }

    @Test
    fun hearModeNeverOpensTheMicrophone() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Hear)
        c.setTalkHeld(true)
        advanceTimeBy(200); runCurrent()
        assertFalse(capture.open)
        assertEquals(80, gain.level)
    }

    @Test
    fun headphonesOpenTheMicAndTheGateDecides() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        assertTrue(capture.open)
        assertEquals(SpeakStyle.OpenMicrophone, c.style)
        capture.emit(0f)
        assertTrue(out.sounds.isEmpty(), "silence is not sent")
        capture.emit(0.5f)
        assertEquals(listOf(StateEvent.TalkStart), out.events)
        assertEquals(listOf(out.sounds[0] + 960), out.sounds.drop(1), "the frame before the voice goes with it")
        assertEquals(80, gain.level, "the movie is not touched")
    }

    /** iOS moves the sound to the speaker for a moment when the microphone opens. That blip must not close the microphone. */
    @Test
    fun aShortSpeakerBlipKeepsTheOpenMicrophone() = runTest {
        val c = core()
        c.setRoute(OutputRoute.BluetoothHeadphones)
        c.setMode(VoiceMode.Speak)
        assertEquals(1, capture.sources.size)
        c.setRoute(OutputRoute.Loudspeaker)
        capture.emit(0.5f)
        assertTrue(out.sounds.isEmpty(), "nothing is sent while the route settles")
        advanceTimeBy(VoiceSoundCore.ROUTE_SETTLE_MS / 2); runCurrent()
        c.setRoute(OutputRoute.BluetoothHeadphones)
        advanceTimeBy(VoiceSoundCore.ROUTE_SETTLE_MS * 2); runCurrent()
        assertTrue(capture.open)
        assertEquals(1, capture.sources.size, "the microphone never opened again")
        assertEquals(SpeakStyle.OpenMicrophone, c.style)
        capture.emit(0.5f)
        assertEquals(1, out.sounds.size)
    }

    @Test
    fun aSpeakerThatStaysClosesTheOpenMicrophone() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        c.setRoute(OutputRoute.Loudspeaker)
        assertTrue(capture.open, "the route has not settled yet")
        advanceTimeBy(VoiceSoundCore.ROUTE_SETTLE_MS + 1); runCurrent()
        assertFalse(capture.open)
        assertEquals(SpeakStyle.HoldToTalk, c.style)
    }

    /** iOS voice processing cannot play to AirPods, so with Bluetooth the microphone opens without it. */
    @Test
    fun bluetoothOpensThePlainMicrophoneWhereVoiceProcessingLeavesIt() = runTest {
        val c = core(bluetoothRawMic = true)
        c.setRoute(OutputRoute.BluetoothHeadphones)
        c.setMode(VoiceMode.Speak)
        assertEquals(listOf(MicSource.Raw), capture.sources)
        c.setRoute(OutputRoute.WiredHeadphones)
        assertEquals(listOf(MicSource.Raw, MicSource.Voice), capture.sources, "wired headphones get voice processing again")
        c.micSource = MicSource.Voice
        assertEquals(2, capture.sources.size, "no reopen for the same source")
    }

    @Test
    fun bluetoothKeepsVoiceProcessingElsewhere() = runTest {
        val c = core()
        c.setRoute(OutputRoute.BluetoothHeadphones)
        c.setMode(VoiceMode.Speak)
        assertEquals(listOf(MicSource.Voice), capture.sources)
    }

    /** A word starts quieter than its middle, so the frames just under the gate go out with it. */
    @Test
    fun theFramesBeforeAWordGoOutWithIt() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        repeat(6) { capture.emit(0.001f) }
        assertTrue(out.sounds.isEmpty(), "sound under the gate alone is not sent")
        capture.emit(0.5f)
        assertEquals(VoiceSoundCore.PRE_ROLL + 1, out.sounds.size)
        assertEquals(out.sounds.sorted(), out.sounds, "oldest first")
        assertEquals((0 until VoiceSoundCore.PRE_ROLL + 1).map { out.sounds[0] + it * 960L }, out.sounds, "one frame apart, with their own timestamps")
    }

    /** The default gate opens for speech at -45 dB, which the old -40 dB gate cut. */
    @Test
    fun quietSpeechOpensTheDefaultGate() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.0056f)
        assertEquals(1, out.sounds.size)
    }

    /** The Speak level applies before the gate, so a higher level opens it for a quiet voice. */
    @Test
    fun aHigherSpeakLevelOpensTheGateSooner() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.002f)
        assertTrue(out.sounds.isEmpty(), "-54 dB stays under the gate")
        c.micGain = 200
        capture.emit(0.002f)
        assertEquals(2, out.sounds.size, "-48 dB at twice the level opens it, with the frame before")
    }

    /** iOS ends the voice output when it changes the audio session for the microphone. */
    @Test
    fun aLostSoundOutputStartsAgain() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        assertEquals(1, playout.starts)
        playout.lost!!.invoke()
        runCurrent()
        advanceTimeBy(201); runCurrent()
        assertEquals(2, playout.starts)
        c.peerSays("bob", 0.25f, 5)
        repeat(3) { playout.next() }
        assertEquals(0.25f, playout.next()[0], "the voices play again")
    }

    @Test
    fun theLostNoticeOfAnOldOutputIsIgnored() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        val old = playout.lost!!
        c.setMode(VoiceMode.Off)
        c.setMode(VoiceMode.Hear)
        old()
        advanceTimeBy(5_000); runCurrent()
        assertEquals(2, playout.starts)
    }

    /** Opening the microphone can take seconds on iOS, so it never runs on the caller's thread. */
    @Test
    fun theMicrophoneStartsOnItsOwnThread() = runTest {
        val c = core(micDispatcher = StandardTestDispatcher(testScheduler))
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        assertFalse(capture.open, "the caller does not wait for the microphone")
        runCurrent()
        assertTrue(capture.open)
        c.setMode(VoiceMode.Hear)
        runCurrent()
        assertFalse(capture.open)
    }

    @Test
    fun aMicrophoneThatFailsOnItsThreadDropsToHear() = runTest {
        val c = core(micDispatcher = StandardTestDispatcher(testScheduler))
        c.setRoute(OutputRoute.WiredHeadphones)
        capture.fails = true
        c.setMode(VoiceMode.Speak)
        runCurrent()
        assertEquals(VoiceMode.Speak, c.mode, "the microphone gets more tries first")
        advanceTimeBy(allMicTries); runCurrent()
        assertEquals(VoiceMode.Hear, c.mode)
        assertEquals(listOf(VoiceMode.Hear), modes)
        assertEquals(1 + VoiceSoundCore.MIC_RETRY_MS.size, capture.starts)
    }

    @Test
    fun removedHeadphonesStopTheTalkAtOnce() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.5f)
        c.setRoute(OutputRoute.Loudspeaker)
        assertEquals(StateEvent.TalkEnd, out.events.last(), "the talk ends before the route settles")
        val sent = out.sounds.size
        capture.emit(0.5f)
        assertEquals(sent, out.sounds.size, "the movie on the speaker is not sent")
        advanceTimeBy(VoiceSoundCore.ROUTE_SETTLE_MS + 1); runCurrent()
        assertFalse(capture.open)
        assertEquals(SpeakStyle.HoldToTalk, c.style)
        assertEquals(VoiceMode.Speak, c.mode, "the mode stays speak")
        assertEquals(StateEvent.TalkEnd, out.events.last())
    }

    @Test
    fun aMicrophoneThatDoesNotStartDropsToHearAndOpensOnTheNextTry() = runTest {
        val c = core()
        val failures = mutableListOf<AudioFailure>()
        c.onAudioFailure = { failures += it }
        c.setRoute(OutputRoute.WiredHeadphones)
        capture.fails = true
        c.setMode(VoiceMode.Speak)
        advanceTimeBy(allMicTries); runCurrent()
        assertEquals(VoiceMode.Hear, c.mode, "the key never shows a microphone that does not work")
        assertEquals(listOf(VoiceMode.Hear), modes)
        assertEquals(listOf(AudioFailure.Microphone), failures)
        assertFalse(session.last(), "the audio session no longer records")
        capture.fails = false
        c.setMode(VoiceMode.Speak)
        assertTrue(capture.open, "the failed opening left nothing behind, so the next try opens the microphone")
    }

    /** KiteAudio reports a failed start as an event. Before the fix the app showed speak with a dead microphone. */
    @Test
    fun aMicrophoneThatFailsOnceStartsOnTheNextTry() = runTest {
        val c = core()
        val failures = mutableListOf<AudioFailure>()
        c.onAudioFailure = { failures += it }
        c.setRoute(OutputRoute.WiredHeadphones)
        capture.failsLeft = 1
        c.setMode(VoiceMode.Speak)
        assertFalse(capture.open)
        advanceTimeBy(VoiceSoundCore.MIC_RETRY_MS[0] + 1); runCurrent()
        assertTrue(capture.open)
        capture.emit(0.5f)
        assertEquals(1, out.sounds.size)
        assertEquals(VoiceMode.Speak, c.mode)
        assertEquals(emptyList(), failures)
    }

    /** iOS ends the microphone at an audio session change. Before the fix nobody noticed, and nothing was sent any more. */
    @Test
    fun aMicrophoneThatTheSystemEndedStartsAgain() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.5f)
        assertEquals(1, out.sounds.size)
        capture.lose()
        runCurrent()
        assertEquals(StateEvent.TalkEnd, out.events.last(), "the talk ends with the microphone")
        assertFalse(capture.open)
        advanceTimeBy(VoiceSoundCore.MIC_RETRY_MS[0] + 1); runCurrent()
        assertTrue(capture.open, "the microphone starts again by itself")
        capture.emit(0.5f)
        assertEquals(2, out.sounds.size)
        assertEquals(VoiceMode.Speak, c.mode)
        assertEquals(emptyList(), modes)
    }

    @Test
    fun aMicrophoneThatKeepsDyingEndsSpeak() = runTest {
        val c = core()
        val failures = mutableListOf<AudioFailure>()
        c.onAudioFailure = { failures += it }
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        repeat(VoiceSoundCore.MIC_RETRY_MS.size) { i ->
            capture.lose()
            advanceTimeBy(VoiceSoundCore.MIC_RETRY_MS[i] + 1); runCurrent()
            assertTrue(capture.open, "start ${i + 2}")
        }
        capture.lose()
        runCurrent()
        assertEquals(VoiceMode.Hear, c.mode)
        assertEquals(listOf(AudioFailure.Microphone), failures)
        assertFalse(session.last())
    }

    @Test
    fun aLostMicrophoneStaysClosedWhenSpeakEndsMeanwhile() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.lose()
        runCurrent()
        c.setMode(VoiceMode.Hear)
        advanceTimeBy(allMicTries); runCurrent()
        assertFalse(capture.open)
        assertFalse(session.last(), "the audio session no longer records")
        assertEquals(1, capture.starts)
    }

    /** Before the fix the wall clock times 48 000 did not fit in 64 bits, and each room started at timestamp 0. */
    @Test
    fun theTimestampsFollowTheWallClock() = runTest {
        val wallMicros = 1_797_309_568_909_226L
        assertEquals(86_270_859_307_642L, VoiceSoundCore.samplesAt(wallMicros))
        val c = core(startMicros = wallMicros)
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.5f)
        assertEquals(86_270_859_307_642L and 0xFFFF_FFFFL, out.sounds.single())
    }

    @Test
    fun aTalkPauseOfAMemberIsNotCountedAsLoss() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.peerSays("bob", 0.25f, 5)
        repeat(2) { playout.next() }
        c.receiveState("bob", StateEvent.TalkEnd)
        c.receiveState("bob", StateEvent.TalkStart, 9_600)
        c.peerSays("bob", 0.25f, 3, from = 9_600)
        repeat(6) { playout.next() }
        assertEquals(8 to 0, c.takeLossReport("bob"))
    }

    @Test
    fun theCountsFollowTheMicrophoneAndTheOutput() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.5f)
        capture.emit(0f)
        c.peerSays("bob", 0.25f, 3)
        repeat(3) { playout.next() }
        c.setPeerMuted("bob", true)
        c.peerSays("bob", 0.25f, 1, from = 2_880)
        playout.next()
        val counts = c.counts()
        assertEquals(2, counts.mic)
        assertEquals(2, counts.sent, "the gate holds after a loud frame")
        assertEquals(4, counts.pulled)
        assertEquals(3, counts.audible, "the frame of a muted member has no voice in it")
        assertEquals(4 to 0, counts.members["bob"])
    }

    @Test
    fun aSoundOutputThatDoesNotStartIsToldAndTriedAgain() = runTest {
        val c = core()
        val failures = mutableListOf<AudioFailure>()
        c.onAudioFailure = { failures += it }
        playout.fails = true
        c.setMode(VoiceMode.Hear)
        assertEquals(listOf(AudioFailure.Speaker), failures)
        playout.fails = false
        c.setMode(VoiceMode.Speak)
        assertEquals(2, playout.starts, "the next mode change tries the output again")
        c.peerSays("bob", 0.2f, 4)
        repeat(3) { playout.next() }
        assertEquals(0.2f, playout.next()[0], 0.0001f)
    }

    @Test
    fun aMutedMemberDoesNotLowerTheMovie() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.lowerMovieWhileOthersTalk = true
        c.setPeerMuted("bob", true)
        c.peerSays("bob", 0.2f, 1)
        runCurrent()
        assertEquals(80, gain.level, "a member that is not heard does not lower the movie")
        c.setPeerMuted("bob", false)
        runCurrent()
        assertEquals(32, gain.level)
    }

    @Test
    fun aNewMicrophoneSourceOpensAnOpenMicrophoneAgain() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        c.micSource = MicSource.Raw
        assertEquals(listOf(MicSource.Voice, MicSource.Raw), capture.sources)
        assertTrue(capture.open)
    }

    @Test
    fun aDoubledPacketIsNotCountedAsReceived() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.receiveSound("bob", 0, ByteArray(4))
        c.receiveSound("bob", 0, ByteArray(4))
        c.receiveSound("bob", 960, ByteArray(4))
        assertEquals(2 to 0, c.takeLossReport("bob"))
    }

    @Test
    fun twoSpeakersAreMixedWithTheirOwnVolumeAndMute() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.peerSays("bob", 0.2f, 10)
        c.peerSays("carol", 0.3f, 10)
        repeat(3) { playout.next() }
        assertEquals(0.5f, playout.next()[0], 0.0001f)
        c.setPeerVolume("carol", 50)
        assertEquals(0.35f, playout.next()[0], 0.0001f)
        c.setPeerMuted("bob", true)
        assertEquals(0.15f, playout.next()[0], 0.0001f)
    }

    @Test
    fun theVoiceVolumeScalesEveryMember() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.peerSays("bob", 0.2f, 10)
        c.setPeerVolume("bob", 50)
        c.voiceVolume = 150
        repeat(3) { playout.next() }
        assertEquals(0.15f, playout.next()[0], 0.0001f)
    }

    @Test
    fun offPlaysNothing() = runTest {
        val c = core()
        c.setMode(VoiceMode.Off)
        c.peerSays("bob", 0.2f, 5)
        repeat(5) { assertEquals(0f, playout.next()[0]) }
    }

    @Test
    fun aPausedSenderSendsNoSound() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        c.setSendLevel(SendLevel.Paused)
        capture.emit(0.5f)
        assertTrue(out.sounds.isEmpty())
        c.setSendLevel(SendLevel.Reduced)
        capture.emit(0.5f)
        assertEquals(1, out.sounds.size)
    }

    @Test
    fun theTalkersAreKnown() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.peerSays("bob", 0.2f, 1)
        assertEquals(setOf("bob"), c.talkers.value)
        c.receiveState("bob", StateEvent.TalkEnd)
        assertEquals(emptySet(), c.talkers.value)
        c.peerSays("carol", 0.2f, 1)
        c.peerGone("carol")
        assertEquals(emptySet(), c.talkers.value)
    }

    @Test
    fun theLossReportCountsReceivedAndLostPackets() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.receiveSound("bob", 0, ByteArray(4))
        c.receiveSound("bob", 960, ByteArray(4))
        c.receiveSound("bob", 2880, ByteArray(4))
        repeat(6) { playout.next() }
        assertEquals(3 to 1, c.takeLossReport("bob"))
        assertEquals(0 to 0, c.takeLossReport("bob"))
    }

    @Test
    fun theMovieIsLoweredWhileOthersTalkWhenAsked() = runTest {
        val c = core()
        c.setMode(VoiceMode.Hear)
        c.lowerMovieWhileOthersTalk = true
        c.peerSays("bob", 0.2f, 1)
        runCurrent()
        assertEquals(32, gain.level, "40 percent of 80")
        c.receiveState("bob", StateEvent.TalkEnd)
        runCurrent()
        assertEquals(80, gain.level)
    }
}
