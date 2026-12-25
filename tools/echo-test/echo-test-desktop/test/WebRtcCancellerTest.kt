package app.echotest

import org.junit.Assume.assumeTrue
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * WebRTC's canceller in a made-up room: a speaker that distorts, an echo of 0.25 s and a person who
 * talks 6 dB louder than the movie. A movie as loud as the voice costs the voice 8 to 13 dB here.
 */
class WebRtcCancellerTest {

    private val movie = movieClip(TestPlan.movieSeconds)
    private val reference = FloatArray(TestPlan.totalSamples * 2).also { movie.copyInto(it, TestPlan.movieStart * 2) }

    private fun onAppleSilicon() =
        assumeTrue("the module brings only the library for Apple silicon", System.getProperty("os.name").startsWith("Mac") && System.getProperty("os.arch") == "aarch64")

    private fun roomTake(): FloatArray {
        val random = Random(11)
        val speaker = FloatArray(TestPlan.totalSamples) { tanh(1.3f * (reference[2 * it] + reference[2 * it + 1]) / 2) }
        val echoes = List(60) {
            val delay = random.nextInt(SAMPLE_RATE / 4)
            delay to (0.25 * exp(-delay / (SAMPLE_RATE * 0.045)) * random.nextDouble(-1.0, 1.0)).toFloat()
        } + (0 to 0.6f)
        val mic = FloatArray(TestPlan.totalSamples) { random.nextFloat() * 0.001f - 0.0005f }
        for ((delay, gain) in echoes) {
            for (i in SPEAKER_DELAY + delay until mic.size) mic[i] += MOVIE_GAIN * gain * speaker[i - SPEAKER_DELAY - delay]
        }
        val voice = talking(Step.Both.seconds * SAMPLE_RATE, pitch = 190.0, seed = 5)
        for (step in listOf(Step.Voice, Step.Both)) {
            for (i in 0 until step.seconds * SAMPLE_RATE) mic[TestPlan.startOf(step) + i] += 0.4f * voice[i]
        }
        return FloatArray(mic.size) { mic[it].coerceIn(-1f, 1f) }
    }

    @Test
    fun theSpeakerDelayIsFound() {
        val found = speakerDelay(roomTake(), reference)
        assertTrue(abs(found - SPEAKER_DELAY) < SAMPLE_RATE / 500, "found $found, and it is $SPEAKER_DELAY")
    }

    @Test
    fun theMovieGoesOnlyWhenTheCancellerKnowsIt() {
        onAppleSilicon()
        val mic = roomTake()
        val sounds = listOf(
            Sound("raw", "Raw microphone", mic, ""),
            Sound("blind", "The canceller without the movie", WebRtcCanceller().clean(mic, FloatArray(reference.size)), ""),
            Sound("knowing", "The canceller with the movie", WebRtcCanceller().clean(mic, reference), ""),
        )
        val (_, blind, knowing) = resultLines(sounds).also { println(reportOf("Made-up room", it)) }
        assertTrue(assertNotNull(blind.gained) < 6, "without the movie it gained ${blind.gained} dB")
        assertTrue(assertNotNull(knowing.gained) > 20, "with the movie it gained ${knowing.gained} dB")
        val kept = assertNotNull(knowing.score.voiceKept)
        assertTrue(kept > -12, "the voice changed by $kept dB")
    }

    @Test
    fun theFilesOfAPhoneGetATable() {
        onAppleSilicon()
        val folder = Files.createTempDirectory("echo-test").toFile()
        try {
            val mic = roomTake()
            folder.resolve("raw.wav").writeBytes(wavOf(mic, channels = 1))
            folder.resolve("call.wav").writeBytes(wavOf(mic, channels = 1))
            folder.resolve("${EchoTestRun.REFERENCE}.wav").writeBytes(wavOf(reference, channels = 2))
            val table = tableOf(folder)
            assertContains(table, "Raw microphone: ")
            assertContains(table, "call: ")
            assertContains(table, "WebRTC's canceller")
        } finally {
            folder.deleteRecursively()
        }
    }

    private companion object {
        /** 130 ms from the app to the ear. */
        const val SPEAKER_DELAY = SAMPLE_RATE * 13 / 100

        /** Makes the movie 6 dB quieter than the voice at the microphone. */
        const val MOVIE_GAIN = 0.2f
    }
}
