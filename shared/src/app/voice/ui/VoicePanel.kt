package app.voice.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.LocalRoomViewmodel
import app.i18n.strings
import app.preferences.Preferences
import app.preferences.set
import app.preferences.watchPref
import app.room.RoomViewmodel
import app.theme.Radius
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.chromeSurface
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.ScrubTrack
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Text
import app.uicomponents.controls.TipPlate
import app.utils.Platform
import app.utils.platform
import app.voice.RoomVoice
import app.voice.VoiceController
import app.voice.protocol.VoiceMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * The voice panel opens from the voice key. It has three sliders: Hear (the voices of others),
 * Speak (the own microphone) and the media volume. Hear and Speak also set the voice mode:
 * both at 0 is off, Hear alone is hear mode, and Speak above 0 is speak mode, with or without
 * the voices of others.
 */

/** The Hear slider value: the voice volume, or 0 while voice is off or the user hears nobody. */
internal fun hearLevel(mode: VoiceMode, hearNobody: Boolean, volume: Int): Int =
    if (mode == VoiceMode.Off || hearNobody) 0 else volume

/** The Speak slider value: the microphone level in speak mode, else 0. */
internal fun speakLevel(mode: VoiceMode, gain: Int): Int = if (mode == VoiceMode.Speak) gain else 0

/**
 * Applies a new Hear slider value. 0 turns hearing off: in speak mode the voices play silent,
 * in hear mode voice turns off. A value above 0 is saved as the voice volume and starts hear
 * mode when voice was off. [pick] turns voice on, with the consent and permission rules.
 */
internal suspend fun applyHearLevel(
    controller: VoiceController,
    level: Int,
    saveVolume: suspend (Int) -> Unit,
    pick: suspend (VoiceMode) -> Unit,
) {
    val mode = controller.mode.value
    if (level <= 0) {
        when (mode) {
            VoiceMode.Speak -> controller.setHearNobody(true)
            VoiceMode.Hear -> controller.setMode(VoiceMode.Off)
            VoiceMode.Off -> Unit
        }
        return
    }
    controller.setVoiceVolume(level)
    saveVolume(level)
    controller.setHearNobody(false)
    if (mode == VoiceMode.Off) pick(VoiceMode.Hear)
}

/**
 * Applies a new Speak slider value. 0 turns the microphone off and keeps what the Hear slider
 * shows. A value above 0 is saved as the microphone level and starts speak mode. When voice was
 * off, the Hear slider stays at 0, so the user speaks but hears nobody.
 */
internal suspend fun applySpeakLevel(
    controller: VoiceController,
    level: Int,
    saveGain: suspend (Int) -> Unit,
    pick: suspend (VoiceMode) -> Unit,
) {
    val mode = controller.mode.value
    if (level <= 0) {
        if (mode == VoiceMode.Speak) controller.setMode(if (controller.hearNobody.value) VoiceMode.Off else VoiceMode.Hear)
        return
    }
    controller.setMicGain(level)
    saveGain(level)
    if (mode == VoiceMode.Speak) return
    pick(VoiceMode.Speak)
    if (mode == VoiceMode.Off && controller.mode.value == VoiceMode.Speak) controller.setHearNobody(true)
}

/** Opens a popup above its anchor when it fits there, else under it, and keeps it in the window. */
private class AboveOrBelow(private val gapPx: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val x = (anchorBounds.center.x - popupContentSize.width / 2).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val above = anchorBounds.top - gapPx - popupContentSize.height
        val y = if (above >= 0) above else (anchorBounds.bottom + gapPx).coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0))
        return IntOffset(x, y)
    }
}

/**
 * The voice panel. Place it next to the voice key: it opens as a popup at the key. A tap outside
 * closes it. [onSettings] opens the voice settings.
 */
@Composable
fun VoicePanel(onDismiss: () -> Unit, onSettings: () -> Unit) {
    val viewmodel = LocalRoomViewmodel.current
    val voice = viewmodel.voice ?: return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val gapPx = with(density) { Space.gapTight.roundToPx() }
    Popup(
        popupPositionProvider = remember(gapPx) { AboveOrBelow(gapPx) },
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        VoicePanelContent(viewmodel, voice, onSettings)
    }
}

