package app.design

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import app.room.models.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The newest chat line stays in view: when a tap shows its time, when the keyboard opens, and when
 * the list gets shorter. A tap on a line shown while the room controls are hidden shows the controls.
 */
class ChatNewestLineTest {
    /** The landscape room, then the portrait room. */
    private val shapes = listOf(960 to 540, 400 to 860)

    private val newest = "the newest line, at the very end of the list"

    /**
     * Enough lines to scroll, then the newest line as a new message, which the list follows. The
     * last two lines come from one person within a minute, so the newest line is grouped.
     */
    private fun RoomRig.Room.fill() {
        val senders = listOf("Sam", "Leo", "Ari")
        viewmodel.session.messageSequence.value = (0 until 36).map { i ->
            Message(sender = senders[(i / 3) % senders.size], content = "line $i of the evening chat", timestamp = DesignHarness.CHAT_TIME)
        } + Message(sender = "Mia", content = "first of two", timestamp = DesignHarness.CHAT_TIME)
        driver.frames(20)
        viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
            Message(sender = "Mia", content = newest, timestamp = DesignHarness.CHAT_TIME)
    }

    /** The row of the chat list that says [text]. A row carries its whole line as its spoken description. */
    private fun RoomRig.Room.rowSaying(text: String): SemanticsNode = assertNotNull(
        allNodes().firstOrNull { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { text in it } == true },
        "A row says \"$text\"",
    )

