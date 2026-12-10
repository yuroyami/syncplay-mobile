package app.player

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A new file starts the room at 0:00, so it never opens at the time of the file before it. */
class NewFileRewindTest {

    @Test
    fun aFileThatReplacesAnotherRewindsTheRoom() {
        assertTrue(newFileRewindsRoom(previous = "episode 1.mkv", next = "episode 2.mkv", others = emptyList()))
        assertTrue(newFileRewindsRoom(previous = "episode 1.mkv", next = "episode 2.mkv", others = listOf("episode 1.mkv")))
    }

    @Test
    fun theFirstFileAfterJoiningKeepsTheRoomPosition() {
        // A person who joins late and opens the room's file must land where the room is.
        assertFalse(newFileRewindsRoom(previous = null, next = "movie.mkv", others = listOf("movie.mkv")))
        assertFalse(newFileRewindsRoom(previous = null, next = "movie.mkv", others = emptyList()))
    }

    @Test
    fun aFileThatSomeoneElseAlreadyPlaysKeepsTheRoomPosition() {
        assertFalse(newFileRewindsRoom(previous = "trailer.mp4", next = "movie.mkv", others = listOf("movie.mkv")))
    }

    @Test
    fun theSameFileAgainKeepsTheRoomPosition() {
        assertFalse(newFileRewindsRoom(previous = "movie.mkv", next = "movie.mkv", others = emptyList()))
    }
}
