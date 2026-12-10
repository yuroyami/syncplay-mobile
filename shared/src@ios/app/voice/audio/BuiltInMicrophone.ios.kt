@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput

/** Play-and-record with Bluetooth A2DP already records from the built-in microphone. */
internal actual fun preferBuiltInMicrophone(input: AudioInput) {}
