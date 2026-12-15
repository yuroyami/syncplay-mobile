package app.design

import app.i18n.EnAppStrings
import app.voice.protocol.VoiceMode
import kotlinx.coroutines.flow.MutableStateFlow
import java.awt.Color
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The voice key shows a microphone in every mode, and a green light in speak mode only. */
class VoiceKeyStatesTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.roomVoiceEnabled = true }


    @Suppress("UNCHECKED_CAST")
    private fun RoomRig.Room.setMode(mode: VoiceMode) {
        val controller = assertNotNull(viewmodel.voice, "the room has voice").controller
        val field = controller.javaClass.getDeclaredField("modeNow").apply { isAccessible = true }
        (field.get(controller) as MutableStateFlow<VoiceMode>).value = mode
        driver.frames(10)
    }

    /** True when the corner of the key, where the speak light sits, holds a green pixel. */
    private fun RoomRig.Room.cornerIsGreen(name: String): Boolean {
        val key = boundsOf(assertNotNull(described(EnAppStrings.voiceKey), "the voice key shows"))
        val image = ImageIO.read(driver.save(name))
        // The composer glyph is 20dp, at a density of 2. The light centre is 0.36 of the glyph past the centre.
        val reach = 40f * 0.36f
        val x = (key.center.x + reach).toInt()
        val y = (key.center.y + reach).toInt()
        val color = Color(image.getRGB(x, y))
        return color.green > 120 && color.green > color.red + 40 && color.green > color.blue + 20
    }

    @Test
    fun onlySpeakModeLightsTheKey() = RoomRig.drive(solo = false, television = false, withVideo = true) {
        driver.frames(20)
        setMode(VoiceMode.Off)
        assertFalse(cornerIsGreen("voice-key-off"), "voice off has no light")
        setMode(VoiceMode.Hear)
        assertFalse(cornerIsGreen("voice-key-hear"), "hear mode has no light")
        setMode(VoiceMode.Speak)
        assertTrue(cornerIsGreen("voice-key-speak"), "speak mode lights the key")
    }
}
