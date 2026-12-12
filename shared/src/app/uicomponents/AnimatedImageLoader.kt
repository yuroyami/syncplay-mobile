package app.uicomponents

import androidx.compose.ui.graphics.ImageBitmap
import app.utils.httpClient
import app.utils.ioDispatcher
import coil3.Canvas
import coil3.Extras
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.annotation.ExperimentalCoilApi
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.memory.MemoryCache
import coil3.network.NetworkClient
import coil3.network.NetworkFetcher
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import coil3.network.ktor3.asNetworkClient
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.Options
import coil3.size.Scale
import coil3.size.Size
import io.github.yuroyami.imagekodec.ImageFormat
import io.github.yuroyami.imagekodec.ImageKodec
import io.github.yuroyami.imagekodec.KiteAnimation
import io.github.yuroyami.imagekodec.coil.KiteAnimationImage
import io.github.yuroyami.imagekodec.coil.KiteImageDecoder
import io.github.yuroyami.imagekodec.coil.maxFrames
import io.github.yuroyami.imagekodec.compose.toImageBitmap
import kotlin.concurrent.Volatile
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okio.Buffer
import okio.BufferedSink
import okio.FileSystem
import okio.Path
import okio.Sink
import okio.buffer
import okio.use

/**
 * The image loader of [AnimatedImage]. Coil fetches the files and keeps them on disk, ImageKodec
 * decodes them, and Coil's memory cache keeps the decoded frames under [AnimatedImageBudget.memoryCacheBytes].
 * Every request uses its URL as the memory cache key, so a composable can read a hit at once.
 */
internal object AnimatedImages {
    private var loader: ImageLoader? = null

    /** The one loader of the process, built on first use. Composition calls it on the main thread. */
    fun loader(context: PlatformContext): ImageLoader = loader ?: build(context).also { loader = it }

    /** The decoded image of [url] in memory, or null. It never starts a load. */
    fun cached(url: String): Image? = loader?.memoryCache?.get(MemoryCache.Key(url))?.image

    /** How many loads [load] started. A cache hit in composition starts none. */
    internal var loadsStarted = 0
        private set

    /** The bytes of full-size frames that one decode may hold. The loader sets it from the platform's memory. */
    @Volatile
    internal var fullDecodeBytes: Long = AnimatedImageBudget.MAX_FULL_DECODE_BYTES
        private set

    /** The loads that run now, by URL, and how many callers wait for each. */
    private val inFlight = HashMap<String, SharedLoad>()
    private val inFlightLock = SynchronizedObject()
    private val loads = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class SharedLoad(val result: Deferred<ImageResult>) {
        var waiters = 0
    }

    private val downloads by lazy { BudgetedNetworkClient(httpClient.asNetworkClient()) }

    fun request(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context).data(url).memoryCacheKey(url).size(Size.ORIGINAL).build()