    /** The visible area of the list that holds [row]. */
    private fun RoomRig.Room.viewportOf(row: SemanticsNode): Rect {
        var node: SemanticsNode? = row
        while (node != null && node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) == null) node = node.parent
        return boundsOf(assertNotNull(node, "The row sits in a scrolling list"))
    }

    /** The text of the line that says [text], where the layout puts it. */
    private fun RoomRig.Room.textOf(text: String): Rect = boundsOf(assertNotNull(
        allNodes().lastOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { text in it.text } == true },
        "The text \"$text\" is laid out",
    ))

    private fun RoomRig.Room.assertNewestInView(where: String) {
        val viewport = viewportOf(rowSaying(newest))
        val text = textOf(newest)
        assertTrue(
            text.top >= viewport.top - 0.5f && text.bottom <= viewport.bottom + 0.5f,
            "$where: the newest line ($text) shows whole in the list ($viewport)",
        )
    }

    @Test
    fun aTapOnTheNewestLineShowsItsTimeAndKeepsTheLineInView() {
        for ((width, height) in shapes) {
            RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = width, heightDp = height) {
                fill()
                driver.frames(40)
                assertNewestInView("$width x $height, before the tap")
                driver.tap(boundsOf(rowSaying(newest)).center)
                driver.frames(40)
                assertTrue(driver.shows(DesignHarness.CHAT_TIME), "$width x $height: a tap on the newest line shows its time")
                assertNewestInView("$width x $height, after the tap")
            }
        }
    }

    /**
     * A phone keeps a system gesture area at its top edge too. The bottom bar of the landscape room
     * must not grow by it, or the touch area of the bar lies over the newest chat line and takes
     * its taps.
     */
    @Test
    fun theBottomBarLeavesTheNewestLineItsTaps() =
        RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = 800, heightDp = 360, gesturesPx = 48, gesturesTopPx = 96) {
            fill()
            driver.frames(40)
            assertTrue(!driver.shows(DesignHarness.CHAT_TIME), "No line shows its time before a tap")
            driver.tap(boundsOf(rowSaying(newest)).center)
            driver.frames(40)
            assertTrue(driver.shows(DesignHarness.CHAT_TIME), "A tap on the newest line shows its time")
            assertNewestInView("After the tap")
        }

    /** In the landscape room, the chat ends above the keyboard, so the newest line stays readable while typing. */
    @Test
    fun theLandscapeChatEndsAboveTheKeyboard() {
        val keyboardPx = mutableStateOf(0)
        RoomRig.drive(solo = false, television = false, withVideo = true, keyboardPx = keyboardPx) {
            fill()
            driver.frames(40)
            keyboardPx.value = 400
            driver.frames(40)
            // The scene is 540 dp tall at 2 px a dp, so the keyboard starts at 340 dp.
            val keyboardTop = 340f * 2f
            val viewport = viewportOf(rowSaying(newest))
            assertTrue(viewport.bottom <= keyboardTop + 0.5f, "The chat list ends above the keyboard, at ${viewport.bottom / 2f} dp")
            assertNewestInView("With the keyboard open")
        }
    }

    /** The keyboard makes the chat of the portrait room shorter. The newest line stays above the composer. */
    @Test
    fun aShorterPortraitChatKeepsTheNewestLineInView() {
        val keyboardPx = mutableStateOf(0)
        RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = 400, heightDp = 860, keyboardPx = keyboardPx) {
            fill()
            driver.frames(40)
            assertNewestInView("Before the keyboard")
            keyboardPx.value = 600
            driver.frames(40)
            assertNewestInView("With the keyboard open")
        }
    }

    /** A message taller than the list, which nobody scrolled away from, does not stop the following (#269). */
    @Test
    fun aTallMessageDoesNotStopTheFollowing() =
        RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = 800, heightDp = 360) {
            fill()
            driver.frames(40)
            viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
                Message(sender = "Leo", content = "a very long story ".repeat(120), timestamp = DesignHarness.CHAT_TIME)
            driver.frames(60)
            viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
                Message(sender = "Mia", content = newest + " again", timestamp = DesignHarness.CHAT_TIME)
            driver.frames(60)
            assertTrue(!driver.shows(EnAppStrings.roomChatNewMessages), "Nobody scrolled, so no marker shows")
            val text = textOf("$newest again")
            val viewport = viewportOf(rowSaying("$newest again"))
            assertTrue(text.bottom <= viewport.bottom + 0.5f, "The newest line ($text) shows in the list ($viewport)")
        }

    /** A reader who scrolled back keeps their place when the list gets shorter or a new line arrives. */
    @Test
    fun aReaderWhoScrolledBackKeepsTheirPlace() {
        val keyboardPx = mutableStateOf(0)
        RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = 400, heightDp = 860, keyboardPx = keyboardPx) {
            fill()
            driver.frames(40)
            val list = viewportOf(rowSaying(newest))
            // A finger drags the list down by half its height, back to older lines.
            val from = Offset(list.center.x, list.top + list.height * 0.25f)
            val to = Offset(list.center.x, list.top + list.height * 0.75f)
            DesignHarness.onUiThread { driver.scene.sendPointerEvent(PointerEventType.Press, from, type = PointerType.Touch) }
            for (step in 1..10) {
                DesignHarness.onUiThread { driver.scene.sendPointerEvent(PointerEventType.Move, from + (to - from) * (step / 10f), type = PointerType.Touch) }
                driver.frames(1)
            }
            DesignHarness.onUiThread { driver.scene.sendPointerEvent(PointerEventType.Release, to, type = PointerType.Touch) }
            driver.frames(60)
            // The first line whose top is in view.
            val first = assertNotNull(
                (0 until 36).map { "line $it of" }.firstOrNull { text -> runCatching { boundsOf(rowSaying(text)).top >= list.top }.getOrDefault(false) },
                "A line shows after the drag",
            )
            assertTrue(!driver.shows(newest) || textOf(newest).bottom > list.bottom, "The drag took the newest line out of view")
            // Measured from the top of the list, which can move when the keyboard opens.
            fun place() = rowSaying(first).let { boundsOf(it).top - viewportOf(it).top }
            val place = place()
            keyboardPx.value = 600
            driver.frames(40)
            viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
                Message(sender = "Leo", content = "anyone there", timestamp = DesignHarness.CHAT_TIME)
            driver.frames(40)
            assertEquals(place, place(), 0.5f, "The list stays where the reader left it")
            assertTrue(driver.shows(EnAppStrings.roomChatNewMessages), "A new line raises the marker")
        }
    }

    /** While the room controls are hidden, a tap on a shown line acts as a tap on the video beside it: the controls show. */
    @Test
    fun aTapOnALineShownWhileTheControlsAreHiddenShowsTheControls() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            driver.frames(20)
            ui.visibleHUD.value = false
            driver.frames(30)
            viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
                Message(sender = "Mia", content = "brb, popcorn", timestamp = DesignHarness.CHAT_TIME)
            driver.frames(20)
            val shown = allNodes().filter { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { "popcorn" in it } == true }
            assertTrue(shown.size == 2, "The hidden controls show the new line once more over the video")
            driver.tap(boundsOf(shown.last()).center)
            // A tap on the video waits out the double tap before it shows the controls.
            repeat(8) {
                Thread.sleep(100)
                driver.frames(3)
            }
            assertTrue(ui.visibleHUD.value, "A tap on the shown line shows the controls")
        }
}
