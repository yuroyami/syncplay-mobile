package app.voice

import app.voice.protocol.SealedDescriptor
import app.voice.protocol.RelayKind
import app.voice.crypto.VoiceCrypto
import app.voice.crypto.VoiceKeyPair
import app.voice.engine.AudioFailure
import app.voice.engine.SoundCounts
import app.voice.engine.SoundOut
import app.voice.engine.VoiceSoundCore
import app.voice.net.LinkState
import app.voice.net.PeerLink
import app.voice.net.ProbeBudget
import app.voice.net.SendLevel
import app.voice.net.SendRate
import app.voice.net.UdpAddress
import app.voice.protocol.Body
import app.voice.protocol.Candidate
import app.voice.protocol.Descriptor
import app.voice.protocol.KeyContext
import app.voice.protocol.KeySchedule
import app.voice.protocol.PacketHeader
import app.voice.protocol.StateEvent
import app.voice.protocol.VoiceEntry
import app.voice.protocol.VoiceMode
import app.voice.signal.EntryStatus
import app.voice.signal.SignallingOutput
import app.voice.signal.VoiceProblem
import app.voice.signal.VoiceSignalling
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** The UDP side that the controller needs. The app uses `VoiceNetwork`; tests use a fake. */
interface VoiceTransport {
    /** Every datagram that is not a STUN answer, on a network thread. */
    var onDatagram: ((UdpAddress, ByteArray, Int) -> Unit)?
    suspend fun open()

    /** The own candidates and whether the router changes ports (a warning only). */
    suspend fun candidates(): Pair<List<Candidate>, Boolean>
    fun send(to: UdpAddress, bytes: ByteArray)
    fun close()
}

/** What voice needs from the room: chat lines that are never queued, and a new user list. */
interface VoiceRoom {
    /** Sends [text]. The writer runs [stillValid] right before the write and drops the line when it returns false. */
    fun sendControlLine(text: String, stillValid: () -> Boolean)
    fun requestList()
}

/** Why voice does not work, for the voice key. Null means it works or is off. */
enum class VoiceUnavailable {
    ChatOff,
    HostTooOld,
    ControlLineLost,
    Full,
    NetworkBlocked,
    NumbersUsedUp,

    /** A member without voice holds back a needed control line. [VoiceController.waitingFor] names the members. */
    MembersWithoutVoice,
}

/** One voice link, for the voice details. [lostPercent] is what the member last reported about the own sound. */
data class MemberDetails(val name: String, val link: LinkState, val path: String?, val roundTripMs: Long, val lostPercent: Int?)

/** What the voice details show: the own addresses, the sending level and each link. */
data class VoiceDetails(val addresses: List<String>, val sending: SendLevel, val members: List<MemberDetails>)

/** One member of the room with voice, for the user list and the member menu. */
data class MemberVoice(
    val link: LinkState,
    val talking: Boolean,
    val muted: Boolean,
    val volume: Int,
)

/**
 * Voice in one room. It owns the signalling, the links and the sound, and it follows the room:
 * each server connection gets a new key pair ([newConnection]), each `List` reply and chat line
 * goes through it, and a room switch ends the session.
 *
 * Call the public functions on the main thread. Datagrams and captured sound arrive on other
 * threads and pass through [linkLock].
 */
