package app.player.exo

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PriorityTaskManager
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.ForwardingExtractorOutput
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.text.SubtitleParser
import app.utils.loggy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

private const val MIB = 1024L * 1024L
private const val MAX_CACHE_BYTES = 2L * 1024L * MIB
private const val MIN_CACHE_BYTES = 256L * MIB

/**
 * The size of the disk cache for streamed video: at most 2 GiB, the system's cache quota for the
 * app, and a quarter of the free space. Null turns the cache off, when that size is below 256 MiB.
 */
internal fun cacheCapBytes(quotaBytes: Long?, usableBytes: Long): Long? {
    val cap = minOf(MAX_CACHE_BYTES, quotaBytes ?: MAX_CACHE_BYTES, usableBytes / 4)
    return cap.takeIf { it >= MIN_CACHE_BYTES }
}

/**
 * The disk cache of ExoPlayer for streamed progressive video (contributed in #179).
 *
 * Playback reads the cache but never writes to it. Only [ExoBufferAhead] writes, and only the
 * window that [ExoRollingCache] picks around the playhead.
 */
@OptIn(UnstableApi::class)
internal object ExoMediaCache {
    const val FRAGMENT_BYTES = MIB
    private var instance: SimpleCache? = null
    private var capBytes: Long? = null
    private var probed = false
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The cache, or null when the device has too little space for it. */
    @Synchronized
    fun cache(context: Context): SimpleCache? {
        instance?.let { return it }
        if (probed) return null
        probed = true
        val app = context.applicationContext
        val dir = File(app.cacheDir, "exo-media")
        val quota = runCatching {
            val storage = app.getSystemService(StorageManager::class.java)
            storage.getCacheQuotaBytes(storage.getUuidForPath(app.cacheDir))
        }.getOrNull()
        val cap = cacheCapBytes(quota, app.cacheDir.usableSpace) ?: run {
            loggy("Video cache: off, too little space")
            return null
        }
        capBytes = cap
        // The first fill removes the bytes of an earlier process (ExoRollingCache.run).
        return SimpleCache(dir, LeastRecentlyUsedCacheEvictor(cap), StandaloneDatabaseProvider(app)).also { instance = it }
    }

    /** The most bytes that one window may hold: the cache size less room for the container metadata. */
    fun windowLimitBytes(): Long = (capBytes ?: 0L) - 16L * MIB

    /** Removes every cached video, off the main thread. */
    fun clearLater(keep: String? = null) {
        val cache = synchronized(this) { instance } ?: return
        io.launch {
            runCatching { cache.keys.filter { it != keep }.forEach(cache::removeResource) }
                .onFailure { loggy("Video cache: clear failed: ${it.message}") }
        }
    }

    fun supports(uri: Uri): Boolean =
        (uri.scheme == "http" || uri.scheme == "https") &&
            Util.inferContentType(uri) == C.CONTENT_TYPE_OTHER

    /** Every HTTP source comes from here. Media3 refuses a redirect from http to https by default (#296). */
    fun httpDataSourceFactory(): DefaultHttpDataSource.Factory =
        DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)

    fun cacheDataSourceFactory(cache: SimpleCache): CacheDataSource.Factory =
        CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(httpDataSourceFactory())
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache).setFragmentSize(FRAGMENT_BYTES))

    /** A media source factory that reads [cache] and reports each container's seek index to [onSeekMap]. */
    fun mediaSourceFactory(context: Context, cache: SimpleCache, onSeekMap: (SeekMap) -> Unit): DefaultMediaSourceFactory {
        // Playback never writes and falls back to the network when the cache fails.
        val cachedHttp = cacheDataSourceFactory(cache)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DefaultMediaSourceFactory(context, SeekMapReportingExtractors(DefaultExtractorsFactory(), onSeekMap))
            .setDataSourceFactory(DefaultDataSource.Factory(context, cachedHttp))
    }

    /** The priority of the cache fill: below playback, so the fill waits while the player loads. */
    const val FILL_PRIORITY = C.PRIORITY_DOWNLOAD

    fun fillDataSourceFactory(cache: SimpleCache, priority: PriorityTaskManager): CacheDataSource.Factory =
        cacheDataSourceFactory(cache)
            .setUpstreamPriorityTaskManager(priority)
            .setUpstreamPriority(FILL_PRIORITY)
}

/**
 * Passes every setting on to [delegate], and reports each extractor's seek index. The settings
 * matter: DefaultMediaSourceFactory turns on subtitle transcoding through them, and without it
 * the subtitles inside a file do not show.
 */
@OptIn(UnstableApi::class)
internal class SeekMapReportingExtractors(
    private val delegate: ExtractorsFactory,
    private val onSeekMap: (SeekMap) -> Unit,
) : ExtractorsFactory {
    // Deprecated in Media3, but DefaultMediaSourceFactory still calls it.
    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean): ExtractorsFactory =
        apply { delegate.experimentalSetTextTrackTranscodingEnabled(enabled) }

    override fun setSubtitleParserFactory(factory: SubtitleParser.Factory): ExtractorsFactory =
        apply { delegate.setSubtitleParserFactory(factory) }

    override fun setParseHagcMetadata(parse: Boolean): ExtractorsFactory =
        apply { delegate.setParseHagcMetadata(parse) }

    override fun createExtractors(): Array<Extractor> = wrap(delegate.createExtractors())

    override fun createExtractors(uri: Uri, headers: Map<String, List<String>>): Array<Extractor> =
        wrap(delegate.createExtractors(uri, headers))

    private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
        extractors.map { SeekMapReportingExtractor(it, onSeekMap) }.toTypedArray()
}

@OptIn(UnstableApi::class)
private class SeekMapReportingExtractor(private val extractor: Extractor, private val onSeekMap: (SeekMap) -> Unit) :
    Extractor by extractor {
    // Kotlin delegation skips Java default methods, so these two are passed on by hand.
    override fun getUnderlyingImplementation(): Extractor = extractor.underlyingImplementation
    override fun getSniffFailureDetails() = extractor.sniffFailureDetails

    override fun init(output: ExtractorOutput) {
        extractor.init(object : ForwardingExtractorOutput(output) {
            override fun seekMap(seekMap: SeekMap) {
                val _ = runCatching { onSeekMap(seekMap) }
                super.seekMap(seekMap)
            }
        })
    }
}
