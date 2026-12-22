package app.design

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.room.rememberPictureLift
import kotlin.test.Test
import kotlin.test.assertEquals

/** The picture and its subtitles stay in view while the person types in the landscape room (#160). */
class PictureAboveKeyboardTest {
    private var typing by mutableStateOf(false)
    private var keyboard by mutableStateOf(0)

    @Test
    fun thePictureEndsAtTheKeyboardOnceItStopsMoving() {
        val seen = mutableListOf<Dp>()
        DesignHarness.drive(widthDp = 400, content = { seen += rememberPictureLift(typing, keyboard, windowPx = 1000) }) {
            DesignHarness.onUiThread { typing = true }
            for (height in 100..600 step 100) {
                DesignHarness.onUiThread { keyboard = height }
                frames(1)
            }
            await { seen.last() > 0.dp }
            assertEquals(2, seen.distinct().size, "the picture resizes once: $seen")

            DesignHarness.onUiThread { keyboard = 0; typing = false }
            await { seen.last() == 0.dp }
        }
    }

    @Test
    fun aKeyboardThatLeavesNoRoomOrServesAnotherFieldMovesNothing() {
        var lift = 0.dp
        DesignHarness.drive(widthDp = 400, content = { lift = rememberPictureLift(typing, keyboard, windowPx = 1000) }) {
            DesignHarness.onUiThread { keyboard = 600 }
            pause()
            assertEquals(0.dp, lift, "the chat field has no focus")
            DesignHarness.onUiThread { typing = true; keyboard = 990 }
            pause()
            assertEquals(0.dp, lift, "ten pixels are not a picture")
        }
    }

    private fun DesignHarness.Driver.pause() = repeat(20) { frames(1); Thread.sleep(20) }

    private fun DesignHarness.Driver.await(condition: () -> Boolean) {
        repeat(100) {
            frames(1)
            if (condition()) return
            Thread.sleep(20)
        }
        error("the picture never moved")
    }
}
