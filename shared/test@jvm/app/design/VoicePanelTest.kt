package app.design

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import app.preferences.Preferences
import app.preferences.flow
import app.preferences.set
import app.preferences.value
import app.voice.RoomVoice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The voice key asks for consent once, and after a yes every tap opens the voice panel. */
class VoicePanelTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.roomVoiceEnabled = true }

    private fun withConsent(value: String, block: () -> Unit) {
        DesignHarness.initDatastore()
        runBlocking {
            Preferences.VOICE_CONSENT.set(value)
            withTimeout(2_000) { Preferences.VOICE_CONSENT.flow().first { it == value } }
        }
        try {
            block()
        } finally {
            runBlocking { Preferences.VOICE_CONSENT.set(Preferences.VOICE_CONSENT.default) }
        }
    }

    private fun RoomRig.Room.pressVoiceKey() {
        val key = assertNotNull(described(EnAppStrings.voiceKey), "The composer shows the voice key")
        DesignHarness.onUiThread { assertNotNull(key.config.getOrNull(SemanticsActions.OnClick)).action?.invoke() }
        driver.frames(20)
    }

    private fun RoomRig.Room.panelShows(): Boolean = driver.describes(EnAppStrings.voiceModeSpeak)

    @Test
    fun theConsentCardComesOnceThenTheKeyOpensThePanel() = withConsent("") {
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            driver.frames(20)
            pressVoiceKey()
            assertTrue(driver.shows(EnAppStrings.voiceConsentTitle), "The first tap asks for consent")
            assertFalse(panelShows())
            driver.click(EnAppStrings.voiceConsentYes)
            driver.frames(20)
            assertEquals(RoomVoice.CONSENT_YES, Preferences.VOICE_CONSENT.value(), "The yes is saved for good")
            assertTrue(panelShows(), "After the yes, the panel opens")
            assertTrue(driver.describes(EnAppStrings.voiceModeHear) && driver.describes(EnAppStrings.roomVolume), "Three sliders")

            DesignHarness.onUiThread { ui.voicePanel.value = false }
            driver.frames(20)
            assertFalse(panelShows())
            pressVoiceKey()
            assertFalse(driver.shows(EnAppStrings.voiceConsentTitle), "No second consent card")
            assertTrue(panelShows(), "A tap after the yes opens the panel")
            driver.save("voice-panel")
        }
    }

    @Test
    fun aSavedYesFromAnEarlierSessionGoesStraightToThePanel() = withConsent(RoomVoice.CONSENT_YES) {
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            driver.frames(20)
            pressVoiceKey()
            assertFalse(driver.shows(EnAppStrings.voiceConsentTitle))
            assertTrue(panelShows())
        }
    }

    @Test
    fun aTapOnASliderGlyphShowsItsNameInATooltip() = withConsent(RoomVoice.CONSENT_YES) {
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            driver.frames(20)
            pressVoiceKey()
            assertFalse(driver.shows(EnAppStrings.voicePanelSpeakTip))
            val glyph = assertNotNull(allNodes().firstOrNull {
                it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.contains(EnAppStrings.voiceModeSpeak) == true &&
                    it.config.getOrNull(SemanticsActions.OnClick) != null &&
                    it.config.getOrNull(SemanticsActions.SetProgress) == null
            }, "The Speak glyph is a button")
            DesignHarness.onUiThread { glyph.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
            driver.frames(30)
            assertTrue(driver.shows(EnAppStrings.voicePanelSpeakTip), "The glyph names the Speak slider in a tooltip")
            driver.save("voice-panel-tooltip")
        }
    }
}
