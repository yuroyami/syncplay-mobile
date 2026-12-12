package app.voice.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import app.room.collectPipFillsWindow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.LocalRoomViewmodel
import app.i18n.AppStrings
import app.i18n.Localization
import app.i18n.strings
import app.preferences.Preferences
import app.preferences.set
import app.preferences.settings.LocalSettingsDensity
import app.preferences.settings.SettingRow
import app.preferences.settings.SettingsDensity
import app.preferences.value
import app.preferences.watchPref
import app.room.RoomViewmodel
import app.room.models.isolated
import app.theme.Radius
import app.theme.blockedKey
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.controls.AccentAction
import app.uicomponents.controls.GlyphButton
import app.uicomponents.controls.ListRow
import app.uicomponents.controls.RowLabel
import app.uicomponents.controls.SecondaryAction
import app.uicomponents.controls.Segmented
import app.uicomponents.controls.Text
import app.uicomponents.frames.Modal
import app.utils.Platform
import app.utils.platform
import app.voice.MemberVoice
import app.voice.RoomVoice
import app.voice.SpeakStyle
import app.voice.VoiceUnavailable
import app.voice.net.LinkState
import app.voice.protocol.VoiceMode
import app.voice.speakStyleFor
import app.uicomponents.controls.GroupHeading
import app.uicomponents.controls.RowValue
import app.utils.platformCallback
import app.voice.MemberDetails
import app.voice.VoiceDetails
import app.voice.net.SendLevel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The first working look of voice chat. It follows the room's control style. The final look and
 * the place of the voice key wait for rendered mockups.
 */

/** Hosts the voice parts that are not tied to a panel: the consent card and the screen rules. */
@Composable
fun VoiceHost() {
    val viewmodel = LocalRoomViewmodel.current
    val voice = viewmodel.voice ?: return
    val consent by Preferences.VOICE_CONSENT.watchPref()
    val scope = rememberCoroutineScope()

    // Voice keeps its mode away from the screen. The room service keeps the microphone while Talk is on.
    val pictureInPicture = viewmodel.uiState.collectPipFillsWindow()

    // A window without focus never gets the key release of hold to talk.
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(windowFocused) { voice.controller.windowFocusChanged(windowFocused) }

    // A "no" in the settings turns voice off in the open room too.
    LaunchedEffect(consent) {
        if (consent == RoomVoice.CONSENT_NO) voice.controller.setMode(VoiceMode.Off)
    }

    val asking by viewmodel.uiState.voiceConsent.collectAsState()
    Modal(
        // Only when the user asks for voice. A card on room entry would take focus from the chat.
        open = asking && consent != RoomVoice.CONSENT_YES && !pictureInPicture,
        onDismiss = { viewmodel.uiState.voiceConsent.value = false },
        title = strings.voiceConsentTitle,
        actions = {
            SecondaryAction(strings.voiceConsentNo, onClick = {
                viewmodel.uiState.voiceConsent.value = false
                scope.launch { Preferences.VOICE_CONSENT.set(RoomVoice.CONSENT_NO) }
            })
            AccentAction(strings.voiceConsentYes, onClick = {
                viewmodel.uiState.voiceConsent.value = false
                scope.launch {
                    Preferences.VOICE_CONSENT.set(RoomVoice.CONSENT_YES)
                    voice.controller.setMode(VoiceMode.Hear)
                }
            })
        },
    ) {
        // The warning comes first, so the user reads it before the privacy note.
        Text(strings.voiceConsentExperimental, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gap))
        Text(strings.voiceConsentBody, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gap))
    }
}

/** The talk button. It shows in speak mode while the app uses hold to talk. Place it in a full-size layer. */
@Composable
fun VoiceTalkOverlay() {
    val viewmodel = LocalRoomViewmodel.current
    val voice = viewmodel.voice ?: return
    val mode by voice.controller.mode.collectAsState()
    val route by voice.route.collectAsState()
    val saved by Preferences.VOICE_SPEAK_STYLE.watchPref()
    val talkers by voice.controller.talkers.collectAsState()
    if (mode != VoiceMode.Speak) return
    if (speakStyleFor(route, RoomVoice.forcedStyle(saved)) != SpeakStyle.HoldToTalk) return

    val p = palette
    var down by remember { mutableStateOf(false) }
    val label = talkers.firstOrNull()?.let { strings.voiceTalking(it) } ?: strings.voiceTalkButton
    val name = strings.voiceTalkButton
    Box(Modifier.fillMaxSize().padding(end = Space.gutter, bottom = TALK_BOTTOM), contentAlignment = Alignment.BottomEnd) {
        Box(
            modifier = Modifier
                .widthIn(min = TALK_WIDTH)
                .background(if (down) p.accent.copy(alpha = 0.45f) else p.accent.copy(alpha = 0.18f), Radius.controlShape)
                .border(Space.hair, p.accent, Radius.controlShape)
                .semantics {
                    role = Role.Button
                    contentDescription = name
                }
                .pointerInput(voice) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        down = true
                        voice.controller.setTalkHeld(true)
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            down = false
                            voice.controller.setTalkHeld(false)
                        }
                    }
                }
                .padding(horizontal = Space.gutter, vertical = Space.gap),
            contentAlignment = Alignment.Center,
        ) {
            Text(label, style = Type.label, color = p.ink)
        }
    }
}

