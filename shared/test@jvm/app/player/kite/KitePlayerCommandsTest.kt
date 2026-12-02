package app.player.kite

import io.github.yuroyami.kiteplayer.KitePlayer
import io.github.yuroyami.kiteplayer.PlayerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A closed KitePlayer refuses every command with an IllegalStateException, also a player that
 * closed itself. A refusal that nothing catches ends the app, so every command goes through
 * [playerCommand].
 */
class KitePlayerCommandsTest {

    @Test
    fun aCommandThatThePlayerTakesRuns() {
        var ran = false
        assertTrue(playerCommand { ran = true })
        assertTrue(ran)
    }

    @Test
    fun aRefusalDoesNotEscape() {
        assertFalse(playerCommand { throw IllegalStateException("the player is closed, so pause cannot run") })
    }

    /** A cancellation is an IllegalStateException too, and it must still stop its coroutine. */
    @Test
    fun aCancellationStillEscapes() {
        assertFailsWith<CancellationException> { playerCommand { throw CancellationException("the room closed") } }
    }

    @Test
    fun anotherFailureStillEscapes() {
        assertFailsWith<IllegalArgumentException> { playerCommand { throw IllegalArgumentException("a negative position") } }
    }

    /** The real player: after its close, a command is refused and the guard takes the refusal. */
    @Test
    fun aClosedPlayerRefusesAndTheGuardTakesIt() {
        val player = KitePlayer(PlayerConfig())
        runBlocking { player.closeAndAwait() }
        assertFailsWith<IllegalStateException> { player.pause() }
        assertFalse(playerCommand { player.pause() })
    }

    private val bareCommand = Regex("""kite\?\.(pause|play|requestSeek|set[A-Z]\w*)\(""")

    @Test
    fun kiteImplSendsEveryCommandThroughTheGuard() {
        val bare = File("src@nonWeb/app/player/kite/KiteImpl.kt").readLines()
            .mapIndexedNotNull { index, line -> if (bareCommand.containsMatchIn(line)) "${index + 1}: ${line.trim()}" else null }
        assertEquals(emptyList(), bare)
    }

    /** The iOS picture in picture surface attaches a renderer of its own, and must also close it. */
    @Test
    fun theIosPictureInPictureGuardsAndClosesItsRenderer() {
        val lines = File("src@ios/app/player/kite/KitePictureInPicture.ios.kt").readLines()
        val bare = lines.filter { Regex("""\.(attach|detach)Renderer\(""").containsMatchIn(it) && "playerCommand" !in it }
        assertEquals(emptyList(), bare.map { it.trim() })
        assertTrue(lines.any { "renderer.close()" in it }, "the renderer of the picture in picture surface is never closed")
    }
}
