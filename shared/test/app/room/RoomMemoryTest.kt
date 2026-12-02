package app.room

import app.home.JoinConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The app reopens the last room the way the user left it, and starts every other room fresh. */
class RoomMemoryTest {
    private val join = JoinConfig(user = "yuroyami", room = "movie-night", ip = "syncplay.pl", port = 8997)
    private val panels = RoomPanels(sharedPlaylist = true, roomPreferences = true, settingsCategory = "room-chat", settingsPages = listOf("chat_colors"))
    private val stored = RoomMemory.encode(RememberedRoom("syncplay.pl", 8997, "movie-night", panels))

    @Test
    fun theSameRoomRestoresItsPanels() {
        assertEquals(RoomStart(panels = panels, remember = null), RoomMemory.start(stored, join))
    }

    @Test
    fun theSameServerIgnoresCaseButTheRoomNameDoesNot() {
        assertEquals(panels, RoomMemory.start(stored, join.copy(ip = " SyncPlay.PL")).panels)
        assertNull(RoomMemory.start(stored, join.copy(room = "Movie-night")).panels)
    }

    @Test
    fun anotherRoomStartsFreshAndBecomesTheLastRoom() {
        for (other in listOf(join.copy(room = "other"), join.copy(port = 8998), join.copy(ip = "example.org"))) {
            val start = RoomMemory.start(stored, other)
            assertNull(start.panels, "$other starts fresh")
            assertEquals(RememberedRoom(other.ip, other.port, other.room), start.remember)
        }
    }

    @Test
    fun theFirstJoinStartsFreshAndIsRemembered() {
        assertEquals(RoomStart(panels = null, remember = RememberedRoom("syncplay.pl", 8997, "movie-night")), RoomMemory.start(null, join))
    }

    @Test
    fun aSoloRoomStartsFreshAndKeepsTheLastRoom() {
        assertEquals(RoomStart(panels = null, remember = null), RoomMemory.start(stored, join = null))
        assertEquals(RoomStart(panels = null, remember = null), RoomMemory.start(null, join = null))
    }

    /** Remember joining info off: every room starts fresh, and the app stores no room. */
    @Test
    fun withRememberingOffEveryRoomStartsFreshAndNothingIsStored() {
        assertEquals(RoomStart(panels = null, remember = null), RoomMemory.start(stored, join, remember = false))
        assertEquals(RoomStart(panels = null, remember = null), RoomMemory.start(null, join, remember = false))
    }

    @Test
    fun aBrokenValueStartsFresh() {
        for (broken in listOf("", "{", "not json", "[]", """{"server":8997}""", """{"server":"syncplay.pl","port":"x","room":"movie-night"}""")) {
            val start = RoomMemory.start(broken, join)
            assertNull(start.panels, "'$broken' starts fresh")
            assertEquals(RememberedRoom("syncplay.pl", 8997, "movie-night"), start.remember, "'$broken' is replaced")
        }
    }

    /** A value from an older or newer version still reads: missing fields take their defaults. */
    @Test
    fun aValueFromAnotherVersionStillRestores() {
        val older = """{"server":"syncplay.pl","port":8997,"room":"movie-night"}"""
        assertEquals(RoomPanels(), RoomMemory.start(older, join).panels)
        val newer = """{"server":"syncplay.pl","port":8997,"room":"movie-night","panels":{"sharedPlaylist":true,"theatre":true},"pinned":1}"""
        assertEquals(RoomPanels(sharedPlaylist = true), RoomMemory.start(newer, join).panels)
    }
}
