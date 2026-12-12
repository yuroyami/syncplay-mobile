package app.design

import app.voice.protocol.VoiceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** Talk stays on when the room leaves the screen. The room service keeps the microphone. */
class VoiceAwayTest {

    @Test
    fun talkStaysOnWhenTheRoomLeavesTheScreen() =
        RoomRig.drive(solo = false, television = false, withVideo = false) {
            val controller = assertNotNull(viewmodel.voice).controller
            controller.newConnection()
            controller.onLoggedIn(viewmodel.session.currentUsername, chat = false, maxChatLength = 150)
            controller.setMode(VoiceMode.Speak)
            driver.frames(10)
            viewmodel.uiState.onLifecycleStop()
            driver.frames(20)
            assertEquals(VoiceMode.Speak, controller.mode.value)
        }
}
