package app.voice.signal

import app.voice.protocol.Candidate
import app.voice.protocol.ControlLine
import app.voice.protocol.Descriptor
import app.voice.protocol.VoiceEntry

/** The result of the own-row check. */
enum class EntryStatus {
    /** No `List` reply checked yet, or one more is on its way. */
    Unknown,

    /** The server keeps and relays the voice entry. */
    Ok,

    /** The server drops the voice entry, so voice cannot work on it. */
    Dropped,
}

/** Why voice does not work in this room, for the status text of the voice key. */
enum class VoiceProblem {
    /** The own control line did not come back after 3 tries. */
    ControlLineLost,

    /** Another member answered that voice is full. */
    Full,

    /** Not even one candidate fits the chat limit of the server. */
    NoCandidates,

    /** The session number is used up for this server connection. */
    NumbersUsedUp,
}

/** What the signalling asks of the room and of the link layer. */
interface SignallingOutput {
    /** Sends a chat line through the ordered writer. It is never queued for a reconnect. */
    fun sendControlLine(text: String)

    /** Asks the server for a new user list. */
    fun requestList()

    /** A member of the own voice set has a new descriptor. */
    fun peerDescriptor(name: String, entry: VoiceEntry, descriptor: Descriptor)

    /** A member's descriptor is no longer valid: the member left, reconnected, or the session ended. */
    fun peerGone(name: String)

    /**
     * Groups: seal the own descriptor for [newcomer] and send it through the member who answers
     * first. A seal that arrives in time makes the own chat answer needless.
     */
    fun sealFor(newcomer: String, entry: VoiceEntry, session: Int) {}
}

/**
 * The signalling of one client in one room: the own-row check, the control lines and the rules for
 * answers, winners and room switches. It holds no socket and no timer of its own. The owner calls
 * [tick] about every 250 ms and feeds it every `List` reply and every chat line.
 *
 * On a server without [relay], a member without a voice entry stops every control line. A link
 * that is up stays up. When the last such member leaves, the client sends its descriptor again.
 *
 * [maxVoiceUsers] is 2 for a pair and up to 5 for a group.
 */
