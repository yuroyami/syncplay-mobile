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
        var fails = false
        val sources = mutableListOf<MicSource>()
        override fun start(source: MicSource, onFrame: (FloatArray) -> Unit) {
            if (fails) throw IllegalStateException("The microphone is taken")
            sources += source
            open = true
            this.onFrame = onFrame
        }
        override fun stop() { open = false; onFrame = null }
        fun emit(level: Float) = onFrame?.invoke(FloatArray(960) { level })
    }

    private class FakePlayout : VoicePlayout {
        private var pull: ((FloatArray) -> Unit)? = null
        var fails = false
        var starts = 0
        override fun start(pull: (FloatArray) -> Unit) {
            starts++
            if (fails) throw IllegalStateException("The output is taken")
            this.pull = pull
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

    private fun TestScope.core(): VoiceSoundCore = VoiceSoundCore(
        scope = backgroundScope,
        encoder = FakeEncoder(),
        newDecoder = { FakeDecoder() },
        capture = capture,
        playout = playout,
        silence = MovieSilence { gain },
        microphoneOpen = {},
        nowMicros = { testScheduler.currentTime * 1000 },
        out = out,
        onModeDropped = { modes += it },
    )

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
        assertEquals(1, out.sounds.size)
        assertEquals(80, gain.level, "the movie is not touched")
    }

    @Test
    fun removedHeadphonesCloseTheMicAtOnce() = runTest {
        val c = core()
        c.setRoute(OutputRoute.WiredHeadphones)
        c.setMode(VoiceMode.Speak)
        capture.emit(0.5f)
        c.setRoute(OutputRoute.Loudspeaker)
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
        assertEquals(VoiceMode.Hear, c.mode, "the key never shows a microphone that does not work")
        assertEquals(listOf(VoiceMode.Hear), modes)
        assertEquals(listOf(AudioFailure.Microphone), failures)
        capture.fails = false
        c.setMode(VoiceMode.Speak)
        assertTrue(capture.open, "the failed opening left nothing behind, so the next try opens the microphone")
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
