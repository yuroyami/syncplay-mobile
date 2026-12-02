package app.voice.net

import app.voice.protocol.Candidate
import app.voice.protocol.CandidateOrigin

/** True for an address in 10.0.0.0/8, 172.16.0.0/12 or 192.168.0.0/16. */
fun isPrivateIpv4(ip: ByteArray): Boolean {
    if (ip.size != 4) return false
    val a = ip[0].toInt() and 0xFF
    val b = ip[1].toInt() and 0xFF
    return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
}

/** True for an address in 100.64.0.0/10, the shared space of a carrier NAT. */
fun isSharedIpv4(ip: ByteArray): Boolean =
    ip.size == 4 && (ip[0].toInt() and 0xFF) == 100 && (ip[1].toInt() and 0xC0) == 64

/**
 * The own candidates in the order that a control line keeps them when it is short of room: a
 * router mapping, the STUN address, global IPv6, then the local network.
 */
fun candidateList(
    publicIpv4: UdpAddress?,
    mapped: UdpAddress?,
    ipv6: List<ByteArray>,
    ipv6Port: Int,
    local: List<ByteArray>,
    ipv4Port: Int,
): List<Candidate> = buildList {
    mapped?.let { add(Candidate(CandidateOrigin.Mapped, it.ip, it.port)) }
    publicIpv4?.takeIf { it != mapped }?.let { add(Candidate(CandidateOrigin.Reflexive, it.ip, it.port)) }
    ipv6.forEach { add(Candidate(CandidateOrigin.Host, it, ipv6Port)) }
    local.forEach { add(Candidate(CandidateOrigin.Host, it, ipv4Port)) }
}
