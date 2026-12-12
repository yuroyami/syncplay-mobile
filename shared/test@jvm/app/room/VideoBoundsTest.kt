package app.room

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The picture's place in the window, which Android's picture-in-picture window starts from. */
class VideoBoundsTest {

    @AfterTest
    fun reset() = VideoBounds.forget()

    @Test
    fun onlyAMoveOrAResizeCountsAsAChange() {
        VideoBounds.report(0, 0, 1920, 1080)
        val before = VideoBounds.changes.value
        // A layout pass that changes nothing reports the same place again.
        VideoBounds.report(0, 0, 1920, 1080)
        assertEquals(before, VideoBounds.changes.value)
        // A turn of the device moves the picture.
        VideoBounds.report(0, 420, 1080, 1028)
        assertEquals(before + 1, VideoBounds.changes.value)
    }
}