@Composable
internal fun VoicePanelContent(viewmodel: RoomViewmodel, voice: RoomVoice, onSettings: () -> Unit) {
    val controller = voice.controller
    val mode by controller.mode.collectAsState()
    val hearNobody by controller.hearNobody.collectAsState()
    val unavailable by controller.unavailable.collectAsState()
    val waitingFor by controller.waitingFor.collectAsState()
    val portWarning by controller.portWarning.collectAsState()
    val volume by Preferences.VOICE_VOLUME.watchPref()
    val gain by Preferences.VOICE_MIC_GAIN.watchPref()
    val scope = rememberCoroutineScope()
    val s = strings
    val pick: suspend (VoiceMode) -> Unit = { viewmodel.chooseVoiceMode(it) }

    // The media volume can change from the hardware keys while the panel is open.
    val media = viewmodel.player.volume
    var mediaLevel by remember { mutableIntStateOf(media.current()) }
    var mediaDragging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(MEDIA_REFRESH_MS)
            if (!mediaDragging) mediaLevel = media.current()
        }
    }

    Column(
        Modifier.widthIn(min = PANEL_MIN_WIDTH, max = PANEL_MAX_WIDTH)
            .chromeSurface(Radius.panelShape)
            .padding(vertical = Space.gapTight),
    ) {
        LevelRow(
            icon = VoiceHearGlyph,
            name = s.voiceModeHear,
            tip = s.voicePanelHearTip,
            value = hearLevel(mode, hearNobody, volume),
            max = VOICE_MAX,
            onLive = { controller.setVoiceVolume(it.coerceAtLeast(1)) },
            onCommit = { level -> scope.launch { applyHearLevel(controller, level, { Preferences.VOICE_VOLUME.set(it) }, pick) } },
        )
        LevelRow(
            icon = VoiceSpeakGlyph,
            name = s.voiceModeSpeak,
            tip = s.voicePanelSpeakTip,
            value = speakLevel(mode, gain),
            max = VOICE_MAX,
            onLive = {},
            onCommit = { level -> scope.launch { applySpeakLevel(controller, level, { Preferences.VOICE_MIC_GAIN.set(it) }, pick) } },
        )
        LevelRow(
            icon = Icons.AutoMirrored.Filled.VolumeUp,
            name = s.roomVolume,
            tip = s.voicePanelMediaTip,
            value = mediaLevel,
            max = media.ladder.max,
            onLive = { v ->
                mediaDragging = true
                mediaLevel = v
                media.set(v)
            },
            onCommit = { v ->
                media.set(v)
                mediaLevel = v
                mediaDragging = false
            },
        )
        unavailable?.let {
            Text(unavailableText(s, it, waitingFor), color = palette.warn, style = Type.note,
                modifier = Modifier.padding(horizontal = Space.gap, vertical = Space.gapTight))
        }
        if (portWarning && mode != VoiceMode.Off) {
            Text(s.voicePortWarning, color = palette.inkDim, style = Type.note,
                modifier = Modifier.padding(horizontal = Space.gap, vertical = Space.gapTight))
        }
        if (platform == Platform.Desktop && mode == VoiceMode.Speak) {
            Text(s.voiceDesktopKey, color = palette.inkDim, style = Type.note,
                modifier = Modifier.padding(horizontal = Space.gap, vertical = Space.gapTight))
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.gapTight),
            horizontalArrangement = Arrangement.spacedBy(Space.gapTight, Alignment.End),
        ) {
            SecondaryAction(s.voiceSettings, onClick = onSettings)
        }
    }
}

/**
 * One slider of the voice panel: the glyph, the track and the value. A tap on the glyph shows a
 * tooltip that names the slider. [onLive] follows the finger, [onCommit] gets the final value.
 */
@Composable
private fun LevelRow(
    icon: ImageVector,
    name: String,
    tip: String,
    value: Int,
    max: Int,
    onLive: (Int) -> Unit,
    onCommit: (Int) -> Unit,
) {
    val p = palette
    // Each tap on the glyph shows the tooltip again for [TIP_MS].
    var tipTaps by remember { mutableIntStateOf(0) }
    var tipShown by remember { mutableStateOf(false) }
    LaunchedEffect(tipTaps) {
        if (tipTaps == 0) return@LaunchedEffect
        tipShown = true
        delay(TIP_MS)
        tipShown = false
    }
    val tipGapPx = with(LocalDensity.current) { TIP_GAP.roundToPx() }
    var dragging by remember { mutableStateOf(false) }
    var preview by remember { mutableIntStateOf(value) }
    val shown = if (dragging) preview else value
    val span = max.coerceAtLeast(1)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = Space.gapTight)) {
        Box {
            GlyphButton(
                icon = icon,
                name = name,
                tint = if (shown > 0) p.accent else p.inkDim,
                onClick = { tipTaps++ },
            )
            if (tipShown) {
                Popup(popupPositionProvider = remember(tipGapPx) { AboveOrBelow(tipGapPx) }) { TipPlate(tip) }
            }
        }
        ScrubTrack(
            value = shown.toFloat() / span,
            onValueChange = { f ->
                dragging = true
                preview = (f * span).roundToInt().coerceIn(0, span)
                onLive(preview)
            },
            onValueChangeFinished = {
                dragging = false
                onCommit(preview)
            },
            keyStep = KEY_STEP.toFloat() / span,
            describe = { f -> "${(f * span).roundToInt()} %" },
            name = name,
            modifier = Modifier.weight(1f),
        )
        Text(
            "$shown%",
            style = Type.value,
            color = if (shown > 0) p.ink else p.inkDim,
            textAlign = TextAlign.End,
            modifier = Modifier.width(VALUE_WIDTH).padding(end = Space.gapTight),
        )
    }
}

private const val VOICE_MAX = 200
private const val KEY_STEP = 5
private const val MEDIA_REFRESH_MS = 500L

/** How long the tooltip of a slider glyph stays. */
private const val TIP_MS = 1_500L
private val TIP_GAP: Dp = 4.dp
private val PANEL_MIN_WIDTH: Dp = 260.dp
private val PANEL_MAX_WIDTH: Dp = 340.dp
private val VALUE_WIDTH: Dp = 52.dp
