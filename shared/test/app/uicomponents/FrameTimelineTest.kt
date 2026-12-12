package app.uicomponents

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An animation shows each frame for its own delay, and loops as its file says. */
class FrameTimelineTest {
    private val delays = intArrayOf(50, 100, 150)

    @Test
    fun eachFrameShowsForItsOwnDelay() {
        val timeline = FrameTimeline(delays, loopCount = 0)
        assertEquals(listOf(0, 0, 1, 1, 2, 2), listOf(0L, 49L, 50L, 149L, 150L, 299L).map(timeline::frameAt))
    }

    @Test
    fun aFileThatLoopsForeverStartsAgainAfterItsLastFrame() {
        val timeline = FrameTimeline(delays, loopCount = 0)
        assertEquals(0, timeline.frameAt(300))
        assertEquals(1, timeline.frameAt(300 * 1000L + 60))
        assertFalse(timeline.ended(300 * 1000L))
    }

    @Test
    fun aFiniteLoopStopsOnItsLastFrame() {
        val timeline = FrameTimeline(delays, loopCount = 2)
        assertEquals(0, timeline.frameAt(300))
        assertFalse(timeline.ended(599))
        assertTrue(timeline.ended(600))
        assertEquals(2, timeline.frameAt(600))
        assertEquals(2, timeline.frameAt(60_000))
    }

    @Test
    fun aSingleFrameHasEndedAtOnce() {
        val timeline = FrameTimeline(intArrayOf(100), loopCount = 0)
        assertTrue(timeline.ended(0))
        assertEquals(0, timeline.frameAt(5_000))
    }

    @Test
    fun theTimeToTheNextFrameIsWhatTheShownFrameHasLeft() {
        val timeline = FrameTimeline(intArrayOf(100, 50, 200), loopCount = 0)
        assertEquals(100L, timeline.millisToNextFrame(0))
        assertEquals(40L, timeline.millisToNextFrame(60))
        assertEquals(50L, timeline.millisToNextFrame(100))
        assertEquals(200L, timeline.millisToNextFrame(150))
        assertEquals(100L, timeline.millisToNextFrame(350), "the second loop starts again with the first frame")
        assertEquals(0L, FrameTimeline(intArrayOf(100, 100), loopCount = 1).millisToNextFrame(250), "an ended animation waits for nothing")
    }

    @Test
    fun aLongAnimationShowsTheSameFramesAsAStepByStepSearch() {
        // Some delays are 0, so some frames never show.
        val delays = IntArray(400) { (it % 7) * 10 }
        val timeline = FrameTimeline(delays, loopCount = 0)
        val ends = delays.toList().runningReduce(Int::plus)
        val loop = ends.last().toLong()
        var ms = 0L
        while (ms < loop * 2) {
            val expected = ends.indexOfFirst { it > ms % loop }
            assertEquals(expected, timeline.frameAt(ms), "frame at $ms ms")
            ms += 3
        }
    }
}