/**
 * The desktop talk key: hold the ` key in speak mode with hold to talk. Returns true when the
 * event was the talk key, so the room does not pass it on.
 */
fun RoomViewmodel.voiceKeyEvent(event: KeyEvent): Boolean {
    if (platform != Platform.Desktop || event.key != TALK_KEY) return false
    val voice = voice ?: return false
    if (voice.controller.mode.value != VoiceMode.Speak) return false
    if (voice.controller.style != SpeakStyle.HoldToTalk) return false
    when (event.type) {
        KeyEventType.KeyDown -> voice.controller.setTalkHeld(true)
        KeyEventType.KeyUp -> voice.controller.setTalkHeld(false)
        else -> return false
    }
    return true
}

/**
 * The voice key: it shows the voice mode. A tap switches between hear and speak. A long press
 * opens the voice menu with the three modes and the settings.
 *
 * The key always shows a microphone: grey while voice is off, with a small ear in hear mode, and
 * with a green light in its corner in speak mode. While voice cannot work, the key is dimmed and
 * its menu says why.
 */
@Composable
fun VoiceKey(size: Dp = Space.glyphLarge, modifier: Modifier = Modifier) {
    val viewmodel = LocalRoomViewmodel.current
    val voice = viewmodel.voice ?: return
    val mode by voice.controller.mode.collectAsState()
    val unavailable by voice.controller.unavailable.collectAsState()
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val p = palette
    val tint = when {
        unavailable != null -> p.blockedKey
        mode == VoiceMode.Off -> p.inkDim
        else -> p.accent
    }
    Box(contentAlignment = Alignment.Center) {
        GlyphButton(
            icon = keyIcon(mode),
            name = strings.voiceKey,
            size = size,
            tint = tint,
            modifier = modifier.semantics { stateDescription = modeName(Localization.strings, mode) },
            longClickName = strings.voiceSettings,
            onLongClick = { menu = true },
            onClick = {
                val next = if (mode == VoiceMode.Speak) VoiceMode.Hear else if (mode == VoiceMode.Hear) VoiceMode.Speak else VoiceMode.Hear
                scope.launch { viewmodel.chooseVoiceMode(next) }
            },
        )
        // The speak light sits in the bottom end corner of the glyph, in the place of the small ear.
        if (mode == VoiceMode.Speak && unavailable == null) {
            Box(
                Modifier.offset(x = size * SPEAK_LIGHT_OFFSET, y = size * SPEAK_LIGHT_OFFSET)
                    .size(size * SPEAK_LIGHT_SIZE)
                    .background(p.ok, RoundedCornerShape(1.dp)),
            )
        }
    }
    VoiceMenu(open = menu, onDismiss = { menu = false })
}

/** Turns voice to [next] in this room. See [pickVoiceMode]. */
suspend fun RoomViewmodel.chooseVoiceMode(next: VoiceMode) {
    val voice = voice ?: return
    pickVoiceMode(
        voice = voice,
        next = next,
        consented = { Preferences.VOICE_CONSENT.value() == RoomVoice.CONSENT_YES },
        onScreen = { uiState.visible },
        askConsent = { uiState.voiceConsent.value = true },
        refused = { dispatchWarning { Localization.strings.voiceMicrophoneRefused } },
    )
}

/**
 * Turns voice to [next]. Without consent it asks for consent instead. Speak asks for the microphone
 * first. The answer can come late: when the mode, the consent or the screen changed meanwhile, the
 * answer changes nothing. After a no, the mode stays hear and [refused] says where to allow it.
 */
internal suspend fun pickVoiceMode(
    voice: RoomVoice,
    next: VoiceMode,
    consented: suspend () -> Boolean,
    onScreen: () -> Boolean,
    askConsent: () -> Unit,
    refused: () -> Unit,
) {
    if (next != VoiceMode.Off && !consented()) {
        askConsent()
        return
    }
    if (next == VoiceMode.Speak) {
        val before = voice.controller.mode.value
        val allowed = voice.requestMicrophone()
        if (voice.controller.mode.value != before || !consented() || !onScreen()) return
        if (!allowed) {
            voice.controller.setMode(VoiceMode.Hear)
            refused()
            return
        }
    }
    voice.controller.setMode(next)
}

