package app.voice.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceLeavesScreenTest {

    @Test
    fun pictureInPictureKeepsSpeak() {
        // The room counts as on screen while picture-in-picture is open.
        assertFalse(voiceLeavesScreen(onScreen = true))
    }

    @Test
    fun leavingTheScreenDropsSpeak() {
        assertTrue(voiceLeavesScreen(onScreen = false))
    }
}
