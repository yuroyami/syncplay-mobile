package app.voice

import app.voice.protocol.VoiceMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RoomVoiceTest {

    @Test
    fun aRoomStartsInHearOnlyAfterAYes() {
        assertEquals(VoiceMode.Off, RoomVoice.startMode("", "hear"))
        assertEquals(VoiceMode.Off, RoomVoice.startMode("no", "hear"))
        assertEquals(VoiceMode.Off, RoomVoice.startMode("yes", "off"))
        assertEquals(VoiceMode.Hear, RoomVoice.startMode("yes", "hear"))
        assertEquals(VoiceMode.Hear, RoomVoice.startMode("yes", "speak"), "a room never starts in speak")
    }

    @Test
    fun theSavedStyleMapsToAForcedStyle() {
        assertNull(RoomVoice.forcedStyle("auto"))
        assertNull(RoomVoice.forcedStyle("something old"))
        assertEquals(SpeakStyle.OpenMicrophone, RoomVoice.forcedStyle("open"))
        assertEquals(SpeakStyle.HoldToTalk, RoomVoice.forcedStyle("hold"))
    }

    @Test
    fun theServerListAcceptsSpacesCommasAndLines() {
        assertEquals(listOf("a:1", "b:2", "c"), serverList(" a:1, b:2\nc  "))
        assertEquals(emptyList(), serverList("   "))
    }
}
