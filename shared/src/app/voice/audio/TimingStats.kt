package app.voice.audio

import kotlin.math.ceil

/** Keeps the last [capacity] durations in microseconds and answers percentiles over them. */
class TimingStats(private val capacity: Int = 3000) {

    private val values = LongArray(capacity)
    private var nextSlot = 0

    var count: Int = 0
        private set

    fun record(micros: Long) {
        values[nextSlot] = micros
        nextSlot = (nextSlot + 1) % capacity
        if (count < capacity) count++
    }

    /** The nearest-rank percentile: [p] is between 0 and 1. Zero when nothing was recorded. */
    fun percentile(p: Double): Long {
        if (count == 0) return 0L
        val sorted = values.copyOf(count).also { it.sort() }
        val rank = ceil(p * count - RANK_SLACK).toInt().coerceIn(1, count)
        return sorted[rank - 1]
    }

    fun countOver(micros: Long): Int {
        var over = 0
        for (i in 0 until count) if (values[i] > micros) over++
        return over
    }

    fun reset() {
        nextSlot = 0
        count = 0
    }

    private companion object {
        // 0.99 * 100 is a hair above 99 in floating point, which would round up one rank.
        const val RANK_SLACK = 1e-9
    }
}
