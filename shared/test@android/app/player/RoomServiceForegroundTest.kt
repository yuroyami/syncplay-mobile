package app.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import app.voice.protocol.VoiceMode
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The room service stays in the foreground while the sound could play away or voice is on. */
@OptIn(UnstableApi::class)
class RoomServiceForegroundTest {

    @AfterTest
    fun reset() = RoomMediaSessionHolder.clear()

    @Test
    fun voiceAloneKeepsTheRoomLive() {
        RoomMediaSessionHolder.setVoice(VoiceMode.Hear)
        assertTrue(RoomMediaSessionHolder.keepForeground, "voice that only listens keeps the room live")
        RoomMediaSessionHolder.setVoice(VoiceMode.Speak)
        assertTrue(RoomMediaSessionHolder.keepForeground)
        RoomMediaSessionHolder.setVoice(VoiceMode.Off)
        assertFalse(RoomMediaSessionHolder.keepForeground, "without sound and voice, the room leaves the foreground")
    }

    @Test
    fun theSoundKeepsTheRoomLiveWhenVoiceTurnsOff() {
        RoomMediaSessionHolder.setReadyOnScreen(true)
        RoomMediaSessionHolder.setVoice(VoiceMode.Speak)
        RoomMediaSessionHolder.setVoice(VoiceMode.Off)
        assertTrue(RoomMediaSessionHolder.keepForeground)
    }

    @Test
    fun leavingTheRoomEndsVoiceAndTheForeground() {
        RoomMediaSessionHolder.setListeningAway(true)
        RoomMediaSessionHolder.setVoice(VoiceMode.Speak)
        RoomMediaSessionHolder.clear()
        assertFalse(RoomMediaSessionHolder.keepForeground)
        assertEquals(VoiceMode.Off, RoomMediaSessionHolder.voiceMode)
    }

    @Test
    fun aNewSessionKeepsTheVoiceOfTheRoom() {
        RoomMediaSessionHolder.setVoice(VoiceMode.Hear)
        RoomMediaSessionHolder.releaseSession()
        assertEquals(VoiceMode.Hear, RoomMediaSessionHolder.voiceMode)
        assertTrue(RoomMediaSessionHolder.keepForeground)
    }
}
