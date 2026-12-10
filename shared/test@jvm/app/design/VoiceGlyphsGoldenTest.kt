package app.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.theme.Space
import app.theme.palette
import app.uicomponents.controls.Icon
import app.voice.ui.VoiceChatGlyph
import app.voice.ui.VoiceHearGlyph
import app.voice.ui.VoiceLowerMovieGlyph
import app.voice.ui.VoiceMicHearGlyph
import app.voice.ui.VoiceNoiseGlyph
import app.voice.ui.VoiceOffGlyph
import app.voice.ui.VoiceSensitivityGlyph
import app.voice.ui.VoiceSpeakGlyph
import app.voice.ui.VoiceTalkingGlyph
import app.voice.ui.VoiceVolumeGlyph
import app.voice.ui.VoiceVolumeRow
import kotlin.test.Test
import kotlin.test.assertEquals

/** The voice glyphs at the sizes the app draws them: a setting row, a room key and a roster mark. */
class VoiceGlyphsGoldenTest {

    private val glyphs = listOf(
        VoiceHearGlyph, VoiceOffGlyph, VoiceSpeakGlyph, VoiceMicHearGlyph, VoiceTalkingGlyph, VoiceVolumeGlyph,
        VoiceSensitivityGlyph, VoiceNoiseGlyph, VoiceLowerMovieGlyph, VoiceChatGlyph,
    )

    @Test
    fun everyGlyphUsesTheSharedBox() {
        for (glyph in glyphs) {
            assertEquals(24f, glyph.viewportWidth, glyph.name)
            assertEquals(24f, glyph.viewportHeight, glyph.name)
        }
        assertEquals(glyphs.size, glyphs.map { it.name }.toSet().size)
    }

    @Test
    fun theVoiceMenuShowsTheVoiceVolumeWithItsValue() {
        val result = DesignHarness.render("voice-volume-row", 360, heightDp = 120) { VoiceVolumeRow() }
        assertEquals(listOf("Voice volume", "100 %"), result.textLayouts.map { it.layoutInput.text.text })
        result.assertAllTextFits()
    }

    @Test
    fun theGlyphsRenderOnBothThemes() {
        for (theme in listOf(app.theme.TRINITY, DesignHarness.lightTheme)) {
            DesignHarness.render("voice-glyphs", 800, heightDp = 200, theme = theme) {
                Column(Modifier.padding(Space.gutter), verticalArrangement = Arrangement.spacedBy(Space.gutter)) {
                    // The last glyph of each row is a Material room key, to compare the weight.
                    for (size in listOf(48.dp, Space.glyphLarge, 12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.gutter), verticalAlignment = Alignment.CenterVertically) {
                            for (glyph in glyphs) Icon(glyph, contentDescription = null, modifier = Modifier.size(size))
                            Icon(Icons.Filled.Subtitles, contentDescription = null, modifier = Modifier.size(size))
                            Icon(VoiceHearGlyph, contentDescription = null, modifier = Modifier.size(size), tint = palette.accent)
                        }
                    }
                }
            }
        }
    }
}
