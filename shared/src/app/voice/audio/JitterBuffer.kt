package app.voice.audio

/** What the player gets for one 20 ms slot. */
sealed interface Playout {
    data class Packet(val bytes: ByteArray) : Playout {
        override fun equals(other: Any?) = other is Packet && bytes.contentEquals(other.bytes)
        override fun hashCode() = bytes.contentHashCode()
        override fun toString() = "Packet(${bytes.size} bytes)"
    }

    /** A packet is missing: the player conceals one frame. */
    data object Lost : Playout

    /** Nobody talks: the player plays nothing. */
    data object Silent : Playout
}

/**
 * Orders the packets of one speaker and releases one per 20 ms. Timestamps count samples.
 *
 * A talk spurt starts after [delayFrames] packets are in. A packet that is older than the last one
 * played is dropped, also across a talk pause, so stale or doubled sound never plays. The packets of
 * one microphone opening are [frameSamples] apart. A packet off that step starts a new spurt.
 */
class JitterBuffer(
    private val frameSamples: Int = 960,
    private val startFrames: Int = 3,
    private val minFrames: Int = 2,
    private val maxFrames: Int = 10,
) {
    // At most maxFrames entries, sorted by timestamp.
    private val packets = ArrayList<Pair<Long, ByteArray>>()
    private var playing = false
    private var ended = false
    private var next = 0L
    private var played: Long? = null
    private var spurtUnderruns = 0
    private var emptyPops = 0

    // The first timestamp of the sender's new talk spurt, until the player reaches it.
    private var spurtStart: Long? = null

    var delayFrames: Int = startFrames
        private set

    var lostCount: Int = 0
        private set

    /** The packets that went into the buffer. A doubled or stale packet does not count. */
    var receivedCount: Int = 0
        private set

    fun push(timestamp: Long, packet: ByteArray) {
        val last = played
        if (last != null && timestamp < last) {
            // Far in the past means the sender started again or its clock wrapped.
            if (last - timestamp < RESTART_FRAMES * frameSamples) return
            reset()
        }
        if (packets.any { it.first == timestamp }) return
        if (!playing) dropOlderThan(timestamp - maxFrames.toLong() * frameSamples)
        val at = packets.indexOfFirst { it.first > timestamp }
        packets.add(if (at < 0) packets.size else at, timestamp to packet)
        receivedCount++
        // Never hold more than the largest delay: the oldest packet goes.
        while (packets.size > maxFrames) {
            val oldest = packets.removeAt(0).first
            if (playing && oldest >= next) skipTo(oldest + frameSamples)
        }
    }

    fun talkEnded() {
        if (playing || packets.isNotEmpty()) ended = true
    }

    /**
     * The sender talks again, from [timestamp]. It sent nothing between its talk end and [timestamp],
     * so those frames are not lost, and the earlier talk end no longer ends the spurt.
     */
    fun talkStarted(timestamp: Long) {
        ended = false
        spurtStart = timestamp
    }

    fun pop(): Playout {
        if (!playing) {
            if (packets.isEmpty() || (packets.size < delayFrames && !ended)) return Playout.Silent
            playing = true
            spurtUnderruns = 0
            emptyPops = 0
            next = packets.first().first
        }
        // A gap longer than the largest delay is a new spurt whose talk end got lost. A packet off
        // the step of this spurt comes from a new opening of the sender's microphone. Both jump to it.
        val first = packets.firstOrNull()?.first
        if (first != null && (first - next > maxFrames.toLong() * frameSamples || (first - next) % frameSamples != 0L)) {
            skipTo(first)
            ended = false
        }
        val start = spurtStart
        if (start != null) {
            // Nothing older than the new talk start waits, so the player jumps the pause without a loss.
            if (first != null && next < start && first >= start) skipTo(start)
            if (next >= start) spurtStart = null
        }
        val at = packets.indexOfFirst { it.first == next }
        if (at >= 0) {
            val packet = packets.removeAt(at).second
            skipTo(next + frameSamples)
            emptyPops = 0
            return Playout.Packet(packet)
        }
        if (packets.isNotEmpty()) {
            lostCount++
            skipTo(next + frameSamples)
            return Playout.Lost
        }
        return underrun()
    }

    fun reset() {
        packets.clear()
        playing = false
        ended = false
        next = 0L
        played = null
        spurtUnderruns = 0
        emptyPops = 0
        spurtStart = null
        delayFrames = startFrames
        lostCount = 0
    }

    // The next packet is late. It still plays when it comes, so the delay grows by itself.
    private fun underrun(): Playout {
        if (ended || ++emptyPops > maxFrames) {
            endSpurt()
            return Playout.Silent
        }
        if (++spurtUnderruns % UNDERRUNS_PER_STEP == 0) delayFrames = minOf(delayFrames + 1, maxFrames)
        return Playout.Lost
    }

    private fun endSpurt() {
        if (spurtUnderruns == 0) delayFrames = maxOf(delayFrames - 1, minFrames)
        playing = false
        ended = false
        emptyPops = 0
    }

    private fun skipTo(timestamp: Long) {
        next = timestamp
        played = timestamp
    }

    private fun dropOlderThan(timestamp: Long) {
        while (packets.isNotEmpty() && packets.first().first < timestamp) packets.removeAt(0)
    }

    private companion object {
        const val UNDERRUNS_PER_STEP = 3
        const val RESTART_FRAMES = 500
    }
}
