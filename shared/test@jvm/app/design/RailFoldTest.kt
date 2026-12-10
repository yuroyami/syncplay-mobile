package app.design

import androidx.compose.ui.geometry.Offset
import app.room.RAIL_FOLD_DELAY
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The unfolded room actions of the landscape rail. They fold a short time after the last press on
 * the rail, and at once on a press anywhere else. Presses elsewhere never keep them open.
 */
class RailFoldTest {

    /** A point over the video with no control on it, in a room with no server (so no chat). */
    private val emptyVideo = Offset(480f, 540f)

    @Test
    fun aPressOutsideTheRailFoldsTheActionsAtOnce() = RoomRig.drive(television = false, withVideo = true) {
        ui.railActionsExpanded.value = true
        driver.frames(10)
        assertNotNull(ui.railBoundsInWindow, "The rail reports its place")
        driver.tap(emptyVideo)
        driver.frames(5)
        assertFalse(ui.railActionsExpanded.value, "A press on the video folds the actions")
    }

    @Test
    fun aPressOnTheRailKeepsTheActionsOpen() = RoomRig.drive(television = false, withVideo = true) {
        ui.railActionsExpanded.value = true
        driver.frames(10)
        val rail = assertNotNull(ui.railBoundsInWindow)
        // A press inside the rail, as the room's press handler reports it. A real tap there would
        // also press a key.
        ui.pressAt(rail.center)
        driver.frames(5)
        assertTrue(ui.railActionsExpanded.value, "A press on the rail does not fold it")
    }

    @Test
    fun theActionsFoldAfterTheDelayWithoutRailInput() = RoomRig.drive(television = false, withVideo = true) {
        ui.railActionsExpanded.value = true
        driver.frames(10)
        // Input elsewhere in the room, such as a key for the video, does not restart the delay.
        ui.noteHudActivity()
        Thread.sleep(RAIL_FOLD_DELAY.inWholeMilliseconds + 600)
        driver.frames(10)
        assertFalse(ui.railActionsExpanded.value, "The actions fold after the delay")
    }
}
