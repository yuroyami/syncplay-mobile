package app.voice.protocol

import app.voice.crypto.Hkdf
import app.voice.crypto.VoiceCrypto

/**
 * The replay window of one receive direction: the highest counter seen and a mark for each of the
 * 63 counters below it. A counter 64 or more below the highest is refused. Call [accept] only
 * after the packet passed authentication.
 */
class ReplayWindow {
    private var highest = -1L
    private var marks = 0L

    fun mayAccept(counter: Long): Boolean {
        if (counter < 0) return false
        if (counter > highest) return true
        val distance = highest - counter
        return distance < WINDOW && (marks ushr distance.toInt()) and 1L == 0L
    }

    fun accept(counter: Long) {
        if (counter > highest) {
            val shift = counter - highest
            marks = if (shift >= WINDOW) 0L else marks shl shift.toInt()
            marks = marks or 1L
            highest = counter
        } else {
            marks = marks or (1L shl (highest - counter).toInt())
        }
    }

    private companion object {
        const val WINDOW = 64L
    }
}

/**
 * The send counter and the replay window of one key context: both public keys and both session
 * numbers. A link that is lost and found again inside the same context goes on with both.
 */
class KeyContext {
    internal var nextCounter = 0L
    internal val window = ReplayWindow()
}

/**
 * One direction pair of keys between this client and a peer. [seal] gives a whole packet: the
 * clear header, then the encrypted body and its tag.
 */
class Link internal constructor(
    private val crypto: VoiceCrypto,
    val isSideA: Boolean,
    val sendKey: ByteArray,
    val receiveKey: ByteArray,
    val sendLinkId: Int,
    val receiveLinkId: Int,
    private val context: KeyContext,
) {
    fun seal(body: Body): ByteArray {
        val counter = context.nextCounter++
        check(counter >= 0) { "the send counter is used up" }
        val header = ByteArray(PacketHeader.SIZE)
        PacketHeader(body.type, sendLinkId, counter).write(header, 0)
        return header + crypto.seal(sendKey, nonce(counter), header, body.toBytes())
    }

    /** The body of a packet of [length] bytes, or null when it is not for this link, a replay, or fails authentication. */
    fun open(packet: ByteArray, length: Int): Body? {
        val header = PacketHeader.read(packet, 0, length) ?: return null
        if (header.linkId != receiveLinkId || !context.window.mayAccept(header.counter)) return null
        val aad = packet.copyOfRange(0, PacketHeader.SIZE)
        val plain = crypto.open(receiveKey, nonce(header.counter), aad, packet.copyOfRange(PacketHeader.SIZE, length)) ?: return null
        val body = Body.read(header.type, plain, 0, plain.size) ?: return null
        context.window.accept(header.counter)
        return body
    }

    internal companion object {
        /** Four zero bytes, then the counter in 8 bytes. */
        fun nonce(counter: Long) = ByteArray(12).also { BigEndian.put(it, 4, counter, 8) }
    }
}

/** How both sides turn their keys and session numbers into link keys. */
object KeySchedule {
    /** The HKDF salt of every voice key. */
    val SALT = "synkplay voice 1".encodeToByteArray()
    private val LINK_LABEL = "link".encodeToByteArray()
    internal val SEAL_LABEL = "seal".encodeToByteArray()

    /** True when [a] sorts before [b] as an unsigned byte string. */
    fun sortsFirst(a: ByteArray, b: ByteArray): Boolean {
        for (i in a.indices) {
            val x = a[i].toInt() and 0xFF
            val y = b[i].toInt() and 0xFF
            if (x != y) return x < y
        }
        return false
    }

    /** The X25519 secret, or null for equal keys, a refused key or an all-zero secret. */
    internal fun secret(crypto: VoiceCrypto, ownPrivate: ByteArray, ownPublic: ByteArray, peerPublic: ByteArray): ByteArray? {
        if (ownPublic.contentEquals(peerPublic)) return null
        val secret = runCatching { crypto.agree(ownPrivate, peerPublic) }.getOrNull() ?: return null
        return secret.takeIf { s -> s.size == KEY_BYTES && s.any { it.toInt() != 0 } }
    }

    /**
     * The link to a peer, or null when the keys are refused. The HKDF info is "link", the version,
     * the public key of side A, the public key of side B, the session of side A and the session of
     * side B. The 72 output bytes are the key from A to B, the key from B to A, the link id from A
     * to B and the link id from B to A.
     */
    fun link(
        crypto: VoiceCrypto,
        ownPrivate: ByteArray,
        ownPublic: ByteArray,
        ownSession: Int,
        peerPublic: ByteArray,
        peerSession: Int,
        context: KeyContext = KeyContext(),
    ): Link? {
        val secret = secret(crypto, ownPrivate, ownPublic, peerPublic) ?: return null
        val isSideA = sortsFirst(ownPublic, peerPublic)
        val info = linkInfo(
            aPublic = if (isSideA) ownPublic else peerPublic,
            bPublic = if (isSideA) peerPublic else ownPublic,
            aSession = if (isSideA) ownSession else peerSession,
            bSession = if (isSideA) peerSession else ownSession,
        )
        val okm = Hkdf.derive(crypto, SALT, secret, info, 72)
        val aToB = okm.copyOfRange(0, 32)
        val bToA = okm.copyOfRange(32, 64)
        val idAToB = BigEndian.get(okm, 64, 4).toInt()
        val idBToA = BigEndian.get(okm, 68, 4).toInt()
        return if (isSideA) {
            Link(crypto, true, aToB, bToA, idAToB, idBToA, context)
        } else {
            Link(crypto, false, bToA, aToB, idBToA, idAToB, context)
        }
    }

