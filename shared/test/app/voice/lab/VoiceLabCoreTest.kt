package app.voice.lab

import app.voice.EngineGain
import app.voice.MovieSilence
import app.voice.OutputRoute
import app.voice.SpeakStyle
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceLabCoreTest {

    /** Sends the peak of each frame as four bytes, and decodes it back to a flat frame. */
    private class FakeCodec : LabCodec {
        override fun encode(frame: FloatArray, out: ByteArray): Int {
            val bits = frame.maxOf { abs(it) }.toRawBits()
            for (i in 0 until 4) out[i] = (bits ushr (24 - 8 * i)).toByte()
            return 4
        }

        override fun decode(packet: ByteArray, length: Int, out: FloatArray) {
            var bits = 0
            for (i in 0 until 4) bits = (bits shl 8) or (packet[i].toInt() and 0xFF)
            out.fill(Float.fromBits(bits))
        }

        override fun conceal(out: FloatArray) = out.fill(0f)
    }

    /** Keeps the last callback after a stop, like a capture thread that delivers one more frame. */
    private class FakeCapture : LabCapture {
        var starts = 0
        var stops = 0
        var source: MicSource? = null
        private var onFrame: ((FloatArray) -> Unit)? = null

        override fun start(source: MicSource, onFrame: (FloatArray) -> Unit) {
            starts++
            this.source = source
            this.onFrame = onFrame
        }

        override fun stop() {
            stops++
        }

        fun emit(frame: FloatArray) = onFrame?.invoke(frame)
    }

    private class FakePlayout : LabPlayout {
        private var pull: ((FloatArray) -> Unit)? = null

        override fun start(pull: (FloatArray) -> Unit) {
            this.pull = pull
        }

        override fun stop() {
            pull = null
        }

        fun next(): FloatArray = FloatArray(960).also { frame -> pull?.invoke(frame) }
    }

    private class FakePipe : LabPipe {
        override var onPacket: ((ByteArray, Int) -> Unit)? = null
        var peer: FakePipe? = null
        val sent = mutableListOf<ByteArray>()

        override fun send(packet: ByteArray, length: Int) {
            val copy = packet.copyOf(length)
            sent += copy
            peer?.onPacket?.invoke(copy, length)
        }

        override fun close() {}

        val sounds get() = sent.count { it[0].toInt() == 1 }
        val talkEnds get() = sent.count { it[0].toInt() == 2 }
    }

    private class FakeEngine(var level: Int) : EngineGain {
        override fun get() = level
        override fun set(percent: Int) {
            level = percent
        }
    }

    private class Side(scope: TestScope) {
        val capture = FakeCapture()
        val playout = FakePlayout()
        val pipe = FakePipe()
        val engine = FakeEngine(70)
        val silence = MovieSilence { engine }
        val micCalls = mutableListOf<Boolean>()
        val core = VoiceLabCore(
            scope = scope.backgroundScope,
            codec = FakeCodec(),
            capture = capture,
            playout = playout,
            pipe = pipe,
            silence = silence,
            microphoneOpen = { micCalls += it },
            nowMicros = { scope.testScheduler.currentTime * 1000 },
        )
    }

    private fun tone(amplitude: Float = 0.3f) = FloatArray(960) { i -> amplitude * sin(2 * PI * 440.0 * i / 48_000).toFloat() }

    private fun silent() = FloatArray(960)

    private fun FloatArray.isSilent() = all { it == 0f }

    private fun TestScope.linked(): Pair<Side, Side> {
        val a = Side(this)
        val b = Side(this)
        a.pipe.peer = b.pipe
        b.pipe.peer = a.pipe
        return a to b
    }

    private fun TestScope.pressAndOpen(side: Side) {
        side.core.setTalkHeld(true)
        advanceTimeBy(VoiceLabCore.MIC_GUARD_MS)
        runCurrent()
    }

    @Test
    fun holdToTalkSendsOnlyWhileHeld() = runTest {
        val side = Side(this)
        side.core.setRoute(OutputRoute.Loudspeaker)
        side.core.setSpeaking(true)
        repeat(5) { side.capture.emit(tone()) }
        assertEquals(0, side.pipe.sounds)

        pressAndOpen(side)
        repeat(5) { side.capture.emit(tone()) }
        assertEquals(5, side.pipe.sounds)

        side.core.setTalkHeld(false)
        assertEquals(1, side.pipe.talkEnds)
        repeat(5) { side.capture.emit(tone()) }
        assertEquals(5, side.pipe.sounds)
        assertEquals(1, side.pipe.talkEnds)
        assertTrue(side.core.state.value.speaking)
    }

    @Test
    fun theMovieIsSilentExactlyWhileHeld() = runTest {
        val side = Side(this)
        side.core.setRoute(OutputRoute.Loudspeaker)
        side.core.setSpeaking(true)
        assertFalse(side.silence.active)

        side.core.setTalkHeld(true)
        assertTrue(side.silence.active)
        assertEquals(0, side.engine.level)
        advanceTimeBy(VoiceLabCore.MIC_GUARD_MS - 1)
        runCurrent()
        assertEquals(0, side.capture.starts)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, side.capture.starts)
        assertEquals(listOf(true), side.micCalls)
        assertTrue(side.silence.active)

        side.core.setTalkHeld(false)
        assertFalse(side.silence.active)
        assertEquals(70, side.engine.level)
        assertEquals(1, side.capture.stops)
        assertEquals(listOf(true, false), side.micCalls)
    }

    @Test
    fun aReleaseInsideTheGuardSendsNothing() = runTest {
        val side = Side(this)
        side.core.setRoute(OutputRoute.Loudspeaker)
        side.core.setSpeaking(true)
        side.core.setTalkHeld(true)
        advanceTimeBy(60)
        runCurrent()
        side.core.setTalkHeld(false)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(0, side.capture.starts)
        assertEquals(0, side.pipe.sounds)
        assertEquals(0, side.pipe.talkEnds)
        assertTrue(side.micCalls.isEmpty())
        assertFalse(side.silence.active)
    }

    @Test
    fun incomingVoicesAreMutedWhileHeld() = runTest {
        val (a, b) = linked()
        listOf(a, b).forEach {
            it.core.setRoute(OutputRoute.Loudspeaker)
            it.core.setSpeaking(true)
        }
        pressAndOpen(a)
        pressAndOpen(b)
        val heard = List(10) {
            a.capture.emit(tone())
            b.playout.next()
        }
        assertTrue(heard.all { it.isSilent() })

        // After the release the voice comes back at once: the buffer kept up while muted.
        b.core.setTalkHeld(false)
        a.capture.emit(tone())
        assertFalse(b.playout.next().isSilent())
    }

    @Test
    fun theOpenMicrophoneUsesTheGate() = runTest {
        val side = Side(this)
        side.core.setRoute(OutputRoute.WiredHeadphones)
        side.core.setSpeaking(true)
        assertEquals(SpeakStyle.OpenMicrophone, side.core.state.value.style)
        assertEquals(1, side.capture.starts)

        repeat(5) { side.capture.emit(silent()) }
        assertEquals(0, side.pipe.sounds)
        repeat(3) { side.capture.emit(tone()) }
        assertEquals(3, side.pipe.sounds)
        // The gate holds 15 frames after the voice, then the talk ends.
        repeat(30) { side.capture.emit(silent()) }
        assertEquals(18, side.pipe.sounds)
        assertEquals(1, side.pipe.talkEnds)
        assertFalse(side.silence.active)
        assertEquals(70, side.engine.level)
    }

    @Test
    fun removedHeadphonesCloseTheMicrophoneAtOnce() = runTest {
        val side = Side(this)
        side.core.setRoute(OutputRoute.WiredHeadphones)
        side.core.setSpeaking(true)
        repeat(3) { side.capture.emit(tone()) }
        assertTrue(side.core.state.value.sending)

        side.core.setRoute(OutputRoute.Loudspeaker)
        assertEquals(1, side.capture.stops)
        assertEquals(SpeakStyle.HoldToTalk, side.core.state.value.style)
        assertTrue(side.core.state.value.speaking)
        assertFalse(side.core.state.value.micOpen)
        assertEquals(1, side.pipe.talkEnds)
        repeat(5) { side.capture.emit(tone()) }
        assertEquals(3, side.pipe.sounds)
        assertFalse(side.silence.active)
    }

    @Test
    fun leavingTheScreenEndsSpeaking() = runTest {
        val side = Side(this)
        side.core.setRoute(OutputRoute.Loudspeaker)
        side.core.setSpeaking(true)
        pressAndOpen(side)
        side.capture.emit(tone())

        side.core.leaveScreen()
        assertEquals(1, side.capture.stops)
        assertFalse(side.core.state.value.speaking)
        assertFalse(side.silence.active)
        assertEquals(70, side.engine.level)
        side.capture.emit(tone())
        assertEquals(1, side.pipe.sounds)
    }

    @Test
    fun theOtherSideHearsTheTone() = runTest {
        val (a, b) = linked()
        a.core.setRoute(OutputRoute.Loudspeaker)
        a.core.setSpeaking(true)
        pressAndOpen(a)
        val heard = List(10) {
            a.capture.emit(tone())
            b.playout.next()
        }
        // The first two slots wait for the start delay of three packets.
        assertTrue(heard[0].isSilent())
        assertTrue(heard[1].isSilent())
        assertTrue(heard.drop(2).none { it.isSilent() })
        assertTrue(b.core.state.value.remoteTalking)
    }

    @Test
    fun aRemoteTalkEndClearsTheBuffer() = runTest {
        val (a, b) = linked()
        a.core.setRoute(OutputRoute.Loudspeaker)
        a.core.setSpeaking(true)
        pressAndOpen(a)
        repeat(6) {
            a.capture.emit(tone())
            b.playout.next()
        }
        a.core.setTalkHeld(false)
        assertFalse(b.core.state.value.remoteTalking)

        // What is already in the buffer plays out, so the last word is not cut. Then only silence.
        val after = List(10) { b.playout.next() }
        val firstSilent = after.indexOfFirst { it.isSilent() }
        assertTrue(firstSilent in 0..3, "silence after $firstSilent frames")
        assertTrue(after.drop(firstSilent).all { it.isSilent() })
    }
}
