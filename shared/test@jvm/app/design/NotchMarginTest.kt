package app.design

import app.i18n.EnAppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * A phone in landscape has its notch (the display cutout) at one side edge. The room keeps the
 * same margin at both side edges. So the keys at the edges sit at the same place whichever way the
 * phone is turned, and they never touch the screen corner on the side without the notch.
 */
class NotchMarginTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.roomVoiceEnabled = true }

    /**
     * The left edge of the first composer key and the right edge of the rail, in scene pixels.
     * [render] names a screenshot of the room, for a look by eye.
     */
    private fun edges(cutoutLeftPx: Int, cutoutRightPx: Int, render: String? = null): Pair<Float, Float> {
        var edges = 0f to 0f
        RoomRig.drive(
            solo = false, television = false, withVideo = true, widthDp = 844, heightDp = 390,
            cutoutLeftPx = cutoutLeftPx, cutoutRightPx = cutoutRightPx,
        ) {
            driver.frames(20)
            render?.let { driver.save(it) }
            val voice = boundsOf(assertNotNull(described(EnAppStrings.voiceKey), "The composer shows the voice key"))
            val more = boundsOf(assertNotNull(described(EnAppStrings.roomRailMore), "The rail shows its More cell"))
            edges = voice.left to more.right
        }
        return edges
    }

    @Test
    fun theEdgeKeysKeepTheirPlaceWhicheverWayThePhoneIsTurned() {
        val notch = 64
        val (plainLeft, plainRight) = edges(0, 0)
        val (leftA, rightA) = edges(notch, 0, render = "landscape-room-notch-left")
        val (leftB, rightB) = edges(0, notch, render = "landscape-room-notch-right")
        assertEquals(plainLeft + notch, leftA, 1f, "The notch on the left pushes the composer in")
        assertEquals(leftA, leftB, 1f, "With the notch on the right, the composer keeps the same margin")
        assertEquals(plainRight - notch, rightB, 1f, "The notch on the right pushes the rail in")
        assertEquals(rightB, rightA, 1f, "With the notch on the left, the rail keeps the same margin")
    }
}
