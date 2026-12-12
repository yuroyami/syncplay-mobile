package app.voice.net

import kotlin.test.Test
import kotlin.test.assertEquals

class SendRateTest {

    private fun SendRate.reports(count: Int, received: Int, lost: Int) = repeat(count) { report(received, lost) }

    @Test
    fun itStartsAt32Kbits() = assertEquals(SendLevel.Full, SendRate().level)

    @Test
    fun sixSecondsOverFifteenPercentDropTo16Kbits() {
        val rate = SendRate()
        rate.reports(2, received = 80, lost = 20)
        assertEquals(SendLevel.Full, rate.level)
        rate.reports(1, received = 80, lost = 20)
        assertEquals(SendLevel.Reduced, rate.level)
        assertEquals(16_000, rate.level.bitsPerSecond)
    }

    @Test
    fun tenSecondsOverFortyPercentPause() {
        val rate = SendRate()
        rate.reports(4, received = 50, lost = 50)
        assertEquals(SendLevel.Reduced, rate.level)
        rate.reports(1, received = 50, lost = 50)
        assertEquals(SendLevel.Paused, rate.level)
    }

    @Test
    fun twentySecondsOfLowLossStepBackUp() {
        val rate = SendRate()
        rate.reports(5, received = 50, lost = 50)
        rate.reports(9, received = 100, lost = 0)
        assertEquals(SendLevel.Paused, rate.level)
        rate.reports(1, received = 100, lost = 0)
        assertEquals(SendLevel.Reduced, rate.level)
        rate.reports(10, received = 100, lost = 0)
        assertEquals(SendLevel.Full, rate.level)
    }

    @Test
    fun aReportWithNoPacketsChangesNothing() {
        val rate = SendRate()
        rate.reports(3, received = 80, lost = 20)
        rate.reports(20, received = 0, lost = 0)
        assertEquals(SendLevel.Reduced, rate.level)
    }

    @Test
    fun aPausedSenderTriesAgainAfterTwentySecondsWithoutPackets() {
        val rate = SendRate()
        rate.reports(5, received = 50, lost = 50)
        assertEquals(SendLevel.Paused, rate.level)
        // A paused sender sends nothing, so its receiver only reports empty reports.
        rate.reports(9, received = 0, lost = 0)
        assertEquals(SendLevel.Paused, rate.level)
        rate.report(0, 0)
        assertEquals(SendLevel.Reduced, rate.level)
    }

    @Test
    fun aGoodReportBreaksABadRun() {
        val rate = SendRate()
        rate.reports(2, received = 80, lost = 20)
        rate.report(100, 0)
        rate.reports(2, received = 80, lost = 20)
        assertEquals(SendLevel.Full, rate.level)
    }
}
