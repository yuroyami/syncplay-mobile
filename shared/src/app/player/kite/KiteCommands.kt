package app.player.kite

import app.utils.loggy
import kotlinx.coroutines.CancellationException

/**
 * Runs [command] on a KitePlayer, and returns false when the player refused it.
 *
 * KitePlayer refuses every command with an IllegalStateException once it is closed, also when it
 * closed itself after an internal failure. A refusal that nothing catches ends the app. A closed
 * player plays nothing, so the refusal is logged and dropped.
 */
internal inline fun playerCommand(command: () -> Unit): Boolean = try {
    command()
    true
} catch (refused: IllegalStateException) {
    // A cancellation is an IllegalStateException too, and it must still stop its coroutine.
    if (refused is CancellationException) throw refused
    loggy("KitePlayer refused a command: ${refused.message}")
    false
}
