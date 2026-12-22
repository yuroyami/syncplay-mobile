package app.sync

import app.room.switchRoom
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Undo takes back the last change of the list, whoever made it, and never crosses a room change (#267). */
class PlaylistUndoTest {

    private val one = "https://example.com/1.mp4"
    private val two = "https://example.com/2.mp4"

    private fun TwoClientRoom.connect() = waitUntil("both clients connect") { alice.connected && bob.connected }

    private val TwoClientRoom.Client.list get() = viewmodel.session.sharedPlaylist.toList()

    @Test
    fun undoDoesNotCarryAListIntoAnotherRoom() = TwoClientRoom().use { room ->
        room.connect()
        val playlist = room.alice.viewmodel.playlistManager
        pause(200)
        playlist.addURLs(listOf(one, two))
        room.waitUntil("the list arrives") { room.alice.list.size == 2 }
        playlist.moveItem(0, 1)
        room.waitUntil("the move arrives") { room.bob.list == listOf(two, one) }
        assertTrue(playlist.canUndo.value)

        room.alice.viewmodel.switchRoom("other")
        assertFalse(playlist.canUndo.value)
        pause(500)
        playlist.undoLastPlaylistChange()
        pause(500)
        assertEquals(emptyList(), room.alice.list)
        assertEquals(listOf(two, one), room.bob.list)
    }

    @Test
    fun undoTakesBackTheChangeOfAnotherMemberFirst() = TwoClientRoom().use { room ->
        room.connect()
        pause(200)
        val playlist = room.alice.viewmodel.playlistManager
        playlist.addURLs(listOf(one))
        room.waitUntil("the first entry arrives") { room.bob.list == listOf(one) }
        room.bob.viewmodel.playlistManager.addURLs(listOf(two))
        room.waitUntil("the second entry arrives") { room.alice.list == listOf(one, two) }

        playlist.undoLastPlaylistChange()
        room.waitUntil("the second entry goes") { room.bob.list == listOf(one) }
        playlist.undoLastPlaylistChange()
        room.waitUntil("the first entry goes") { room.bob.list.isEmpty() }
        assertFalse(playlist.canUndo.value, "an undo is not an edit of its own")
    }

    @Test
    fun aListThatWasClearedHasNothingSelected() = TwoClientRoom().use { room ->
        room.connect()
        val session = room.alice.viewmodel.session
        val playlist = room.alice.viewmodel.playlistManager
        playlist.addURLs(listOf(one, two))
        room.waitUntil("the list arrives") { room.alice.list.size == 2 }
        playlist.sendPlaylistSelection(1)
        room.waitUntil("the entry loads") { session.spIndex.intValue == 1 }
        playlist.clearPlaylist()
        room.waitUntil("the list empties") { room.alice.list.isEmpty() }
        assertEquals(-1, session.spIndex.intValue)
    }

    @Test
    fun aSelectionWithoutANameStillCounts() = TwoClientRoom().use { room ->
        room.connect()
        val alice = room.alice
        alice.viewmodel.playlistManager.addURLs(listOf(one, two))
        room.waitUntil("the list arrives") { alice.list.size == 2 }
        alice.viewmodel.networkManager.handlePacket("""{"Set": {"playlistIndex": {"user": null, "index": 1}}}""")
        room.waitUntil("the entry loads") { alice.player.loads.isNotEmpty() }
        assertEquals(1, alice.viewmodel.session.spIndex.intValue)
    }
}
