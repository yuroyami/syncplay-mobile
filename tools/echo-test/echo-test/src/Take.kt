package app.echotest

import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputEvent
import io.github.yuroyami.kiteaudio.input.openAudioInput
import io.github.yuroyami.kiteaudio.output.AudioOutputEvent
import io.github.yuroyami.kiteaudio.output.openAudioOutput
import kotlinx.coroutines.delay
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** The sound of one method. */
class Take(
    val mic: FloatArray,
    /** What the speaker played, as stereo, on the time line of [mic]. The speaker delay is not in it. */
    val reference: FloatArray,
    /** What the platform says about its own processing, for the report. */
    val processing: String,
)

/** The test cannot use this take. The message is for the person. */
class TakeFailed(message: String) : Exception(message)

/** Records one take with [method], while the movie plays from [TestPlan.movieStart]. */
suspend fun recordTake(device: TestDevice, method: Method, movie: FloatArray, onSample: (Int) -> Unit): Take {
    val tape = Tape(movie)
    device.outputProblem()?.let { throw TakeFailed(it) }
    method.prepare()
    // The speaker runs first and plays silence, so nothing about the output changes during the take.
    val output = openAudioOutput(AudioFormat(SAMPLE_RATE, 2), onEvent = tape::heard)
    try {
        output.start(tape::play)
        val input = startMicrophone(method, tape)
        try {
            tape.waitUntilFull(onSample)
        } finally {
            input.close()
        }
    } finally {
        output.close()
    }
    return tape.take()
}

/**
 * Starts the microphone. A phone can refuse it for a moment after its audio setup changed, so a start that
 * fails or ends at once is repeated. After the last try the problem stays in [tape].
 */
private suspend fun startMicrophone(method: Method, tape: Tape): AudioInput {
    var tries = 0
    while (true) {
        val input = openAudioInput(BLOCK, method.source, tape::heard)
        try {
            input.start(tape::record)
            delay(MICROPHONE_WAIT)
        } catch (problem: Throwable) {
            input.close()
            throw problem
        }
        if (input.isRunning || ++tries == MICROPHONE_TRIES) return input
        input.close()
        tape.forgetProblem()
        method.prepare()
    }
}

/** Plays [sound] (mono) once, so the person can hear a take. */
suspend fun playBack(sound: FloatArray) {
    var position = 0
    val output = openAudioOutput(AudioFormat(SAMPLE_RATE, 1))
    try {
        output.start { out, frames ->
            val count = minOf(frames, sound.size - position)
            sound.copyInto(out, 0, position, position + count)
            position += count
            out.fill(0f, count, frames)
            frames
        }
        delay(sound.size * 1000L / SAMPLE_RATE + 300)
    } finally {
        output.close()
    }
}

/** Both sides of a take. The microphone, the speaker and the test each use it on their own thread. */
private class Tape(private val movie: FloatArray) {
    private val mic = FloatArray(TestPlan.totalSamples)

    @Volatile private var recorded = 0
    @Volatile private var movieStartedAt = -1
    @Volatile private var problem: String? = null
    @Volatile private var processing = ""
    private var played = 0

    fun record(pcm: FloatArray, frames: Int) {
        val at = recorded
        val count = minOf(frames, mic.size - at)
        pcm.copyInto(mic, at, 0, count)
        recorded = at + count
    }

    fun play(out: FloatArray, frames: Int): Int {
        val now = recorded
        if (now < TestPlan.movieStart) {
            out.fill(0f, 0, frames * 2)
            return frames
        }
        if (movieStartedAt < 0) movieStartedAt = now
        val count = minOf(frames * 2, movie.size - played)
        movie.copyInto(out, 0, played, played + count)
        out.fill(0f, count, frames * 2)
        played += count
        return frames
    }

    fun heard(event: AudioInputEvent) {
        when (event) {
            is AudioInputEvent.Started -> processing = event.processing.run {
                "echo canceller ${onOff(echoCanceller)}, noise suppressor ${onOff(noiseSuppressor)}, gain control ${onOff(gainControl)}"
            }
            is AudioInputEvent.Overrun -> problem = "The microphone lost sound. Close other apps and repeat."
            is AudioInputEvent.DeviceLost -> problem = "The system took the microphone away: ${event.reason}"
            is AudioInputEvent.Failed -> problem = "The microphone failed: ${event.cause?.message ?: event.reason}"
            is AudioInputEvent.Stopped -> {}
        }
    }

    fun heard(event: AudioOutputEvent) {
        when (event) {
            is AudioOutputEvent.DeviceLost -> problem = "The system took the speaker away: ${event.reason}"
            is AudioOutputEvent.Failed -> problem = "The speaker failed: ${event.cause?.message ?: event.reason}"
            else -> {}
        }
    }

    fun forgetProblem() {
        problem = null
    }

    suspend fun waitUntilFull(onSample: (Int) -> Unit) {
        val started = TimeSource.Monotonic.markNow()
        while (recorded < mic.size) {
            problem?.let { throw TakeFailed(it) }
            if (started.elapsedNow().inWholeSeconds > TestPlan.seconds + 5) {
                throw TakeFailed("The microphone delivers too little sound.")
            }
            onSample(recorded)
            delay(50)
        }
    }

    fun take(): Take {
        if (mic.none { abs(it) > 1e-4f }) {
            throw TakeFailed("The microphone gave only silence. Allow the microphone for this app and repeat.")
        }
        if (movieStartedAt < 0) throw TakeFailed("The speaker did not play the movie sound.")
        val reference = FloatArray(mic.size * 2)
        val at = movieStartedAt * 2
        movie.copyInto(reference, at, 0, minOf(movie.size, reference.size - at))
        return Take(mic, reference, processing)
    }

    private fun onOff(on: Boolean) = if (on) "on" else "off"
}

/** The samples of one microphone block: 10 ms. */
private const val BLOCK = 480

private const val MICROPHONE_TRIES = 10
private val MICROPHONE_WAIT = 300.milliseconds
