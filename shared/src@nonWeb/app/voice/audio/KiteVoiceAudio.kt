@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputEvent
import io.github.yuroyami.kiteaudio.input.AudioInputSource
import io.github.yuroyami.kiteaudio.input.openAudioInput
import io.github.yuroyami.kiteaudio.output.AudioOutput
import io.github.yuroyami.kiteaudio.output.AudioOutputEvent
import io.github.yuroyami.kiteaudio.output.openAudioOutput
import kotlin.concurrent.Volatile

private const val FRAME = 960
private const val SAMPLE_RATE = 48_000

/**
 * The microphone through KiteAudio. The source is fixed when the input opens, so a new source opens
 * the input again. [start] throws when the microphone cannot open or start.
 */
class KiteVoiceCapture internal constructor(
    /** Opens a microphone. A test passes its own. */
    private val openInput: (AudioInputSource, (AudioInputEvent) -> Unit) -> AudioInput,
) : VoiceCapture {

    /** The microphone of the device. */
    constructor() : this({ kind, onEvent -> openAudioInput(frameSamples = FRAME, source = kind, onEvent = onEvent) })

    /** One opened input. An input that the system ended never starts again, so the next start opens a new one. */
    private class Opened(val source: MicSource) {
        lateinit var input: AudioInput

        @Volatile var lost: String? = null

        @Volatile var onLost: ((String) -> Unit)? = null
    }

    private var opened: Opened? = null
    private val exact = FloatArray(FRAME)

    override fun start(source: MicSource, onLost: (String) -> Unit, onFrame: (FloatArray) -> Unit) {
        val current = opened?.takeIf { it.source == source && it.lost == null } ?: open(source)
        try {
            current.input.start { pcm, frames ->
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
        // KiteAudio reports a microphone that did not start as an event, and its start returns normally.
        val failure = current.lost ?: "the microphone is not running".takeIf { !current.input.isRunning }
        if (failure != null) {
            close()
            throw IllegalStateException(failure)
        }
        current.onLost = onLost
        // The system can end the stream between the check and the line above.
        current.lost?.let(onLost)
    }

    override fun stop() {
        val current = opened ?: return
        current.onLost = null
        current.input.stop()
    }

    override fun close() {
        val current = opened ?: return
        current.onLost = null
        current.input.close()
        opened = null
    }

    private fun open(source: MicSource): Opened {
        close()
        val kind = if (source == MicSource.Voice) AudioInputSource.Voice else AudioInputSource.Raw
        val next = Opened(source)
        next.input = openInput(kind) { event ->
            val reason = when (event) {
                is AudioInputEvent.DeviceLost -> event.reason
                is AudioInputEvent.Failed -> event.cause?.message?.let { "${event.reason}: $it" } ?: event.reason
                else -> null
            }
            if (reason != null) {
                next.lost = reason
                next.onLost?.invoke(reason)
            }
        }
        opened = next
        preferBuiltInMicrophone(next.input)
        return next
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
