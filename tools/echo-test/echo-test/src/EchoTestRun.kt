package app.echotest

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

/** One line of the result table. [sound] is the part where the person and the movie sound together. */
class ResultLine(val title: String, val score: EchoScore, val gained: Double?, val processing: String, val sound: FloatArray)

/** What the screen shows now. */
sealed interface Stage {
    class Ready(val problem: String? = null) : Stage
    data object Working : Stage
    class Recording(val number: Int, val method: Method) : Stage

    /** [problem] says which round failed, when the run could not finish them all. */
    class Done(val lines: List<ResultLine>, val report: String, val folder: String, val problem: String?) : Stage
}

/** Runs every method of [device] one after the other, with the same movie sound. */
class EchoTestRun(val device: TestDevice) {
    var stage by mutableStateOf<Stage>(Stage.Ready())
        private set

    /** The place in the running take, in samples. */
    var sample by mutableIntStateOf(0)
        private set

    suspend fun run() {
        stage = Stage.Working
        try {
            if (!device.requestMicrophone()) {
                stage = Stage.Ready("The microphone is not allowed. Allow it in the system settings.")
                return
            }
            val movie = withContext(Dispatchers.Default) { movieClip(TestPlan.movieSeconds) }
            val takes = mutableListOf<Pair<Method, Take>>()
            var problem: String? = null
            for ((index, method) in device.methods.withIndex()) {
                sample = 0
                stage = Stage.Recording(index + 1, method)
                try {
                    takes += method to recordTake(device, method, movie) { sample = it }
                } catch (failed: TakeFailed) {
                    val reason = "Round ${index + 1} (${method.title}): ${failed.message}"
                    problem = listOfNotNull(problem, reason).joinToString("\n")
                    // The file keeps the state of the audio system, because restore() changes it.
                    val _ = runCatching {
                        device.save(runName(), "failure.txt", "${device.label}\n$reason\n${device.audioState()}\n".encodeToByteArray())
                    }
                    if (takes.isEmpty()) break
                }
            }
            stage = Stage.Working
            // The other takes are compared with the first one, so a run needs at least that one.
            stage = if (takes.isEmpty()) Stage.Ready(problem) else withContext(Dispatchers.Default) { finish(takes, problem) }
        } catch (cancelled: CancellationException) {
            stage = Stage.Ready()
            throw cancelled
        } catch (problem: Exception) {
            stage = Stage.Ready(problem.message ?: problem.toString())
        } finally {
            device.restore()
        }
    }

    private fun finish(takes: List<Pair<Method, Take>>, problem: String?): Stage.Done {
        val run = runName()
        val volume = device.volumePercent()
        val raw = takes.first().second
        val sounds = takes.map { (method, take) -> Sound(method.id, method.title, take.mic, take.processing) } +
            listOfNotNull(device.software?.let { Sound("software", it.title, it.clean(raw.mic, raw.reference), "software canceller on the raw take") })
        for (sound in sounds) device.save(run, "${sound.id}.wav", wavOf(sound.samples, channels = 1))
        device.save(run, "$REFERENCE.wav", wavOf(raw.reference, channels = 2))
        val lines = resultLines(sounds)
        val report = reportOf("${device.label}, media volume ${volume?.let { "$it %" } ?: "unknown"}", lines)
        val folder = device.save(run, "report.txt", report.encodeToByteArray())
        return Stage.Done(lines, report, folder, problem)
    }

    companion object {
        /** The file name of the speaker sound of the raw take, without the ending. */
        const val REFERENCE = "reference"
    }
}

/** A finished sound of a whole take, ready to measure. */
class Sound(val id: String, val title: String, val samples: FloatArray, val processing: String)

/** Measures every sound. The first one is the raw microphone, and the others are compared with it. */
fun resultLines(sounds: List<Sound>): List<ResultLine> {
    val scores = sounds.map { scoreOf(it.samples) }
    return sounds.mapIndexed { index, sound ->
        val gained = if (index == 0) null else scores[index].voiceOverMovie - scores[0].voiceOverMovie
        val start = TestPlan.startOf(Step.Both)
        ResultLine(sound.title, scores[index], gained, sound.processing, sound.samples.copyOfRange(start, TestPlan.totalSamples))
    }
}

/** The result as plain text. */
fun reportOf(heading: String, lines: List<ResultLine>): String = buildString {
    appendLine("Synkplay echo test")
    appendLine(heading)
    for (line in lines) {
        val score = line.score
        appendLine()
        appendLine("${line.title}: ${score.verdict.label}")
        appendLine("  voice over the movie that is left: ${decibels(score.voiceOverMovie)}${if (score.movieGone) " (the movie is as quiet as the room)" else ""}")
        line.gained?.let { appendLine("  better than the raw microphone by: ${decibels(it)}") }
        appendLine("  voice while the movie plays: ${score.voiceKept?.let(::decibels) ?: "lost in the movie"}")
        appendLine("  levels: room ${decibels(score.room)}, voice ${decibels(score.voice)}, movie left ${decibels(score.movieLeft)}, both ${decibels(score.both)}")
        appendLine("  ${line.processing}")
    }
}

internal fun decibels(value: Double) = "${value.roundToInt()} dB"

@OptIn(ExperimentalTime::class)
private fun runName() = Clock.System.now().toString().substringBefore('.').replace(':', '-').removeSuffix("Z")
