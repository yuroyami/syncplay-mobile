package app.player.kite

import kotlin.test.Test
import kotlin.test.assertEquals

class KitePlayheadTest {
    private var now = 10_000L
    private val playhead = KitePlayhead { now }

    @Test
    fun itMovesBetweenTwoReportsAtTheSpeedOfTheRoom() {
        playhead.reported(5_000)
        playhead.runsAt(0.95)
        now += 200
        assertEquals(5_190, playhead.current())
    }

    @Test
    fun aPauseHoldsItAndALaterPlayDoesNotJump() {
        playhead.reported(5_000)
        playhead.runsAt(1.0)
        now += 100
        playhead.runsAt(0.0)
        now += 60_000
        assertEquals(5_100, playhead.current())
        playhead.runsAt(1.0)
        assertEquals(5_100, playhead.current())
    }

    @Test
    fun itDoesNotRunOnWhenTheWorkerStalls() {
        playhead.reported(5_000)
        playhead.runsAt(1.0)
        now += 30_000
        assertEquals(6_000, playhead.current())
    }

    @Test
    fun aSeekAnswersWithItsTargetUntilTheWorkerArrives() {
        playhead.reported(5_000)
        playhead.seeksTo(60_000)
        playhead.reported(5_200)
        assertEquals(60_000, playhead.current())
        playhead.reported(60_040)
        assertEquals(60_040, playhead.current())
    }

    @Test
    fun aSeekThatNeverArrivesDoesNotHideTheReportsForEver() {
        playhead.seeksTo(60_000)
        now += 5_000
        playhead.reported(7_000)
        assertEquals(7_000, playhead.current())
    }
}
