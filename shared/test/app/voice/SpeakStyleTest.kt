package app.voice

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeakStyleTest {

    @Test
    fun headphonesGiveTheOpenMicrophone() {
        assertEquals(SpeakStyle.OpenMicrophone, speakStyleFor(OutputRoute.WiredHeadphones, forced = null))
        assertEquals(SpeakStyle.OpenMicrophone, speakStyleFor(OutputRoute.BluetoothHeadphones, forced = null))
    }

    @Test
    fun theLoudspeakerGivesHoldToTalk() {
        assertEquals(SpeakStyle.HoldToTalk, speakStyleFor(OutputRoute.Loudspeaker, forced = null))
        assertEquals(SpeakStyle.HoldToTalk, speakStyleFor(OutputRoute.Unknown, forced = null))
    }

    @Test
    fun aForcedStyleWins() {
        assertEquals(SpeakStyle.OpenMicrophone, speakStyleFor(OutputRoute.Loudspeaker, forced = SpeakStyle.OpenMicrophone))
        assertEquals(SpeakStyle.HoldToTalk, speakStyleFor(OutputRoute.WiredHeadphones, forced = SpeakStyle.HoldToTalk))
    }
}
