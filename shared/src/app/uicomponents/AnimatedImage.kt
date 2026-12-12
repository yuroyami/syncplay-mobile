package app.uicomponents

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.request.SuccessResult
import kotlinx.coroutines.delay

/**
 * Shows an image from a URL, with animation for GIF and WebP on all platforms. ImageKodec decodes
 * it in shared code (see [AnimatedImages]).
 *
 * An image that is still in memory draws on the first frame, with no loading state.
 *
 * @param alpha Opacity from 0f to 1f. At 0f the animation stops, and it goes on where it stopped
 *   when the image shows again.
 * @param onLoaded Called once the image is there, also when it came from memory, with its decoded
 *   size. The decode keeps the shape of the file, so the size gives its aspect ratio.
 * @param onFailed Called when the download or the decode fails, so a loading placeholder can stop.
 */
@Composable
fun AnimatedImage(
    url: String,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Fit,
    alpha: Float = 1f,
    onLoaded: ((IntSize) -> Unit)? = null,
    onFailed: (() -> Unit)? = null,
) {
    val context = LocalPlatformContext.current
    // Read the memory cache during composition, so a hit draws on this frame.
    var image by remember(url) { mutableStateOf(AnimatedImages.cached(url)) }
    val failed by rememberUpdatedState(onFailed)
    val loaded by rememberUpdatedState(onLoaded)

    if (image == null) {
        LaunchedEffect(url) {
            val result = AnimatedImages.load(context, url)
            if (result is SuccessResult) image = result.image else failed?.invoke()
        }
    }
    LaunchedEffect(image) { image?.let { loaded?.invoke(IntSize(it.width, it.height)) } }

    when (val shown = image) {
        null -> Box(modifier)
        is FramesImage -> FramesPlayer(shown, contentDescription, contentScale, alpha, modifier)
        else -> Image(
            painter = remember(shown) { shown.asPainter(context) },
            contentDescription = contentDescription,
            modifier = modifier,
            contentScale = contentScale,
            alpha = alpha,
        )
    }
}

/** Whether [url] is in memory, so [AnimatedImage] draws it on its first frame. */
fun isAnimatedImageReady(url: String): Boolean = AnimatedImages.cached(url) != null

/** The decoded size of [url] while it is in memory, or null. */
fun animatedImageSize(url: String): IntSize? = AnimatedImages.cached(url)?.let { IntSize(it.width, it.height) }

/** Plays [image] on the frame clock while it shows. Hidden, it keeps its place in the animation. */
@Composable
private fun FramesPlayer(image: FramesImage, contentDescription: String?, contentScale: ContentScale, alpha: Float, modifier: Modifier) {
    val clock = remember(image) { PlaybackClock() }
    var frame by remember(image) { mutableIntStateOf(0) }
    val playing = alpha > 0f && image.frames.size > 1
    LaunchedEffect(image, playing) {
        if (!playing) return@LaunchedEffect
        val timeline = image.timeline
        val offset = clock.elapsedMillis
        val start = withFrameNanos { it }
        while (!timeline.ended(clock.elapsedMillis)) {
            // It sleeps while a frame still shows, so a slow animation wakes the app only when its picture changes.
            delay(timeline.millisToNextFrame(clock.elapsedMillis))
            withFrameNanos { now ->
                clock.elapsedMillis = offset + (now - start) / 1_000_000
                frame = timeline.frameAt(clock.elapsedMillis)
            }
        }
    }
    Image(
        bitmap = image.frames[frame],
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        alpha = alpha,
    )
}

/** The play time of one shown animation, kept across a hide. */
private class PlaybackClock {
    var elapsedMillis = 0L
}

/**
 * When each frame of an animation shows. [delaysMillis] holds the delay of each frame, and
 * [loopCount] the plays of the file: 0 plays it forever, and a finite count holds the last frame.
 */
internal class FrameTimeline(private val delaysMillis: IntArray, private val loopCount: Long) {
    private val ends = LongArray(delaysMillis.size).also { ends ->
        var sum = 0L
        delaysMillis.forEachIndexed { i, delay -> sum += delay.coerceAtLeast(0); ends[i] = sum }
    }
    private val loopMillis = ends.lastOrNull() ?: 0L

    /** Whether the animation has stopped on its last frame at [elapsedMillis]. */
    fun ended(elapsedMillis: Long): Boolean =
        delaysMillis.size <= 1 || loopMillis <= 0L || (loopCount != 0L && elapsedMillis / loopMillis >= loopCount)

    /** The frame to show [elapsedMillis] after the first frame showed. */
    fun frameAt(elapsedMillis: Long): Int {
        if (ended(elapsedMillis)) return delaysMillis.lastIndex.coerceAtLeast(0)
        return indexAt(elapsedMillis.coerceAtLeast(0) % loopMillis)
    }

    /** How much longer the frame at [elapsedMillis] shows, in milliseconds. It is 0 once the animation has ended. */
    fun millisToNextFrame(elapsedMillis: Long): Long {
        if (ended(elapsedMillis)) return 0L
        val t = elapsedMillis.coerceAtLeast(0) % loopMillis
        return ends[indexAt(t)] - t
    }

    /** The first frame that ends after [t], found by binary search. [t] is below the loop length. */
    private fun indexAt(t: Long): Int {
        var low = 0
        var high = ends.lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (ends[mid] <= t) low = mid + 1 else high = mid
        }
        return low
    }
}
