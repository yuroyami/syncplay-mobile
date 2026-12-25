package app.echotest

import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EchoScoreTest {

    private val voice = talking(11 * SAMPLE_RATE, pitch = 190.0, seed = 5)
    private val movie = movieClip(TestPlan.movieSeconds)

    /** A take with the voice at full level and the movie at [movieDb] against its own level. */
    private fun take(movieDb: Double, voiceGainWithMovie: Float = 1f): FloatArray {
        val random = Random(1)
        val out = FloatArray(TestPlan.totalSamples) { random.nextFloat() * 0.0004f - 0.0002f }
        val gain = 10.0.pow(movieDb / 20).toFloat()
        for (i in 0 until TestPlan.movieSeconds * SAMPLE_RATE) out[TestPlan.movieStart + i] += gain * movie[2 * i]
        fun speak(step: Step, by: Float) {
            for (i in 0 until step.seconds * SAMPLE_RATE) out[TestPlan.startOf(step) + i] += by * 0.3f * voice[i]
        }
        speak(Step.Voice, 1f)
        speak(Step.Both, voiceGainWithMovie)
        return out
    }

    @Test
    fun aQuieterMovieGivesTheSameGainInTheScore() {
        val gained = scoreOf(take(-40.0)).voiceOverMovie - scoreOf(take(-10.0)).voiceOverMovie
        assertTrue(abs(gained - 30) < 1, "the movie got 30 dB quieter, and the score says $gained")
    }

    @Test
    fun aLoudMovieHidesTheVoice() {
        val score = scoreOf(take(0.0))
        assertNull(score.voiceKept)
        assertEquals(Verdict.Bad, score.verdict)
    }

    @Test
    fun aRemovedMovieAndAnUntouchedVoiceAreGood() {
        val score = scoreOf(take(-60.0))
        assertTrue(abs(score.voiceKept ?: -99.0) < 3, "the voice changed by ${score.voiceKept}")
        assertEquals(Verdict.Good, score.verdict)
    }

    @Test
    fun aMethodThatCutsTheVoiceIsBad() {
        assertEquals(Verdict.Bad, scoreOf(take(-70.0, voiceGainWithMovie = 0.1f)).verdict)
    }

    @Test
    fun aSilentPersonGivesNoVerdict() {
        val silent = FloatArray(TestPlan.totalSamples) { if (it % 2 == 0) 0.001f else -0.001f }
        assertEquals(Verdict.Unclear, scoreOf(silent).verdict)
    }

    @Test
    fun theStepsFillTheTake() {
        assertEquals(Step.Settle, TestPlan.stepAt(0))
        assertEquals(Step.Movie, TestPlan.stepAt(TestPlan.movieStart))
        assertEquals(Step.Both, TestPlan.stepAt(TestPlan.totalSamples))
        assertEquals(TestPlan.totalSamples, TestPlan.movieStart + TestPlan.movieSeconds * SAMPLE_RATE)
        assertTrue(Step.entries.filter { it.seconds > 1 }.all { TestPlan.measured(it).count() > 0 })
    }

    @Test
    fun aWavFileKeepsTheSound() {
        val sound = floatArrayOf(0f, 0.5f, -0.5f, 1f, -1f)
        val back = samplesOf(wavOf(sound, channels = 1))
        assertContentEquals(sound.map { (it * 100).toInt() }, back.map { (it * 100.01f).toInt() })
        assertFailsWith<IllegalArgumentException> { samplesOf(ByteArray(100)) }
    }

    @Test
    fun theMovieIsLoudAndDoesNotClip() {
        val level = loudLevel(FloatArray(movie.size / 2) { movie[2 * it] }, 0 until movie.size / 2)
        assertTrue(level > -20, "the loud part has $level dB")
        assertTrue(movie.all { abs(it) < 0.95f })
    }
}
