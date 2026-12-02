@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.engine

import io.github.yuroyami.kiteaudio.codec.OpusPacketDecoder
import io.github.yuroyami.kiteaudio.codec.OpusPacketEncoder
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import kotlin.concurrent.Volatile

/** Opus through KiteAudio: mono, 20 ms. A new bitrate takes effect at the next frame. */
class KiteVoiceEncoder(bitrate: Int = 32_000, private val complexity: Int = 10) : VoiceEncoder {
    @Volatile
    override var bitrate: Int = bitrate

    private var used = bitrate
    private var encoder = make(bitrate)

    private fun make(bitrate: Int) = OpusPacketEncoder(channels = 1, bitrate = bitrate, frameSamples = VoiceSoundCore.FRAME, complexity = complexity)

    override fun encode(frame: FloatArray, out: ByteArray): Int {
        val wanted = bitrate
        if (wanted != used) {
            encoder = make(wanted)
            used = wanted
        }
        return encoder.encode(frame, 0, out)
    }
}

class KiteVoiceDecoder : VoiceDecoder {
    private val decoder = OpusPacketDecoder(sampleRate = VoiceSoundCore.SAMPLE_RATE.toInt(), channels = 1)

    override fun decode(packet: ByteArray, length: Int, out: FloatArray) {
        decoder.decode(packet, 0, length, out)
    }

    override fun conceal(out: FloatArray) {
        decoder.conceal(VoiceSoundCore.FRAME, out)
    }
}
