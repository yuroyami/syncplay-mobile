package app.echotest

import dev.onvoid.webrtc.media.audio.AudioProcessing
import dev.onvoid.webrtc.media.audio.AudioProcessingConfig
import dev.onvoid.webrtc.media.audio.AudioProcessingStreamConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** The software canceller of WebRTC (AEC3) with its noise suppressor. The level control stays off, because it would change the score. */
class WebRtcCanceller : SoftwareCanceller {
    override val title = "WebRTC's canceller with the movie as reference"

    override fun clean(mic: FloatArray, reference: FloatArray): FloatArray {
        require(reference.size == mic.size * 2) { "The reference must be stereo and as long as the recording." }
        val shift = (speakerDelay(mic, reference) - LEAD).coerceAtLeast(0)
        val processing = AudioProcessing()
        try {
            processing.applyConfig(
                AudioProcessingConfig().apply {
                    echoCanceller.enabled = true
                    highPassFilter.enabled = true
                    noiseSuppression.enabled = true
                    noiseSuppression.level = AudioProcessingConfig.NoiseSuppression.Level.HIGH
                },
            )
            val mono = AudioProcessingStreamConfig(SAMPLE_RATE, 1)
            val stereo = AudioProcessingStreamConfig(SAMPLE_RATE, 2)
            val out = FloatArray(mic.size)
            val micBytes = ByteArray(BLOCK * 2)
            val referenceBytes = ByteArray(BLOCK * 4)
            for (start in 0..mic.size - BLOCK step BLOCK) {
                fill(referenceBytes, reference, 2 * (start - shift))
                checkCode(processing.processReverseStream(referenceBytes, stereo, stereo, referenceBytes))
                processing.setStreamDelayMs(LEAD * 1000 / SAMPLE_RATE)
                fill(micBytes, mic, start)
                checkCode(processing.processStream(micBytes, mono, mono, micBytes))
                val cleaned = ByteBuffer.wrap(micBytes).order(ByteOrder.nativeOrder()).asShortBuffer()
                for (i in 0 until BLOCK) out[start + i] = cleaned[i] / 32_767f
            }
            return out
        } finally {
            processing.dispose()
        }
    }

    private fun checkCode(code: Int) = check(code == 0) { "WebRTC refused a block with the code $code." }

    private fun fill(bytes: ByteArray, sound: FloatArray, from: Int) {
        val target = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).asShortBuffer()
        for (i in 0 until target.capacity()) {
            target.put(i, ((sound.getOrElse(from + i) { 0f }).coerceIn(-1f, 1f) * 32_767).toInt().toShort())
        }
    }

    private companion object {
        /** 10 ms, the only block size that WebRTC takes. */
        const val BLOCK = SAMPLE_RATE / 100

        /** The reference comes this much before its echo: 20 ms. */
        const val LEAD = SAMPLE_RATE / 50
    }
}

/** How late the movie arrives in [mic] after [reference], in samples, up to one second. */
internal fun speakerDelay(mic: FloatArray, reference: FloatArray): Int {
    val coarse = SAMPLE_RATE / 8_000
    val from = TestPlan.movieStart / coarse
    val length = 4 * SAMPLE_RATE / coarse
    val longest = SAMPLE_RATE / coarse
    fun thin(at: Int, sample: (Int) -> Float): Float {
        var sum = 0f
        for (i in 0 until coarse) sum += sample(at * coarse + i)
        return sum
    }
    val played = FloatArray(length) { n -> thin(from + n) { reference[2 * it] + reference[2 * it + 1] } }
    val heard = FloatArray(length + longest) { n -> thin(from + n) { mic[it] } }
    val best = (0 until longest).maxBy { lag ->
        var sum = 0.0
        for (n in played.indices) sum += played[n] * heard[n + lag]
        abs(sum)
    }
    return best * coarse
}
