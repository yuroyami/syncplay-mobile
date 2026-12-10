@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputSource
import io.github.yuroyami.kiteaudio.input.openAudioInput
import io.github.yuroyami.kiteaudio.output.AudioOutput
import io.github.yuroyami.kiteaudio.output.openAudioOutput

private const val FRAME = 960
private const val SAMPLE_RATE = 48_000

/**
 * The microphone through KiteAudio. The source is fixed when the input opens, so a new source opens
 * the input again. A microphone that cannot open or start stays silent.
 */
class KiteVoiceCapture : VoiceCapture {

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
        } catch (_: IllegalStateException) {
            // The input closed under us, for example when the system took the microphone.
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
            openAudioInput(frameSamples = FRAME, source = kind).also {
                input = it
                openedSource = source
                preferBuiltInMicrophone(it)
            }
        } catch (_: Exception) {
            null
        }
    }
}

/** The speaker through KiteAudio: mono at 48 kHz. It cuts the 20 ms voice frames to the sizes that the device asks for. */
class KiteVoicePlayout : VoicePlayout {

    private var output: AudioOutput? = null
    private val block = FloatArray(FRAME)
    private var used = FRAME

    override fun start(pull: (FloatArray) -> Unit) {
        stop()
        val opened = try {
            openAudioOutput(format = AudioFormat(SAMPLE_RATE, 1), bufferFrames = 1920)
        } catch (_: Exception) {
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
        } catch (_: IllegalStateException) {
            // The output closed under us, for example when the system took the audio device.
        }
    }

    override fun stop() {
        output?.close()
        output = null
    }
}
