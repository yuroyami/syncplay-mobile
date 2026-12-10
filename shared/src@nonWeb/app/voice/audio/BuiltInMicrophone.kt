@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput

/** Records from the device's own microphone, also while a Bluetooth headset is connected. */
internal expect fun preferBuiltInMicrophone(input: AudioInput)