/** The voice menu: the three modes, the volume of the voices, why voice cannot work, and the way to the voice settings. */
@Composable
fun VoiceMenu(open: Boolean, onDismiss: () -> Unit) {
    val viewmodel = LocalRoomViewmodel.current
    val voice = viewmodel.voice ?: return
    if (!open) return
    val mode by voice.controller.mode.collectAsState()
    val unavailable by voice.controller.unavailable.collectAsState()
    val waitingFor by voice.controller.waitingFor.collectAsState()
    val portWarning by voice.controller.portWarning.collectAsState()
    val scope = rememberCoroutineScope()
    val modes = listOf(VoiceMode.Off, VoiceMode.Hear, VoiceMode.Speak)
    Modal(
        open = true,
        onDismiss = onDismiss,
        title = strings.voiceKey,
        actions = {
            SecondaryAction(strings.voiceSettings, onClick = {
                onDismiss()
                viewmodel.uiState.settingsCategory.value = VOICE_CATEGORY
                viewmodel.uiState.toggleRoomPreferences(true)
            })
        },
    ) {
        Segmented(
            options = modes.map { modeName(strings, it) },
            selected = modes.indexOf(mode),
            onSelect = { i -> scope.launch { viewmodel.chooseVoiceMode(modes[i]) } },
            modifier = Modifier.fillMaxWidth().padding(Space.gutter),
        )
        if (mode != VoiceMode.Off) VoiceVolumeRow()
        unavailable?.let { Text(unavailableText(strings, it, waitingFor), color = palette.warn, modifier = Modifier.padding(horizontal = Space.gutter)) }
        if (portWarning && mode != VoiceMode.Off) {
            Text(strings.voicePortWarning, color = palette.inkDim, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gapTight))
        }
        if (platform == Platform.Desktop) {
            Text(strings.voiceDesktopKey, color = palette.inkDim, modifier = Modifier.padding(horizontal = Space.gutter, vertical = Space.gapTight))
        }
        if (mode != VoiceMode.Off) VoiceDetailsSection(voice)
    }
}

/**
 * The volume of the voices, as the row of the voice settings with its ear glyph. It changes the
 * voices only, never the video.
 */
@Composable
internal fun VoiceVolumeRow() {
    CompositionLocalProvider(LocalSettingsDensity provides SettingsDensity(showRowIcons = true)) {
        Preferences.VOICE_VOLUME.SettingRow()
    }
}

/** The local details of voice, for troubleshooting. They refresh every second and never leave the device unless copied. */
@Composable
private fun VoiceDetailsSection(voice: RoomVoice) {
    var details by remember { mutableStateOf(voice.controller.details()) }
    LaunchedEffect(voice) {
        while (true) {
            delay(DETAILS_REFRESH_MS)
            details = voice.controller.details()
        }
    }
    val s = strings
    GroupHeading(s.voiceDetails)
    ListRow {
        RowLabel(s.voiceDetailsAddresses)
        RowValue(details.addresses.joinToString(", ").ifEmpty { s.voiceDetailsNone })
    }
    ListRow {
        RowLabel(s.voiceDetailsSending)
        RowValue(levelName(s, details.sending))
    }
    details.members.forEach { m ->
        ListRow {
            RowLabel(m.name)
            RowValue(memberLine(s, m))
        }
    }
    Row(Modifier.padding(horizontal = Space.gutter, vertical = Space.gapTight)) {
        SecondaryAction(s.voiceDetailsCopy, onClick = { platformCallback.copyText(detailsReport(s, details)) })
    }
}

private fun memberLine(s: AppStrings, m: MemberDetails): String = listOfNotNull(
    linkName(s, m.link),
    m.path,
    m.roundTripMs.takeIf { it >= 0 }?.let { s.voiceDetailsRoundTrip(it.toString()) },
    m.lostPercent?.let { s.voiceDetailsLost(it.toString()) },
).joinToString(", ")

private fun levelName(s: AppStrings, level: SendLevel): String = when (level) {
    SendLevel.Full -> s.voiceLevelFull
    SendLevel.Reduced -> s.voiceLevelReduced
    SendLevel.Paused -> s.voiceLevelPaused
}

private fun detailsReport(s: AppStrings, d: VoiceDetails): String = buildString {
    appendLine("${s.voiceDetailsAddresses}: ${d.addresses.joinToString(", ").ifEmpty { s.voiceDetailsNone }}")
    appendLine("${s.voiceDetailsSending}: ${levelName(s, d.sending)}")
    d.members.forEach { appendLine("${it.name}: ${memberLine(s, it)}") }
}

