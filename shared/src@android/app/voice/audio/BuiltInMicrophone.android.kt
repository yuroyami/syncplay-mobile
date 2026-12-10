@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import android.media.AudioDeviceInfo
import android.media.AudioManager
import app.utils.contextObtainer
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.preferDevice

/** The phone is never put in call mode, so a Bluetooth headset microphone would not record anyway. */
internal actual fun preferBuiltInMicrophone(input: AudioInput) {
    val manager = contextObtainer().getSystemService(AudioManager::class.java) ?: return
    val builtIn = manager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC } ?: return
    input.preferDevice(builtIn)
}
