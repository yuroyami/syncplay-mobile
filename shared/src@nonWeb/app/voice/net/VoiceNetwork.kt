package app.voice.net

import app.utils.ioDispatcher
import io.ktor.network.selector.SelectorManager
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import io.ktor.network.sockets.BoundDatagramSocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.isClosed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.concurrent.Volatile
import kotlin.random.Random
import kotlin.time.TimeSource

/**
 * Receives until the socket closes. A failed receive on an open socket waits a moment and goes on,
 * so one bad datagram or a passing network error does not end voice.
 */
internal suspend fun <T> receiveUntilClosed(receive: suspend () -> T, isClosed: () -> Boolean, deliver: (T) -> Unit) {
    while (currentCoroutineContext().isActive) {
        val item = try {
            receive()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (isClosed()) return
            delay(RECEIVE_RETRY_MS)
            continue
        }
        deliver(item)
    }
}

private const val RECEIVE_RETRY_MS = 100L

/** The global IPv6 addresses of the device (2000::/3), 16 bytes each. */
expect fun globalIpv6Addresses(): List<ByteArray>

/** The private IPv4 addresses of the device on its local network, 4 bytes each. */
expect fun privateIpv4Addresses(): List<ByteArray>

/**
 * The UDP side of voice in one room: one socket per address family, the STUN lookups and the
 * router mapping on them, and the datagrams for the links. The sockets open after the room join,
 * never before.
 */
