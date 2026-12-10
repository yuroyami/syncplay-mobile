@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.audio

import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput

/** The desktop records from the system's default input. */
internal actual fun preferBuiltInMicrophone(input: AudioInput) {}
