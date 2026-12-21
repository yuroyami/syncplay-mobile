package app.design

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import app.room.models.Message
import app.voice.protocol.VoiceMode
import app.voice.VoiceUnavailable
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tap on a chat line shows its time, beside the name on a line that shows the name. The voice
 * key sits before the GIF key in the composer (the chat input row), also in a room with no video. A room without chat has no composer, and there
 * the voice key stays on the bottom bar or the tab row.
 */
class ChatTimeAndVoiceKeyTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.voiceEnabled = true }

    private fun RoomRig.Room.send(sender: String, content: String) {
        viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
            Message(sender = sender, content = content, timestamp = DesignHarness.CHAT_TIME)
    }

    /** The text node that shows the time of a line: the time alone, or "- 9:41 PM" after a name. */
    private fun RoomRig.Room.timeText(): SemanticsNode? = allNodes().lastOrNull { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text.endsWith(DesignHarness.CHAT_TIME) } == true
    }

    /** The chat row that says [text]. A row carries its whole line as its spoken description. */
    private fun RoomRig.Room.rowSaying(text: String): SemanticsNode = allNodes().first { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { text in it } == true
    }

    /** The last text node that holds [text], where the layout puts it. */
    private fun RoomRig.Room.textOf(text: String) = boundsOf(assertNotNull(
        allNodes().lastOrNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { text in it.text } == true },
        "The text \"$text\" is laid out",
    ))

    @Test
    fun aTapShowsTheTimeOfALineAndASecondTapHidesIt() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            send("Sam", "ok, starting from the cold open")
            driver.frames(20)
            assertNull(timeText(), "No line shows its time before a tap")

            val row = rowSaying("cold open")
            driver.tap(boundsOf(row).center)
            driver.frames(20)
            assertNotNull(timeText(), "A tap shows the time of the line")
            driver.save("chat-time-tapped")

            driver.tap(boundsOf(row).center)
            driver.frames(20)
            assertNull(timeText(), "A second tap hides the time")
        }

    /** A line that shows the name shows its time on the name's line, "Sam - 9:41 PM", and keeps its height. */
    @Test
    fun aHeadedLineShowsTheTimeBesideTheNameAndKeepsItsHeight() {
        for ((width, height) in shapes) {
            RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = width, heightDp = height) {
                send("Sam", "ok, starting from the cold open")
                driver.frames(20)
                val before = boundsOf(rowSaying("cold open"))
                driver.tap(before.center)
                driver.frames(20)
                val time = assertNotNull(timeText(), "A tap shows the time ($width x $height)")
                assertEquals(" - " + DesignHarness.CHAT_TIME, time.config[SemanticsProperties.Text].single().text, "The time follows the name after a hyphen")
                val name = textOf("Sam")
                val bounds = boundsOf(time)
                assertTrue(bounds.left >= name.right - 0.5f, "The time sits after the name ($width x $height)")
                // The time shares the name's baseline, so its smaller text sits a little lower in the line.
                assertTrue(bounds.top >= name.top - 0.5f && bounds.center.y <= name.bottom, "The time ($bounds) sits on the name's line ($name, $width x $height)")
                assertTrue(bounds.center.y < textOf("cold open").top, "The time sits above the message ($width x $height)")
                assertEquals(before.height, boundsOf(rowSaying("cold open")).height, 0.5f, "The row keeps its height ($width x $height)")
            }
        }
    }

    /** A long name gives way with an ellipsis, so the time stays whole on the name's line. */
    @Test
    fun aLongNameGivesWayToTheTime() =
        RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = 400, heightDp = 860) {
            send("Christopher_Lee_and_all_of_his_friends_from_school_and_work", "ok")
            driver.frames(20)
            val before = boundsOf(rowSaying("Christopher"))
            driver.tap(before.center)
            driver.frames(20)
            val time = boundsOf(assertNotNull(timeText(), "A tap shows the time"))
            val row = boundsOf(rowSaying("Christopher"))
            assertTrue(time.right <= row.right + 0.5f, "The time stays inside the row, at ${time.right} of ${row.right}")
            assertEquals(before.height, row.height, 0.5f, "The row keeps its height")
        }

    /** A grouped line has no name of its own, so its time shows above the line, as before. */
    @Test
    fun aGroupedLineShowsTheTimeAboveTheLine() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            send("Sam", "ok, starting from the cold open")
            send("Sam", "the subtitles are late")
            driver.frames(20)
            val before = boundsOf(rowSaying("subtitles"))
            driver.tap(before.center)
            driver.frames(20)
            val time = assertNotNull(timeText(), "A tap shows the time")
            assertEquals(DesignHarness.CHAT_TIME, time.config[SemanticsProperties.Text].single().text, "A grouped line shows the time alone")
            assertTrue(boundsOf(time).bottom <= textOf("subtitles").top + 0.5f, "The time sits above the line")
            assertTrue(boundsOf(rowSaying("subtitles")).height > before.height, "The line grows to make room for the time")
        }

    @Test
    fun theVoiceKeyShowsInALandscapeRoomWithNoVideo() =
        RoomRig.drive(solo = false, television = false, withVideo = false) {
            driver.frames(20)
            driver.save("room-no-video-voice-key")
            assertTrue(driver.describes("Voice"), "The voice key shows before a video is loaded")
        }

    @Test
    fun theVoiceKeyShowsInAPortraitRoomWithNoVideo() =
        RoomRig.drive(solo = false, television = false, withVideo = false, widthDp = 400, heightDp = 860) {
            driver.frames(20)
            driver.save("room-portrait-no-video-voice-key")
            assertTrue(driver.describes("Voice"), "The voice key shows before a video is loaded")
        }

    /** The landscape room, then the portrait room. */
    private val shapes = listOf(960 to 540, 400 to 860)

    @Test
    fun theGifKeySitsBeforeTheVoiceKeyInBothComposers() {
        for ((width, height) in shapes) {
            RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = width, heightDp = height) {
                driver.frames(20)
                val voice = boundsOf(assertNotNull(described(EnAppStrings.voiceKey), "The composer shows the voice key ($width x $height)"))
                val gif = boundsOf(assertNotNull(described(EnAppStrings.roomGifOpen), "The composer shows the GIF key ($width x $height)"))
                assertTrue(gif.right <= voice.left + 1f, "The GIF key sits before the voice key ($width x $height)")
                assertEquals(voice.center.y, gif.center.y, 2f, "The two keys share one line ($width x $height)")
                // Two 48dp keys put the glyphs 48dp apart. The narrow keys put them 36dp apart (2 px a dp here).
                assertEquals(36f * 2, voice.center.x - gif.center.x, 2f, "The two glyphs sit close together ($width x $height)")
            }
        }
    }

    @Test
    fun theMessageFieldKeepsItsHeightWhenTheClearKeyAppears() {
        for ((width, height) in shapes) {
            RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = width, heightDp = height) {
                driver.frames(20)
                val empty = boundsOf(assertNotNull(described(EnAppStrings.roomChatInput), "The composer shows the field ($width x $height)"))
                viewmodel.uiState.msg.value = "hello"
                driver.frames(20)
                assertTrue(driver.describes(EnAppStrings.actionClear), "The clear key shows once there is text ($width x $height)")
                val typed = boundsOf(assertNotNull(described(EnAppStrings.roomChatInput)))
                assertEquals(empty.height, typed.height, 0.5f, "The field keeps its height ($width x $height)")
            }
        }
    }

    @Test
    fun aRoomWithoutChatKeepsTheVoiceKey() {
        for ((width, height) in shapes) {
            RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = width, heightDp = height) {
                viewmodel.protocol.supportsChat.value = false
                driver.frames(20)
                assertNull(described(EnAppStrings.roomGifOpen), "A room without chat has no composer ($width x $height)")
                assertNotNull(described(EnAppStrings.voiceKey), "The voice key stays ($width x $height)")
            }
        }
    }

    /** While voice cannot work, the voice key takes the dimmed grey of a blocked key, the same as the blocked GIF key. */
    @Test
    fun anUnavailableVoiceKeyIsDimmedLikeABlockedGifKey() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            val controller = assertNotNull(viewmodel.voice).controller
            controller.newConnection()
            controller.onLoggedIn(viewmodel.session.currentUsername, chat = false, maxChatLength = 150)
            controller.setMode(VoiceMode.Hear)
            assertEquals(VoiceUnavailable.ChatOff, controller.unavailable.value)
            driver.frames(60)
            val picture = ImageIO.read(driver.save("voice-key-unavailable"))
            val brightest = picture.brightestIn(boundsOf(assertNotNull(described(EnAppStrings.voiceKey))))
            val (r, g, b) = Triple(brightest shr 16 and 0xFF, brightest shr 8 and 0xFF, brightest and 0xFF)
            assertTrue(maxOf(r, g, b) - minOf(r, g, b) <= 6, "The key is grey, not the warning amber ($r, $g, $b)")
            assertTrue(r in 60..110, "The key is dimmed to about 28% white on black ($r)")
        }

    private fun BufferedImage.brightestIn(area: androidx.compose.ui.geometry.Rect): Int {
        var best = 0
        var bestSum = -1
        for (x in area.left.toInt().coerceAtLeast(0) until area.right.toInt().coerceAtMost(width))
            for (y in area.top.toInt().coerceAtLeast(0) until area.bottom.toInt().coerceAtMost(height)) {
                val c = getRGB(x, y)
                val sum = (c shr 16 and 0xFF) + (c shr 8 and 0xFF) + (c and 0xFF)
                if (sum > bestSum) { bestSum = sum; best = c }
            }
        return best
    }
}