    fun linkInfo(aPublic: ByteArray, bPublic: ByteArray, aSession: Int, bSession: Int): ByteArray =
        ByteWriter(4 + 1 + 64 + 4).apply {
            bytes(LINK_LABEL)
            byte(VOICE_VERSION)
            bytes(aPublic)
            bytes(bPublic)
            number(aSession.toLong(), 2)
            number(bSession.toLong(), 2)
        }.toByteArray()
}

/**
 * A descriptor that a member seals for one newcomer, so that another member can carry it without
 * reading or changing it. The blob is the version, the author's session and sequence (the
 * associated data), then the sealed names and candidates.
 */
object SealedDescriptor {
    private const val PREFIX = 5

    /** The seal key: HKDF info "seal", the version, the author's key, the newcomer's key and the newcomer's session. */
    private fun key(crypto: VoiceCrypto, secret: ByteArray, authorPublic: ByteArray, newcomerPublic: ByteArray, newcomerSession: Int): ByteArray {
        val info = ByteWriter(4 + 1 + 64 + 2).apply {
            bytes(KeySchedule.SEAL_LABEL)
            byte(VOICE_VERSION)
            bytes(authorPublic)
            bytes(newcomerPublic)
            number(newcomerSession.toLong(), 2)
        }.toByteArray()
        return Hkdf.derive(crypto, KeySchedule.SALT, secret, info, 32)
    }

    private fun nonce(session: Int, sequence: Int) = Link.nonce((session.toLong() shl 16) or sequence.toLong())

    private fun plain(author: String, newcomer: String, candidates: List<Candidate>): ByteArray {
        val a = author.encodeToByteArray()
        val n = newcomer.encodeToByteArray()
        require(a.size <= 255 && n.size <= 255) { "a user name has at most 255 bytes" }
        return ByteWriter().apply {
            byte(a.size); bytes(a)
            byte(n.size); bytes(n)
            candidates.forEach { it.write(this) }
        }.toByteArray()
    }

    fun seal(
        crypto: VoiceCrypto,
        authorPrivate: ByteArray,
        authorPublic: ByteArray,
        authorName: String,
        newcomerPublic: ByteArray,
        newcomerName: String,
        newcomerSession: Int,
        descriptor: Descriptor,
    ): ByteArray? {
        val secret = KeySchedule.secret(crypto, authorPrivate, authorPublic, newcomerPublic) ?: return null
        val prefix = ByteWriter(PREFIX).apply {
            byte(VOICE_VERSION)
            number(descriptor.session.toLong(), 2)
            number(descriptor.sequence.toLong(), 2)
        }.toByteArray()
        val k = key(crypto, secret, authorPublic, newcomerPublic, newcomerSession)
        return prefix + crypto.seal(k, nonce(descriptor.session, descriptor.sequence), prefix, plain(authorName, newcomerName, descriptor.candidates))
    }

    /** The author's descriptor, or null when the blob is not for this newcomer, not from this author, or broken. */
    fun open(
        crypto: VoiceCrypto,
        newcomerPrivate: ByteArray,
        newcomerPublic: ByteArray,
        newcomerName: String,
        newcomerSession: Int,
        authorPublic: ByteArray,
        authorName: String,
        blob: ByteArray,
    ): Descriptor? {
        if (blob.size < PREFIX + 16 || blob[0].toInt() != VOICE_VERSION) return null
        val session = BigEndian.get(blob, 1, 2).toInt()
        val sequence = BigEndian.get(blob, 3, 2).toInt()
        val secret = KeySchedule.secret(crypto, newcomerPrivate, newcomerPublic, authorPublic) ?: return null
        val k = key(crypto, secret, authorPublic, newcomerPublic, newcomerSession)
        val prefix = blob.copyOfRange(0, PREFIX)
        val plain = crypto.open(k, nonce(session, sequence), prefix, blob.copyOfRange(PREFIX, blob.size)) ?: return null
        val r = ByteReader(plain, 0, plain.size)
        val author = r.bytes(r.number(1)?.toInt() ?: return null)?.decodeToString() ?: return null
        val newcomer = r.bytes(r.number(1)?.toInt() ?: return null)?.decodeToString() ?: return null
        if (author != authorName || newcomer != newcomerName) return null
        val candidates = Descriptor.read(byteArrayOf(VOICE_VERSION.toByte(), 0, 0, 0, 0, 0) + r.rest())?.candidates ?: return null
        return Descriptor(request = false, session = session, sequence = sequence, candidates = candidates)
    }
}
