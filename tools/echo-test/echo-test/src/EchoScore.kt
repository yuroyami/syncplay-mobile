package app.echotest

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow

/** What one method did in one take. All values are in decibels. */
class EchoScore(
    /** The room with nobody talking. */
    val room: Double,
    /** The person alone. */
    val voice: Double,
    /** What is left of the movie while nobody talks. */
    val movieLeft: Double,
    /** The person and the movie together. */
    val both: Double,
) {
    /**
     * How far the voice stands above the movie that is left. Each method records with its own gain, and
     * this number does not depend on the gain, so methods can be compared.
     */
    val voiceOverMovie: Double get() = voice - movieLeft

    /** True when the movie is gone: what is left is as quiet as the room. */
    val movieGone: Boolean get() = movieLeft < room + 3

    /**
     * How much quieter the voice gets while the movie plays. 0 is ideal. Null when the movie that is
     * left is so loud that the voice cannot be told apart.
     */
    val voiceKept: Double? get() =
        if (both < movieLeft + 3) null else 10 * log10(power(both) - power(movieLeft)) - voice

    /** False when the person read too quietly, so the numbers mean nothing. */
    val voiceHeard: Boolean get() = voice > room + 10

    /** The limits are a first guess. The recordings decide, so listen to them too. */
    val verdict: Verdict get() {
        val kept = voiceKept
        return when {
            !voiceHeard -> Verdict.Unclear
            voiceOverMovie < 12 || kept == null || kept < -12 -> Verdict.Bad
            voiceOverMovie >= 20 && kept >= -6 -> Verdict.Good
            else -> Verdict.Usable
        }
    }
}

enum class Verdict(val label: String) {
    Good("Good"), Usable("Usable"), Bad("Bad"), Unclear("Voice too quiet, repeat")
}

private fun power(decibels: Double) = 10.0.pow(decibels / 10)

/** Measures a whole take. [take] holds [TestPlan.totalSamples] mono samples. */
fun scoreOf(take: FloatArray): EchoScore {
    require(take.size >= TestPlan.totalSamples) { "The take has ${take.size} samples and needs ${TestPlan.totalSamples}." }
    val filtered = withoutRumble(take)
    fun level(step: Step) = loudLevel(filtered, TestPlan.measured(step))
    return EchoScore(room = level(Step.Room), voice = level(Step.Voice), movieLeft = level(Step.Movie), both = level(Step.Both))
}

/** The level of the loudest 40 % of the 20 ms frames, so the pauses between words do not count. */
internal fun loudLevel(sound: FloatArray, range: IntRange): Double {
    val frame = SAMPLE_RATE / 50
    val powers = (range.first..range.last - frame + 1 step frame).map { start ->
        var sum = 0.0
        for (i in start until start + frame) sum += sound[i].toDouble() * sound[i]
        sum / frame
    }.sortedDescending()
    val loud = powers.take((powers.size * 0.4).toInt().coerceAtLeast(1)).average()
    return 10 * log10(loud + 1e-12)
}

/** Cuts the sound below 120 Hz, which is mostly handling noise and carries no speech. */
private fun withoutRumble(sound: FloatArray): FloatArray {
    val keep = exp(-2 * PI * 120 / SAMPLE_RATE)
    val out = FloatArray(sound.size)
    var x1 = 0.0
    var y1 = 0.0
    var z1 = 0.0
    for (i in sound.indices) {
        val y = keep * (y1 + sound[i] - x1)
        val z = keep * (z1 + y - y1)
        x1 = sound[i].toDouble()
        y1 = y
        z1 = z
        out[i] = z.toFloat()
    }
    return out
}
