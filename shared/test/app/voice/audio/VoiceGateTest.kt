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
    fun itHoldsFor500MsAfterTheVoice() {
        val gate = VoiceGate()
        assertTrue(gate.shouldSend(tone(0.3f)))
        repeat(25) { assertTrue(gate.shouldSend(FloatArray(960)), "frame ${it + 1} after the voice") }
        assertFalse(gate.shouldSend(FloatArray(960)))
    }

    /** A -45 dB voice, which the old -40 dB default cut, opens the gate. Room noise at -60 dB does not. */
    @Test
    fun theDefaultOpensForQuietSpeech() {
        assertTrue(VoiceGate().shouldSend(tone(0.0080f)))
        assertFalse(VoiceGate().shouldSend(tone(0.0014f)))
    }
}
