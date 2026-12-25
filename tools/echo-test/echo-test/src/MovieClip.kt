package app.echotest

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * Makes [seconds] of loud movie-like sound: music, drums, a talking voice and low rumbles. It is
 * interleaved stereo at 48 kHz, and it is the same on every run, so devices can be compared.
 */
fun movieClip(seconds: Int): FloatArray {
    val frames = seconds * SAMPLE_RATE
    val left = FloatArray(frames)
    val right = FloatArray(frames)
    addMusic(left, right)
    addDrums(left, right)
    addTalking(left, right)
    addRumbles(left, right)
    val out = FloatArray(frames * 2)
    val fadeIn = SAMPLE_RATE / 20
    for (i in 0 until frames) {
        val gain = if (i < fadeIn) i.toFloat() / fadeIn else 1f
        // The soft limit keeps the sound loud and stops it from clipping.
        out[2 * i] = 0.9f * tanh(1.6f * left[i]) * gain
        out[2 * i + 1] = 0.9f * tanh(1.6f * right[i]) * gain
    }
    return out
}

private fun addMusic(left: FloatArray, right: FloatArray) {
    val chords = listOf(listOf(45, 57, 60, 64), listOf(41, 57, 60, 65), listOf(48, 55, 60, 64), listOf(43, 55, 59, 62))
    val chordFrames = 2 * SAMPLE_RATE
    for (i in left.indices) {
        val t = i.toDouble() / SAMPLE_RATE
        val inChord = (i % chordFrames).toDouble() / chordFrames
        val envelope = minOf(1.0, inChord * 40) * (1 - 0.5 * inChord)
        chords[(i / chordFrames) % chords.size].forEachIndexed { voice, note ->
            val frequency = 440.0 * 2.0.pow((note - 69) / 12.0)
            var sample = 0.0
            for (harmonic in 1..8) sample += sin(2 * PI * frequency * harmonic * t + voice) / harmonic
            val pan = voice / 3.0
            left[i] += (0.07 * envelope * sample * (1 - 0.7 * pan)).toFloat()
            right[i] += (0.07 * envelope * sample * (0.3 + 0.7 * pan)).toFloat()
        }
    }
}

private fun addDrums(left: FloatArray, right: FloatArray) {
    val random = Random(7)
    val beat = SAMPLE_RATE / 2
    for (i in left.indices) {
        val t = (i % beat).toDouble() / SAMPLE_RATE
        val sample = if ((i / beat) % 2 == 0) {
            0.5 * exp(-t * 14) * sin(2 * PI * (55 * t + 6 * (1 - exp(-t * 30))))
        } else {
            0.25 * exp(-t * 22) * random.nextDouble(-1.0, 1.0)
        }
        left[i] += sample.toFloat()
        right[i] += sample.toFloat()
    }
}

/** A buzz through three moving filters. It has the rhythm and the spectrum of speech, but no words. */
private fun addTalking(left: FloatArray, right: FloatArray) {
    val talk = talking(left.size, pitch = 125.0, seed = 21)
    for (i in talk.indices) {
        left[i] += 0.9f * talk[i]
        right[i] += 0.9f * talk[i]
    }
}

/** Speech-like sound with a peak of about 0.7. Tests also use it as the person who talks. */
fun talking(samples: Int, pitch: Double, seed: Int): FloatArray {
    val random = Random(seed)
    val vowels = listOf(
        doubleArrayOf(730.0, 1090.0, 2440.0), doubleArrayOf(270.0, 2290.0, 3010.0),
        doubleArrayOf(300.0, 870.0, 2240.0), doubleArrayOf(530.0, 1840.0, 2480.0), doubleArrayOf(570.0, 840.0, 2410.0),
    )
    val out = FloatArray(samples)
    val filters = Array(3) { Resonator() }
    var start = 0
    var phase = 0.0
    while (start < samples) {
        val length = random.nextInt(SAMPLE_RATE / 9, SAMPLE_RATE / 4)
        val vowel = vowels.random(random)
        val hiss = random.nextInt(4) == 0
        val loudness = if (random.nextInt(7) == 0) 0.0 else random.nextDouble(0.5, 1.0)
        val tone = pitch * random.nextDouble(0.85, 1.25)
        filters.forEachIndexed { index, filter -> filter.tune(vowel[index], 60.0 + 50 * index) }
        for (i in 0 until minOf(length, samples - start)) {
            val place = i.toDouble() / length
            phase = (phase + tone * (1.05 - 0.1 * place) / SAMPLE_RATE) % 1.0
            val source = if (hiss && place < 0.35) random.nextDouble(-0.6, 0.6) else 1 - 2 * phase + random.nextDouble(-0.04, 0.04)
            var sample = 0.0
            for (index in filters.indices) sample += filters[index].next(source) / (1 + index)
            out[start + i] = (sample * loudness * sin(PI * place)).toFloat()
        }
        start += length
    }
    val peak = out.maxOf { abs(it) }.coerceAtLeast(1e-6f)
    for (i in out.indices) out[i] *= 0.7f / peak
    return out
}

private class Resonator {
    private var a = 0.0
    private var b = 0.0
    private var gain = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun tune(frequency: Double, bandwidth: Double) {
        val radius = exp(-PI * bandwidth / SAMPLE_RATE)
        a = 2 * radius * cos(2 * PI * frequency / SAMPLE_RATE)
        b = -radius * radius
        gain = (1 - radius) * sqrt(1 + radius * radius)
    }

    fun next(x: Double): Double {
        val y = gain * x + a * y1 + b * y2
        y2 = y1
        y1 = y
        return y
    }
}

private fun addRumbles(left: FloatArray, right: FloatArray) {
    val random = Random(3)
    val every = 6 * SAMPLE_RATE
    var low = 0.0
    for (i in left.indices) {
        val t = (i % every).toDouble() / SAMPLE_RATE - 3
        low += 0.03 * (random.nextDouble(-1.0, 1.0) - low)
        if (t < 0) continue
        val sample = (3.0 * exp(-t * 1.8) * low).toFloat()
        left[i] += sample
        right[i] += sample
    }
}
