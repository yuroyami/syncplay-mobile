package app.utils

import app.Screen

/**
 * Whether a page outside the room may leave room mode now, given the page on [top] of the back
 * stack. A back swipe in the room draws the page below as a preview, so that page is composed
 * while the room is still on top. Only a page on top may leave room mode.
 */
fun mayExitRoomMode(top: Screen?): Boolean = top !is Screen.Room

/**
 * Tells the room when to ask for its orientation again. Android can drop the room's orientation
 * while another app holds the screen: a portrait call screen can leave the display in portrait
 * while the room still draws in landscape, and then no touch reaches the room. So the room asks
 * again each time it comes back from the background.
 */
class RoomOrientationReassert {
    private var wasInBackground = false

    /** The room went to the background (the activity stopped). */
    fun onStop() {
        wasInBackground = true
    }

    /** The room is in front again. True when it must ask for its orientation again. */
    fun onResume(): Boolean {
        val reassert = wasInBackground
        wasInBackground = false
        return reassert
    }
}
