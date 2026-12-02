package app.voice.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplayWindowTest {

    private fun ReplayWindow.take(counter: Long): Boolean = mayAccept(counter).also { if (it) accept(counter) }

    @Test
    fun aCounterIsTakenOnce() {
        val window = ReplayWindow()
        assertTrue(window.take(0))
        assertFalse(window.take(0))
        assertTrue(window.take(1))
        assertFalse(window.take(1))
    }

    @Test
    fun lateCountersInsideTheWindowAreTakenOnce() {
        val window = ReplayWindow()
        assertTrue(window.take(100))
        assertTrue(window.take(37))
        assertFalse(window.take(37))
        assertTrue(window.take(99))
        assertFalse(window.take(36), "64 below the highest is outside the window")
    }

    @Test
    fun aBigJumpClearsTheWindow() {
        val window = ReplayWindow()
        (0L..10L).forEach { assertTrue(window.take(it)) }
        assertTrue(window.take(1_000))
        assertTrue(window.take(990))
        assertFalse(window.take(10))
    }

    @Test
    fun mayAcceptDoesNotMoveTheWindow() {
        val window = ReplayWindow()
        assertTrue(window.mayAccept(5))
        assertTrue(window.mayAccept(5), "a packet that failed authentication leaves no mark")
    }
}
