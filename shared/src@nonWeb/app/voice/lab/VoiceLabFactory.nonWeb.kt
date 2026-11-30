package app.voice.lab

import app.voice.MovieSilence
import app.voice.VoicePlatform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.TimeSource

actual fun createVoiceLab(scope: CoroutineScope, silence: MovieSilence): VoiceLab? {
    val platform = VoicePlatform()
    val lines = StatusLines()
    val codec = KiteLabCodec()
    val pipe = SwitchPipe()
    // A steady clock that starts at the wall time, so a restarted lab never sends older timestamps.
    val startMicros = Clock.System.now().toEpochMilliseconds() * 1000
    val started = TimeSource.Monotonic.markNow()
    val core = VoiceLabCore(
        scope = scope,
        codec = codec,
        capture = KiteLabCapture(lines::add),
        playout = KiteLabPlayout(lines::add),
        pipe = pipe,
        silence = silence,
        microphoneOpen = platform::microphoneOpen,
        nowMicros = { startMicros + started.elapsedNow().inWholeMicroseconds },
    )
    platform.start()
    val watch = scope.launch { platform.route.collect(core::setRoute) }
    return VoiceLab(
        core = core,
        route = platform.route,
        status = lines.flow,
        askMicrophone = platform::requestMicrophone,
        openPipe = { host -> pipe.use { UdpLabPipe(VoiceLab.PORT, host, VoiceLab.PORT, lines::add) } },
        useComplexity = { codec.complexity = it },
        release = {
            watch.cancel()
            platform.stop()
        },
    )
}
