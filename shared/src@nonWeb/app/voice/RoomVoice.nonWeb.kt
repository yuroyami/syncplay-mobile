package app.voice

import app.preferences.Preferences
import app.preferences.value
import app.utils.LocalNetworkAccess
import app.utils.loggy
import app.voice.crypto.platformVoiceCrypto
import app.voice.engine.KiteVoiceDecoder
import app.voice.engine.KiteVoiceEncoder
import app.voice.engine.VoiceSoundCore
import app.voice.audio.KiteVoiceCapture
import app.voice.audio.KiteVoicePlayout
import app.voice.net.UdpAddress
import app.voice.net.VoiceNetwork
import app.voice.net.collectCandidates
import app.voice.protocol.Candidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.TimeSource

actual fun createRoomVoice(scope: CoroutineScope, room: VoiceRoom, silence: MovieSilence): RoomVoice? {
    val crypto = platformVoiceCrypto() ?: return null
    val platform = VoicePlatform()
    val capture = KiteVoiceCapture()
    val playout = KiteVoicePlayout()
    // The microphone starts and stops on one background thread. On iOS with Bluetooth a start can take seconds.
    val micThread = Dispatchers.Default.limitedParallelism(1)
    // A steady clock that starts at the wall time, so timestamps never go back after a restart.
    val startMicros = Clock.System.now().toEpochMilliseconds() * 1000
    val started = TimeSource.Monotonic.markNow()
    val controller = VoiceController(
        scope = scope,
        crypto = crypto,
        room = room,
        newTransport = { NetworkTransport() },
        newSound = { out, dropped ->
            VoiceSoundCore(
                scope = scope,
                encoder = KiteVoiceEncoder(),
                newDecoder = ::KiteVoiceDecoder,
                capture = capture,
                playout = playout,
                silence = silence,
                microphoneOpen = platform::microphoneOpen,
                nowMicros = { startMicros + started.elapsedNow().inWholeMicroseconds },
                out = out,
                onModeDropped = dropped,
                micDispatcher = micThread,
                bluetoothRawMic = platform.bluetoothRawMic,
                log = ::voiceLog,
            )
        },
        clock = { started.elapsedNow().inWholeMilliseconds },
        log = ::voiceLog,
    )
    platform.start()
    val watch = scope.launch { platform.route.collect(controller::setRoute) }
    return RoomVoice(
        controller = controller,
        route = platform.route,
        askMicrophone = platform::requestMicrophone,
        release = {
            watch.cancel()
            platform.stop()
        },
    )
}

/** Voice lines of the app log. The log hides names and addresses by itself. */
private fun voiceLog(line: String) = loggy("VOICE: $line")

/** The real UDP side: [VoiceNetwork] with the STUN servers from the settings. */
private class NetworkTransport : VoiceTransport {
    private val network = VoiceNetwork()

    override var onDatagram: ((UdpAddress, ByteArray, Int) -> Unit)?
        get() = network.onDatagram
        set(value) {
            network.onDatagram = value
        }

    override suspend fun open() = network.open()

    override suspend fun candidates(): Pair<List<Candidate>, Boolean> {
        val servers = serverList(Preferences.VOICE_STUN_SERVERS.value())
        // The local network only while the system lets the app use it. Voice never asks for it.
        val result = network.collectCandidates(servers, localNetwork = !LocalNetworkAccess.blockedNow)
        return result.candidates to result.portChanges
    }

    override fun send(to: UdpAddress, bytes: ByteArray) = network.send(to, bytes)

    override fun close() = network.close()
}
