package app.echotest

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import java.io.File

/**
 * Without an argument, opens the test window. With the folder of a run that a phone saved, runs WebRTC's
 * canceller on its raw take and prints the table of every file.
 */
fun main(args: Array<String>) {
    if (args.isNotEmpty()) {
        println(tableOf(File(args[0])))
        return
    }
    application {
        val state = rememberWindowState(size = DpSize(560.dp, 780.dp))
        Window(onCloseRequest = ::exitApplication, state = state, title = "Synkplay echo test") {
            EchoTestScreen(DesktopDevice())
        }
    }
}

/** Measures the files of one run in [folder], and adds the software canceller. */
internal fun tableOf(folder: File): String {
    fun read(name: String) = samplesOf(File(folder, "$name.wav").readBytes())
    val raw = read("raw")
    val canceller = WebRtcCanceller()
    val cleaned = canceller.clean(raw, read(EchoTestRun.REFERENCE))
    File(folder, "software.wav").writeBytes(wavOf(cleaned, channels = 1))
    val others = folder.listFiles().orEmpty()
        .filter { it.extension == "wav" && it.nameWithoutExtension !in setOf("raw", "software", EchoTestRun.REFERENCE) }
        .sorted()
        .map { Sound(it.nameWithoutExtension, it.nameWithoutExtension, samplesOf(it.readBytes()), "from the device") }
    val sounds = listOf(Sound("raw", "Raw microphone", raw, "from the device")) + others +
        Sound("software", canceller.title, cleaned, "run on this computer")
    return reportOf("Files in ${folder.name}", resultLines(sounds))
}
