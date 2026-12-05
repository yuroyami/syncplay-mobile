@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.lab

import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputEvent
import io.github.yuroyami.kiteaudio.input.AudioInputSource
import io.github.yuroyami.kiteaudio.input.openAudioInput
import io.github.yuroyami.kiteaudio.output.AudioOutput
import io.github.yuroyami.kiteaudio.output.AudioOutputEvent
import io.github.yuroyami.kiteaudio.output.openAudioOutput

private const val FRAME = 960
private const val SAMPLE_RATE = 48_000

/**
 * The microphone through KiteAudio. The source is fixed when the input opens, so a new source opens
 * the input again. [onStatus] gets each event as a line of text.
 */
class KiteLabCapture(private val onStatus: (String) -> Unit) : LabCapture {

    private var input: AudioInput? = null
    private var openedSource: MicSource? = null
    private val exact = FloatArray(FRAME)

    override fun start(source: MicSource, onFrame: (FloatArray) -> Unit) {
        val current = input?.takeIf { openedSource == source } ?: open(source) ?: return
        try {
            current.start { pcm, frames ->
                if (pcm.size == frames) {
                    onFrame(pcm)
                } else {
                    pcm.copyInto(exact, 0, 0, frames)
                    onFrame(exact)
                }
            }
        } catch (e: IllegalStateException) {
            onStatus("The microphone did not start: ${e.message}")
        }
    }

    override fun stop() {
        input?.stop()
    }

    override fun close() {
        input?.close()
        input = null
        openedSource = null
    }

    private fun open(source: MicSource): AudioInput? {
        close()
        val kind = if (source == MicSource.Voice) AudioInputSource.Voice else AudioInputSource.Raw
        return try {
            openAudioInput(frameSamples = FRAME, source = kind, onEvent = { onStatus(describe(it)) }).also {
                input = it
                openedSource = source
                preferBuiltInMicrophone(it)
            }
        } catch (e: Exception) {
            onStatus("The microphone did not open: ${e.message}")
            null
        }
    }

    private fun describe(event: AudioInputEvent): String = when (event) {
        is AudioInputEvent.Started -> with(event.processing) {
            "Microphone on. Echo canceller $echoCanceller, noise suppressor $noiseSuppressor, gain control $gainControl"
        }
        AudioInputEvent.Stopped -> "Microphone off"
        is AudioInputEvent.Overrun -> "Microphone overrun: ${event.droppedFrames} samples lost"
        is AudioInputEvent.DeviceLost -> "Microphone lost: ${event.reason}"
        is AudioInputEvent.Failed -> "Microphone failed: ${event.reason}"
    }
}

/** The speaker through KiteAudio: mono at 48 kHz. It cuts the 20 ms voice frames to the sizes that the device asks for. */
class KiteLabPlayout(private val onStatus: (String) -> Unit) : LabPlayout {

    private var output: AudioOutput? = null
    private val block = FloatArray(FRAME)
    private var used = FRAME

    override fun start(pull: (FloatArray) -> Unit) {
        stop()
        val opened = try {
            openAudioOutput(format = AudioFormat(SAMPLE_RATE, 1), bufferFrames = 1920, onEvent = ::report)
        } catch (e: Exception) {
            onStatus("The speaker did not open: ${e.message}")
            return
        }
        output = opened
        used = FRAME
        try {
            opened.start { out, frames ->
                var filled = 0
                while (filled < frames) {
                    if (used == FRAME) {
                        pull(block)
                        used = 0
                    }
                    val count = minOf(frames - filled, FRAME - used)
                    block.copyInto(out, filled, used, used + count)
                    used += count
                    filled += count
                }
                frames
            }
        } catch (e: IllegalStateException) {
            onStatus("The speaker did not start: ${e.message}")
        }
    }

    override fun stop() {
        output?.close()
        output = null
    }

    private fun report(event: AudioOutputEvent) {
        when (event) {
            is AudioOutputEvent.Started -> onStatus("Speaker on, latency ${event.latency.frames} samples")
            is AudioOutputEvent.DeviceLost -> onStatus("Speaker lost: ${event.reason}")
            is AudioOutputEvent.Failed -> onStatus("Speaker failed: ${event.reason}")
            else -> Unit
        }
    }
}
