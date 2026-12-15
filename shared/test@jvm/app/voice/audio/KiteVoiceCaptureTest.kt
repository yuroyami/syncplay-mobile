@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioCaptureCallback
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** [KiteVoiceCapture] on a fake KiteAudio input that behaves as the real ones: a failed start is an event, not an exception. */
class KiteVoiceCaptureTest {

    private class Input(private val onEvent: (AudioInputEvent) -> Unit, private val startFails: Boolean) : AudioInput {
        override val frameSamples = 960
        override var isRunning = false
        var closed = false
        private var callback: AudioCaptureCallback? = null

        override fun start(callback: AudioCaptureCallback) {
            if (startFails) {
                onEvent(AudioInputEvent.Failed("the microphone would not start", IllegalStateException("no input route")))
                return
            }
            this.callback = callback
            isRunning = true
        }

        override fun stop() {
            if (!isRunning) return
            isRunning = false
            onEvent(AudioInputEvent.Stopped)
        }

        override fun close() {
            stop()
            closed = true
        }

        fun frame() = callback?.captured(FloatArray(960), 960)

        /** The system ends the stream, as iOS does at a change of the audio hardware. */
        fun loseDevice() {
            isRunning = false
            onEvent(AudioInputEvent.DeviceLost("the audio hardware changed its configuration"))
            onEvent(AudioInputEvent.Stopped)
        }
    }

    private val inputs = mutableListOf<Input>()
    private var startFails = false
    private val capture = KiteVoiceCapture { _, onEvent -> Input(onEvent, startFails).also { inputs += it } }
    private val lost = mutableListOf<String>()
    private var frames = 0

    private fun start() = capture.start(MicSource.Voice, { lost += it }) { frames++ }

    /** Before the fix the start returned normally, and the app showed speak with a microphone that recorded nothing. */
    @Test
    fun aMicrophoneThatDoesNotStartThrows() {
        startFails = true
        val failure = assertFailsWith<IllegalStateException> { start() }
        assertEquals("the microphone would not start: no input route", failure.message)
        assertTrue(inputs.single().closed, "the failed input is not used again")
        assertEquals(emptyList(), lost, "the exception already tells it")
        startFails = false
        start()
        inputs.last().frame()
        assertEquals(1, frames)
    }

    /** Before the fix nobody listened to the event, and the microphone stayed dead until the user left the room. */
    @Test
    fun aStreamThatTheSystemEndedIsToldAndTheNextStartOpensANewInput() {
        start()
        inputs.single().loseDevice()
        assertEquals(listOf("the audio hardware changed its configuration"), lost)
        capture.close()
        start()
        assertEquals(2, inputs.size)
        inputs.last().frame()
        assertEquals(1, frames)
    }

    @Test
    fun aStopByTheAppIsNotALoss() {
        start()
        capture.stop()
        inputs.single().loseDevice()
        assertEquals(emptyList(), lost)
        start()
        assertEquals(2, inputs.size, "an input that the system ended never starts again")
    }

    @Test
    fun aStoppedInputStartsAgainWithoutANewOpen() {
        start()
        capture.stop()
        start()
        assertEquals(1, inputs.size)
        assertTrue(inputs.single().isRunning)
    }
}
