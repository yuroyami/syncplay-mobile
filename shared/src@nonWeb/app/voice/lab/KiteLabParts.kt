@file:OptIn(ExperimentalKiteAudioApi::class)

package app.voice.lab

import app.utils.ioDispatcher
import io.github.yuroyami.kiteaudio.codec.OpusPacketDecoder
import io.github.yuroyami.kiteaudio.codec.OpusPacketEncoder
import io.github.yuroyami.kiteaudio.core.AudioFormat
import io.github.yuroyami.kiteaudio.core.ExperimentalKiteAudioApi
import io.github.yuroyami.kiteaudio.input.AudioInput
import io.github.yuroyami.kiteaudio.input.AudioInputEvent
import io.github.yuroyami.kiteaudio.input.AudioInputSource
import io.github.yuroyami.kiteaudio.input.openAudioInput
import io.github.yuroyami.kiteaudio.output.AudioOutput
import io.github.yuroyami.kiteaudio.output.AudioOutputEvent
import io.github.yuroyami.kiteaudio.output.openAudioOutput
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.BoundDatagramSocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.concurrent.Volatile

private const val FRAME = 960
private const val SAMPLE_RATE = 48_000
private const val BIND_TRIES = 10
private const val BIND_RETRY_MS = 50L

/** Opus at 32 kbit/s, mono, 20 ms. The complexity can change between two frames. */
class KiteLabCodec(complexity: Int = 10) : LabCodec {

    @Volatile
    var complexity: Int = complexity

    private var encoder = OpusPacketEncoder(channels = 1, bitrate = 32_000, frameSamples = FRAME, complexity = complexity)
    private var encoderComplexity = complexity
    private val decoder = OpusPacketDecoder(sampleRate = SAMPLE_RATE, channels = 1)

    override fun encode(frame: FloatArray, out: ByteArray): Int {
        val wanted = complexity
        if (wanted != encoderComplexity) {
            encoder = OpusPacketEncoder(channels = 1, bitrate = 32_000, frameSamples = FRAME, complexity = wanted)
            encoderComplexity = wanted
        }
        return encoder.encode(frame, 0, out)
    }

    override fun decode(packet: ByteArray, length: Int, out: FloatArray) {
        decoder.decode(packet, 0, length, out)
    }

    override fun conceal(out: FloatArray) {
        decoder.conceal(FRAME, out)
    }
}

/**
 * The microphone through KiteAudio. The source is fixed when the input opens, so a new source opens
 * the input again. [onStatus] gets each event as a line of text for the lab screen.
 */
class KiteLabCapture(private val onStatus: (String) -> Unit) : LabCapture {

    private var input: AudioInput? = null
    private var openedSource: MicSource? = null
    private val exact = FloatArray(FRAME)

    override fun start(source: MicSource, onFrame: (FloatArray) -> Unit) {
        val current = input?.takeIf { openedSource == source } ?: open(source) ?: return
        try {
            current.start { pcm, frames ->
                if (pcm.size == frames) {
                    onFrame(pcm)
                } else {
                    pcm.copyInto(exact, 0, 0, frames)
                    onFrame(exact)
                }
            }
        } catch (e: IllegalStateException) {
            onStatus("The microphone did not start: ${e.message}")
        }
    }

    override fun stop() {
        input?.stop()
    }

    override fun close() {
        input?.close()
        input = null
        openedSource = null
    }

    private fun open(source: MicSource): AudioInput? {
        close()
        val kind = if (source == MicSource.Voice) AudioInputSource.Voice else AudioInputSource.Raw
        return try {
            openAudioInput(frameSamples = FRAME, source = kind, onEvent = { onStatus(describe(it)) }).also {
                input = it
                openedSource = source
                preferBuiltInMicrophone(it)
            }
        } catch (e: Exception) {
            onStatus("The microphone did not open: ${e.message}")
            null
        }
    }

