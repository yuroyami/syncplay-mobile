package app.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import app.SyncplayActivity
import app.utils.contextObtainer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.concurrent.Volatile

/** The Activity that can show the microphone question. It sets itself at start. */
@Volatile
internal var microphoneHost: WeakReference<SyncplayActivity>? = null

/** The waiting answer of the microphone question. The Activity completes it. */
@Volatile
internal var microphoneAnswer: CompletableDeferred<Unit>? = null

/** The route of the media output, from the output devices that are present. Headphones win over the speaker. */
internal fun routeOf(deviceTypes: List<Int>): OutputRoute = when {
    deviceTypes.any { it in wiredTypes } -> OutputRoute.WiredHeadphones
    deviceTypes.any { it in bluetoothTypes } -> OutputRoute.BluetoothHeadphones
    deviceTypes.any { it in speakerTypes } -> OutputRoute.Loudspeaker
    else -> OutputRoute.Unknown
}

private val wiredTypes = setOf(
    AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
    AudioDeviceInfo.TYPE_USB_HEADSET,
)

private val bluetoothTypes = setOf(
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
    AudioDeviceInfo.TYPE_BLE_HEADSET,
    AudioDeviceInfo.TYPE_HEARING_AID,
)

// A Bluetooth speaker reaches the microphone like the built-in one, so it counts as a loudspeaker.
private val speakerTypes = setOf(
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
    AudioDeviceInfo.TYPE_BLE_SPEAKER,
)

/** Watches the output devices. It never changes the audio mode, so the movie keeps its route. */
actual class VoicePlatform actual constructor() {

    private val context: Context get() = contextObtainer().applicationContext
    private val audioManager get() = context.getSystemService(AudioManager::class.java)

    private val routeNow = MutableStateFlow(OutputRoute.Unknown)
    actual val route: StateFlow<OutputRoute> = routeNow

    private val watcher = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = update()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = update()
    }

    actual suspend fun requestMicrophone(): Boolean {
        if (granted()) return true
        val activity = microphoneHost?.get() ?: return false
        val answer = CompletableDeferred<Unit>()
        val asked = withContext(Dispatchers.Main) {
            microphoneAnswer = answer
            runCatching { activity.microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO) }.isSuccess
        }
        if (asked) answer.await()
        return granted()
    }

    actual fun microphoneOpen(open: Boolean) {}

    actual fun start() {
        update()
        audioManager?.registerAudioDeviceCallback(watcher, Handler(Looper.getMainLooper()))
    }

    actual fun stop() {
        audioManager?.unregisterAudioDeviceCallback(watcher)
    }

    private fun granted() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun update() {
        val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        routeNow.value = routeOf(outputs.map { it.type })
    }
}