    /**
     * Fetches and decodes [url], or takes it from a cache. Callers that ask for the same URL at the
     * same time share one download and one decode. The load stops when no caller waits for it.
     */
    suspend fun load(context: PlatformContext, url: String): ImageResult {
        loadsStarted++
        val imageLoader = loader(context)
        val shared = synchronized(inFlightLock) {
            inFlight.getOrPut(url) { SharedLoad(loads.async { imageLoader.execute(request(context, url)) }) }.also { it.waiters++ }
        }
        try {
            return shared.result.await()
        } finally {
            synchronized(inFlightLock) {
                shared.waiters--
                if (shared.waiters == 0) {
                    if (inFlight[url] === shared) inFlight.remove(url)
                    shared.result.cancel()
                }
            }
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    private fun build(context: PlatformContext): ImageLoader {
        // Coil works out the share from the platform's memory: the memory class on Android.
        val share = MemoryCache.Builder().maxSizePercent(context, AnimatedImageBudget.MEMORY_CACHE_SHARE).build().maxSize
        fullDecodeBytes = AnimatedImageBudget.fullDecodeBytes(share)
        return ImageLoader.Builder(context)
            .components {
                add(NetworkFetcher.Factory({ downloads }))
                add(BudgetedDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(AnimatedImageBudget.memoryCacheBytes(share)).build() }
            .fetcherCoroutineContext(ioDispatcher.limitedParallelism(AnimatedImageBudget.DOWNLOADS))
            .decoderCoroutineContext(Dispatchers.Default.limitedParallelism(AnimatedImageBudget.DECODES))
            .build()
    }
}

/**
 * The downloads of [AnimatedImages]: at most [downloads] at a time, and no body over [maxBytes].
 * A body stops at the cap while it downloads, so an oversized file never reaches the disk cache.
 */
internal class BudgetedNetworkClient(
    private val delegate: NetworkClient,
    private val maxBytes: Long = AnimatedImageBudget.MAX_FILE_BYTES,
    downloads: Int = AnimatedImageBudget.DOWNLOADS,
) : NetworkClient {
    private val permits = Semaphore(downloads)

    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (response: NetworkResponse) -> T): T =
        permits.withPermit {
            delegate.executeRequest(request) { response ->
                val declared = response.headers["Content-Length"]?.toLongOrNull()
                if (declared != null && declared > maxBytes) throw ImageOverBudgetException("over $maxBytes bytes")
                block(response.copy(body = response.body?.let { CappedBody(it, maxBytes) }))
            }
        }
}

/** A response body that fails once more than [maxBytes] arrive. */
private class CappedBody(private val delegate: NetworkResponseBody, private val maxBytes: Long) : NetworkResponseBody {
    override suspend fun writeTo(sink: BufferedSink) {
        val capped = CappedSink(sink, maxBytes).buffer()
        delegate.writeTo(capped)
        capped.emit()
    }

    override suspend fun writeTo(fileSystem: FileSystem, path: Path) {
        fileSystem.sink(path).buffer().use { file -> writeTo(file) }
    }

    override fun close() = delegate.close()
}

private class CappedSink(private val delegate: Sink, private val maxBytes: Long) : Sink by delegate {
    private var written = 0L

    override fun write(source: Buffer, byteCount: Long) {
        written += byteCount
        if (written > maxBytes) throw ImageOverBudgetException("over $maxBytes bytes")
        delegate.write(source, byteCount)
    }
}

/**
 * The frames of an animation, ready to draw, with the delay of each frame and the play count of the
 * file (0 plays it forever). Only [AnimatedImage] draws it, so [draw] does nothing.
 */
internal class FramesImage(val frames: List<ImageBitmap>, val timeline: FrameTimeline) : Image {
    override val width: Int get() = frames[0].width
    override val height: Int get() = frames[0].height
    override val size: Long = frames.sumOf { it.width.toLong() * it.height * 4 }
    override val shareable: Boolean get() = true
    override fun draw(canvas: Canvas) = Unit

    companion object {
        /** Converts every frame once, off the main thread, so a cache hit draws without a copy. */
        suspend fun of(animation: KiteAnimation, loopCount: Long = animation.loopCount): FramesImage {
            val context = currentCoroutineContext()
            val bitmaps = animation.frames.map { frame ->
                context.ensureActive()
                frame.bitmap.toImageBitmap().also { it.prepareToDraw() }
            }
            val delays = IntArray(animation.frames.size) { animation.frames[it].delayMillis }
            return FramesImage(bitmaps, FrameTimeline(delays, loopCount))
        }
    }
}

/**
 * Decodes with ImageKodec's [KiteImageDecoder] inside the limits of [AnimatedImageBudget]. It reads
 * the header first, then asks for the frame size and the frame count of the plan.
 */
internal class BudgetedDecoder(private val source: ImageSource, private val options: Options) : Decoder {

    override suspend fun decode(): DecodeResult {
        val info = ImageKodec.probeOrNull(bytesToProbe()) ?: throw ImageOverBudgetException("no readable header")
        val plan = AnimatedImageBudget.plan(info.displayWidth, info.displayHeight, info.frameCount, AnimatedImages.fullDecodeBytes)
            ?: throw ImageOverBudgetException("${info.width}x${info.height}, ${info.frameCount} frames")
        // Options has no setter for the frame count, so it comes from a request that sets it.
        val frameLimit = ImageRequest.Builder(options.context).data(null).maxFrames(plan.frames).build().extras
        val planned = options.copy(
            size = Size(plan.width, plan.height),
            scale = Scale.FIT,
            extras = Extras.Builder(options.extras).setAll(frameLimit).build(),
        )
        val decoded = KiteImageDecoder(source, planned, maxCacheableAnimationBytes = Long.MAX_VALUE).decode()
        val image = decoded.image
        // The plan, not the request, sets the size, so a cached image suits every request of its URL.
        return DecodeResult(
            if (image is KiteAnimationImage) FramesImage.of(image.animation, chatLoopCount(info.format, image.animation.loopCount)) else image,
            isSampled = false,
        )
    }

    /**
     * The whole file, for the probe, which counts the frames. A file on disk is read on its own, so
     * the decode after it holds the only copy in memory. A file over the cap is refused before it is read.
     */
    private fun bytesToProbe(): ByteArray {
        val file = source.fileOrNull()
        if (file != null) {
            val size = source.fileSystem.metadata(file).size ?: 0L
            if (size > AnimatedImageBudget.MAX_FILE_BYTES) throw ImageOverBudgetException("over ${AnimatedImageBudget.MAX_FILE_BYTES} bytes")
            return source.fileSystem.read(file) { readByteArray() }
        }
        val peek = source.source().peek()
        if (peek.request(AnimatedImageBudget.MAX_FILE_BYTES + 1)) throw ImageOverBudgetException("over ${AnimatedImageBudget.MAX_FILE_BYTES} bytes")
        return peek.readByteArray()
    }

    /** Takes the files that ImageKodec claims. Coil's own decoders get the rest. */
    class Factory : Decoder.Factory {
        private val kite = KiteImageDecoder.Factory()

        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? =
            if (kite.create(result, options, imageLoader) != null) BudgetedDecoder(result.source, options) else null
    }
}

internal class ImageOverBudgetException(message: String) : IllegalStateException(message)

/**
 * The play count in chat (0 plays forever). A GIF without a loop block plays once by the GIF
 * rules, but chat apps loop every GIF, so such a GIF loops here too. A GIF cannot say "play once"
 * in any other way, so a count of 1 from a GIF always means a missing block. Other formats keep their count.
 */
internal fun chatLoopCount(format: ImageFormat, loopCount: Long): Long =
    if (format == ImageFormat.GIF && loopCount == 1L) 0L else loopCount
