package app.home

import app.design.DesignHarness
import app.preferences.Preferences.REVIEW_LAUNCHES
import app.preferences.set
import app.preferences.value
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The app asks for a store review on some launches, and never on the first one. */
class ReviewRequestTest {
    private var before = 0

    @BeforeTest
    fun startAtZero() {
        DesignHarness.initDatastore()
        before = REVIEW_LAUNCHES.value()
        store(0)
    }

    // The store is shared by the whole run, so the next class must find it as it was.
    @AfterTest
    fun restore() = store(before)

    @Test
    fun theSecondTheFifthAndEveryTenthLaunchAsk() {
        val asked = (1..50).filter { launch ->
            var asks = 0
            runBlocking { countLaunchForReview { asks++ } }
            await(launch)
            asks == 1
        }
        assertEquals(listOf(2, 5, 10, 20, 30, 40, 50), asked)
    }

    @Test
    fun aPlatformWithoutAStoreCountsNothing() {
        runBlocking { countLaunchForReview(null) }
        assertEquals(0, REVIEW_LAUNCHES.value())
    }

    private fun store(launches: Int) {
        runBlocking { REVIEW_LAUNCHES.set(launches) }
        await(launches)
    }

    /** Waits until a write reaches the snapshot that the app reads. */
    private fun await(launches: Int) {
        var tries = 0
        while (REVIEW_LAUNCHES.value() != launches && tries++ < 100) Thread.sleep(10)
        assertEquals(launches, REVIEW_LAUNCHES.value())
    }
}
