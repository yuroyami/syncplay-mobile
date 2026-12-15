package app.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaRouter
import android.os.Build
import android.os.Handler
import android.os.Looper
import app.SyncplayActivity
import app.utils.contextObtainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import kotlin.concurrent.Volatile

/** The Activity that can show the microphone question. It sets itself at start. */
@Volatile
internal var microphoneHost: WeakReference<SyncplayActivity>? = null

/** The microphone question. The Activity answers it. Main thread only. */
internal val microphoneQuestion = OneQuestion()

/**
 * The route of the sound: the devices that play media now when Android can say (Android 13 and
 * later), else the output devices that are present.
 */
internal fun routeFrom(routed: List<Int>?, connected: List<Int>): OutputRoute =
    if (!routed.isNullOrEmpty()) routeOf(routed) else routeOf(connected)

/** The route of the media output, from a list of output devices. Headphones win over the speaker. */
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

    // A choice in the media output switcher changes the route without a device change.
    private val router get() = context.getSystemService(MediaRouter::class.java)
    private val routeWatcher = object : MediaRouter.SimpleCallback() {
        override fun onRouteSelected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = update()
        override fun onRouteUnselected(router: MediaRouter, type: Int, info: MediaRouter.RouteInfo) = update()
        override fun onRouteChanged(router: MediaRouter, info: MediaRouter.RouteInfo) = update()
    }

    private val media = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
        .build()

    actual suspend fun requestMicrophone(): Boolean {
        if (granted()) return true
        val activity = microphoneHost?.get() ?: return false
        // A second tap while the question is open waits for the same answer.
        val answer = withContext(Dispatchers.Main) {
            microphoneQuestion.ask { runCatching { activity.microphoneLauncher.launch(Manifest.permission.RECORD_AUDIO) }.isSuccess }
        }
        answer.await()
        return granted()
    }

    actual fun microphoneOpen(open: Boolean) {}

    actual val bluetoothRawMic: Boolean = false

    actual fun start() {
        update()
        audioManager?.registerAudioDeviceCallback(watcher, Handler(Looper.getMainLooper()))
        val _ = runCatching { router?.addCallback(MediaRouter.ROUTE_TYPE_LIVE_AUDIO, routeWatcher) }
    }

    actual fun stop() {
        audioManager?.unregisterAudioDeviceCallback(watcher)
        val _ = runCatching { router?.removeCallback(routeWatcher) }
    }

    private fun granted() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun update() {
        val manager = audioManager
        val connected = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map { it.type }
        val routed = if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { manager.getAudioDevicesForAttributes(media).map { it.type } }.getOrNull()
        } else {
            null
        }
        routeNow.value = routeFrom(routed, connected)
    }
}
