package app.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The desktop cannot tell headphones from speakers, and the system asks for the microphone itself. */
actual class VoicePlatform actual constructor() {
    actual val route: StateFlow<OutputRoute> = MutableStateFlow(OutputRoute.Unknown)

    actual suspend fun requestMicrophone(): Boolean = true

    actual fun microphoneOpen(open: Boolean) {}

    actual val bluetoothRawMic: Boolean = false

    actual fun start() {}

    actual fun stop() {}
}
