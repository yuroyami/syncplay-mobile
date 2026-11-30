package app.utils

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

/**
 * The gate in front of the local network: the Wi-Fi or Ethernet network of the device. Android 17
 * blocks that network for the app until the person grants the "Nearby devices" permission. No
 * other platform blocks it, so there every function answers at once.
 */
object LocalNetworkAccess {

    /** The platform's side of the gate. Only Android sets one. */
    interface SystemGate {
        /** Whether the system blocks the local network for this app now. */
        val blocked: Boolean

        /** Whether [host], a name or an address, is on the local network. */
        suspend fun isLocal(host: String): Boolean

        /** Shows the system's question. Returns true when the person allows the local network. */
        suspend fun ask(): Boolean

        /** Opens this app's page in the system settings, where the person can change a permission. */
        fun openSettings()
    }

    /** What the app wants the local network for. It picks the text of the notice. */
    enum class Purpose { Join, Host, Media }

    /** One question to the person. [answer] is true when the local network is open. */
    class Request(val purpose: Purpose, val gate: SystemGate) {
        val answer = CompletableDeferred<Boolean>()
    }

    /** Null where the platform never blocks the local network. Android sets it at start. */
    @Volatile
    var systemGate: SystemGate? = null

    /** The question that waits for an answer. `LocalNetworkNotice` shows it. */
    val pending = MutableStateFlow<Request?>(null)

    /** Whether the system blocks the local network, for a screen that says so. See [refresh]. */
    val blocked = MutableStateFlow(false)

    /** Whether the system blocks the local network at this moment. */
    val blockedNow: Boolean get() = systemGate?.blocked == true

    private val oneQuestion = Mutex()

    // A media link can load with no tap, so a refusal is not asked about again in this run.
    private var mediaRefused = false

    /** Reads the block again. The platform calls it when the app returns to the screen. */
    fun refresh() {
        blocked.value = blockedNow
    }

    /** True when the system blocks the way to [host]. */
    suspend fun blocks(host: String): Boolean = blockedNow && systemGate?.isLocal(host) == true

    /**
     * Asks the person for the local network when the app needs it and the system blocks it.
     * [host] is the address that the app is about to reach, or null when it needs the whole local
     * network. Returns true when the local network is open for that use.
     */
    suspend fun ensure(purpose: Purpose, host: String? = null): Boolean {
        val gate = systemGate ?: return true
        if (!gate.blocked) return true
        if (host != null && !gate.isLocal(host)) return true
        val open = oneQuestion.withLock { ask(Request(purpose, gate)) }
        refresh()
        return open
    }

    private suspend fun ask(request: Request): Boolean {
        // An earlier question in the queue may have opened the network already.
        if (!request.gate.blocked) return true
        val media = request.purpose == Purpose.Media
        if (media && mediaRefused) return false
        pending.value = request
        val open = try {
            request.answer.await()
        } finally {
            pending.value = null
        }
        if (media) mediaRefused = !open
        return open
    }
}
