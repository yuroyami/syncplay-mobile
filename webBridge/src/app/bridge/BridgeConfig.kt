package app.bridge

/** A Syncplay server that the bridge may dial. With [tls], the bridge refuses an unencrypted link to it. */
data class Target(val host: String, val port: Int, val tls: Boolean = true)

/**
 * What the operator allows. The bridge dials only [targets] and serves only pages of [origins], so
 * it is no open proxy. The other values cap what one visitor, and all of them together, can use.
 */
data class BridgeConfig(
    val targets: List<Target>,
    /** The addresses of the web app, as a browser sends them, for example `https://watch.example.com`. */
    val origins: Set<String>,
    val bind: String = "127.0.0.1",
    val port: Int = 8080,
    /** True only behind a reverse proxy that sets X-Forwarded-For. Anyone else could write that header. */
    val trustProxy: Boolean = false,
    val maxConnections: Int = 500,
    val maxPerAddress: Int = 8,
    /** The least time between two dials to one server host. Null takes the default of [dialGap]. */
    val dialGapMillis: Long? = null,
    /** The longest wait for a turn to dial. The web app gives up on a dial after 12 seconds. */
    val maxDialWaitMillis: Long = 7_000,
) {
    /** The allowed server that [address] (`host:port`) names, or null. */
    fun target(address: String?): Target? {
        val (host, port) = parseAddress(address ?: return null) ?: return null
        return targets.firstOrNull { it.port == port && it.host.equals(host, ignoreCase = true) }
    }

    /**
     * The least time between two dials to [target]. The official server drops connections of one
     * address that arrive less than 3 seconds apart, and all visitors share the bridge's address.
     * The Syncplay server program itself has no such limit, so another server needs no gap.
     */
    fun dialGap(target: Target): Long = dialGapMillis ?: if (target.host.equals(OFFICIAL_HOST, ignoreCase = true)) 3_100 else 0

    companion object {
        private const val OFFICIAL_HOST = "syncplay.pl"

        /** The public servers of the Syncplay project. All of them take TLS. */
        val OFFICIAL_SERVERS = (8995..8999).map { Target(OFFICIAL_HOST, it) }
    }
}

/** Splits `host:port`. An IPv6 address stands in square brackets. Null when it is neither. */
internal fun parseAddress(address: String): Pair<String, Int>? {
    val host = address.substringBeforeLast(':', "").removeSurrounding("[", "]")
    val port = address.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65_535 }
    return if (host.isEmpty() || port == null) null else host to port
}

internal const val USAGE = """
Synkplay web bridge: carries the Syncplay protocol from a browser to a Syncplay server.

  --origin <url>           The address of the web app that may use the bridge: your own, or the
                           public one. Required. Repeat it for more than one.
  --server <host:port>     A Syncplay server that visitors may join, over TLS. Repeat it for more
                           than one. Without --server and --plain-server: the official servers.
  --plain-server <host:port>
                           The same without encryption. Only for a server on this machine or on a
                           network that you trust.
  --bind <address>         The address to listen on (127.0.0.1).
  --port <port>            The port to listen on (8080).
  --trust-proxy            Read the visitor's address from X-Forwarded-For. Use it only behind a
                           reverse proxy.
  --max-connections <n>    All visitors together (500).
  --max-per-address <n>    One visitor address (8).
  --dial-gap <ms>          The least time between two dials to one server (3100 for syncplay.pl,
                           none for another server).
"""

/** Reads the command line. Throws [IllegalArgumentException] with a sentence for the operator. */
internal fun parseArguments(args: List<String>): BridgeConfig {
    val targets = ArrayList<Target>()
    val origins = LinkedHashSet<String>()
    var config = BridgeConfig(emptyList(), emptySet())
    val rest = args.iterator()
    while (rest.hasNext()) {
        val name = rest.next()
        fun value(): String = if (rest.hasNext()) rest.next() else throw IllegalArgumentException("$name needs a value.")
        fun number(): Int = value().toIntOrNull()?.takeIf { it > 0 } ?: throw IllegalArgumentException("$name needs a number above 0.")
        fun target(tls: Boolean): Target {
            val (host, port) = parseAddress(value()) ?: throw IllegalArgumentException("$name needs host:port.")
            return Target(host, port, tls)
        }
        when (name) {
            "--origin" -> origins += value().trimEnd('/').lowercase()
            "--server" -> targets += target(tls = true)
            "--plain-server" -> targets += target(tls = false)
            "--bind" -> config = config.copy(bind = value())
            "--port" -> config = config.copy(port = number())
            "--trust-proxy" -> config = config.copy(trustProxy = true)
            "--max-connections" -> config = config.copy(maxConnections = number())
            "--max-per-address" -> config = config.copy(maxPerAddress = number())
            "--dial-gap" -> config = config.copy(dialGapMillis = number().toLong())
            else -> throw IllegalArgumentException("Unknown option: $name")
        }
    }
    require(origins.isNotEmpty()) { "Name the address of the web app with --origin." }
    return config.copy(targets = targets.ifEmpty { BridgeConfig.OFFICIAL_SERVERS }, origins = origins)
}
