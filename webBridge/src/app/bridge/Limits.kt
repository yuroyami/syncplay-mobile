package app.bridge

import io.netty.util.NetUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Counts the open connections, all together and per visitor address. */
internal class ConnectionLimits(private val maxTotal: Int, private val maxPerAddress: Int) {
    private val perAddress = HashMap<String, Int>()
    private var total = 0

    /** Takes a place for [address], or returns false when none is free. */
    @Synchronized
    fun enter(address: String): Boolean {
        val held = perAddress[address] ?: 0
        if (total >= maxTotal || held >= maxPerAddress) return false
        perAddress[address] = held + 1
        total++
        return true
    }

    @Synchronized
    fun leave(address: String) {
        val held = perAddress[address] ?: return
        if (held == 1) perAddress.remove(address) else perAddress[address] = held - 1
        total--
    }

    @Synchronized
    fun open(): Int = total
}

/** Spreads the dials to one server host over time, see [BridgeConfig.dialGapMillis]. */
internal class DialGate(private val gapMillis: Long, private val maxWaitMillis: Long, private val now: () -> Long) {
    private val nextFree = HashMap<String, Long>()

    /** Books the next turn for [host] and returns the wait until it, or null when the queue is full. */
    @Synchronized
    fun reserve(host: String): Long? {
        val time = now()
        val turn = maxOf(time, nextFree[host] ?: time)
        if (turn - time > maxWaitMillis) return null
        nextFree[host] = turn + gapMillis
        return turn - time
    }
}

/** How many lines one browser may send: a burst, then a steady rate far above what the app needs. */
internal class LineBudget(private val burst: Double = 100.0, private val perSecond: Double = 20.0, private val now: () -> Long) {
    private var left = burst
    private var last = now()

    fun take(): Boolean {
        val time = now()
        left = minOf(burst, left + (time - last) / 1000.0 * perSecond)
        last = time
        if (left < 1) return false
        left--
        return true
    }
}

/** One key per visitor. An IPv6 visitor owns a whole /64 network, so only that half counts. */
internal fun addressKey(address: String): String {
    val bytes = NetUtil.createByteArrayFromIpAddressString(address) ?: return address
    return if (bytes.size == 16) NetUtil.toAddressString(java.net.InetAddress.getByAddress(bytes.copyOf(8) + ByteArray(8))) else address
}

/** The messages that a browser sends. TLS is missing: the bridge itself asks the server for it. */
private val CLIENT_COMMANDS = setOf("Hello", "Set", "State", "List", "Chat", "Error")

/**
 * Whether [line] is a Syncplay message. A connection starts with Hello, so nothing that speaks
 * another protocol gets past its first line.
 */
internal fun isSyncplayLine(line: String, first: Boolean): Boolean {
    val keys = (runCatching { Json.parseToJsonElement(line) }.getOrNull() as? JsonObject)?.keys ?: return false
    return if (first) keys == setOf("Hello") else keys.isNotEmpty() && CLIENT_COMMANDS.containsAll(keys)
}
