package app.design

import app.i18n.EnAppStrings
import app.preferences.Preferences.CHAT_COLORS_ENTRY
import app.preferences.Preferences.COLOR_TIMESTAMP
import app.preferences.Preferences.LAST_ROOM
import app.preferences.value
import app.room.RememberedRoom
import app.room.RoomMemory
import app.room.RoomPanels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A rejoined room shows the panels that the user left open. The rig joins localhost:8999, room "rig". */
class RoomRejoinTest {

    private fun RoomRig.Room.settle() = repeat(7) {
        Thread.sleep(100)
        driver.frames(3)
    }

    private fun rig(panels: RoomPanels) = RoomMemory.encode(RememberedRoom("localhost", 8999, "rig", panels))

    @Test
    fun aRejoinedRoomShowsTheRememberedPanel() = RoomRig.drive(solo = false, remembered = rig(RoomPanels(sharedPlaylist = true))) {
        settle()
        assertTrue(ui.tabCardSharedPlaylist.value, "the shared playlist reopens")
        assertFalse(ui.tabCardUserInfo.value, "a rejoin does not slide in the user info card")
    }

    @Test
    fun theSettingsPanelReopensAtTheSameCategoryAndPage() {
        val chat = RoomPanels(roomPreferences = true, settingsCategory = "room-chat", settingsPages = listOf(CHAT_COLORS_ENTRY.key))
        RoomRig.drive(solo = false, remembered = rig(chat)) {
            settle()
            assertTrue(driver.shows(EnAppStrings.uisettingCategChatColors), "the chat colours page is the title")
            assertTrue(driver.shows(EnAppStrings.uisettingTimestampColorTitle), "the chat colours page shows its rows")
        }
        val colour = chat.copy(settingsPages = listOf(CHAT_COLORS_ENTRY.key, COLOR_TIMESTAMP.key))
        RoomRig.drive(solo = false, remembered = rig(colour)) {
            settle()
            assertTrue(driver.shows(EnAppStrings.uisettingTimestampColorTitle), "the colour page is the title")
            assertFalse(driver.shows(EnAppStrings.uisettingCategChatColors), "the colour page sits over the chat colours page")
            assertEquals(colour.settingsPages, ui.settingsPages.value)
        }
    }

    /** Leaving resets the panels, and that reset must not replace what the user left open. */
    @Test
    fun theLastRoomKeepsThePanelsAfterTheRoomCloses() = RoomRig.drive(solo = false) {
        settle()
        ui.toggleSharedPlaylist(true)
        settle()
        assertTrue(lastPanels().sharedPlaylist, "an opened panel is stored")
        ui.invalidate()
        settle()
        assertTrue(lastPanels().sharedPlaylist, "the reset on leave is not stored")
    }

    @Test
    fun aSoloRoomKeepsTheLastRoom() {
        val stored = rig(RoomPanels(sharedPlaylist = true))
        RoomRig.drive(solo = true, remembered = stored) {
            settle()
            assertFalse(ui.tabCardSharedPlaylist.value, "a solo room starts fresh")
            ui.toggleRoomPreferences(true)
            settle()
            assertEquals(stored, LAST_ROOM.value())
        }
    }

    private fun lastPanels(): RoomPanels = assertNotNull(RoomMemory.decode(LAST_ROOM.value()), "a last room is stored").panels
}