/** The voice of one member in the user list: the link mark, and the mute and volume actions. */
class RosterVoice(
    val members: Map<String, MemberVoice>,
    val onMute: (String, Boolean) -> Unit,
    val onVolume: (String, Int) -> Unit,
)

/** The roster's voice state, or null when the room has no voice. */
@Composable
fun rememberRosterVoice(): RosterVoice? {
    val viewmodel = LocalRoomViewmodel.current
    val voice = viewmodel.voice ?: return null
    val members by voice.controller.members.collectAsState()
    return RosterVoice(members, voice.controller::setMuted, voice.controller::setVolume)
}

/** The small voice mark next to a member's name. It is empty for a member without a voice link. */
@Composable
fun VoiceMark(member: MemberVoice?) {
    member ?: return
    val p = palette
    val color = when {
        member.talking -> p.accent
        member.link == LinkState.Connected -> p.ok
        member.link == LinkState.CannotConnect -> p.bad
        else -> p.inkDim
    }
    val icon = if (member.muted) VoiceOffGlyph else if (member.talking) VoiceTalkingGlyph else VoiceHearGlyph
    app.uicomponents.controls.Icon(icon, contentDescription = linkName(strings, member.link), tint = color, modifier = Modifier.size(12.dp))
}

/** The voice actions of an opened member row. */
@Composable
fun VoiceMemberActions(name: String, member: MemberVoice, voice: RosterVoice) {
    Row {
        SecondaryAction(if (member.muted) strings.voiceMemberUnmute else strings.voiceMemberMute, { voice.onMute(name, !member.muted) })
        SecondaryAction(strings.voiceMemberQuieter, { voice.onVolume(name, (member.volume - VOLUME_STEP).coerceAtLeast(0)) })
        SecondaryAction(strings.voiceMemberLouder, { voice.onVolume(name, (member.volume + VOLUME_STEP).coerceAtMost(VOLUME_MAX)) })
    }
    ListRow { RowLabel(strings.voiceMemberVolume(member.volume.toString())) }
}

/** The spoken text of a member's voice link, for the roster row's state. */
fun linkName(s: AppStrings, link: LinkState): String = when (link) {
    LinkState.Connecting -> s.voiceLinkConnecting
    LinkState.Connected -> s.voiceLinkConnected
    LinkState.CannotConnect -> s.voiceLinkCannotConnect
    LinkState.Closed -> ""
}

/** The glyph of the voice key, which keeps the microphone in every mode. */
private fun keyIcon(mode: VoiceMode): ImageVector = when (mode) {
    VoiceMode.Off, VoiceMode.Speak -> VoiceSpeakGlyph
    VoiceMode.Hear -> VoiceMicHearGlyph
}

private fun modeName(s: AppStrings, mode: VoiceMode): String = when (mode) {
    VoiceMode.Off -> s.voiceModeOff
    VoiceMode.Hear -> s.voiceModeHear
    VoiceMode.Speak -> s.voiceModeSpeak
}

/** The reason text. [members] names the members without voice behind [VoiceUnavailable.MembersWithoutVoice]. */
private fun unavailableText(s: AppStrings, reason: VoiceUnavailable, members: List<String>): String = when (reason) {
    VoiceUnavailable.ChatOff -> s.voiceUnavailableChatOff
    VoiceUnavailable.HostTooOld -> s.voiceUnavailableHostTooOld
    VoiceUnavailable.ControlLineLost -> s.voiceUnavailableLineLost
    VoiceUnavailable.Full -> s.voiceUnavailableFull
    VoiceUnavailable.NetworkBlocked -> s.voiceUnavailableBlocked
    VoiceUnavailable.NumbersUsedUp -> s.voiceUnavailableNumbers
    VoiceUnavailable.MembersWithoutVoice -> s.voiceUnavailableMembers(members.joinToString(", ") { it.isolated() })
}

/** The key of the Voice category in the settings (see VOICE_SETTINGS). */
private const val VOICE_CATEGORY = "voice"
private val TALK_KEY = Key.Grave
private val TALK_BOTTOM = 112.dp
private val TALK_WIDTH = 160.dp
/** The speak light: its centre lies this share of the glyph size from the glyph centre, on both axes. */
private const val SPEAK_LIGHT_OFFSET = 0.36f
private const val SPEAK_LIGHT_SIZE = 0.22f
private const val VOLUME_STEP = 25
private const val VOLUME_MAX = 200
private const val DETAILS_REFRESH_MS = 1_000L
