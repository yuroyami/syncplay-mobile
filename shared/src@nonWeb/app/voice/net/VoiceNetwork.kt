package app.voice.net

import app.utils.ioDispatcher
import io.ktor.network.selector.SelectorManager
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import io.ktor.network.sockets.BoundDatagramSocket
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.concurrent.Volatile
import kotlin.random.Random

/** The global IPv6 addresses of the device (2000::/3), 16 bytes each. */
expect fun globalIpv6Addresses(): List<ByteArray>

/**
 * The UDP side of voice in one room: one socket per address family, the STUN lookups on them, and
 * the datagrams for the links. The sockets open after the room join, never before.
 */
class VoiceNetwork {
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val selector = SelectorManager(ioDispatcher)
    private val sockets = mutableMapOf<Int, Socket>()
    private val stunWaits = mutableMapOf<String, CompletableDeferred<UdpAddress>>()
    private val stunLock = SynchronizedObject()

    /** Every datagram that is not a STUN answer. It runs on a network thread. */
    @Volatile
    var onDatagram: ((UdpAddress, ByteArray, Int) -> Unit)? = null

    private inner class Socket(val socket: BoundDatagramSocket) {
        val port = (socket.localAddress as? InetSocketAddress)?.port ?: 0
        val queue = Channel<Pair<UdpAddress, ByteArray>>(capacity = 256, onBufferOverflow = BufferOverflow.DROP_OLDEST)

        fun start() {
            scope.launch {
                for ((to, bytes) in queue) {
                    runCatching { socket.send(Datagram(Buffer().apply { write(bytes) }, InetSocketAddress(to.host(), to.port))) }
                }
            }
            scope.launch {
                while (isActive) {
                    val datagram = try {
                        socket.receive()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        break
                    }
                    val from = datagram.address as? InetSocketAddress ?: continue
                    val ip = from.resolveAddress() ?: continue
                    val bytes = datagram.packet.readByteArray()
                    deliver(UdpAddress(ip, from.port), bytes)
                }
            }
        }
    }

    private fun UdpAddress.host(): String =
        if (isIpv4) ip.joinToString(".") { (it.toInt() and 0xFF).toString() }
        else (0 until 8).joinToString(":") { ((ip[2 * it].toInt() and 0xFF) shl 8 or (ip[2 * it + 1].toInt() and 0xFF)).toString(16) }

    private fun deliver(from: UdpAddress, bytes: ByteArray) {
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
                    runCatching { socket.socket.send(Datagram(Buffer().apply { write(Stun.bindingRequest(transaction)) }, InetSocketAddress(host, port))) }
                    withTimeoutOrNull(timeoutMs / 3) { wait.await() }?.let { return@withTimeoutOrNull it }
                }
                null
            }
        } finally {
            synchronized(stunLock) { stunWaits.remove(key) }
        }
    }

    fun close() {
        onDatagram = null
        sockets.values.forEach { s ->
            s.queue.close()
            runCatching { s.socket.close() }
        }
        sockets.clear()
        scope.cancel()
        selector.close()
    }
}

/** What candidate collection found. [portChanges] warns that the router may block direct voice. */
class CandidateResult(val candidates: List<app.voice.protocol.Candidate>, val portChanges: Boolean)

/**
 * Collects the own candidates: the public IPv4 address from the first STUN server that answers,
 * a second STUN answer as a hint only, and the global IPv6 addresses with the IPv6 port.
 */
suspend fun VoiceNetwork.collectCandidates(stunServers: List<String>): CandidateResult {
    val answers = mutableListOf<UdpAddress>()
    for (server in stunServers) {
        val answer = stun(server) ?: continue
        answers += answer
        if (answers.size == 2) break
    }
    val list = mutableListOf<app.voice.protocol.Candidate>()
    answers.firstOrNull()?.let { list += app.voice.protocol.Candidate(app.voice.protocol.CandidateOrigin.Reflexive, it.ip, it.port) }
    if (hasIpv6) {
        globalIpv6Addresses().take(2).forEach { list += app.voice.protocol.Candidate(app.voice.protocol.CandidateOrigin.Host, it, port(6)) }
    }
    val changes = answers.size == 2 && answers[0].port != answers[1].port
    return CandidateResult(list, changes)
}

/** True for an address in 2000::/3. */
fun isGlobalIpv6(ip: ByteArray) = ip.size == 16 && (ip[0].toInt() and 0xE0) == 0x20
