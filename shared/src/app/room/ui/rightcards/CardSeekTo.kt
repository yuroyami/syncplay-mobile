package app.room.ui.rightcards

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import app.LocalRoomUiState
import app.LocalRoomViewmodel
import app.i18n.Localization
import app.i18n.strings
import app.preferences.Preferences.CUSTOM_SEEK_FRONT
import app.preferences.Preferences.CUSTOM_SEEK_AMOUNT
import app.preferences.set
import androidx.compose.runtime.rememberCoroutineScope
import app.uicomponents.controls.Rocker
import app.uicomponents.controls.Rule
import app.preferences.value
import app.preferences.watchPref
import app.room.RoomViewmodel
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.AccentAction
import app.uicomponents.controls.CloseGlyph
import app.uicomponents.controls.Field
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Text
import app.uicomponents.frames.PanelFrame
import app.utils.timestampFromMillis
import kotlinx.coroutines.launch

/**
 * The seek-to panel: a side panel over the video, not a dialog, that seeks to a typed position.
 * It has one timecode field. Typed digits shift in from the right, so 1 2 3 4 reads 00:12:34.
 * The field sits at the top of the panel, above the keyboard.
 */
object CardSeekTo {

    @Composable
    fun SeekToPanel(shape: Shape) {
        val viewmodel = LocalRoomViewmodel.current
        val ui = LocalRoomUiState.current
        val focusManager = LocalFocusManager.current
        var digits by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        val showShortcut by CUSTOM_SEEK_FRONT.watchPref()
        val customSkipAmount by CUSTOM_SEEK_AMOUNT.watchPref()
        val customSkipLabel = strings.roomCustomSkipButton(timestampFromMillis(customSkipAmount * 1000L))

        fun close() {
            focusManager.clearFocus(true)
            ui.toggleSeekTo(false)
        }
        fun commit() {
            val padded = digits.padStart(6, '0')
            val hh = padded.substring(0, 2).toLong()
            val mm = padded.substring(2, 4).toLong().coerceAtMost(59)
            val ss = padded.substring(4, 6).toLong().coerceAtMost(59)
            val result = ss * 1000 + mm * 60_000 + hh * 3_600_000
            close()
            // The single seek path announces the seek before it moves the engine, so a rewind
            // does not pull the local user back.
            viewmodel.dispatcher.seek(result)
            viewmodel.dispatchOSD { Localization.strings.roomSeekTopositionSuccess(timestampFromMillis(result)) }
        }

        PanelFrame(
            title = strings.roomSeekTopositionTitle,
            modifier = wrappedPanel(),
            shape = shape,
            centerTitle = true,
            actions = { GlyphButton(CloseGlyph, name = strings.actionClose, onClick = ::close) },
        ) {
            SeekControls(
                digits = digits, onDigits = { digits = it.filter(Char::isDigit).takeLast(6) },
                canSeek = digits.isNotEmpty(), onSeek = ::commit,
                skipLabel = customSkipLabel, onSkip = { close(); viewmodel.customSkip() },
                showShortcut = showShortcut,
                onShowShortcut = { scope.launch { CUSTOM_SEEK_FRONT.set(it) } },
            )
        }
    }
}

/**
 * Draws up to six typed digits as hh:mm:ss, filled from the right. The field keeps the plain digits,
 * so the cursor never lands among the padding (#266). Empty input stays empty, so the placeholder shows.
 */
internal object TimecodeDigits : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val count = text.length
        if (count == 0) return TransformedText(text, OffsetMapping.Identity)
        val shown = text.text.padStart(6, '0').chunked(2).joinToString(":")
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                val padded = (6 - count + offset).coerceIn(0, 6)
                return padded + ((padded - 1) / 2).coerceAtLeast(0)
            }

            // A tap anywhere puts the cursor after the last digit, where the next digit belongs.
            override fun transformedToOriginal(offset: Int): Int = count
        }
        return TransformedText(AnnotatedString(shown), mapping)
    }
}

@Composable
internal fun SeekControls(
    digits: String, onDigits: (String) -> Unit, canSeek: Boolean, onSeek: () -> Unit,
    skipLabel: String, onSkip: () -> Unit, showShortcut: Boolean, onShowShortcut: (Boolean) -> Unit,
) {
    Column(Modifier.padding(Space.gap)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.gap)) {
            Field(value = digits, onValueChange = onDigits, modifier = Modifier.weight(1f), visualTransformation = TimecodeDigits,
                placeholder = "00:00:00", keyboardType = KeyboardType.Number, imeAction = ImeAction.Done,
                onImeAction = { if (canSeek) onSeek() }, showClear = false,
                textStyle = Type.label.copy(textAlign = TextAlign.Center), name = strings.roomSeekTopositionTitle)
            AccentAction(strings.roomSeekGo, enabled = canSeek, onClick = onSeek)
        }
        Text(strings.roomSeekTopositionHint, style = Type.note, color = palette.inkDim,
            modifier = Modifier.padding(vertical = Space.gapTight))
        Rule()
        Row(Modifier.fillMaxWidth().padding(top = Space.gap), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(Space.gap)) {
            SecondaryAction(skipLabel, modifier = Modifier.weight(1f), onClick = onSkip)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(strings.roomSeekShowButton, style = Type.note, color = palette.inkDim)
                Rocker(showShortcut, onShowShortcut, name = strings.roomSeekShowButton)
            }
        }
    }
}

fun RoomViewmodel.customSkip() {
    player.playerScopeMain.launch {
        val currentMs = player.currentPositionMs()
        val newPos = currentMs + CUSTOM_SEEK_AMOUNT.value() * 1000L
        dispatcher.seek(newPos, fromMs = currentMs)
        // The same notice as the seek-to panel, so it shows a timecode, not a bare number.
        dispatchOSD { Localization.strings.roomSeekTopositionSuccess(timestampFromMillis(newPos)) }
    }
}
