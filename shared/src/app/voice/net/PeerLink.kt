package app.voice.net

import app.voice.protocol.Body
import app.voice.protocol.Link
import app.voice.protocol.StateEvent

/** The state of the link to one member, for the user list. */
enum class LinkState { Connecting, Connected, CannotConnect, Closed }

/** All probes of the device together stay under [perSecond] packets a second. */
class ProbeBudget(private val perSecond: Int = 20, private val clock: () -> Long) {
    private val sent = ArrayDeque<Long>()

    fun take(): Boolean {
        val now = clock()
        while (sent.isNotEmpty() && sent.first() <= now - 1_000) sent.removeFirst()
        if (sent.size >= perSecond) return false
        sent.addLast(now)
        return true
    }
}

/**
 * The link to one member: probing its candidates, the chosen path, keepalives and loss of the
 * link. It holds no socket. [send] puts a datagram on the socket of the right family, and the
 * owner passes each datagram that might belong to this link to [onDatagram]. The owner calls
 * [tick] about every 50 ms.
 */
class PeerLink(
    val peer: String,
    private val link: Link,
    private val clock: () -> Long,
    private val budget: ProbeBudget,
    private val send: (UdpAddress, ByteArray) -> Unit,
    private val onBody: (Body) -> Unit,
    private val keepalive: () -> Body.State,
    private val onNoPath: () -> Unit,
) {
    val isSideA get() = link.isSideA

    /** The link id that the member's packets carry. */
    val receiveLinkId get() = link.receiveLinkId

    var state = LinkState.Connecting
        private set

    var path: UdpAddress? = null
        private set

    /** The last round trip time of a probe, in milliseconds, or -1. */
    var roundTripMs = -1L
        private set

    private var candidates: List<UdpAddress> = emptyList()
    private var startedAt = clock()
    private val nextProbe = mutableMapOf<UdpAddress, Long>()
    private val probes = mutableMapOf<Long, Pair<UdpAddress, Long>>()
    private var nextProbeId = 1L
    private var lastHeard = 0L
    private var lastSent = 0L
    private var noPathTold = false
    private var chosenAt = 0L

    // Addresses that the member's packets came from and that are not the path: probed, never trusted unprobed.
    private val learned = mutableMapOf<UdpAddress, Long>()

    /** The candidates of the member's newest descriptor. Probing starts again for the new ones. */
    fun setCandidates(list: List<UdpAddress>) {
        candidates = list
        nextProbe.keys.retainAll(list.toSet())
        list.forEach { if (it !in nextProbe) nextProbe[it] = clock() }
        if (path == null) restart()
    }

    private fun restart() {
        startedAt = clock()
        noPathTold = false
        candidates.forEach { nextProbe[it] = startedAt }
        if (state != LinkState.Closed) state = LinkState.Connecting
    }

    fun tick() {
        if (state == LinkState.Closed) return
        val now = clock()
        val current = path
        if (current != null) {
            if (now - lastHeard >= LOST_MS) {
                path = null
                roundTripMs = -1
                restart()
            } else if (now - lastSent >= KEEPALIVE_MS) {
                seal(current, keepalive())
            }
        }
        if (path == null) probe(now)
    }

    private fun probe(now: Long) {
        val fast = now - startedAt < FAST_MS
        if (!fast && state == LinkState.Connecting) {
            state = LinkState.CannotConnect
            if (!noPathTold) {
                noPathTold = true
                onNoPath()
            }
        }
        for (address in candidates) {
            val due = nextProbe[address] ?: continue
            if (now < due || !budget.take()) continue
            val id = nextProbeId++
            probes[id] = address to now
            if (probes.size > MAX_OPEN_PROBES) probes.remove(probes.keys.first())
            seal(address, Body.Probe(id, nominate = false))
            nextProbe[address] = now + if (fast) FAST_INTERVAL_MS else SLOW_INTERVAL_MS
        }
    }

    private fun seal(to: UdpAddress, body: Body) {
        lastSent = clock()
        send(to, link.seal(body))
    }

    /** Sends [body] on the chosen path. False when there is no path. */
    fun send(body: Body): Boolean {
        val to = path ?: return false
        seal(to, body)
        return true
    }

    /** True when the datagram belonged to this link and passed authentication. */
    fun onDatagram(from: UdpAddress, bytes: ByteArray, length: Int): Boolean {
        if (state == LinkState.Closed) return false
        val body = link.open(bytes, length) ?: return false
        val now = clock()
        lastHeard = now
        when (body) {
            is Body.Probe -> {
                seal(from, Body.ProbeReply(body.probeId))
                if (body.nominate && !isSideA) {
                    choose(from)
                } else if (!body.nominate && isSideA && path != null && now - chosenAt >= SETTLED_MS) {
                    // The member probes a settled link only after it lost its path. Side A looks for a new one.
                    learn(from, now)
                }
            }
            is Body.ProbeReply -> {
                val (address, sentAt) = probes.remove(body.probeId) ?: return true
                roundTripMs = now - sentAt
                if (isSideA && (path == null || address in learned)) {
                    choose(address)
                    seal(address, Body.Probe(nextProbeId++, nominate = true))
                }
            }
            else -> {
                // Side B also takes the path of real traffic, in case the nomination was lost.
                if (path == null && !isSideA) choose(from)
                // Traffic from another address than the path: the member moved to a new address.
                // Side A probes it and names it as the path. Side B probes, so side A learns of it.
                if (path != null && from != path) learn(from, now)
                if (body is Body.State && body.event == StateEvent.Goodbye) {
                    onBody(body)
                    close(sayGoodbye = false)
                    return true
                }
                onBody(body)
            }
        }
        return true
    }

    private fun choose(address: UdpAddress) {
        path = address
        state = LinkState.Connected
        chosenAt = clock()
        learned.clear()
    }

    /** Probes [address], at most once in [FAST_INTERVAL_MS]. Side A takes it as the path when the reply comes. */
    private fun learn(address: UdpAddress, now: Long) {
        val last = learned[address]
        if (last != null && now - last < FAST_INTERVAL_MS) return
        if (!budget.take()) return
        // The oldest address goes, so a new address is never locked out.
        if (last == null && learned.size >= MAX_LEARNED) learned.remove(learned.minBy { it.value }.key)
        learned[address] = now
        val id = nextProbeId++
        probes[id] = address to now
        if (probes.size > MAX_OPEN_PROBES) probes.remove(probes.keys.first())
        seal(address, Body.Probe(id, nominate = false))
    }

    /** Closes the link. A goodbye goes out on the path first, so the member stops at once. */
    fun close(sayGoodbye: Boolean = true) {
        if (state == LinkState.Closed) return
        val current = path
        if (sayGoodbye && current != null) {
            val goodbye = keepalive().copy(event = StateEvent.Goodbye)
            seal(current, goodbye)
        }
        state = LinkState.Closed
        path = null
    }

    private companion object {
        const val FAST_MS = 10_000L
        const val FAST_INTERVAL_MS = 200L
        const val SLOW_INTERVAL_MS = 15_000L
        const val KEEPALIVE_MS = 15_000L
        const val LOST_MS = 45_000L
        const val MAX_OPEN_PROBES = 256

        /** A path this old is settled: the first probes of the member have all arrived. */
        const val SETTLED_MS = 2_000L
        const val MAX_LEARNED = 4
    }
}
