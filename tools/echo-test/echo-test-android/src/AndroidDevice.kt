package app.echotest

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AudioEffect
import android.os.Build
import io.github.yuroyami.kiteaudio.input.AudioInputSource
import java.io.File

/** An Android phone. The canceller of the phone can work differently in normal mode and in call mode, so both run. */
class AndroidDevice(private val context: Context, private val ask: suspend () -> Boolean) : TestDevice {

    private val audio = context.getSystemService(AudioManager::class.java)

    override val label = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${cancellerName()}"

    override val methods = listOf(
        Method("raw", "Raw microphone", AudioInputSource.Raw),
        Method("phone", "The phone's canceller, normal mode", AudioInputSource.Voice),
        Method("call", "The phone's canceller, call mode", AudioInputSource.Voice, ::enterCall),
    )

    override suspend fun requestMicrophone() = ask()

    override fun outputProblem(): String? {
        val others = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in awayFromTheSpeaker }
        return others.firstOrNull()?.let { "Disconnect \"${it.productName}\" first. The test needs the loudspeaker of the phone." }
    }

    override fun volumePercent(): Int =
        audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    private fun enterCall() {
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
            val speaker = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null) audio.setCommunicationDevice(speaker)
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = true
        }
    }

    override fun restore() {
        if (audio.mode == AudioManager.MODE_NORMAL) return
        if (Build.VERSION.SDK_INT >= 31) {
            audio.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            audio.isSpeakerphoneOn = false
        }
        audio.mode = AudioManager.MODE_NORMAL
    }

    override fun save(run: String, name: String, bytes: ByteArray): String {
        val folder = File(context.getExternalFilesDir(null), run)
        folder.mkdirs()
        File(folder, name).writeBytes(bytes)
        return folder.path
    }

    private fun cancellerName(): String {
        if (!AcousticEchoCanceler.isAvailable()) return "no canceller of its own"
        val effect = AudioEffect.queryEffects().orEmpty().firstOrNull { it.type == AudioEffect.EFFECT_TYPE_AEC }
        return "canceller: ${effect?.let { "${it.name} by ${it.implementor}" } ?: "unknown"}"
    }

    private companion object {
        val awayFromTheSpeaker = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER, AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_HDMI,
        )
    }
}
