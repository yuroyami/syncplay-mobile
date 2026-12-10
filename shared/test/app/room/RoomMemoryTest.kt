package app.room

import app.home.JoinConfig
import app.player.PlayerImpl.TrackType
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A rejoin of the last room reopens its open card. Every other start is fresh. */
class RoomMemoryTest {
    private val join = JoinConfig(user = "yuroyami", room = "movie-night", ip = "syncplay.pl", port = 8997)
    private val panels = RoomPanels(roomPreferences = true, settingsCategory = "room-chat", settingsPages = listOf("chat_colors"), tracksTab = TrackType.SUBTITLE)

    @BeforeTest fun clean() = RoomMemory.forget()
    @AfterTest fun cleanAfter() = RoomMemory.forget()

    private fun leaveWith(open: RoomPanels, depth: Int = 0) {
        assertNull(RoomMemory.start(join), "the first visit starts fresh")
        RoomMemory.note(open)
        RoomMemory.noteScroll("settings/room-chat", depth)
    }

    @Test
    fun aRejoinWithACardOpenRestoresTheCardAndItsDepth() {
        leaveWith(panels, depth = 420)
        assertEquals(panels, RoomMemory.start(join))
        assertEquals(420, RoomMemory.scroll("settings/room-chat"))
    }

    @Test
    fun aRejoinWithNoCardOpenStartsFresh() {
        leaveWith(RoomPanels(gifPanel = true), depth = 420)
        assertNull(RoomMemory.start(join), "no card was open, so the user info card slides in")
        assertEquals(0, RoomMemory.scroll("settings/room-chat"), "a fresh start drops the old depths")
    }

    @Test
    fun anotherRoomStartsFresh() {
        leaveWith(panels, depth = 420)
        for (other in listOf(join.copy(room = "Movie-night"), join.copy(port = 8998), join.copy(ip = "other.host"))) {
            assertNull(RoomMemory.start(other), "$other starts fresh")
        }
    }

    @Test
    fun hostNamesIgnoreCaseAndSpaces() {
        leaveWith(panels)
        assertEquals(panels, RoomMemory.start(join.copy(ip = " SyncPlay.PL")))
    }

    @Test
    fun aClosedAppStartsFresh() {
        leaveWith(panels, depth = 420)
        RoomMemory.forget()
        assertNull(RoomMemory.start(join))
    }

    @Test
    fun aSoloRoomNeitherReadsNorWritesTheMemory() {
        leaveWith(panels, depth = 420)
        assertNull(RoomMemory.start(join = null), "a solo room starts fresh")
        RoomMemory.note(RoomPanels(sharedPlaylist = true))
        RoomMemory.noteScroll("settings/room-chat", 0)
        assertEquals(panels, RoomMemory.start(join), "the solo room changed nothing")
        assertEquals(420, RoomMemory.scroll("settings/room-chat"))
    }
}
