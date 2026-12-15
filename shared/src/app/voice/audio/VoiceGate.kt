package app.voice.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Energy gate of the open microphone: a frame passes when its level reaches [openDb] (dB full
 * scale), and the gate stays open for [holdFrames] more frames (500 ms), so quiet word ends are
 * not cut. The sound core also sends a few frames from before the opening, for the word starts.
 */
class VoiceGate(private val openDb: Float = DEFAULT_OPEN_DB, private val holdFrames: Int = 25) {

    private var holdLeft = 0

    fun shouldSend(frame: FloatArray): Boolean {
        if (levelDb(frame) >= openDb) {
            holdLeft = holdFrames
            return true
        }
        if (holdLeft > 0) {
            holdLeft--
            return true
        }
        return false
    }

    fun reset() {
        holdLeft = 0
    }

    companion object {
        /** Normal speech at arm's length reaches this level, and room noise stays under it. */
        const val DEFAULT_OPEN_DB = -50f
    }

    private fun levelDb(frame: FloatArray): Float {
        if (frame.isEmpty()) return Float.NEGATIVE_INFINITY
        var sum = 0.0
        for (sample in frame) sum += sample * sample
        val rms = sqrt(sum / frame.size)
        return if (rms <= 0.0) Float.NEGATIVE_INFINITY else (20 * log10(rms)).toFloat()
    }
}
