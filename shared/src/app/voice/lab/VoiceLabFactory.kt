package app.voice.lab

import app.utils.LocalNetworkAccess
import app.voice.MovieSilence
import app.voice.OutputRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlin.concurrent.Volatile

/** The voice lab with its platform parts. The lab screen talks to this, and the core does the audio. */
class VoiceLab(
    val core: VoiceLabCore,
    val route: StateFlow<OutputRoute>,
    /** The newest events of the microphone, the speaker and the network, the newest last. */
    val status: StateFlow<List<String>>,
    private val askMicrophone: suspend () -> Boolean,
    private val openPipe: (String) -> Unit,
    private val useComplexity: (Int) -> Unit,
    private val release: () -> Unit,
) {
    /** Asks for the microphone when needed. True when the lab may record. */
    suspend fun requestMicrophone(): Boolean = askMicrophone()

    /**
     * Sends to [host] on UDP port [PORT], and listens on the same port. On Android 17 the system
     * blocks a local address until the person allows the local network, so the lab asks first.
     * Returns null, or the reason why the lab did not connect.
     */
    suspend fun connect(host: String): String? {
        val address = host.trim()
        if (address.isEmpty()) return "Type the address of the other device."
        if (!LocalNetworkAccess.ensure(LocalNetworkAccess.Purpose.Media, address)) {
            return "The local network is not allowed, so the lab cannot reach $address."
        }
        openPipe(address)
        return null
    }

    /** The Opus encoder complexity, 0 to 10. */
    fun setComplexity(complexity: Int) = useComplexity(complexity)

    fun close() {
        core.close()
        release()
    }

    companion object {
        /** Both devices send to and listen on this UDP port. */
        const val PORT = 47_000
    }
}

/** The last few status lines, safe to add from any thread. */
internal class StatusLines {
    private val lines = MutableStateFlow<List<String>>(emptyList())
    val flow: StateFlow<List<String>> = lines

    fun add(line: String) = lines.update { (it + line).takeLast(KEPT) }

    private companion object {
        const val KEPT = 6
    }
}

/** A pipe whose far end comes later: the core gets this one at once, and the address picks the real one. */
internal class SwitchPipe : LabPipe {
    @Volatile
    private var current: LabPipe? = null

    @Volatile
    override var onPacket: ((ByteArray, Int) -> Unit)? = null

    /** Closes the old far end before [open] builds the new one, so both can use the same port. */
    fun use(open: () -> LabPipe) {
        current?.close()
        current = null
        val pipe = open()
        pipe.onPacket = { bytes, length -> onPacket?.invoke(bytes, length) }
        current = pipe
    }

    override fun send(packet: ByteArray, length: Int) {
        current?.send(packet, length)
    }

    override fun close() {
        current?.close()
        current = null
    }
}

/** The lab with the real microphone, speaker and UDP. Null where the platform has no microphone path (the web). */
expect fun createVoiceLab(scope: CoroutineScope, silence: MovieSilence): VoiceLab?
