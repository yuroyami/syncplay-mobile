package app.player.kite

import kotlin.math.abs

/**
 * Where a KitePlayer in a web worker is now. The worker reports its position five times a second,
 * so this adds the time since the last report. After a seek it answers with the target until the
 * worker gets there, because a report that was already on its way still holds the old position.
 */
internal class KitePlayhead(private val nowMs: () -> Long) {
    private var positionMs = 0L
    private var reportedAtMs = 0L
    private var rate = 0.0
    private var targetMs: Long? = null
    private var targetSetAtMs = 0L

    /** [rate] is the speed while the picture moves, and 0 while it stands still. */
    fun runsAt(rate: Double) {
        if (rate == this.rate) return
        positionMs = moved()
        reportedAtMs = nowMs()
        this.rate = rate
    }

    fun reported(positionMs: Long) {
        val target = targetMs
        if (target != null && abs(positionMs - target) > NEAR_MS && nowMs() - targetSetAtMs < SEEK_WAIT_MS) return
        targetMs = null
        this.positionMs = positionMs
        reportedAtMs = nowMs()
    }

    fun seeksTo(targetMs: Long) {
        this.targetMs = targetMs
        targetSetAtMs = nowMs()
    }

    /** A new file starts at 0. */
    fun reset() {
        targetMs = null
        positionMs = 0L
        reportedAtMs = nowMs()
    }

    fun current(): Long = targetMs ?: moved()

    private fun moved(): Long = positionMs + ((nowMs() - reportedAtMs).coerceIn(0, MAX_AHEAD_MS) * rate).toLong()

    private companion object {
        /** A report this close to the target means that the seek arrived. */
        const val NEAR_MS = 1_500L

        /** After this long, a seek that never arrived no longer hides the reports. */
        const val SEEK_WAIT_MS = 5_000L

        /** A worker that stopped reporting has stalled, so the playhead does not run on alone. */
        const val MAX_AHEAD_MS = 1_000L
    }
}
