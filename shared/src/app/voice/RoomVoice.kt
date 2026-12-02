package app.voice

import app.voice.protocol.VoiceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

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

    /** The mode that a new room starts with: the saved default, and never speak. */
    fun startMode(consent: String?, defaultMode: String): VoiceMode = when {
        consent != CONSENT_YES -> VoiceMode.Off
        defaultMode == MODE_OFF -> VoiceMode.Off
        else -> VoiceMode.Hear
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
    }
}

/** Builds voice for a room, or returns null on the web and where the crypto bridge is missing. */
expect fun createRoomVoice(scope: CoroutineScope, room: VoiceRoom, silence: MovieSilence): RoomVoice?