    private fun describe(event: AudioInputEvent): String = when (event) {
        is AudioInputEvent.Started -> with(event.processing) {
            "Microphone on. Echo canceller $echoCanceller, noise suppressor $noiseSuppressor, gain control $gainControl"
        }
        AudioInputEvent.Stopped -> "Microphone off"
        is AudioInputEvent.Overrun -> "Microphone overrun: ${event.droppedFrames} samples lost"
        is AudioInputEvent.DeviceLost -> "Microphone lost: ${event.reason}"
        is AudioInputEvent.Failed -> "Microphone failed: ${event.reason}"
    }
}

/** The speaker through KiteAudio: mono at 48 kHz. It cuts the 20 ms frames of the lab to the sizes that the device asks for. */
class KiteLabPlayout(private val onStatus: (String) -> Unit) : LabPlayout {

    private var output: AudioOutput? = null
    private val block = FloatArray(FRAME)
    private var used = FRAME

    override fun start(pull: (FloatArray) -> Unit) {
        stop()
        val opened = try {
            openAudioOutput(format = AudioFormat(SAMPLE_RATE, 1), bufferFrames = 1920, onEvent = ::report)
        } catch (e: Exception) {
            onStatus("The speaker did not open: ${e.message}")
            return
        }
        output = opened
        used = FRAME
        try {
            opened.start { out, frames ->
                var filled = 0
                while (filled < frames) {
                    if (used == FRAME) {
                        pull(block)
                        used = 0
                    }
                    val count = minOf(frames - filled, FRAME - used)
                    block.copyInto(out, filled, used, used + count)
                    used += count
                    filled += count
                }
                frames
            }
        } catch (e: IllegalStateException) {
            onStatus("The speaker did not start: ${e.message}")
        }
    }

    override fun stop() {
        output?.close()
        output = null
    }

    private fun report(event: AudioOutputEvent) {
        when (event) {
            is AudioOutputEvent.Started -> onStatus("Speaker on, latency ${event.latency.frames} samples")
            is AudioOutputEvent.DeviceLost -> onStatus("Speaker lost: ${event.reason}")
            is AudioOutputEvent.Failed -> onStatus("Speaker failed: ${event.reason}")
            else -> Unit
        }
    }
}

/**
 * Plain UDP to one address. There is no encryption: the lab is a test tool for one local network.
 * [send] queues the packet and never blocks; the oldest packet goes when the queue is full.
 */
class UdpLabPipe(
    localPort: Int,
    remoteHost: String,
    remotePort: Int,
    private val onStatus: (String) -> Unit = {},
) : LabPipe {

    @Volatile
    override var onPacket: ((ByteArray, Int) -> Unit)? = null

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val selector = SelectorManager(ioDispatcher)
    private val queue = Channel<ByteArray>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    // Closed directly in close(), so a new pipe can bind the same port at once.
    @Volatile
    private var socket: BoundDatagramSocket? = null

    @Volatile
    private var closed = false

    init {
        val remote = InetSocketAddress(remoteHost, remotePort)
        scope.launch {
            val socket = bind(localPort) ?: return@launch
            this@UdpLabPipe.socket = socket
            // A close during the bind must still free the port.
            if (closed) {
                socket.close()
                return@launch
            }
            onStatus("Listening on UDP port $localPort, sending to $remoteHost:$remotePort")
            launch {
                for (bytes in queue) {
                    runCatching { socket.send(Datagram(Buffer().apply { write(bytes) }, remote)) }
                        .onFailure { onStatus("Send failed: ${it.message}") }
                }
            }
            try {
                while (isActive) {
                    val bytes = socket.receive().packet.readByteArray()
                    onPacket?.invoke(bytes, bytes.size)
                }
            } finally {
                socket.close()
            }
        }
    }

    override fun send(packet: ByteArray, length: Int) {
        queue.trySend(packet.copyOf(length))
    }

    // The pipe before this one can still hold the port for a moment while it closes.
    private suspend fun bind(port: Int): BoundDatagramSocket? {
        repeat(BIND_TRIES) { attempt ->
            try {
                return aSocket(selector).udp().bind("0.0.0.0", port)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == BIND_TRIES - 1) onStatus("UDP port $port did not open: ${e.message}") else delay(BIND_RETRY_MS)
            }
        }
        return null
    }

    override fun close() {
        closed = true
        onPacket = null
        queue.close()
        socket?.close()
        socket = null
        scope.cancel()
        selector.close()
    }
}
