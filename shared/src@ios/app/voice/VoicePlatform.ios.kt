package app.voice

import app.player.AudioSessionManager
import app.utils.loggy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionPortBluetoothA2DP
import platform.AVFAudio.AVAudioSessionPortBluetoothHFP
import platform.AVFAudio.AVAudioSessionPortBluetoothLE
import platform.AVFAudio.AVAudioSessionPortBuiltInReceiver
import platform.AVFAudio.AVAudioSessionPortBuiltInSpeaker
import platform.AVFAudio.AVAudioSessionPortDescription
import platform.AVFAudio.AVAudioSessionPortHeadphones
import platform.AVFAudio.AVAudioSessionPortUSBAudio
import platform.AVFAudio.AVAudioSessionRecordPermissionDenied
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.currentRoute
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.darwin.NSObjectProtocol
import kotlin.coroutines.resume

private val wiredPorts = setOfNotNull(AVAudioSessionPortHeadphones, AVAudioSessionPortUSBAudio)
private val bluetoothPorts = setOfNotNull(AVAudioSessionPortBluetoothA2DP, AVAudioSessionPortBluetoothLE, AVAudioSessionPortBluetoothHFP)
private val speakerPorts = setOfNotNull(AVAudioSessionPortBuiltInSpeaker, AVAudioSessionPortBuiltInReceiver)

/** The route from the output ports of the audio session. Headphones win over the speaker. */
private fun routeOfPorts(ports: List<String?>): OutputRoute = when {
    ports.any { it in wiredPorts } -> OutputRoute.WiredHeadphones
    ports.any { it in bluetoothPorts } -> OutputRoute.BluetoothHeadphones
    ports.any { it in speakerPorts } -> OutputRoute.Loudspeaker
    else -> OutputRoute.Unknown
}

/** Watches the audio route. Only [AudioSessionManager] sets the session category. */
actual class VoicePlatform actual constructor() {

    private val routeNow = MutableStateFlow(OutputRoute.Unknown)
    actual val route: StateFlow<OutputRoute> = routeNow

    private var observer: NSObjectProtocol? = null

    actual suspend fun requestMicrophone(): Boolean {
        val session = AVAudioSession.sharedInstance()
        when (session.recordPermission) {
            AVAudioSessionRecordPermissionGranted -> return true
            AVAudioSessionRecordPermissionDenied -> return false
        }
        return suspendCancellableCoroutine { waiting ->
            session.requestRecordPermission { granted -> if (waiting.isActive) waiting.resume(granted) }
        }
    }

    actual fun microphoneOpen(open: Boolean) = AudioSessionManager.setMicrophoneOpen(open)

    // Voice processing cannot play to A2DP, so it moves the sound to the phone speaker.
    actual val bluetoothRawMic: Boolean = true

    actual fun start() {
        update()
        if (observer != null) return
        observer = NSNotificationCenter.defaultCenter.addObserverForName(
            AVAudioSessionRouteChangeNotification,
            null,
            NSOperationQueue.mainQueue,
        ) { _ -> update() }
    }

    actual fun stop() {
        observer?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observer = null
    }

    private fun update() {
        val outputs = AVAudioSession.sharedInstance().currentRoute.outputs.filterIsInstance<AVAudioSessionPortDescription>()
        val ports = outputs.map { it.portType }
        loggy("Voice route: $ports")
        routeNow.value = routeOfPorts(ports)
    }
}
