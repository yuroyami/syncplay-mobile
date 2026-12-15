package app.utils

import app.Screen
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoomModeGuardsTest {

    // A back swipe in the room draws the home page as a preview while the room is still on top.
    @Test
    fun aPreviewUnderTheRoomKeepsRoomMode() {
        assertFalse(mayExitRoomMode(Screen.Room(joinConfig = null)))
    }

    @Test
    fun aPageOnTopLeavesRoomMode() {
        assertTrue(mayExitRoomMode(Screen.Home))
        assertTrue(mayExitRoomMode(Screen.Settings()))
        assertTrue(mayExitRoomMode(null))
    }

    // After a phone call the room must ask for its orientation again, or the display can stay
    // in portrait while the room draws in landscape.
    @Test
    fun theRoomAsksAgainAfterTheBackground() {
        val reassert = RoomOrientationReassert()
        reassert.onStop()
        assertTrue(reassert.onResume())
    }

    @Test
    fun theRoomAsksOnceForEachTripToTheBackground() {
        val reassert = RoomOrientationReassert()
        assertFalse(reassert.onResume(), "the first resume follows no stop")
        reassert.onStop()
        assertTrue(reassert.onResume())
        assertFalse(reassert.onResume(), "a pause without a stop, such as a dialog, asks nothing")
    }
}
