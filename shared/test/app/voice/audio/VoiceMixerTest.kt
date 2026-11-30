package app.voice.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class VoiceMixerTest {

    private fun tone(amplitude: Float) = FloatArray(960) { i -> amplitude * sin(2 * PI * 440.0 * i / 48_000).toFloat() }

    @Test
    fun oneQuietVoicePassesUnchanged() {
        val input = tone(0.5f)
        val out = FloatArray(960)
        VoiceMixer.mix(listOf(input), 960, out)
        assertContentEquals(input, out)
    }

    @Test
    fun twoLoudVoicesStayInsideFullScale() {
        val out = FloatArray(960)
        VoiceMixer.mix(listOf(FloatArray(960) { 0.8f }, FloatArray(960) { 0.8f }), 960, out)
        assertTrue(out.all { abs(it) <= 1.0f }, "peak ${out.maxOf { abs(it) }}")
        VoiceMixer.mix(listOf(tone(0.8f), tone(0.8f)), 960, out)
        assertTrue(out.all { abs(it) <= 1.0f }, "peak ${out.maxOf { abs(it) }}")
    }
}
