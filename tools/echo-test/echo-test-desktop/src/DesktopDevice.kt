package app.echotest

import io.github.yuroyami.kiteaudio.input.AudioInputSource
import java.io.File

/** A Mac. It has no canceller of its own that Java can reach, so only the raw take is recorded. */
class DesktopDevice : TestDevice {
    override val label = "${System.getProperty("os.name")} ${System.getProperty("os.version")}, ${System.getProperty("os.arch")}"
    override val methods = listOf(Method("raw", "Raw microphone", AudioInputSource.Raw))
    override val software = WebRtcCanceller()

    // macOS asks by itself when the recording starts, in the name of the app that started this one.
    override suspend fun requestMicrophone() = true
    override fun outputProblem(): String? = null
    override fun volumePercent(): Int? = null

    override fun save(run: String, name: String, bytes: ByteArray): String {
        val folder = File(System.getProperty("user.home"), "Synkplay echo test/$run")
        folder.mkdirs()
        File(folder, name).writeBytes(bytes)
        return folder.path
    }
}
