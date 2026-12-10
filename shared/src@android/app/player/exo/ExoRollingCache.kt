package app.player.exo

import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.PriorityTaskManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.extractor.SeekMap
import app.utils.loggy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private const val WINDOW_MS = 300_000L
private const val METADATA_BYTES = 2L * 1024L * 1024L

/** The time span to keep in the cache: five minutes around the playhead, moved inside the file at its ends. */
internal data class CacheTimeWindow(val startMs: Long, val endMs: Long)

internal fun cacheTimeWindow(positionMs: Long, durationMs: Long): CacheTimeWindow {
    val size = min(WINDOW_MS, durationMs.coerceAtLeast(0))
    val start = (positionMs - size / 2).coerceIn(0, (durationMs - size).coerceAtLeast(0))
    return CacheTimeWindow(start, start + size)
}

/** How long the fill waits after its [failures]th failure in a row, or null when it stops for this file. */
internal fun fillRetryDelayMs(failures: Int): Long? = when (failures) {
    1 -> 10_000L
    2 -> 30_000L
    3 -> 60_000L
    else -> null
}

/** The container's seek index, copied on the extractor thread, so the fill only reads these arrays. */
@OptIn(UnstableApi::class)
internal class RollingCacheIndex private constructor(
    private val durationMs: Long,
    private val stepMs: Long,
    private val before: LongArray,
    private val after: LongArray,
) {
    /** The byte position of the seek point at or before [positionMs]. */
    fun position(positionMs: Long): Long =
        before[(positionMs.coerceAtLeast(0) / stepMs).coerceAtMost(before.lastIndex.toLong()).toInt()]

    /** The bytes of the time window around [positionMs], cut to [maxBytes] around the playhead. */
    fun range(positionMs: Long, contentLength: Long, maxBytes: Long): CacheRange? {
        if (contentLength <= 0 || maxBytes <= 0) return null
        val time = cacheTimeWindow(positionMs, durationMs)
        val first = (time.startMs / stepMs).toInt().coerceAtMost(before.lastIndex)
        // Take the next seek point too, so that the samples of the last key frame are in the window.
        val last = ((time.endMs + stepMs - 1) / stepMs + 1).coerceAtMost(after.lastIndex.toLong()).toInt()
        var start = if (time.startMs == 0L) 0L else before[first].coerceAtMost(contentLength)
        var end = if (time.endMs >= durationMs) contentLength else after[last].coerceAtMost(contentLength)
        if (end <= start) return null
        if (end - start > maxBytes) {
            val center = position(positionMs).coerceIn(start, end)
            start = (center - maxBytes / 2).coerceIn(start, end - maxBytes)
            end = start + maxBytes
        }
        return CacheRange(start, end - start)
    }

    companion object {
        /** The index of [seekMap], or null for a stream without a usable seek index. */
        fun from(seekMap: SeekMap): RollingCacheIndex? {
            if (!seekMap.isSeekable || seekMap.durationUs <= 0) return null
            val durationMs = max(1, seekMap.durationUs / 1000)
            val stepMs = max(5_000, (durationMs + 9_999) / 10_000)
            val count = ((durationMs + stepMs - 1) / stepMs).toInt() + 1
            val before = LongArray(count)
            val after = LongArray(count)
            for (i in 0 until count) {
                val points = seekMap.getSeekPoints(min(i * stepMs, durationMs) * 1000)
                before[i] = points.first.position
                after[i] = max(points.first.position, points.second.position)
                if (before[i] < 0 || (i > 0 && before[i] < before[i - 1])) return null
            }
            return RollingCacheIndex(durationMs, stepMs, before, after)
        }
    }
}

private fun overlaps(start: Long, length: Long, other: CacheRange): Boolean =
    start < other.start + other.length && other.start < start + length

/** Whether a cached span stays: it overlaps the window, or it is in the first or last 2 MiB (the container metadata). */
internal fun keepCacheSpan(start: Long, length: Long, window: CacheRange, contentLength: Long): Boolean =
    overlaps(start, length, window) || start < METADATA_BYTES ||
        start + length > (contentLength - METADATA_BYTES).coerceAtLeast(0)

