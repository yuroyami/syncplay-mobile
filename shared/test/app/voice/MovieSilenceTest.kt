package app.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MovieSilenceTest {

    private class FakeEngine(var level: Int) : EngineGain {
        override fun get() = level
        override fun set(percent: Int) {
            level = percent
        }
    }

    @Test
    fun beginSilencesAndEndRestores() {
        val engine = FakeEngine(70)
        val silence = MovieSilence { engine }
        silence.begin()
        assertTrue(silence.active)
        assertEquals(0, engine.level)
        silence.end()
        assertFalse(silence.active)
        assertEquals(70, engine.level)
    }

    @Test
    fun aVolumeChangeDuringTheHoldWaits() {
        val engine = FakeEngine(70)
        val silence = MovieSilence { engine }
        silence.begin()
        silence.engineWrite(40)
        assertEquals(0, engine.level)
        assertEquals(40, silence.engineRead())
        silence.end()
        assertEquals(40, engine.level)
    }

    @Test
    fun aSecondBeginChangesNothing() {
        val engine = FakeEngine(70)
        val silence = MovieSilence { engine }
        silence.begin()
        silence.begin()
        silence.end()
        assertEquals(70, engine.level)
    }

    @Test
    fun endWithoutBeginDoesNothing() {
        val engine = FakeEngine(70)
        val silence = MovieSilence { engine }
        silence.end()
        assertEquals(70, engine.level)
        assertFalse(silence.active)
    }

    @Test
    fun keepPercentLowersInsteadOfSilencing() {
        val engine = FakeEngine(80)
        val silence = MovieSilence { engine }
        silence.begin(20)
        assertEquals(16, engine.level)
        silence.end()
        assertEquals(80, engine.level)
    }

    @Test
    fun aMissingEngineIsIgnored() {
        val silence = MovieSilence { null }
        silence.begin()
        silence.engineWrite(50)
        silence.end()
        assertFalse(silence.active)
    }

    // VLCKit and mpv keep the base and the gain in one volume value, so a gain of 150 must come back whole.
    @Test
    fun aGainAboveFullComesBackAfterTheSilence() {
        var shared = 150
        val output = EngineOutput(
            gainMax = 200,
            readVolume = { shared.coerceIn(0, 100) },
            writeVolume = { shared = it.coerceIn(0, 100) },
            readGain = { shared.coerceIn(100, 200) },
            writeGain = { shared = it.coerceIn(100, 200) },
        )
        val silence = MovieSilence { output }
        silence.begin()
        assertEquals(0, shared)
        silence.end()
        assertEquals(150, shared)
    }
}
