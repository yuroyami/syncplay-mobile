package app.uicomponents

import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * The limits for an animated image (a GIF or a sticker in chat or in the GIF panel). Each limit
 * applies before the large allocation that it guards.
 */
internal object AnimatedImageBudget {
    /** A file over this many bytes is refused before it is read into memory. */
    const val MAX_FILE_BYTES: Long = 8L * 1024 * 1024

    /** At most this many frames decode. A longer animation plays its first frames only. */
    const val MAX_FRAMES = 400

    /** An image with more pixels in one frame is refused. */
    const val MAX_SOURCE_PIXELS = 4_000_000

    /** The scaled frames of one image hold at most this many bytes, at four bytes a pixel. */
    const val MAX_DECODED_BYTES: Long = 4L * 1024 * 1024

    /** The short edge of a decoded frame, in pixels. A chat or panel tile is about 75dp wide. */
    const val TILE_EDGE_PX = 256

    /** The short edge never goes below this many pixels for the byte budget. Fewer frames decode instead. */
    const val MIN_EDGE_PX = 64

    /** The decodes that run at the same time. */
    const val DECODES = 2

    /** The downloads that run at the same time. */
    const val DOWNLOADS = 4

    /** The most bytes of decoded images in memory. A full panel of 24 tiles at [MAX_DECODED_BYTES] each fits. */
    const val MEMORY_CACHE_BYTES: Long = 128L * 1024 * 1024

    /** The share of the app's memory that decoded images may use (on Android, of the memory class). */
    const val MEMORY_CACHE_SHARE = 0.125

    /** The least bytes of the cache, so a small phone still keeps a few images. */
    const val MIN_MEMORY_CACHE_BYTES: Long = 16L * 1024 * 1024

    /** The cache size from [shareBytes], the [MEMORY_CACHE_SHARE] of the app's memory that the platform reports. */
    fun memoryCacheBytes(shareBytes: Long): Long = shareBytes.coerceIn(MIN_MEMORY_CACHE_BYTES, MEMORY_CACHE_BYTES)

    /** How to decode one image: the size of each frame and the most frames to decode. */
    data class Plan(val width: Int, val height: Int, val frames: Int)

    /**
     * The plan for a [width] by [height] image with [frameCount] frames, or null when the image has
     * no size or too many pixels. It never enlarges an image. A long animation first gets smaller
     * frames, down to [MIN_EDGE_PX] on the short edge, and then fewer frames. ImageKodec scales each
     * frame while it decodes, so only the scaled frames count.
     */
    fun plan(width: Int, height: Int, frameCount: Int): Plan? {
        if (width <= 0 || height <= 0 || frameCount <= 0) return null
        if (width.toLong() * height > MAX_SOURCE_PIXELS) return null
        var frames = min(frameCount, MAX_FRAMES)
        val shortEdge = min(width, height)
        var scale = min(1.0, TILE_EDGE_PX.toDouble() / shortEdge)
        val bytes = frames * (width * scale) * (height * scale) * 4
        if (bytes > MAX_DECODED_BYTES) scale *= sqrt(MAX_DECODED_BYTES / bytes)
        val smallest = min(1.0, MIN_EDGE_PX.toDouble() / shortEdge)
        if (scale < smallest) {
            scale = smallest
            val frameBytes = (width * scale) * (height * scale) * 4
            frames = (MAX_DECODED_BYTES / frameBytes).toInt().coerceIn(1, frames)
        }
        return Plan((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1), frames)
    }
}