/** The requests that fill the window and the metadata, the one at the playhead first. */
internal fun rollingCacheRanges(window: CacheRange, playhead: Long, contentLength: Long): List<CacheRange> {
    val regions = listOf(
        CacheRange(0, min(METADATA_BYTES, contentLength)),
        window,
        CacheRange((contentLength - METADATA_BYTES).coerceAtLeast(0), min(METADATA_BYTES, contentLength)),
    ).sortedBy { it.start }
    val merged = mutableListOf<CacheRange>()
    for (region in regions) {
        val previous = merged.lastOrNull()
        if (previous != null && region.start <= previous.start + previous.length) {
            merged[merged.lastIndex] = CacheRange(
                previous.start,
                max(previous.start + previous.length, region.start + region.length) - previous.start,
            )
        } else {
            merged += region
        }
    }
    return merged.flatMap { region ->
        cacheRanges(region.length).map { CacheRange(region.start + it.start, it.length) }
    }.sortedWith(
        compareBy<CacheRange> {
            when {
                playhead >= it.start && playhead < it.start + it.length -> 0
                it.start < METADATA_BYTES || it.start + it.length > contentLength - METADATA_BYTES -> 1
                it.start >= playhead -> 2
                else -> 3
            }
        }.thenBy { abs(it.start - playhead) },
    )
}

/**
 * Keeps about five minutes of one streamed video around the playhead in the disk cache
 * (contributed in #179). It works only with servers that answer byte range requests.
 */
@OptIn(UnstableApi::class)
internal class ExoRollingCache(
    private val cache: SimpleCache,
    private val priority: PriorityTaskManager,
    val uri: Uri,
) {
    /** A server can replace the file behind a link, even with the same length, so each load gets its own key. */
    val cacheKey: String = UUID.randomUUID().toString()
    private val stopped = AtomicBoolean(false)

    @Volatile private var index: RollingCacheIndex? = null

    @Volatile private var batch: ExoBufferAhead? = null

    fun onSeekMap(seekMap: SeekMap) {
        index = RollingCacheIndex.from(seekMap)
    }

    fun cancel() {
        stopped.set(true)
        batch?.cancel()
    }

    /** Fills the window until [cancel], or until [positionMs] gives null. No fill runs while [metered]. */
    suspend fun run(positionMs: suspend () -> Long?, metered: () -> Boolean) = coroutineScope {
        if (stopped.get()) return@coroutineScope
        val key = cacheKey
        cache.keys.filter { it != key }.forEach(cache::removeResource)
        val contentLength = probeRangeMedia(uri) ?: run {
            loggy("Video cache: the server answers no byte range requests, so nothing is cached")
            return@coroutineScope
        }
        if (stopped.get()) return@coroutineScope
        cache.applyContentMetadataMutations(
            key,
            ContentMetadataMutations().also { ContentMetadataMutations.setContentLength(it, contentLength) },
        )
        var filling: Job? = null
        var fillPosition = 0L
        var previousPosition: Long? = null
        val retryAt = AtomicLong(0)
        val failures = AtomicInteger(0)
        try {
            while (isActive && !stopped.get()) {
                val position = positionMs() ?: break
                val currentIndex = index
                val window = currentIndex?.range(position, contentLength, ExoMediaCache.windowLimitBytes())
                val jumped = previousPosition?.let { abs(position - it) > 5_000 } == true
                previousPosition = position
                if (filling != null && (filling.isCompleted || jumped || abs(position - fillPosition) >= 30_000)) {
                    batch?.cancel()
                    filling.cancelAndJoin()
                    filling = null
                    batch = null
                }
                if (window != null) {
                    cache.getCachedSpans(key)
                        .filterNot { keepCacheSpan(it.position, it.length, window, contentLength) }
                        .forEach(cache::removeSpan)
                    if (filling == null && SystemClock.elapsedRealtime() >= retryAt.get() && !metered()) {
                        val ranges = rollingCacheRanges(window, currentIndex.position(position), contentLength)
                            .filterNot { cache.isCached(key, it.start, it.length) }
                        if (ranges.isNotEmpty()) {
                            val writer = ExoBufferAhead(cache, priority, uri, contentLength, key)
                            batch = writer
                            fillPosition = position
                            filling = launch {
                                try {
                                    writer.cache(ranges)
                                    failures.set(0)
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: PriorityTaskManager.PriorityTooLowException) {
                                    // The player is loading. Try again in a moment; this is no failure.
                                    retryAt.set(SystemClock.elapsedRealtime() + 1_000)
                                } catch (error: Exception) {
                                    val wait = fillRetryDelayMs(failures.incrementAndGet())
                                    if (wait == null) {
                                        stopped.set(true)
                                        loggy("Video cache: stopped for this file after ${failures.get()} failures")
                                    } else {
                                        retryAt.set(SystemClock.elapsedRealtime() + wait)
                                        loggy("Video cache: fill failed, next try in ${wait / 1000} s: ${error.message}")
                                    }
                                }
                            }
                        }
                    }
                }
                delay(1_000)
            }
        } finally {
            batch?.cancel()
            filling?.cancel()
        }
    }
}
