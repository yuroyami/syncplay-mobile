package app.design

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import app.room.models.Message
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A tap on a chat line shows its time. The voice key sits before the GIF key in the composer (the
 * chat input row), also in a room with no video. A room without chat has no composer, and there
 * the voice key stays on the bottom bar or the tab row.
 */
class ChatTimeAndVoiceKeyTest {
    private fun RoomRig.Room.send(sender: String, content: String) {
        viewmodel.session.messageSequence.value = viewmodel.session.messageSequence.value +
            Message(sender = sender, content = content, timestamp = DesignHarness.CHAT_TIME)
    }

    @Test
    fun aTapShowsTheTimeOfALineAndASecondTapHidesIt() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            send("Sam", "ok, starting from the cold open")
            driver.frames(20)
            assertFalse(driver.shows(DesignHarness.CHAT_TIME), "No line shows its time before a tap")

            val row = allNodes().first { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { "cold open" in it } == true
            }
            driver.tap(boundsOf(row).center)
            driver.frames(20)
            assertTrue(driver.shows(DesignHarness.CHAT_TIME), "A tap shows the time of the line")
            driver.save("chat-time-tapped")

            driver.tap(boundsOf(row).center)
            driver.frames(20)
            assertFalse(driver.shows(DesignHarness.CHAT_TIME), "A second tap hides the time")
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
    fun theVoiceKeySitsBeforeTheGifKeyInBothComposers() {
        for ((width, height) in shapes) {
            RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = width, heightDp = height) {
                driver.frames(20)
                val voice = boundsOf(assertNotNull(described(EnAppStrings.voiceKey), "The composer shows the voice key ($width x $height)"))
                val gif = boundsOf(assertNotNull(described(EnAppStrings.roomGifOpen), "The composer shows the GIF key ($width x $height)"))
                assertTrue(voice.right <= gif.left + 1f, "The voice key sits before the GIF key ($width x $height)")
                assertEquals(voice.center.y, gif.center.y, 2f, "The two keys share one line ($width x $height)")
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
}
