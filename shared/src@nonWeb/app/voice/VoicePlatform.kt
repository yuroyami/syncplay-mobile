package app.voice

import kotlinx.coroutines.flow.StateFlow

/** The platform parts of voice: the output route, the microphone permission and the audio session. */
expect class VoicePlatform() {
    /** The current output route. It updates between [start] and [stop]. */
    val route: StateFlow<OutputRoute>

    /** Asks for the microphone when needed. Returns true when the app may record. */
    suspend fun requestMicrophone(): Boolean

    /** iOS: play-and-record while true, movie playback while false. Other platforms: nothing. */
    fun microphoneOpen(open: Boolean)

    /** True where voice processing moves the sound off Bluetooth headphones, so the microphone opens without it there. */
    val bluetoothRawMic: Boolean

    fun start()
    fun stop()
}
