package app.design

import app.i18n.EnAppStrings
import app.room.RoomPanels
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** On a wide window, the focused chat field stretches to the rail, and the status line slides away. */
class ComposerWidenTest {

    /** The rig renders 960dp at a density of 2, so bounds are in these pixels. */
    private val width = 1920f

    private fun RoomRig.Room.settle() = repeat(6) {
        Thread.sleep(80)
        driver.frames(4)
    }

    private fun RoomRig.Room.fieldRight(): Float =
        boundsOf(assertNotNull(described(EnAppStrings.roomChatInput), "the chat field exists")).right

    private fun RoomRig.Room.showsStatus() = driver.shows(EnAppStrings.roomPingDisconnected)

    @Test
    fun theFocusedFieldReachesTheRailAndTheStatusLineMakesWay() = RoomRig.drive(solo = false, television = false) {
        settle()
        assertTrue(showsStatus(), "the status line shows at rest")
        val rest = fieldRight()
        assertTrue(rest < width * 0.37f, "the field keeps to the chat dock at rest ($rest)")

        DesignHarness.onUiThread { ui.chatFocus.requestFocus() }
        settle()
        val wide = fieldRight()
        assertTrue(wide > width * 0.8f, "the focused field reaches toward the rail ($wide)")
        assertFalse(showsStatus(), "the status line slid away")
        driver.save("composer-wide-focused")

        DesignHarness.onUiThread { ui.composerFocused.value = false }
        settle()
        assertTrue(fieldRight() < width * 0.37f, "the field goes back to the dock")
        assertTrue(showsStatus(), "the status line comes back")
    }

    @Test
    fun anOpenPanelStopsTheField() = RoomRig.drive(solo = false, television = false, remembered = RoomPanels(sharedPlaylist = true)) {
        settle()
        DesignHarness.onUiThread { ui.chatFocus.requestFocus() }
        settle()
        val right = fieldRight()
        // The panel is 38 percent of the window wide, beside the rail.
        assertTrue(right < width * 0.62f - 100f, "the field ends before the open panel ($right)")
        assertTrue(right > width * 0.37f, "the field still grows ($right)")
        driver.save("composer-wide-panel")
    }
}
