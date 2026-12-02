package app.voice

import app.voice.crypto.VoiceCrypto
import app.voice.crypto.VoiceKeyPair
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
    fun sendControlLine(text: String)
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
}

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
) {
    private val modeNow = MutableStateFlow(VoiceMode.Off)
    val mode: StateFlow<VoiceMode> = modeNow

    private val unavailableNow = MutableStateFlow<VoiceUnavailable?>(null)
    val unavailable: StateFlow<VoiceUnavailable?> = unavailableNow

    private val membersNow = MutableStateFlow<Map<String, MemberVoice>>(emptyMap())
    val members: StateFlow<Map<String, MemberVoice>> = membersNow

    /** The router changed the port between two STUN servers, so direct voice may fail. */
    private val portWarningNow = MutableStateFlow(false)
    val portWarning: StateFlow<Boolean> = portWarningNow

    private val sound: VoiceSoundCore = newSound(object : SoundOut {
        override fun sendSound(timestamp: Long, opus: ByteArray, length: Int) {
            val body = Body.Sound(timestamp, opus.copyOf(length))
            synchronized(linkLock) { links.values.forEach { it.send(body) } }
        }

        override fun sendState(event: StateEvent, timestamp: Long) {
            val body = Body.State(modeNow.value, event, timestamp, 0, 0)
            synchronized(linkLock) { links.values.forEach { it.send(body) } }
        }
    }) { dropped -> modeNow.value = dropped }

    val talkers get() = sound.talkers

    private var keys: VoiceKeyPair? = null
    private var ownName = ""
    private var signalling: VoiceSignalling? = null
    private var chatOn = true
    private var chatLimit = 150

    private val linkLock = SynchronizedObject()
    private val links = mutableMapOf<String, PeerLink>()
    private val contexts = mutableMapOf<String, KeyContext>()
    private val rates = mutableMapOf<String, SendRate>()
    private val budget = ProbeBudget(clock = clock)
    private val muted = mutableMapOf<String, Boolean>()
    private val volumes = mutableMapOf<String, Int>()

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

    /** The server's answer to `Hello`: its own user name, whether chat is on, and the chat limit. */
    fun onLoggedIn(userName: String, chat: Boolean, maxChatLength: Int) {
        val pair = keys ?: return
        ownName = userName
        chatOn = chat
        chatLimit = maxChatLength
        signalling = VoiceSignalling(userName, VoiceEntry(pair.publicKey).encode(), signallingOutput, clock).also {
            it.chatLimit = maxChatLength
        }
        if (modeNow.value != VoiceMode.Off) startVoice()
        refreshUnavailable()
    }

    fun onList(rows: Map<String, String?>) {
        val s = signalling ?: return
        s.onList(rows)
        refreshUnavailable()
        publishMembers()
    }

    /** True when [text] is a control line, which the chat hides. */
    fun onChat(sender: String, text: String): Boolean {
        val s = signalling ?: return app.voice.protocol.ControlLine.parse(text) != null
        val hidden = s.onChat(sender, text)
        if (hidden) refreshUnavailable()
        return hidden
    }

    fun onRoomSwitch() {
        signalling?.onRoomSwitch()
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
        modeNow.value = next
        sound.setMode(next)
        when {
            before == VoiceMode.Off && next != VoiceMode.Off -> startVoice()
            before != VoiceMode.Off && next == VoiceMode.Off -> endVoice()
        }
        refreshUnavailable()
    }

    fun setTalkHeld(down: Boolean) = sound.setTalkHeld(down)
    fun setRoute(route: OutputRoute) = sound.setRoute(route)
    fun setForcedStyle(style: SpeakStyle?) = sound.setForcedStyle(style)
    val style get() = sound.style
    fun leaveScreen() = sound.leaveScreen()

    // ---- Settings ----

    fun setVoiceVolume(percent: Int) { sound.voiceVolume = percent }
    fun setSensitivity(db: Int) { sound.gateOpenDb = db.toFloat() }
    fun setLowerMovie(on: Boolean) { sound.lowerMovieWhileOthersTalk = on }

    /** The platform's echo canceller and noise suppressor. Applies the next time the microphone opens. */
    fun setNoiseSuppression(on: Boolean) {
        sound.micSource = if (on) app.voice.lab.MicSource.Voice else app.voice.lab.MicSource.Raw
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
        override fun sendControlLine(text: String) = room.sendControlLine(text)
        override fun requestList() = room.requestList()
        override fun peerDescriptor(name: String, entry: VoiceEntry, descriptor: Descriptor) = onPeer(name, entry, descriptor)
        override fun peerGone(name: String) = dropPeer(name)
    }

    private fun startVoice() {
        val s = signalling ?: return
        if (!chatOn || starting != null || s.isVoiceOn) return
        starting = scope.launch {
            val t = transport ?: newTransport().also { transport = it }
            t.onDatagram = ::onDatagram
            t.open()
            val (found, portChanges) = t.candidates()
            candidates = found
            portWarningNow.value = portChanges
            starting = null
            if (modeNow.value == VoiceMode.Off) return@launch
            if (found.isEmpty()) {
                unavailableNow.value = VoiceUnavailable.NetworkBlocked
                return@launch
            }
            signalling?.voiceOn(found)
            startTicker()
            refreshUnavailable()
        }
    }

    private fun endVoice() {
        starting?.cancel()
        starting = null
        signalling?.voiceOff()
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
                    signalling?.tick()
                    refreshUnavailable()
                }
                if (step % 20 == 0) {
                    sound.expireTalkers()
                    publishMembers()
                }
                if (step % 40 == 0) sendLossReports()
            }
        }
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
                onNoPath = { signalling?.noPathYet() },
            )
            peer.setCandidates(addresses)
            links[name] = peer
            rates[name] = SendRate()
        }
        muted[name]?.let { sound.setPeerMuted(name, it) }
        volumes[name]?.let { sound.setPeerVolume(name, it) }
        publishMembers()
    }

    private fun dropPeer(name: String) {
        val gone = synchronized(linkLock) {
            rates.remove(name)
            contexts.remove(name)
            links.remove(name)
        }
        gone?.close()
        sound.peerGone(name)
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
                sound.receiveState(name, body.event)
                val rate = rates[name]
                if (rate != null && body.event == StateEvent.None) {
                    rate.report(body.received, body.lost)
                    val worst = rates.values.maxOfOrNull { it.level.ordinal }?.let { SendLevel.entries[it] } ?: SendLevel.Full
                    sound.setSendLevel(worst)
                }
                if (body.event == StateEvent.Goodbye) scope.launch { dropPeer(name) }
            }
            else -> Unit
        }
    }

    private fun refreshUnavailable() {
        val s = signalling
        unavailableNow.value = when {
            modeNow.value == VoiceMode.Off -> null
            !chatOn -> VoiceUnavailable.ChatOff
            s?.entryStatus == EntryStatus.Dropped -> VoiceUnavailable.HostTooOld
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
        membersNow.value = synchronized(linkLock) {
            links.mapValues { (name, link) ->
                MemberVoice(link.state, name in talking, muted[name] == true, volumes[name] ?: 100)
            }
        }
    }

    private companion object {
        const val TICK_MS = 50L
    }
}
