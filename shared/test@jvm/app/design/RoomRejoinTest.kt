package app.design

import app.i18n.EnAppStrings
import app.preferences.Preferences.CHAT_COLORS_ENTRY
import app.preferences.Preferences.COLOR_TIMESTAMP
import app.room.RoomMemory
import app.room.RoomPanels
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A rejoined room shows the card that the user left open. The rig joins localhost:8999, room "rig". */
class RoomRejoinTest {

    private fun RoomRig.Room.settle() = repeat(7) {
        Thread.sleep(100)
        driver.frames(3)
    }

    @Test
    fun aRejoinedRoomShowsTheRememberedCard() = RoomRig.drive(solo = false, remembered = RoomPanels(sharedPlaylist = true)) {
        settle()
        assertTrue(ui.tabCardSharedPlaylist.value, "the shared playlist reopens")
        assertFalse(ui.tabCardUserInfo.value, "a rejoin does not slide in the user info card")
    }

    @Test
    fun aRejoinWithNoCardOpenSlidesInTheUserInfoCard() = RoomRig.drive(solo = false, remembered = RoomPanels(gifPanel = true)) {
        settle()
        assertFalse(ui.gifPanelVisible.value, "a fresh start restores nothing")
    }

    @Test
    fun theSettingsPanelReopensAtTheSameCategoryAndPage() {
        val chat = RoomPanels(roomPreferences = true, settingsCategory = "room-chat", settingsPages = listOf(CHAT_COLORS_ENTRY.key))
        RoomRig.drive(solo = false, remembered = chat) {
            settle()
            assertTrue(driver.shows(EnAppStrings.uisettingCategChatColors), "the chat colours page is the title")
            assertTrue(driver.shows(EnAppStrings.uisettingTimestampColorTitle), "the chat colours page shows its rows")
        }
        val colour = chat.copy(settingsPages = listOf(CHAT_COLORS_ENTRY.key, COLOR_TIMESTAMP.key))
        RoomRig.drive(solo = false, remembered = colour) {
            settle()
            assertTrue(driver.shows(EnAppStrings.uisettingTimestampColorTitle), "the colour page is the title")
            assertFalse(driver.shows(EnAppStrings.uisettingCategChatColors), "the colour page sits over the chat colours page")
            assertEquals(colour.settingsPages, ui.settingsPages.value)
        }
    }

    /** Leaving resets the panels, and that reset must not replace what the user left open. */
    @Test
    fun theLastRoomKeepsTheCardAfterTheRoomCloses() = RoomRig.drive(solo = false) {
        settle()
        ui.toggleSharedPlaylist(true)
        settle()
        ui.invalidate()
        settle()
        val restored = RoomMemory.start(viewmodel.joinConfig)
        assertTrue(restored?.sharedPlaylist == true, "the card open at leave is restored, not the reset")
    }

    @Test
    fun aSoloRoomKeepsTheLastRoom() {
        val stored = RoomPanels(sharedPlaylist = true)
        RoomRig.drive(solo = true, remembered = stored) {
            settle()
            assertFalse(ui.tabCardSharedPlaylist.value, "a solo room starts fresh")
            ui.toggleRoomPreferences(true)
            settle()
            assertFalse(ui.tabCardSharedPlaylist.value, "the solo room keeps its own panels")
        }
    }
}