class VoiceNetwork {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val selector = SelectorManager(ioDispatcher)
    private val sockets = mutableMapOf<Int, Socket>()
    private val stunWaits = mutableMapOf<String, CompletableDeferred<UdpAddress>>()
    private val stunLock = SynchronizedObject()
    private val routerAnswers = Channel<ByteArray>(capacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** The router that voice asked for a mapping. Only datagrams from this address count as its answers. */
    @Volatile
    private var router: UdpAddress? = null

    /** The granted mapping. [renewal] keeps it alive until [close] removes it. */
    @Volatile
    private var mapping: RouterMapping? = null

    @Volatile
    private var renewal: Job? = null

    @Volatile
    private var closed = false

    /** Every datagram that is not a STUN answer. It runs on a network thread. */
    @Volatile
    var onDatagram: ((UdpAddress, ByteArray, Int) -> Unit)? = null

    private inner class Socket(val socket: BoundDatagramSocket) {
        val port = (socket.localAddress as? InetSocketAddress)?.port ?: 0
        val queue = Channel<Pair<UdpAddress, ByteArray>>(capacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        fun start() {
            scope.launch {
                for ((to, bytes) in queue) {
                    val _ = runCatching { socket.send(datagram(to, bytes)) }
                }
            }
            scope.launch {
                receiveUntilClosed(receive = { socket.receive() }, isClosed = { closed || socket.isClosed }) { datagram ->
                    val from = datagram.address as? InetSocketAddress ?: return@receiveUntilClosed
                    val ip = from.resolveAddress() ?: return@receiveUntilClosed
                    val bytes = datagram.packet.readByteArray()
                    deliver(UdpAddress(ip, from.port), bytes)
                }
            }
        }
    }

    private fun UdpAddress.host(): String =
        if (isIpv4) ip.joinToString(".") { (it.toInt() and 0xFF).toString() }
        else (0 until 8).joinToString(":") { ((ip[2 * it].toInt() and 0xFF) shl 8 or (ip[2 * it + 1].toInt() and 0xFF)).toString(16) }

    private fun datagram(to: UdpAddress, bytes: ByteArray) = Datagram(Buffer().apply { write(bytes) }, InetSocketAddress(to.host(), to.port))

    private fun deliver(from: UdpAddress, bytes: ByteArray) {
        // A router answer counts only from the address that voice asked (RFC 6886 section 3.3, RFC 6887 section 8.3).
        if (from == router) {
            routerAnswers.trySend(bytes)
            return
        }
        if (Stun.looksLikeStun(bytes, bytes.size)) {
            val key = bytes.copyOfRange(8, 20).joinToString("") { it.toString() }
            val wait = synchronized(stunLock) { stunWaits[key] } ?: return
            val transaction = bytes.copyOfRange(8, 20)
            Stun.mappedAddress(bytes, bytes.size, transaction)?.let(wait::complete)
            return
        }
        onDatagram?.invoke(from, bytes, bytes.size)
    }

    /** Opens the IPv4 and the IPv6 socket. A family that does not open is left out. */
    suspend fun open() {
        for ((family, host) in listOf(4 to "0.0.0.0", 6 to "::")) {
            val bound = try {
                aSocket(selector).udp().bind(InetSocketAddress(host, 0))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } ?: continue
            sockets[family] = Socket(bound).also { it.start() }
        }
    }

    val hasIpv4 get() = 4 in sockets
    val hasIpv6 get() = 6 in sockets

    /** The local port of the socket of [family], or 0. */
    fun port(family: Int) = sockets[family]?.port ?: 0

    fun send(to: UdpAddress, bytes: ByteArray) {
        sockets[if (to.isIpv4) 4 else 6]?.queue?.trySend(to to bytes)
    }

    /** The public IPv4 address and port that [server] sees, or null after [timeoutMs]. */
    suspend fun stun(server: String, timeoutMs: Long = 2_000): UdpAddress? {
        val socket = sockets[4] ?: return null
        val (host, port) = Stun.parseServer(server) ?: return null
        val transaction = Random.nextBytes(12)
        val key = transaction.joinToString("") { it.toString() }
        val wait = CompletableDeferred<UdpAddress>()
        synchronized(stunLock) { stunWaits[key] = wait }
        return try {
            withTimeoutOrNull(timeoutMs) {
                repeat(3) {
                    val _ = runCatching { socket.socket.send(Datagram(Buffer().apply { write(Stun.bindingRequest(transaction)) }, InetSocketAddress(host, port))) }
                    withTimeoutOrNull(timeoutMs / 3) { wait.await() }?.let { return@withTimeoutOrNull it }
                }
                null
            }
        } finally {
            synchronized(stunLock) { stunWaits.remove(key) }
        }
    }

    /**
     * Asks [router] for a public UDP port that leads to the IPv4 socket, in PCP or NAT-PMP. [client]
     * is the own IPv4 address on the router's network. Returns the public address and port, or null
     * when no router grants one in [timeoutMs] or the router itself sits behind another NAT. The
     * mapping is renewed before its lifetime ends, until [close] removes it.
     */
    suspend fun mapPort(router: UdpAddress, client: ByteArray, timeoutMs: Long = ASK_TIMEOUT_MS): UdpAddress? {
        val local = port(4).takeIf { it > 0 } ?: return null
        renewal?.cancel()
        this.router = router
        val held = RouterMapping(client, local)
        val grant = ask(held.request(), router, timeoutMs) ?: return null
        held.grant = grant
        val ip = grant.external.ip
        if (isPrivateIpv4(ip) || isSharedIpv4(ip)) {
            // A router with a private public address sits behind another NAT, so its mapping leads nowhere.
            held.removal()?.let { send(router, it) }
            return null
        }
        if (closed) return null
        mapping = held
        renewal = scope.launch { keepRenewed(held, router) }
        return grant.external
    }

    /** Sends [request] to [router], 3 times at most in [timeoutMs]. Null for a refusal or no answer. */
    private suspend fun ask(request: MappingRequest, router: UdpAddress, timeoutMs: Long): Grant? {
        while (routerAnswers.tryReceive().isSuccess) continue
        return withTimeoutOrNull(timeoutMs) {
            var result: MappingResult? = null
            while (result !is MappingResult.Granted && result != MappingResult.Refused) {
                request.nextTry().forEach { send(router, it) }
                result = withTimeoutOrNull(timeoutMs / 3) { nextResult(request) }
            }
            (result as? MappingResult.Granted)?.grant
        }
    }

    private suspend fun nextResult(request: MappingRequest): MappingResult {
        while (true) {
            val answer = routerAnswers.receive()
            request.read(answer, answer.size)?.let { return it }
        }
    }

    /**
     * Renews [held] before its lifetime ends (RFC 6887 section 11.2.1). A missed renewal is tried
     * again closer to the end. When the router stays silent until the end, the mapping is gone.
     */
    private suspend fun keepRenewed(held: RouterMapping, router: UdpAddress) {
        var grantedAt = TimeSource.Monotonic.markNow()
        var lastRequestMs = 0L
        var attempt = 0
        while (true) {
            val lifetimeMs = (held.grant ?: return).lifetimeSeconds * 1_000L
            val at = renewalAtMs(lifetimeMs, attempt, Random.nextDouble(), lastRequestMs) ?: return
            delay(at - grantedAt.elapsedNow().inWholeMilliseconds)
            lastRequestMs = grantedAt.elapsedNow().inWholeMilliseconds
            val renewed = ask(held.request(), router, ASK_TIMEOUT_MS)
            if (renewed == null) {
                attempt++
            } else {
                held.grant = renewed
                grantedAt = TimeSource.Monotonic.markNow()
                lastRequestMs = 0
                attempt = 0
            }
        }
    }

    fun close() {
        closed = true
        onDatagram = null
        renewal?.cancel()
        val removal = mapping?.removal()
        val to = router
        mapping = null
        router = null
        val ipv4 = sockets[4]
        val closing = sockets.values.toList()
        sockets.clear()
        closing.forEach { it.queue.close() }
        // The removal has to leave before the IPv4 socket closes, so one last job sends it and closes the rest.
        CoroutineScope(ioDispatcher).launch {
            if (removal != null && to != null && ipv4 != null) {
                withTimeoutOrNull(CLOSE_WAIT_MS) { runCatching { ipv4.socket.send(datagram(to, removal)) } }
            }
            closing.forEach { val _ = runCatching { it.socket.close() } }
            scope.cancel()
            selector.close()
        }
    }

    private companion object {
        const val ASK_TIMEOUT_MS = 1_500L
        const val CLOSE_WAIT_MS = 500L
    }
}

/** What candidate collection found. [portChanges] warns that the router may block direct voice. */
class CandidateResult(val candidates: List<app.voice.protocol.Candidate>, val portChanges: Boolean)

/**
 * Collects the own candidates: the public IPv4 address from the first STUN server that answers,
 * a second STUN answer as a hint only, and the global IPv6 addresses with the IPv6 port. With
 * [localNetwork], it adds the private IPv4 addresses and asks the router for a port mapping.
 */
suspend fun VoiceNetwork.collectCandidates(stunServers: List<String>, localNetwork: Boolean): CandidateResult {
    val answers = mutableListOf<UdpAddress>()
    for (server in stunServers) {
        val answer = stun(server) ?: continue
        answers += answer
        if (answers.size == 2) break
    }
    val ipv6 = if (hasIpv6) globalIpv6Addresses().take(2) else emptyList()
    val local = if (localNetwork && hasIpv4) privateIpv4Addresses().take(2) else emptyList()
    val mapped = local.firstOrNull()?.let { mapPort(UdpAddress(NatPmp.gatewayGuess(it), NatPmp.PORT), client = it) }
    val list = candidateList(answers.firstOrNull(), mapped, ipv6, port(6), local, port(4))
    val changes = answers.size == 2 && answers[0].port != answers[1].port
    return CandidateResult(list, changes)
}

/** True for an address in 2000::/3. */
fun isGlobalIpv6(ip: ByteArray) = ip.size == 16 && (ip[0].toInt() and 0xE0) == 0x20
