package app.voice.net

import kotlin.concurrent.Volatile
import kotlin.random.Random

/** A longer lifetime from a router counts as 24 hours, so the mapping is still renewed (RFC 6887 section 15). */
private const val MAX_LIFETIME_SECONDS = 86_400L

/** Two renewal requests are at least this far apart (RFC 6887 section 11.2.1). */
private const val MIN_REQUEST_GAP_MS = 4_000L

/** Past this many missed renewals the mapping has run out in any case. */
private const val MAX_RENEWAL_TRIES = 30

/** A mapping that a router granted: the public address and port, the lifetime, and the protocol that granted it. */
class Grant(val external: UdpAddress, val lifetimeSeconds: Int, val pcp: Boolean)

/**
 * The UDP mapping of [internalPort] that voice holds on the router. [client] is the own IPv4 address
 * on the router's network. It keeps what each renewal and the removal need: the PCP [nonce] and the
 * current [grant].
 */
class RouterMapping(
    val client: ByteArray,
    val internalPort: Int,
    val nonce: ByteArray = Random.nextBytes(Pcp.NONCE_SIZE),
) {
    @Volatile
    var grant: Grant? = null

    /** A request for the mapping. Once granted, it is the renewal, which asks for the same public address and port. */
    fun request() = MappingRequest(this)

    /** The request that removes the granted mapping, in the protocol that granted it. Null without a grant. */
    fun removal(): ByteArray? = grant?.let {
        if (it.pcp) {
            Pcp.mapRequest(client, nonce, internalPort, suggestedPort = 0, suggestedIp = null, lifetimeSeconds = 0)
        } else {
            NatPmp.removeRequest(internalPort)
        }
    }
}

/** What one answer of the router means for a [MappingRequest]. */
sealed interface MappingResult {
    class Granted(val grant: Grant) : MappingResult

    /** The router refused, or granted nothing that voice can use. */
    data object Refused : MappingResult

    /** The router speaks only NAT-PMP. The next try goes out at once, in NAT-PMP form. */
    data object TryNatPmp : MappingResult
}

/**
 * One request to the router for [mapping]: PCP first, NAT-PMP after the router answers that it
 * speaks only NAT-PMP (RFC 6887 appendix A). It holds no socket. The owner sends each [nextTry],
 * hands every answer of the router to [read], and tries again after a pause.
 */
class MappingRequest(private val mapping: RouterMapping) {
    private var tries = 0
    private var natPmpOnly = false
    private var address: ByteArray? = null
    private var natPmpMapping: NatPmp.Mapping? = null

    /**
     * The datagrams of the next try. A router that stays silent on PCP can be an old NAT-PMP router,
     * so each try after a silent first one carries both forms.
     */
    fun nextTry(): List<ByteArray> {
        val previous = mapping.grant?.external
        val port = previous?.port ?: mapping.internalPort
        val pcp = Pcp.mapRequest(mapping.client, mapping.nonce, mapping.internalPort, port, previous?.ip, NatPmp.LIFETIME_SECONDS)
        val natPmp = listOf(NatPmp.addressRequest(), NatPmp.mapRequest(mapping.internalPort, port, NatPmp.LIFETIME_SECONDS))
        val out = when {
            natPmpOnly -> natPmp
            tries == 0 -> listOf(pcp)
            else -> listOf(pcp) + natPmp
        }
        tries++
        return out
    }

    /** Reads one answer of the router. Null while the request waits for more. */
    fun read(bytes: ByteArray, length: Int): MappingResult? {
        if (!natPmpOnly && NatPmp.isUnsupportedVersion(bytes, length)) {
            natPmpOnly = true
            return MappingResult.TryNatPmp
        }
        when (val answer = Pcp.readMapAnswer(bytes, length, mapping.nonce, mapping.internalPort)) {
            is Pcp.Answer.Granted -> return granted(answer.external, answer.lifetimeSeconds, pcp = true)
            is Pcp.Answer.Refused -> return MappingResult.Refused
            null -> Unit
        }
        NatPmp.readAddress(bytes, length)?.let { address = it }
        NatPmp.readMapping(bytes, length)?.takeIf { it.internalPort == mapping.internalPort }?.let { natPmpMapping = it }
        val ip = address ?: return null
        val found = natPmpMapping ?: return null
        return granted(UdpAddress(ip, found.externalPort), found.lifetimeSeconds.toLong(), pcp = false)
    }

    private fun granted(external: UdpAddress, lifetimeSeconds: Long, pcp: Boolean): MappingResult =
        if (lifetimeSeconds <= 0 || external.port == 0) {
            MappingResult.Refused
        } else {
            MappingResult.Granted(Grant(external, minOf(lifetimeSeconds, MAX_LIFETIME_SECONDS).toInt(), pcp))
        }
}

/**
 * When renewal try [attempt] (0 for the first) goes out, in milliseconds after the grant, or null
 * when the mapping ends first. RFC 6887 section 11.2.1: the first try in 1/2 to 5/8 of the lifetime,
 * then 3/4 to 13/16, then 7/8 to 29/32, and never sooner than 4 seconds after the previous request
 * at [lastRequestMs]. [random] is in 0 until 1 and spreads the requests of many clients.
 */
fun renewalAtMs(lifetimeMs: Long, attempt: Int, random: Double, lastRequestMs: Long): Long? {
    if (attempt >= MAX_RENEWAL_TRIES) return null
    val start = lifetimeMs - (lifetimeMs shr (attempt + 1))
    val width = lifetimeMs shr (attempt + 3)
    val at = maxOf(start + (width * random).toLong(), lastRequestMs + MIN_REQUEST_GAP_MS)
    return at.takeIf { it < lifetimeMs }
}
