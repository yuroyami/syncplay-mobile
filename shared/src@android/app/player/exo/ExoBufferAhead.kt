package app.player.exo

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PriorityTaskManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.min

private const val RANGE_CHUNK_BYTES = 8L * 1024L * 1024L
private val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)")

private data class ResponseRange(val start: Long, val end: Long, val total: Long)

private fun parseContentRange(header: String?): ResponseRange? {
    val parts = CONTENT_RANGE.matchEntire(header ?: return null)?.groupValues ?: return null
    val start = parts[1].toLongOrNull() ?: return null
    val end = parts[2].toLongOrNull() ?: return null
    val total = parts[3].toLongOrNull() ?: return null
    return ResponseRange(start, end, total).takeIf { start <= end && end < total }
}

/** A byte range of the video file. */
internal data class CacheRange(val start: Long, val length: Long)

/** Splits [length] bytes into requests of at most [chunkSize] bytes. */
internal fun cacheRanges(length: Long, chunkSize: Long = RANGE_CHUNK_BYTES): List<CacheRange> {
    require(length >= 0 && chunkSize > 0)
    val ranges = mutableListOf<CacheRange>()
    var start = 0L
    while (start < length) {
        val size = min(chunkSize, length - start)
        ranges += CacheRange(start, size)
        start += size
    }
    return ranges
}

/** The file length from the answer to a one-byte probe, which must be exactly `bytes 0-0/<length>`. */
internal fun contentRangeTotal(header: String?): Long? {
    val range = parseContentRange(header) ?: return null
    return range.total.takeIf { range.start == 0L && range.end == 0L }
}

internal fun matchesContentRange(header: String?, start: Long, length: Long): Boolean {
    if (start < 0 || length <= 0 || start > Long.MAX_VALUE - length) return false
    val range = parseContentRange(header) ?: return false
    return range.start == start && range.end == start + length - 1
}

/** [headers] with one Range header for [length] bytes from [start], in place of any earlier Range. */
internal fun rangeRequestHeaders(headers: Map<String, String>, start: Long, length: Long): Map<String, String> {
    require(start >= 0 && length > 0 && start <= Long.MAX_VALUE - length)
    return headers.filterKeys { !it.equals("Range", ignoreCase = true) } +
        ("Range" to "bytes=$start-${start + length - 1}")
}

/** The length of a video file on a server that answers byte range requests. */
internal fun rangeMediaLength(code: Int, contentRange: String?): Long? =
    if (code == 206) contentRangeTotal(contentRange) else null

/**
 * Downloads byte ranges of one video into the cache, under the key of one load
 * (contributed in #179). Each read waits while the player itself loads, through [priority].
 */
@OptIn(UnstableApi::class)
internal class ExoBufferAhead(
    private val cache: SimpleCache,
    private val priority: PriorityTaskManager,
    private val uri: Uri,
    private val contentLength: Long,
    private val cacheKey: String,
) {
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    /**
     * Downloads [ranges] in order. A range that the player's own loading interrupts throws
     * PriorityTooLowException, and the caller tries again later.
     */
    suspend fun cache(ranges: List<CacheRange>) {
        val http = DefaultHttpDataSource.Factory()
        val factory = ExoMediaCache.fillDataSourceFactory(cache, priority)
            .setUpstreamDataSourceFactory(DataSource.Factory {
                ValidatingRangeDataSource(http.createDataSource(), contentLength)
            })
        for (range in ranges) {
            coroutineContext.ensureActive()
            if (cancelled.get()) return
            val spec = DataSpec.Builder().setUri(uri).setKey(cacheKey)
                .setPosition(range.start).setLength(range.length)
                .setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
            read(factory.createDataSourceForDownloading(), spec)
        }
    }

    private suspend fun read(source: DataSource, spec: DataSpec) {
        val buffer = ByteArray(64 * 1024)
        try {
            source.open(spec)
            while (true) {
                coroutineContext.ensureActive()
                if (cancelled.get()) return
                val count = source.read(buffer, 0, buffer.size)
                if (count == C.RESULT_END_OF_INPUT) return
            }
        } finally {
            source.close()
        }
    }
}

/**
 * Accepts only a 206 answer for exactly the requested bytes of a file of [contentLength] bytes.
 * A server that ignores the Range header would otherwise send the whole file from the start.
 */
@OptIn(UnstableApi::class)
internal class ValidatingRangeDataSource(
    private val source: HttpDataSource,
    private val contentLength: Long,
) : DataSource by source {
    override fun open(dataSpec: DataSpec): Long {
        // A nonzero DataSpec.position makes DefaultHttpDataSource skip the start of a 200 answer
        // inside open(). Send Range by hand, so the headers arrive before any body is read.
        val headers = rangeRequestHeaders(dataSpec.httpRequestHeaders, dataSpec.position, dataSpec.length)
        val length = source.open(
            dataSpec.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).setHttpRequestHeaders(headers).build(),
        )
        val header = source.responseHeaders["Content-Range"]?.firstOrNull()
        if (source.responseCode != 206 ||
            !matchesContentRange(header, dataSpec.position, dataSpec.length) ||
            parseContentRange(header)?.total != contentLength
        ) {
            source.close()
            throw IOException("The server did not send the requested byte range")
        }
        return length
    }
}

/** The length of the file at [uri], or null when its server does not answer byte range requests. */
@OptIn(UnstableApi::class)
internal fun probeRangeMedia(uri: Uri): Long? {
    val source = DefaultHttpDataSource.Factory()
        .setConnectTimeoutMs(5_000)
        .setReadTimeoutMs(5_000)
        .createDataSource()
    return try {
        source.open(DataSpec.Builder().setUri(uri).setLength(1).build())
        rangeMediaLength(source.responseCode, source.responseHeaders["Content-Range"]?.firstOrNull())
    } catch (_: IOException) {
        null
    } finally {
        val _ = runCatching { source.close() }
    }
}
