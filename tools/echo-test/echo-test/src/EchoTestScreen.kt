package app.echotest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** The whole app of the echo test. */
@Composable
fun EchoTestScreen(device: TestDevice) {
    val run = remember(device) { EchoTestRun(device) }
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    val start = { job = scope.launch { run.run() } }
    MaterialTheme {
        Box(Modifier.fillMaxSize().background(Color.White).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 620.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                when (val stage = run.stage) {
                    is Stage.Ready -> ReadyPage(device, stage.problem, start)
                    Stage.Working -> CircularProgressIndicator()
                    is Stage.Recording -> RecordingPage(device, stage, run.sample) { job?.cancel() }
                    is Stage.Done -> ResultPage(stage, start)
                }
            }
        }
    }
}

@Composable
private fun ReadyPage(device: TestDevice, problem: String?, onStart: () -> Unit) {
    Text("Echo test", style = MaterialTheme.typography.headlineMedium)
    Text("It plays a loud movie-like sound, records you, and shows how much of the movie is left in the recording.")
    Text("1. Go to a quiet room and unplug all headphones.")
    Text("2. Set the media volume as loud as you watch a movie, and do not change it during the test.")
    Text("3. Keep the device where you keep it for a movie.")
    Text("4. Follow the text on the screen. There are ${device.methods.size} rounds of ${TestPlan.seconds} seconds.")
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Button(onClick = onStart) { Text("Start") }
}

@Composable
private fun RecordingPage(device: TestDevice, stage: Stage.Recording, sample: Int, onStop: () -> Unit) {
    val step = TestPlan.stepAt(sample)
    val left = step.seconds - (sample - TestPlan.startOf(step)) / SAMPLE_RATE
    Text("Round ${stage.number} of ${device.methods.size}: ${stage.method.title}", style = MaterialTheme.typography.titleMedium)
    LinearProgressIndicator(progress = { sample.toFloat() / TestPlan.totalSamples }, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.height(8.dp))
    Text(step.title, style = MaterialTheme.typography.headlineMedium)
    Text(step.detail, style = MaterialTheme.typography.titleLarge)
    Text("$left s", style = MaterialTheme.typography.displaySmall)
    OutlinedButton(onClick = onStop) { Text("Stop") }
}

@Composable
private fun ResultPage(stage: Stage.Done, onStart: () -> Unit) {
    val scope = rememberCoroutineScope()
    var playing by remember { mutableStateOf(false) }
    Text("Result", style = MaterialTheme.typography.headlineMedium)
    stage.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    for (line in stage.lines) {
        val score = line.score
        HorizontalDivider()
        Text(line.title, style = MaterialTheme.typography.titleLarge)
        Text(score.verdict.label, color = colorOf(score.verdict), fontWeight = FontWeight.Bold)
        Value("Voice over the movie that is left", decibels(score.voiceOverMovie))
        line.gained?.let { Value("Better than the raw microphone by", decibels(it)) }
        Value("Voice while the movie plays", score.voiceKept?.let(::decibels) ?: "lost")
        OutlinedButton(
            enabled = !playing,
            onClick = {
                scope.launch {
                    playing = true
                    try { playBack(line.sound) } finally { playing = false }
                }
            },
        ) { Text("Hear what your friends would hear") }
    }
    HorizontalDivider()
    SelectionContainer { Text("Files: ${stage.folder}", style = MaterialTheme.typography.bodySmall) }
    SelectionContainer { Text(stage.report, style = MaterialTheme.typography.bodySmall) }
    Button(onClick = onStart, enabled = !playing) { Text("Run again") }
}

@Composable
private fun Value(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f))
        Text(value, fontWeight = FontWeight.Bold)
    }
}

private fun colorOf(verdict: Verdict) = when (verdict) {
    Verdict.Good -> Color(0xFF1B7F3B)
    Verdict.Usable -> Color(0xFF9A6700)
    Verdict.Bad, Verdict.Unclear -> Color(0xFFB3261E)
}
