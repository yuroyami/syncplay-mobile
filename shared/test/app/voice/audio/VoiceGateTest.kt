package app.voice.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceGateTest {

    private fun tone(amplitude: Float) = FloatArray(960) { i -> amplitude * sin(2 * PI * 440.0 * i / 48_000).toFloat() }

    @Test
    fun silenceStaysClosed() {
        val gate = VoiceGate()
        repeat(50) { assertFalse(gate.shouldSend(FloatArray(960))) }
    }

    @Test
    fun aLoudFrameOpens() {
        assertTrue(VoiceGate().shouldSend(tone(0.3f)))
    }

    @Test
    fun itHoldsFor300MsAfterTheVoice() {
        val gate = VoiceGate()
        assertTrue(gate.shouldSend(tone(0.3f)))
        repeat(15) { assertTrue(gate.shouldSend(FloatArray(960)), "frame ${it + 1} after the voice") }
        assertFalse(gate.shouldSend(FloatArray(960)))
    }
}