class VoiceController(
    private val scope: CoroutineScope,
    private val crypto: VoiceCrypto,
    private val room: VoiceRoom,
    private val newTransport: () -> VoiceTransport,
    newSound: (SoundOut, (VoiceMode) -> Unit) -> VoiceSoundCore,
    private val clock: () -> Long,
    /** One line for the app log at each change of the mode, a link or the send level, and a count line every 10 seconds. */
    private val log: (String) -> Unit = {},
) {
    private val modeNow = MutableStateFlow(VoiceMode.Off)
    private val hearNobodyNow = MutableStateFlow(false)
    val mode: StateFlow<VoiceMode> = modeNow

    private val unavailableNow = MutableStateFlow<VoiceUnavailable?>(null)
    val unavailable: StateFlow<VoiceUnavailable?> = unavailableNow

    private val waitingForNow = MutableStateFlow<List<String>>(emptyList())

    /** The members without voice behind [VoiceUnavailable.MembersWithoutVoice]. Empty otherwise. */
    val waitingFor: StateFlow<List<String>> = waitingForNow

    private val membersNow = MutableStateFlow<Map<String, MemberVoice>>(emptyMap())
    val members: StateFlow<Map<String, MemberVoice>> = membersNow

    /** The router changed the port between two STUN servers, so direct voice may fail. */
    private val portWarningNow = MutableStateFlow(false)
    val portWarning: StateFlow<Boolean> = portWarningNow

    private val failuresNow = MutableSharedFlow<AudioFailure>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private var lastCounts: SoundCounts? = null

    /** The microphone or the sound output did not start. The room shows a warning for each. */
    val audioFailures: SharedFlow<AudioFailure> = failuresNow

    private val sound: VoiceSoundCore = newSound(object : SoundOut {
        // A member whose own link is too weak for sound gets none, and the others still get it.
        override fun sendSound(timestamp: Long, opus: ByteArray, length: Int) {
            val body = Body.Sound(timestamp, opus.copyOf(length))
            synchronized(linkLock) { links.values.forEach { if (rates[it.peer]?.level != SendLevel.Paused) it.send(body) } }
        }

        override fun sendState(event: StateEvent, timestamp: Long) {
            val body = Body.State(modeNow.value, event, timestamp, 0, 0)
            synchronized(linkLock) { links.values.forEach { it.send(body) } }
        }
    }) { dropped ->
        log("mode ${modeNow.value} -> $dropped, the microphone does not work")
        modeNow.value = dropped
        hearNobodyNow.value = false
    }.also { core ->
        core.onAudioFailure = { failuresNow.tryEmit(it) }
    }

    val talkers get() = sound.talkers

    private var keys: VoiceKeyPair? = null
    private var ownName = ""
    private var signalling: VoiceSignalling? = null
    private var chatOn = true
    private var chatLimit = 150

    /** Guards [signalling]. Never taken while [linkLock] is held: signalling calls make links. */
    private val signalLock = SynchronizedObject()
    private val linkLock = SynchronizedObject()

    /** Groups: sealed descriptors that this client carries, by newcomer: the author and the blob. */
    private val carried = mutableMapOf<String, MutableList<Pair<String, Body.Relay>>>()
    private val links = mutableMapOf<String, PeerLink>()
    private val contexts = mutableMapOf<String, KeyContext>()
    private val rates = mutableMapOf<String, SendRate>()
    private val budget = ProbeBudget(clock = clock)
    private val muted = mutableMapOf<String, Boolean>()
    private val volumes = mutableMapOf<String, Int>()
    private val lastLoss = mutableMapOf<String, Int>()

    private var transport: VoiceTransport? = null
    private var candidates: List<Candidate> = emptyList()
    private var starting: Job? = null
    private var ticker: Job? = null

    // ---- The server connection and the room ----

    /** A new server connection: a new key pair. Returns the voice entry for `Hello`. */
    fun newConnection(): String {
        endVoice()
        val pair = crypto.newKeyPair()
        keys = pair
        signalling = null
        return VoiceEntry(pair.publicKey).encode()
    }

    /**
     * The server's answer to `Hello`: its own user name, whether chat is on, the chat limit, and
     * whether the server relays voice apart from the chat.
     */
    fun onLoggedIn(userName: String, chat: Boolean, maxChatLength: Int, relay: Boolean = false) {
        val pair = keys ?: return
        ownName = userName
        chatOn = chat
        chatLimit = maxChatLength
        synchronized(signalLock) {
            signalling = VoiceSignalling(userName, VoiceEntry(pair.publicKey).encode(), signallingOutput, clock, MAX_VOICE_USERS).also {
                it.chatLimit = maxChatLength
                it.relay = relay
            }
        }
        // The connection change turned the sound off. The chosen mode comes back with the new session.
        if (modeNow.value != VoiceMode.Off) {
            sound.setMode(modeNow.value)
            // The sound core forgot it with the sound, and the panel still shows the Hear slider at 0.
            sound.hearNobody = hearNobodyNow.value
            startVoice()
        }
        refreshUnavailable()
    }

    /** True while a server session holds the voice signalling, for tests. */
    internal val hasSession: Boolean get() = signalling != null

    fun onList(rows: Map<String, String?>) {
        synchronized(signalLock) { signalling?.onList(rows) } ?: return
        refreshUnavailable()
        publishMembers()
    }

    /** A join or a leave between two `List` replies: each member of the room and its voice entry. */
    fun onMembers(rows: Map<String, String?>) {
        synchronized(signalLock) { signalling?.onMembers(rows) } ?: return
        refreshUnavailable()
    }

    /** True when [text] is a control line, which the chat hides. */
    fun onChat(sender: String, text: String): Boolean {
        val hidden = synchronized(signalLock) { signalling?.onChat(sender, text) }
            ?: return app.voice.protocol.ControlLine.parse(text) != null
        if (hidden) refreshUnavailable()
        return hidden
    }

    fun onRoomSwitch() {
        synchronized(signalLock) { signalling?.onRoomSwitch() }
        closeLinks()
    }

    /** The connection to the server ended. The key pair ends with it. */
    fun onDisconnected() {
        endVoice()
        signalling = null
        keys = null
    }

    // ---- The user ----

    fun setMode(next: VoiceMode) {
        val before = modeNow.value
        if (before != next) log("mode $before -> $next")
        modeNow.value = next
        sound.setMode(next)
        if (next != VoiceMode.Speak) hearNobodyNow.value = false
        when {
            before == VoiceMode.Off && next != VoiceMode.Off -> startVoice()
            before != VoiceMode.Off && next == VoiceMode.Off -> endVoice()
        }
        refreshUnavailable()
    }

    fun setTalkHeld(down: Boolean) = sound.setTalkHeld(down)

    /** A window without focus gets no key release, so hold to talk ends when the window loses focus. */
    fun windowFocusChanged(focused: Boolean) {
        if (!focused) sound.setTalkHeld(false)
    }

    fun setRoute(route: OutputRoute) = sound.setRoute(route)
    fun setForcedStyle(style: SpeakStyle?) = sound.setForcedStyle(style)
    val style get() = sound.style

    /** A snapshot for the voice details. */
    fun details(): VoiceDetails {
        val members = synchronized(linkLock) {
            links.values.map { MemberDetails(it.peer, it.state, it.path?.toString(), it.roundTripMs, lastLoss[it.peer]) }
        }
        return VoiceDetails(candidates.map { UdpAddress(it.address, it.port).toString() }, sound.sendLevel, members.sortedBy { it.name })
    }

    // ---- Settings ----

    fun setVoiceVolume(percent: Int) { sound.voiceVolume = percent }

    /** The level of the own microphone, in percent. */
    fun setMicGain(percent: Int) { sound.micGain = percent }

    /**
     * True while the user speaks but hears nobody: the Hear slider of the voice panel is at 0 in
     * speak mode. Any mode other than speak turns it off.
     */
    val hearNobody: StateFlow<Boolean> = hearNobodyNow

    fun setHearNobody(value: Boolean) {
        val next = value && modeNow.value == VoiceMode.Speak
        sound.hearNobody = next
        hearNobodyNow.value = next
    }

    /** The volume of all voices now, in percent. */
    val voiceVolume: Int get() = sound.voiceVolume
    fun setSensitivity(db: Int) { sound.gateOpenDb = db.toFloat() }
    fun setLowerMovie(on: Boolean) { sound.lowerMovieWhileOthersTalk = on }

    /** The platform's echo canceller and noise suppressor. An open microphone opens again with it. */
    fun setNoiseSuppression(on: Boolean) {
        sound.micSource = if (on) app.voice.audio.MicSource.Voice else app.voice.audio.MicSource.Raw
    }

    var lowerMovieWhileOthersTalk: Boolean
        get() = sound.lowerMovieWhileOthersTalk
        set(value) {
            sound.lowerMovieWhileOthersTalk = value
        }

    fun setMuted(member: String, value: Boolean) {
        muted[member] = value
        sound.setPeerMuted(member, value)
        publishMembers()
    }

    fun setVolume(member: String, percent: Int) {
        volumes[member] = percent
        sound.setPeerVolume(member, percent)
        publishMembers()
    }

    fun close() {
        endVoice()
        sound.close()
    }

    // ---- Inside ----

    private val signallingOutput = object : SignallingOutput {
        // Runs under signalLock. A line waits in the send queue, so the writer checks that its session is still the live one.
        override fun sendControlLine(text: String) {
            val s = signalling ?: return
            val epoch = s.epoch
            room.sendControlLine(text) { synchronized(signalLock) { signalling === s && s.epoch == epoch } }
        }
        override fun requestList() = room.requestList()
        override fun peerDescriptor(name: String, entry: VoiceEntry, descriptor: Descriptor) = onPeer(name, entry, descriptor)
        override fun peerGone(name: String) = dropPeer(name)
        override fun sealFor(newcomer: String, entry: VoiceEntry, session: Int) = sealFor(newcomer, entry.publicKey, session)
    }

    private fun startVoice() {
        val s = signalling ?: return
        if (!chatOn || starting != null || s.isVoiceOn) return
        starting = scope.launch {
            val t = transport ?: newTransport().also { transport = it }
            t.onDatagram = ::onDatagram
            t.open()
            var (found, portChanges) = t.candidates()
            // No address at all: voice tries again while it stays on, so a network that comes back works.
            while (found.isEmpty() && modeNow.value != VoiceMode.Off) {
                log("no own address found, next try in $CANDIDATE_RETRY_MS ms")
                unavailableNow.value = VoiceUnavailable.NetworkBlocked
                delay(CANDIDATE_RETRY_MS)
                val again = t.candidates()
                found = again.first
                portChanges = again.second
            }
            candidates = found
            portWarningNow.value = portChanges
            starting = null
            log("voice starts with ${found.size} own addresses" + if (portChanges) ", the router changes ports" else "")
            if (modeNow.value == VoiceMode.Off) return@launch
            synchronized(signalLock) { signalling?.voiceOn(found) }
            startTicker()
            refreshUnavailable()
        }
    }

    private fun endVoice() {
        starting?.cancel()
        starting = null
        synchronized(signalLock) { signalling?.voiceOff() }
        synchronized(linkLock) { carried.clear() }
        closeLinks()
        ticker?.cancel()
        ticker = null
        transport?.close()
        transport = null
        sound.setMode(VoiceMode.Off)
        publishMembers()
    }

    private fun closeLinks() {
        val closing = synchronized(linkLock) {
            links.values.toList().also {
                links.clear()
                contexts.clear()
                rates.clear()
            }
        }
        closing.forEach {
            it.close()
            sound.peerGone(it.peer)
        }
        applySendLevel()
        publishMembers()
    }

    private fun startTicker() {
        if (ticker != null) return
        ticker = scope.launch {
            var step = 0
            while (isActive) {
                delay(TICK_MS)
                step++
                synchronized(linkLock) { links.values.forEach { it.tick() } }
                if (step % 5 == 0) {
                    synchronized(signalLock) { signalling?.tick() }
                    forwardCarried()
                    refreshUnavailable()
                }
                if (step % 20 == 0) {
                    sound.expireTalkers()
                    publishMembers()
                }
                if (step % 40 == 0) sendLossReports()
                if (step % COUNT_TICKS == 0) logCounts()
            }
        }
    }

    /** What the microphone, the sound output and each link did since the last line. A frame is 20 ms. */
    private fun logCounts() {
        if (modeNow.value == VoiceMode.Off) return
        val now = sound.counts()
        val before = lastCounts
        lastCounts = now
        val members = synchronized(linkLock) {
            links.values.joinToString("") { link ->
                val (got, lost) = now.members[link.peer] ?: (0 to 0)
                val (gotBefore, lostBefore) = before?.members?.get(link.peer) ?: (0 to 0)
                " | ${link.peer}: ${link.state}, ${link.roundTripMs} ms, got ${(got - gotBefore).coerceAtLeast(0)}, " +
                    "lost ${(lost - lostBefore).coerceAtLeast(0)}, reports ${lastLoss[link.peer] ?: 0}% lost"
            }
        }
        log(
            "${modeNow.value}, ${sound.style}, send level ${sound.sendLevel}: microphone ${now.mic - (before?.mic ?: 0)} frames, " +
                "sent ${now.sent - (before?.sent ?: 0)}, output ${now.pulled - (before?.pulled ?: 0)}, " +
                "with a voice ${now.audible - (before?.audible ?: 0)}$members",
        )
    }

    private fun sendLossReports() {
        synchronized(linkLock) {
            for ((name, link) in links) {
                val (received, lost) = sound.takeLossReport(name)
                link.send(Body.State(modeNow.value, StateEvent.None, 0, received, lost))
            }
        }
    }

    private fun onPeer(name: String, entry: VoiceEntry, descriptor: Descriptor) {
        val pair = keys ?: return
        val s = signalling ?: return
        val contextKey = "${entry}:${s.session}:${descriptor.session}"
        val addresses = descriptor.candidates.map { UdpAddress(it.address, it.port) }
        synchronized(linkLock) {
            val existing = links[name]
            if (existing != null && contexts[name] === contexts[contextKey]) {
                existing.setCandidates(addresses)
                return
            }
            existing?.close()
            val context = contexts.getOrPut(contextKey) { KeyContext() }
            contexts[name] = context
            val link = KeySchedule.link(crypto, pair.privateKey, pair.publicKey, s.session, entry.publicKey, descriptor.session, context)
                ?: return
            val peer = PeerLink(
                peer = name,
                link = link,
                clock = clock,
                budget = budget,
                send = { to, bytes -> transport?.send(to, bytes) },
                onBody = { body -> onBody(name, body) },
                keepalive = { Body.State(modeNow.value, StateEvent.None, 0, 0, 0) },
                // Runs under the link lock, so the signalling call waits for its own turn.
                onNoPath = { scope.launch { synchronized(signalLock) { signalling?.noPathYet() } } },
            )
            peer.setCandidates(addresses)
            links[name] = peer
            rates[name] = SendRate()
        }
        muted[name]?.let { sound.setPeerMuted(name, it) }
        volumes[name]?.let { sound.setPeerVolume(name, it) }
        applySendLevel()
        publishMembers()
    }

    private fun dropPeer(name: String) {
        val gone = synchronized(linkLock) {
            carried.remove(name)
            lastLoss.remove(name)
            rates.remove(name)
            contexts.remove(name)
            links.remove(name)
        }
        gone?.close()
        sound.peerGone(name)
        applySendLevel()
        publishMembers()
    }

    // A network thread.
    private fun onDatagram(from: UdpAddress, bytes: ByteArray, length: Int) {
        val header = PacketHeader.read(bytes, 0, length) ?: return
        synchronized(linkLock) {
            links.values.firstOrNull { it.receiveLinkId == header.linkId }?.onDatagram(from, bytes, length)
        }
    }

    private fun onBody(name: String, body: Body) {
        when (body) {
            is Body.Sound -> sound.receiveSound(name, body.timestamp, body.opus)
            is Body.State -> {
                sound.receiveState(name, body.event, body.timestamp)
                val rate = rates[name]
                if (rate != null && body.event == StateEvent.None) {
                    rate.report(body.received, body.lost)
                    val total = body.received + body.lost
                    if (total > 0) lastLoss[name] = body.lost * 100 / total
                    applySendLevel()
                }
                if (body.event == StateEvent.Goodbye) {
                    scope.launch {
                        synchronized(signalLock) { signalling?.memberLeftVoice(name) }
                        dropPeer(name)
                    }
                }
            }
            is Body.Relay -> {
                // Called under the link lock. The signalling part runs on its own turn.
                scope.launch { onRelay(name, body) }
            }
            else -> Unit
        }
    }

    /**
     * The worst level of the listeners that still get sound, and never more than the device limit
     * for a group. A paused listener gets no sound, so it lowers nothing. Paused only when all are.
     */
    private fun applySendLevel() {
        val (worst, listeners) = synchronized(linkLock) {
            val active = rates.values.filter { it.level != SendLevel.Paused }
            val worst = when {
                rates.isEmpty() -> SendLevel.Full.ordinal
                active.isEmpty() -> SendLevel.Paused.ordinal
                else -> active.maxOf { it.level.ordinal }
            }
            worst to active.size
        }
        val cap = if (listeners >= REDUCED_FROM_LISTENERS) SendLevel.Reduced.ordinal else 0
        val next = SendLevel.entries[maxOf(worst, cap)]
        val before = sound.sendLevel
        sound.setSendLevel(next)
        if (next != before) log("send level $before -> $next")
    }

    // ---- Groups: sealed descriptors ----

    /** Seals the own descriptor for [newcomer] and asks the first answerer to carry it. */
    private fun sealFor(newcomer: String, newcomerKey: ByteArray, session: Int) {
        val pair = keys ?: return
        val s = signalling ?: return
        val own = s.ownDescriptor ?: return
        val carrier = s.firstAnswerer(newcomer) ?: return
        val blob = SealedDescriptor.seal(crypto, pair.privateKey, pair.publicKey, ownName, newcomerKey, newcomer, session, own) ?: return
        val relay = Body.Relay(RelayKind.ForwardRequest, newcomer, own.session, own.sequence, blob)
        synchronized(linkLock) { links[carrier]?.takeIf { it.state == LinkState.Connected }?.send(relay) }
    }

    private fun onRelay(from: String, body: Body.Relay) {
        when (body.kind) {
            // Author to carrier: keep it until the newcomer is connected.
            RelayKind.ForwardRequest -> {
                synchronized(linkLock) { carried.getOrPut(body.user) { mutableListOf() } += from to body }
                forwardCarried()
            }
            // Carrier to newcomer: the sealed descriptor of the author.
            RelayKind.Forward -> {
                val pair = keys ?: return
                val opened = synchronized(signalLock) {
                    val s = signalling ?: return
                    val author = s.entryOf(body.user) ?: return
                    val d = SealedDescriptor.open(crypto, pair.privateKey, pair.publicKey, ownName, s.session, author.publicKey, body.user, body.blob)
                        ?: return
                    s.onSealed(body.user, d)
                    d
                }
                val reply = Body.Relay(RelayKind.Delivered, body.user, opened.session, opened.sequence, ByteArray(0))
                synchronized(linkLock) { links[from]?.send(reply) }
            }
            // Newcomer to carrier: tell the author.
            RelayKind.Delivered -> {
                val report = Body.Relay(RelayKind.DeliveryReport, from, body.session, body.sequence, ByteArray(0))
                synchronized(linkLock) { links[body.user]?.send(report) }
            }
            // Carrier to author: the newcomer has the own descriptor.
            RelayKind.DeliveryReport -> synchronized(signalLock) { signalling?.delivered(body.user) }
        }
    }

    /** Sends the carried descriptors to each newcomer whose link is up. */
    private fun forwardCarried() {
        synchronized(linkLock) {
            val ready = carried.keys.filter { links[it]?.state == LinkState.Connected }
            for (newcomer in ready) {
                val link = links.getValue(newcomer)
                carried.remove(newcomer)?.forEach { (author, request) ->
                    link.send(Body.Relay(RelayKind.Forward, author, request.session, request.sequence, request.blob))
                }
            }
        }
    }

    private fun refreshUnavailable() {
        val s = signalling
        val waiting = if (modeNow.value == VoiceMode.Off) emptyList() else s?.waitingFor.orEmpty()
        waitingForNow.value = waiting
        unavailableNow.value = when {
            modeNow.value == VoiceMode.Off -> null
            !chatOn -> VoiceUnavailable.ChatOff
            s?.entryStatus == EntryStatus.Dropped -> VoiceUnavailable.HostTooOld
            waiting.isNotEmpty() -> VoiceUnavailable.MembersWithoutVoice
            s?.problem == VoiceProblem.ControlLineLost -> VoiceUnavailable.ControlLineLost
            s?.problem == VoiceProblem.Full -> VoiceUnavailable.Full
            s?.problem == VoiceProblem.NoCandidates -> VoiceUnavailable.NetworkBlocked
            s?.problem == VoiceProblem.NumbersUsedUp -> VoiceUnavailable.NumbersUsedUp
            unavailableNow.value == VoiceUnavailable.NetworkBlocked && candidates.isEmpty() -> VoiceUnavailable.NetworkBlocked
            else -> null
        }
    }

    private fun publishMembers() {
        val talking = sound.talkers.value
        val next = synchronized(linkLock) {
            links.mapValues { (name, link) ->
                MemberVoice(link.state, name in talking, muted[name] == true, volumes[name] ?: 100)
            }
        }
        val before = membersNow.value
        membersNow.value = next
        for ((name, member) in next) {
            val was = before[name]?.link
            if (was != member.link) log("link to $name: ${was ?: "new"} -> ${member.link}")
        }
        for (name in before.keys - next.keys) log("link to $name: closed")
    }

    private companion object {
        /** The largest voice group. */
        const val MAX_VOICE_USERS = 5

        /** From this many listeners on, the device sends at the reduced rate. */
        const val REDUCED_FROM_LISTENERS = 3

        const val TICK_MS = 50L

        /** The count line of the log goes out every 10 seconds. */
        const val COUNT_TICKS = 200

        /** How long voice waits before it looks for its addresses again after it found none. */
        const val CANDIDATE_RETRY_MS = 15_000L
    }
}
