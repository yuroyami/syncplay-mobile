package app.voice

import app.preferences.Preferences
import app.preferences.flow
import app.protocol.WireMessage
import app.voice.protocol.ControlLine
import app.voice.protocol.VoiceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Voice of one room with its platform parts. Null where voice does not exist (the web). */
class RoomVoice(
    val controller: VoiceController,
    /** The current output route of the device. */
    val route: StateFlow<OutputRoute>,
    private val askMicrophone: suspend () -> Boolean,
    private val release: () -> Unit,
) {
    /** Asks for the microphone when needed. True when the app may record. */
    suspend fun requestMicrophone(): Boolean = askMicrophone()

    /** Applies the voice settings now and each time one changes, while [scope] lives. */
    fun followSettings(scope: CoroutineScope) {
        scope.launch { Preferences.VOICE_SPEAK_STYLE.flow().collect { controller.setForcedStyle(forcedStyle(it)) } }
        scope.launch { Preferences.VOICE_MIC_SENSITIVITY.flow().collect(controller::setSensitivity) }
        scope.launch { Preferences.VOICE_VOLUME.flow().collect(controller::setVoiceVolume) }
        scope.launch { Preferences.VOICE_MIC_GAIN.flow().collect(controller::setMicGain) }
        scope.launch { Preferences.VOICE_LOWER_MOVIE.flow().collect(controller::setLowerMovie) }
        scope.launch { Preferences.VOICE_NOISE_SUPPRESSION.flow().collect(controller::setNoiseSuppression) }
    }

    fun close() {
        controller.close()
        release()
    }

    companion object {
        const val CONSENT_YES = "yes"
        const val CONSENT_NO = "no"
        const val MODE_OFF = "off"
        const val MODE_HEAR = "hear"
        const val STYLE_AUTO = "auto"

        /** The mode that a new room starts with: the saved default, and never speak. */
        fun startMode(consent: String?, defaultMode: String): VoiceMode = when {
            consent != CONSENT_YES -> VoiceMode.Off
            defaultMode == MODE_OFF -> VoiceMode.Off
            else -> VoiceMode.Hear
        }

        const val STYLE_OPEN = "open"
        const val STYLE_HOLD = "hold"

        /** The saved speak style as a forced style. "auto" follows the output route. */
        fun forcedStyle(saved: String): SpeakStyle? = when (saved) {
            STYLE_OPEN -> SpeakStyle.OpenMicrophone
            STYLE_HOLD -> SpeakStyle.HoldToTalk
            else -> null
        }
    }
}

/** A control line as the server wants it: a `Voice` message where the server relays voice, chat elsewhere. */
fun voiceMessage(line: String, relay: Boolean): WireMessage =
    if (relay) WireMessage.voice(line.removePrefix(ControlLine.PREFIX)) else WireMessage.chatRequest(line)

/** A relayed `Voice` message as the control line that the signalling reads. */
fun controlLineOf(message: WireMessage.Voice): String = ControlLine.PREFIX + message.data.token

/** The saved server list: entries split by spaces, commas or line breaks. */
fun serverList(saved: String): List<String> = saved.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }

/** Builds voice for a room, or returns null on the web and where the crypto bridge is missing. */
expect fun createRoomVoice(scope: CoroutineScope, room: VoiceRoom, silence: MovieSilence): RoomVoice?
