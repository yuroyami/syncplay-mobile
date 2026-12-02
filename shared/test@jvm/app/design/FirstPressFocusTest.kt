package app.design

import androidx.compose.ui.input.key.Key
import app.i18n.EnAppStrings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * When nothing has focus, the first press of a remote or an arrow key lands on the room's main
 * action: the add key before a file loads, and the play key after.
 */
class FirstPressFocusTest {

    /** Waits out the focus hand-offs, which wait in real time. */
    private fun RoomRig.Room.settle() = repeat(7) {
        Thread.sleep(100)
        driver.frames(3)
    }

    private fun RoomRig.Room.clearFocus() {
        DesignHarness.onUiThread { driver.focusManager?.clearFocus(force = true) }
        driver.frames(5)
        assertNull(focused(), "the test starts from no focus, not from ${focusedName()}")
    }

    @Test
    fun theFirstPressInARoomWithoutMediaLandsOnTheAddKey() {
        for ((width, height) in listOf(960 to 540, 390 to 844)) {
            for (key in DIRECTIONS) {
                RoomRig.drive(solo = false, widthDp = width, heightDp = height) {
                    settle()
                    clearFocus()
                    driver.press(key)
                    settle()
                    assertEquals(EnAppStrings.roomButtonDescAdd, focusedName(), "the first $key in a ${width}x$height room")
                }
            }
        }
    }

    /** With a file, a press on hidden controls shows them, and focus lands on the play key. */
    @Test
    fun aRoomWithMediaKeepsThePlayKeyRule() {
        for (key in listOf(Key.DirectionUp, Key.DirectionDown)) {
            RoomRig.drive(withVideo = true) {
                settle()
                ui.visibleHUD.value = false
                driver.frames(30)
                driver.press(key)
                assertTrue(ui.visibleHUD.value, "$key shows the controls")
                settle()
                assertEquals(EnAppStrings.roomPlay, focusedName(), "after $key")
            }
        }
    }

    @Test
    fun theFirstPressOverVisibleControlsLandsOnThePlayKey() {
        for (key in DIRECTIONS) {
            RoomRig.drive(withVideo = true) {
                settle()
                clearFocus()
                driver.press(key)
                settle()
                assertEquals(EnAppStrings.roomPlay, focusedName(), "the first $key")
            }
        }
    }

    private companion object {
        val DIRECTIONS = listOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionLeft, Key.DirectionRight)
    }
}
