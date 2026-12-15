@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputSource
import io.github.yuroyami.kiteaudio.input.openAudioInput
import io.github.yuroyami.kiteaudio.output.AudioOutput
import io.github.yuroyami.kiteaudio.output.AudioOutputEvent
import io.github.yuroyami.kiteaudio.output.openAudioOutput

private const val FRAME = 960
private const val SAMPLE_RATE = 48_000

/**
 * The microphone through KiteAudio. The source is fixed when the input opens, so a new source opens
 * the input again. [start] throws when the microphone cannot open or start.
 */
class KiteVoiceCapture : VoiceCapture {

    private var input: AudioInput? = null
    private var openedSource: MicSource? = null
    private val exact = FloatArray(FRAME)

    override fun start(source: MicSource, onFrame: (FloatArray) -> Unit) {
        val current = input?.takeIf { openedSource == source } ?: open(source)
        try {
            current.start { pcm, frames ->
                if (pcm.size == frames) {
                    onFrame(pcm)
                } else {
                    pcm.copyInto(exact, 0, 0, frames)
                    onFrame(exact)
                }
            }
        } catch (e: Exception) {
            // The next try opens a fresh input.
            close()
            throw e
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

    private fun open(source: MicSource): AudioInput {
        close()
        val kind = if (source == MicSource.Voice) AudioInputSource.Voice else AudioInputSource.Raw
        return openAudioInput(frameSamples = FRAME, source = kind).also {
            input = it
            openedSource = source
            preferBuiltInMicrophone(it)
        }
    }
}

/**
 * The speaker through KiteAudio: mono at 48 kHz. It cuts the 20 ms voice frames to the sizes that
 * the device asks for. [start] throws when the output cannot open or start.
 */
class KiteVoicePlayout : VoicePlayout {

    private var output: AudioOutput? = null
    private val block = FloatArray(FRAME)
    private var used = FRAME

    override fun start(pull: (FloatArray) -> Unit, onLost: () -> Unit) {
        stop()
        // A lost device or a failed stream ends the output for good. The sound core starts a new one.
        val opened = openAudioOutput(format = AudioFormat(SAMPLE_RATE, 1), bufferFrames = 1920) { event ->
            if (event is AudioOutputEvent.DeviceLost || event is AudioOutputEvent.Failed) onLost()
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
        } catch (e: Exception) {
            stop()
            throw e
        }
    }

    override fun stop() {
        output?.close()
        output = null
    }
}
