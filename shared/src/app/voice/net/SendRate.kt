package app.voice.net

/** How much sound a sender sends. */
enum class SendLevel(val bitsPerSecond: Int) {
    Full(32_000),
    Reduced(16_000),

    /** No sound: the connection is too weak. The status shows it. */
    Paused(0),
}

/**
 * The sending limit of one sender. The receiver reports its loss every 2 seconds. Loss over 15
 * percent for 6 seconds drops to [SendLevel.Reduced]. Loss over 40 percent for 10 seconds pauses.
 * 20 seconds of low loss step back up one level.
 *
 * A report with no packets changes nothing, with one exception: a paused sender sends nothing, so
 * its receiver can only report no packets. 20 seconds of such reports step up to try again.
 */
class SendRate {
    var level = SendLevel.Full
        private set

    private var over15 = 0
    private var over40 = 0
    private var low = 0
    private var idle = 0

    fun report(received: Int, lost: Int) {
        val total = received + lost
        if (total <= 0) {
            if (level == SendLevel.Paused && ++idle >= RETRY_AFTER_REPORTS) set(SendLevel.Reduced)
            return
        }
        idle = 0
        val loss = lost.toDouble() / total
        over15 = if (loss > 0.15) over15 + 1 else 0
        over40 = if (loss > 0.40) over40 + 1 else 0
        low = if (loss <= 0.15) low + 1 else 0
        when {
            over40 >= 5 && level != SendLevel.Paused -> set(SendLevel.Paused)
            over15 >= 3 && level == SendLevel.Full -> set(SendLevel.Reduced)
            low >= 10 && level != SendLevel.Full -> set(if (level == SendLevel.Paused) SendLevel.Reduced else SendLevel.Full)
        }
    }

    // A drop keeps the loss counters, so 10 bad seconds still pause after the first drop at 6.
    private fun set(next: SendLevel) {
        val up = next.ordinal < level.ordinal
        level = next
        low = 0
        idle = 0
        if (up) {
            over15 = 0
            over40 = 0
        }
    }

    private companion object {
        const val RETRY_AFTER_REPORTS = 10
    }
}
