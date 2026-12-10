package app.uicomponents

import androidx.compose.ui.graphics.ImageBitmap
import app.utils.httpClient
import app.utils.ioDispatcher
import coil3.Canvas
import coil3.Extras
import coil3.Image
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.fetch.SourceFetchResult
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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

    fun request(context: PlatformContext, url: String): ImageRequest =
        ImageRequest.Builder(context).data(url).memoryCacheKey(url).size(Size.ORIGINAL).build()

    /** Fetches and decodes [url], or takes it from a cache. */
    suspend fun load(context: PlatformContext, url: String): ImageResult {
        loadsStarted++
        return loader(context).execute(request(context, url))
    }

    private fun build(context: PlatformContext): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(KtorNetworkFetcherFactory(httpClient = { httpClient }))
            add(BudgetedDecoder.Factory())
        }
        .memoryCache {
            // Coil works out the share from the platform's memory: the memory class on Android.
            val share = MemoryCache.Builder().maxSizePercent(context, AnimatedImageBudget.MEMORY_CACHE_SHARE).build().maxSize
            MemoryCache.Builder().maxSizeBytes(AnimatedImageBudget.memoryCacheBytes(share)).build()
        }
        .fetcherCoroutineContext(ioDispatcher.limitedParallelism(AnimatedImageBudget.DOWNLOADS))
        .decoderCoroutineContext(Dispatchers.Default.limitedParallelism(AnimatedImageBudget.DECODES))
        .build()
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
        val peek = source.source().peek()
        if (peek.request(AnimatedImageBudget.MAX_FILE_BYTES + 1)) throw ImageOverBudgetException("over ${AnimatedImageBudget.MAX_FILE_BYTES} bytes")
        val info = ImageKodec.probeOrNull(peek.readByteArray()) ?: throw ImageOverBudgetException("no readable header")
        val plan = AnimatedImageBudget.plan(info.displayWidth, info.displayHeight, info.frameCount)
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
