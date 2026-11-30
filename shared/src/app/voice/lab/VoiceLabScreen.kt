package app.voice.lab

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.LocalRoomViewmodel
import app.theme.Radius
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.AccentAction
import app.uicomponents.controls.Field
import app.uicomponents.controls.GroupHeading
import app.uicomponents.controls.ListRow
import app.uicomponents.controls.Rocker
import app.uicomponents.controls.RowLabel
import app.uicomponents.controls.RowValue
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Segmented
import app.uicomponents.controls.Text
import app.uicomponents.frames.Modal
import app.uicomponents.frames.ModalSize
import app.utils.platform
import app.utils.platformCallback
import app.voice.OutputRoute
import app.voice.SpeakStyle
import kotlinx.coroutines.launch

/*
 * The voice lab is a test tool for the listening test on phones. Its texts are English on purpose:
 * it never ships to users, so it has no strings in the translation files.
 */

/**
 * Hosts the voice lab while the room asks for it. The lab lives here and not in the control strip,
 * so it stays open while the HUD hides. Its window hides in picture-in-picture, and the lab stops
 * speaking when the room leaves the screen.
 */
@Composable
fun VoiceLabHost() {
    val viewmodel = LocalRoomViewmodel.current
    val open by viewmodel.uiState.voiceLab.collectAsState()
    if (!open) return
    val scope = rememberCoroutineScope()
    val lab = remember { createVoiceLab(scope, viewmodel.playerManager.movieSilence) } ?: return
    DisposableEffect(lab) { onDispose { lab.close() } }

    val pictureInPicture by viewmodel.uiState.hasEnteredPipMode.collectAsState()
    val onScreen by viewmodel.uiState.onScreen.collectAsState()
    LaunchedEffect(pictureInPicture, onScreen) {
        if (pictureInPicture || !onScreen) lab.core.leaveScreen()
    }

    val state by lab.core.state.collectAsState()
    val route by lab.route.collectAsState()
    val status by lab.status.collectAsState()
    // The form outlives the window, which leaves composition in picture-in-picture.
    val form = remember { LabForm() }
    val close = { viewmodel.uiState.voiceLab.value = false }
    Modal(
        open = !pictureInPicture,
        onDismiss = close,
        title = "Voice lab",
        size = ModalSize.Full,
        actions = {
            SecondaryAction("Copy report", onClick = { platformCallback.copyText(labReport(state, route, status)) })
            AccentAction("Close", onClick = close)
        },
    ) {
        VoiceLabBody(lab, form, state, route, status)
    }
}

/** What the person chose in the lab window. Each choice index matches its option list. */
private class LabForm {
    var address by mutableStateOf("")
    var connection by mutableStateOf("Not connected. Both devices use UDP port ${VoiceLab.PORT}.")
    var forced by mutableIntStateOf(0)
    var source by mutableIntStateOf(0)
    var keep by mutableIntStateOf(0)
    var complexity by mutableIntStateOf(0)
    var microphoneNote by mutableStateOf<String?>(null)
}

