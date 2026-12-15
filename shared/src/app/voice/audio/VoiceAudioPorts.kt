package app.voice.audio

/** The microphone path: the platform's voice processing, or the raw microphone. */
enum class MicSource { Voice, Raw }

/** The microphone. [start] delivers 960-sample frames on the capture thread. The array is reused. [start] throws when the microphone cannot start. */
interface VoiceCapture {
    /**
     * [onLost] runs on any thread when the system ends a started stream, with the reason for the log.
     * The stream is over then, and the next [start] opens the microphone again. A [stop] by the app
     * never calls it.
     */
    fun start(source: MicSource, onLost: (String) -> Unit, onFrame: (FloatArray) -> Unit)
    fun stop()

    /** Frees the microphone for good. */
    fun close() {}
}

/** The speaker side. [start] asks for one 960-sample frame each 20 ms on the audio thread. [start] throws when the output cannot start. */
interface VoicePlayout {
    /** [onLost] runs on any thread when the system ends the stream, for example at a change of the audio session. */
    fun start(pull: (FloatArray) -> Unit, onLost: () -> Unit)
    fun stop()
}
