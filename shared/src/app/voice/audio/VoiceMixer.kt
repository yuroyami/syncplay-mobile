package app.voice.audio

import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.tanh

/** Adds the voices of one 20 ms slot and bends the peaks above [KNEE] so they never pass full scale. */
object VoiceMixer {

    private const val KNEE = 0.9f
    private const val HEADROOM = 1f - KNEE

    fun mix(inputs: List<FloatArray>, frames: Int, out: FloatArray) {
        for (i in 0 until frames) {
            var sum = 0f
            for (input in inputs) sum += input[i]
            out[i] = limit(sum)
        }
    }

    private fun limit(sample: Float): Float {
        val level = abs(sample)
        if (level <= KNEE) return sample
        return sign(sample) * (KNEE + HEADROOM * tanh((level - KNEE) / HEADROOM))
    }
}
