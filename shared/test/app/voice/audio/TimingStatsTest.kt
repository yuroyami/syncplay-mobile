package app.voice.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class TimingStatsTest {

    @Test
    fun percentilesOfAKnownSet() {
        val stats = TimingStats()
        (100L downTo 1L).forEach { stats.record(it) }
        assertEquals(100, stats.count)
        assertEquals(50L, stats.percentile(0.5))
        assertEquals(99L, stats.percentile(0.99))
    }

    @Test
    fun itCountsMissedDeadlines() {
        val stats = TimingStats()
        listOf(5_000L, 19_999L, 20_000L, 20_001L, 35_000L).forEach { stats.record(it) }
        assertEquals(2, stats.countOver(20_000))
        stats.reset()
        assertEquals(0, stats.count)
        assertEquals(0, stats.countOver(20_000))
    }
}
