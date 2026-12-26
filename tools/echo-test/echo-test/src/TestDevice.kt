package app.echotest

import io.github.yuroyami.kiteaudio.input.AudioInputSource

/** One way to record the microphone. [prepare] sets the device up for it. */
class Method(
    val id: String,
    val title: String,
    val source: AudioInputSource,
    val prepare: () -> Unit = {},
)

/** What the test needs from the platform. Each app of the echo test has one. */
interface TestDevice {
    /** The device and its system, for the report. */
    val label: String

    /** The methods to compare, in order. The first one is the raw microphone. */
    val methods: List<Method>

    /** A software canceller that the test also runs on the raw take, or null. */
    val software: SoftwareCanceller? get() = null

    suspend fun requestMicrophone(): Boolean

    /** What is wrong with the output, for example connected headphones. Null when the loudspeaker plays. */
    fun outputProblem(): String?

    /** The media volume in percent, or null when the platform does not say. */
    fun volumePercent(): Int?

    /** The state of the audio system now, for the report of a failure. Empty when the platform has nothing to say. */
    fun audioState(): String = ""

    /** Puts everything back that a [Method.prepare] changed. Runs once, after the last method. */
    fun restore() {}

    /** Saves a file of one test run, and returns the folder as the person can find it. */
    fun save(run: String, name: String, bytes: ByteArray): String
}

/** Removes the movie from a recording, with the movie itself as the reference. */
interface SoftwareCanceller {
    val title: String

    /** [mic] is mono and [reference] is stereo. Both start at the same moment. */
    fun clean(mic: FloatArray, reference: FloatArray): FloatArray
}
