package app.design

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.room.models.Message
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A tap on a chat line shows its time, and the voice key shows in a room with no video. */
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
}