@Composable
private fun VoiceLabBody(lab: VoiceLab, form: LabForm, state: LabState, route: OutputRoute, status: List<String>) {
    val scope = rememberCoroutineScope()

    GroupHeading("Other device")
    Field(
        value = form.address,
        onValueChange = { form.address = it },
        placeholder = "192.168.1.20",
        keyboardType = KeyboardType.Uri,
        name = "Address of the other device",
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter),
    )
    Row(Modifier.fillMaxWidth().padding(Space.gutter), horizontalArrangement = Arrangement.spacedBy(Space.gap)) {
        SecondaryAction("Connect", onClick = {
            scope.launch {
                form.connection = lab.connect(form.address) ?: "Sending to ${form.address.trim()} on UDP port ${VoiceLab.PORT}."
            }
        })
    }
    Text(form.connection, color = palette.inkDim, modifier = Modifier.padding(horizontal = Space.gutter))

    GroupHeading("Speaking")
    LabRow("Route", routeName(route))
    ListRow {
        RowLabel("Speak")
        Rocker(
            on = state.speaking,
            name = "Speak",
            onChange = { on ->
                if (!on) {
                    lab.core.setSpeaking(false)
                } else {
                    scope.launch {
                        val allowed = lab.requestMicrophone()
                        form.microphoneNote = if (allowed) null else "The microphone is not allowed. Allow it in the system settings of this app."
                        if (allowed) lab.core.setSpeaking(true)
                    }
                }
            },
        )
    }
    form.microphoneNote?.let { Text(it, color = palette.warn, modifier = Modifier.padding(horizontal = Space.gutter)) }
    LabChoice("Style", listOf("Automatic", "Open microphone", "Hold to talk"), form.forced) {
        form.forced = it
        lab.core.setForcedStyle(listOf(null, SpeakStyle.OpenMicrophone, SpeakStyle.HoldToTalk)[it])
    }
    LabChoice("Microphone", listOf("Voice", "Raw"), form.source) {
        form.source = it
        lab.core.setMicSource(if (it == 0) MicSource.Voice else MicSource.Raw)
    }
    LabChoice("Movie while talking", listOf("Silent", "20 percent"), form.keep) {
        form.keep = it
        lab.core.setKeepPercent(if (it == 0) 0 else 20)
    }
    LabChoice("Encoder complexity", listOf("10", "5"), form.complexity) {
        form.complexity = it
        lab.setComplexity(if (it == 0) 10 else 5)
    }

    if (state.speaking && state.style == SpeakStyle.HoldToTalk) TalkButton(lab, state.remoteTalking)

    GroupHeading("Numbers")
    LabRow("Microphone open", yesNo(state.micOpen))
    LabRow("Sending", yesNo(state.sending))
    LabRow("Other side talks", yesNo(state.remoteTalking))
    LabRow("Round trip", "${state.rttMs} ms")
    LabRow("Jitter delay", "${state.delayFrames * 20} ms")
    LabRow("Lost", "${state.lostPercent} %")
    LabRow("Encode p50 / p95 / p99", "${state.encodeP50} / ${state.encodeP95} / ${state.encodeP99} µs")
    LabRow("Missed 20 ms deadlines", state.missedDeadlines.toString())
    LabRow("Press to ready", "${state.pressToReadyMs} ms")

    GroupHeading("Events")
    status.forEach { Text(it, color = palette.inkDim, modifier = Modifier.padding(horizontal = Space.gutter)) }
}

/** The large talk button. A press, a release and a cancelled touch each reach the lab. */
@Composable
private fun TalkButton(lab: VoiceLab, remoteTalking: Boolean) {
    val p = palette
    var down by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(Space.gutter)
            .height(TALK_HEIGHT)
            .background(if (down) p.accent.copy(alpha = 0.35f) else p.accent.copy(alpha = 0.12f), Radius.controlShape)
            .border(Space.hair, p.accent, Radius.controlShape)
            .semantics {
                role = Role.Button
                contentDescription = "Hold to talk"
            }
            .pointerInput(lab) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    down = true
                    lab.core.setTalkHeld(true)
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        down = false
                        lab.core.setTalkHeld(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = when {
                down -> "Talking"
                remoteTalking -> "Hold to talk. The other side talks now."
                else -> "Hold to talk"
            },
            style = Type.label,
            color = p.ink,
        )
    }
}

@Composable
private fun LabRow(label: String, value: String) {
    ListRow {
        RowLabel(label)
        RowValue(value)
    }
}

@Composable
private fun LabChoice(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Text(label, style = Type.label, modifier = Modifier.padding(start = Space.gutter, end = Space.gutter, top = Space.gap))
    Segmented(
        options = options,
        selected = selected,
        onSelect = onSelect,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.gutter, vertical = Space.gapTight),
    )
}

private fun yesNo(value: Boolean) = if (value) "yes" else "no"

private fun routeName(route: OutputRoute) = when (route) {
    OutputRoute.Loudspeaker -> "Loudspeaker"
    OutputRoute.WiredHeadphones -> "Wired headphones"
    OutputRoute.BluetoothHeadphones -> "Bluetooth headphones"
    OutputRoute.Unknown -> "Unknown"
}

/** The numbers as plain text, for the listening test sheet. */
private fun labReport(state: LabState, route: OutputRoute, status: List<String>) = buildString {
    appendLine("Synkplay voice lab on ${platform.label}")
    appendLine("Route: ${routeName(route)}, style: ${state.style}, speaking: ${yesNo(state.speaking)}")
    appendLine("Round trip: ${state.rttMs} ms, jitter delay: ${state.delayFrames * 20} ms, lost: ${state.lostPercent} %")
    appendLine("Encode p50/p95/p99: ${state.encodeP50}/${state.encodeP95}/${state.encodeP99} µs")
    appendLine("Missed deadlines: ${state.missedDeadlines}, press to ready: ${state.pressToReadyMs} ms")
    status.forEach { appendLine(it) }
}

private val TALK_HEIGHT = 120.dp