class VoiceSignalling(
    val ownName: String,
    val ownEntry: String,
    private val output: SignallingOutput,
    private val clock: () -> Long,
    private val maxVoiceUsers: Int = 2,
) {
    var entryStatus = EntryStatus.Unknown
        private set

    var problem: VoiceProblem? = null
        private set

    /** The chat limit of the server (`maxChatMessageLength`). */
    var chatLimit = 150

    /** The server relays control lines to the voice members only, so a member without voice never sees one. */
    var relay = false

    /** The members without a voice entry that hold back an own control line, in name order. Empty when nothing waits. */
    val waitingFor: List<String> get() = if (blocked && owed && sessionActive) withoutVoice.sorted() else emptyList()

    val isVoiceOn get() = voiceOn
    val session get() = sessionNumber

    /** Changes each time a session starts or ends. A line queued under one value is stale under another. */
    var epoch = 0
        private set

    /** The own descriptor of this session, for a seal. */
    val ownDescriptor get() = current

    private var voiceOn = false
    private var roomConfirmed = true
    private var sessionNumber = 0
    private var sessionActive = false
    private var sequence = 0
    private var requestSent = false
    private var candidates: List<Candidate> = emptyList()
    private var leftOut: List<Candidate> = emptyList()
    private var followUpSent = false
    private var current: Descriptor? = null

    private var ownRowRetried = false
    private var unknownListAsked = false
    private val entries = mutableMapOf<String, VoiceEntry>()
    private val refused = mutableSetOf<String>()
    private val stored = mutableMapOf<String, Descriptor>()
    private val order = mutableListOf<String>()
    private val waitingForList = mutableListOf<Pair<String, String>>()

    /** The other members of the own room without a voice entry. */
    private val withoutVoice = mutableSetOf<String>()

    /** An own control line was held back by [blocked]. The client sends its descriptor once nothing blocks. */
    private var owed = false

    /** Control lines would reach a member that shows them as chat. */
    private val blocked get() = !relay && withoutVoice.isNotEmpty()

    private var inFlight: String? = null
    private var inFlightSentAt = 0L
    private var tries = 0
    private val sentAt = ArrayDeque<Long>()
    private var waiting: Pair<String, Boolean>? = null

    /** Groups: the chat answers that wait for their turn, by newcomer, with the time they are due. */
    private val pendingAnswers = mutableMapOf<String, Long>()

    // ---- Inputs from the room ----

    /** A `List` reply: the members of the own room and the voice entry of each, or null without one. */
    fun onList(rows: Map<String, String?>) {
        checkOwnRow(rows)
        roomConfirmed = roomConfirmed || ownName in rows
        updateMembers(rows - ownName)
        if (waitingForList.isNotEmpty()) {
            val lines = waitingForList.toList()
            waitingForList.clear()
            unknownListAsked = false
            lines.forEach { (sender, text) -> if (sender in entries) onChat(sender, text) }
        }
        if (voiceOn && roomConfirmed && entryStatus == EntryStatus.Ok && !sessionActive) startSession()
        maybeSendRequest()
        catchUp()
    }

    /** A join or a leave between two `List` replies: the members of the own room and their voice entries. */
    fun onMembers(rows: Map<String, String?>) {
        if (!roomConfirmed) return
        updateMembers(rows - ownName)
        maybeSendRequest()
        catchUp()
    }

    /** A chat line of the room. True when it is a control line, which the chat must hide. */
    fun onChat(sender: String, text: String): Boolean {
        val descriptor = ControlLine.parse(text) ?: return false
        if (!voiceOn || !roomConfirmed || !sessionActive) return true
        if (sender == ownName) {
            if (text == inFlight) {
                inFlight = null
                if (problem == VoiceProblem.ControlLineLost) problem = null
            }
            if (ownName !in order) order += ownName
            return true
        }
        val entry = entries[sender]
        if (entry == null) {
            waitingForList += sender to text
            if (!unknownListAsked) {
                unknownListAsked = true
                output.requestList()
            }
            return true
        }
        if (sender !in refused) handle(sender, entry, descriptor)
        return true
    }

    /** The user moved to another room. The session ends now. */
    fun onRoomSwitch() {
        endSession()
        roomConfirmed = false
        entries.clear()
        refused.clear()
        waitingForList.clear()
        unknownListAsked = false
    }

    /** Groups: the sealed descriptor of [author], opened by the controller. It counts as an answer. */
    fun onSealed(author: String, descriptor: Descriptor) {
        if (!voiceOn || !roomConfirmed || !sessionActive || author in refused) return
        val entry = entries[author] ?: return
        handle(author, entry, descriptor.copy(request = false))
    }

    /** [name] turned voice off and said goodbye on its link. Its place in the voice set is free again. */
    fun memberLeftVoice(name: String) = forget(name)

    /** Groups: the own seal reached [newcomer], so the own chat answer is not needed. */
    fun delivered(newcomer: String) {
        pendingAnswers.remove(newcomer)
    }

    /** The voice entry of a member of the room. */
    fun entryOf(name: String): VoiceEntry? = entries[name]

    /** Groups: the member who answers a request of [newcomer] first, or null when it is the own client. */
    fun firstAnswerer(newcomer: String): String? = answerers(newcomer).firstOrNull()?.takeIf { it != ownName }

    // ---- Inputs from the voice controller ----

    fun voiceOn(candidates: List<Candidate>) {
        this.candidates = candidates
        voiceOn = true
        if (!sessionActive && roomConfirmed && entryStatus == EntryStatus.Ok) startSession()
    }

    fun voiceOff() {
        endSession()
        voiceOn = false
        problem = null
    }

    /** The own candidates changed, for example after a network change. */
    fun updateCandidates(candidates: List<Candidate>) {
        this.candidates = candidates
        followUpSent = false
        if (sessionActive && requestSent) sendDescriptor(request = false, candidates)
    }

    /** No path after the first 10 seconds of probes: send the left-out candidates once. */
    fun noPathYet() {
        if (!sessionActive || followUpSent || leftOut.isEmpty()) return
        followUpSent = true
        sendDescriptor(request = false, leftOut + (current?.candidates ?: emptyList()))
    }

    fun tick() {
        val now = clock()
        while (sentAt.isNotEmpty() && sentAt.first() <= now - RATE_WINDOW_MS) sentAt.removeFirst()
        if (blocked) holdBack()
        waiting?.let { (text, own) ->
            if (sentAt.size < RATE_LIMIT) {
                waiting = null
                send(text, own)
            }
        }
        val due = pendingAnswers.filterValues { it <= now }.keys
        if (due.isNotEmpty()) {
            pendingAnswers.keys.removeAll(due)
            answer()
        }
        val line = inFlight ?: return
        if (now - inFlightSentAt < ECHO_WAIT_MS) return
        if (blocked) {
            // The retry waits: the descriptor goes again once nothing blocks.
            inFlight = null
            owed = true
            return
        }
        if (tries >= MAX_TRIES) {
            inFlight = null
            problem = VoiceProblem.ControlLineLost
            return
        }
        tries++
        inFlightSentAt = now
        queue(line, own = true, retry = true)
    }

    // ---- Rules ----

    private fun checkOwnRow(rows: Map<String, String?>) {
        if (!rows.containsKey(ownName)) {
            retryOrDrop()
            return
        }
        when (rows[ownName]) {
            ownEntry -> {
                entryStatus = EntryStatus.Ok
                ownRowRetried = false
            }
            null -> entryStatus = EntryStatus.Dropped
            else -> retryOrDrop()
        }
    }

    private fun retryOrDrop() {
        if (entryStatus == EntryStatus.Ok) return
        if (ownRowRetried) {
            entryStatus = EntryStatus.Dropped
        } else {
            ownRowRetried = true
            output.requestList()
        }
    }

    private fun updateMembers(rows: Map<String, String?>) {
        withoutVoice.clear()
        rows.filterValues { it == null }.keys.forEach { withoutVoice += it }
        val decoded = rows.mapNotNull { (name, text) -> text?.let(VoiceEntry::decode)?.let { name to it } }.toMap()
        for (name in entries.keys + stored.keys) {
            val now = decoded[name]
            if (now == null || now != entries[name]) forget(name)
        }
        entries.clear()
        entries.putAll(decoded)
        refused.clear()
        decoded.entries.groupBy { it.value }.values.filter { it.size > 1 }.forEach { same -> same.forEach { refused += it.key } }
    }

    private fun forget(name: String) {
        order.remove(name)
        pendingAnswers.remove(name)
        if (stored.remove(name) != null) output.peerGone(name)
    }

    private fun startSession() {
        if (sessionNumber >= MAX_NUMBER) {
            problem = VoiceProblem.NumbersUsedUp
            return
        }
        sessionNumber++
        sessionActive = true
        epoch++
        sequence = 0
        requestSent = false
        followUpSent = false
        current = null
        maybeSendRequest()
    }

    private fun endSession() {
        sessionActive = false
        epoch++
        stored.keys.toList().forEach { output.peerGone(it) }
        stored.clear()
        order.clear()
        inFlight = null
        waiting = null
        current = null
        pendingAnswers.clear()
        owed = false
    }

    /** While blocked, a line that waits for the rate limit is dropped. It is owed if it was the own descriptor. */
    private fun holdBack() {
        if (waiting?.second == true) owed = true
        waiting = null
    }

    /**
     * After a member change: hold back while blocked, else send the own descriptor once if a line
     * was held back. It goes as a request with the next sequence number, so the missing links form
     * from both sides and a request that was held back gets its answer.
     */
    private fun catchUp() {
        if (blocked) {
            holdBack()
            return
        }
        // With no other voice member, nobody waits for the own descriptor. A newcomer asks for it.
        if (entries.keys.none { it !in refused }) owed = false
        if (!owed || !sessionActive) return
        owed = false
        sendDescriptor(request = true, if (followUpSent) current?.candidates ?: candidates else candidates)
    }

    private fun maybeSendRequest() {
        if (!sessionActive || requestSent || entries.keys.none { it !in refused }) return
        requestSent = true
        sendDescriptor(request = true, candidates)
    }

    private fun sendDescriptor(request: Boolean, list: List<Candidate>) {
        if (sequence >= MAX_NUMBER) {
            endSession()
            startSession()
            return
        }
        val fit = ControlLine.fit(Descriptor(request, false, sessionNumber, sequence + 1, list), chatLimit)
        if (fit.sent.candidates.isEmpty() && list.isNotEmpty()) {
            problem = VoiceProblem.NoCandidates
            return
        }
        sequence++
        if (!followUpSent) leftOut = fit.leftOut
        current = fit.sent
        tries = 1
        queue(ControlLine.encode(fit.sent), own = true)
    }

    private fun handle(sender: String, entry: VoiceEntry, descriptor: Descriptor) {
        if (sender !in order) order += sender
        if (descriptor.full && !descriptor.request) {
            // The line names nobody. It is for the own client only while no member answered it yet.
            if (stored.isEmpty()) problem = VoiceProblem.Full
            return
        }
        val previous = stored[sender]
        val newer = previous == null || descriptor.session > previous.session ||
            (descriptor.session == previous.session && descriptor.sequence > previous.sequence)
        val inSet = inSet(sender) && inSet(ownName)
        if (newer && inSet) {
            stored[sender] = descriptor
            output.peerDescriptor(sender, entry, descriptor)
        }
        if (!descriptor.request) return
        when {
            inSet -> {
                // The members answer in name order. The first answers now, each next one 5 seconds
                // later, and only while its sealed descriptor has not arrived.
                val rank = answerers(sender).indexOf(ownName)
                if (rank <= 0) {
                    answer()
                } else {
                    output.sealFor(sender, entry, descriptor.session)
                    pendingAnswers[sender] = clock() + rank * GROUP_STEP_MS
                }
            }
            inSet(ownName) && voiceSet().minOrNull() == ownName -> {
                val full = Descriptor(request = false, full = true, session = sessionNumber, sequence = maxOf(sequence, 1), candidates = emptyList())
                queue(ControlLine.encode(full), own = false)
            }
        }
    }

    /** Answers a request with the current descriptor, unless that descriptor is on its way through the chat. */
    private fun answer() {
        val descriptor = current ?: return
        if (inFlight != null) return
        tries = 1
        queue(ControlLine.encode(descriptor.copy(request = false)), own = true)
    }

    /** The members of the voice set who answer a request of [newcomer], in name order. */
    private fun answerers(newcomer: String) = voiceSet().filter { it != newcomer }.sorted()

    /** The members that form the voice set, in the order of their first control line. The own client is last until its echo. */
    private fun voiceSet(): List<String> {
        val all = if (ownName in order) order else order + ownName
        return all.take(maxVoiceUsers)
    }

    private fun inSet(name: String) = name in voiceSet()

    private fun queue(text: String, own: Boolean, retry: Boolean = false) {
        if (blocked) {
            // Nothing is kept as text. Only the own descriptor is owed, never a full answer.
            if (own) {
                owed = true
                inFlight = null
            }
            return
        }
        val now = clock()
        while (sentAt.isNotEmpty() && sentAt.first() <= now - RATE_WINDOW_MS) sentAt.removeFirst()
        if (sentAt.size < RATE_LIMIT && waiting == null) {
            send(text, own)
        } else {
            waiting = text to own
            if (own && !retry) inFlight = null
        }
    }

    private fun send(text: String, own: Boolean) {
        val now = clock()
        sentAt.addLast(now)
        if (own) {
            inFlight = text
            inFlightSentAt = now
        }
        output.sendControlLine(text)
    }

    private companion object {
        const val MAX_NUMBER = 0xFFFF
        const val ECHO_WAIT_MS = 3_000L
        const val MAX_TRIES = 3
        const val RATE_LIMIT = 6
        const val RATE_WINDOW_MS = 60_000L
        const val GROUP_STEP_MS = 5_000L
    }
}
