package app.voice.audio

/** The microphone path: the platform's voice processing, or the raw microphone. */
enum class MicSource { Voice, Raw }

/** The microphone. [start] delivers 960-sample frames on the capture thread. The array is reused. [start] throws when the microphone cannot start. */
interface VoiceCapture {
    fun start(source: MicSource, onFrame: (FloatArray) -> Unit)
    fun stop()

    /** Frees the microphone for good. */
    fun close() {}
}

/** The speaker side. [start] asks for one 960-sample frame each 20 ms on the audio thread. [start] throws when the output cannot start. */
interface VoicePlayout {
    fun start(pull: (FloatArray) -> Unit)
    fun stop()
}
