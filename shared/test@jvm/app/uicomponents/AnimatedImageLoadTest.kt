package app.uicomponents

import androidx.compose.foundation.layout.size
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import app.design.DesignHarness
import coil3.PlatformContext
import coil3.decode.ImageSource
import coil3.request.ErrorResult
import coil3.request.Options
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okio.Buffer
import okio.FileSystem
import org.jetbrains.skia.Bitmap
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Animated images load through Coil and ImageKodec, inside the limits of [AnimatedImageBudget]. */
class AnimatedImageLoadTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val files = ConcurrentHashMap<String, ByteArray>()
    private val requests = AtomicInteger()
    private val context = PlatformContext.INSTANCE
    private val loader get() = AnimatedImages.loader(context)

    @BeforeTest
    fun start() {
        server.createContext("/") { exchange ->
            requests.incrementAndGet()
            val body = files[exchange.requestURI.path]
            if (body == null) {
                exchange.sendResponseHeaders(404, -1)
            } else {
                exchange.sendResponseHeaders(200, body.size.toLong())
                val _ = runCatching { exchange.responseBody.use { it.write(body) } }
            }
            exchange.close()
        }
        server.start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    /** A new URL for each file, so no test meets another test's cached image. */
    private fun serve(name: String, body: ByteArray): String {
        val path = "/$name-${System.nanoTime()}"
        files[path] = body
        return "http://127.0.0.1:${server.address.port}$path"
    }

    private fun load(url: String) = runBlocking { AnimatedImages.load(context, url) }

    @Test
    fun aSmallGifDecodesEveryFrameWithItsDelays() {
        val result = load(serve("small.gif", gif(64, 48, frames = 3, delaysCs = listOf(5, 10, 15))))
        val image = assertIs<FramesImage>(assertIs<SuccessResult>(result).image)
        assertEquals(3, image.frames.size)
        image.frames.forEach { assertEquals(64 to 48, it.width to it.height) }
        // 50, 100 and 150 ms, and the file loops forever.
        assertEquals(listOf(0, 1, 1, 2, 2, 0), listOf(0L, 50L, 149L, 150L, 299L, 300L).map(image.timeline::frameAt))
        assertEquals(false, image.timeline.ended(10_000))
        // The first frame is red, the next ones darker: the frames come in order.
        assertEquals(RED, image.frames[0].pixel(32, 24))
    }

    @Test
    fun everyFrameOfALargeAnimationDecodesAtTheTileSize() {
        val image = assertIs<FramesImage>(assertIs<SuccessResult>(load(serve("large.gif", gif(1024, 1024, frames = 3)))).image)
        assertEquals(3, image.frames.size)
        image.frames.forEach { assertEquals(256 to 256, it.width to it.height) }
    }

    @Test
    fun aLargeStillImageDecodesAtTheTileSize() {
        val image = assertIs<SuccessResult>(load(serve("large.png", png(1200, 800)))).image
        assertEquals(384 to 256, image.width to image.height)
    }

    @Test
    fun anImageOverTheLimitsIsRefused() {
        assertIs<ErrorResult>(load(serve("huge.png", png(2500, 2000))))
    }

    @Test
    fun aFileOverTheByteCapIsRefusedBeforeItIsRead() {
        val source = ImageSource(Buffer().write(ByteArray(AnimatedImageBudget.MAX_FILE_BYTES.toInt() + 1)), FileSystem.SYSTEM)
        assertFailsWith<ImageOverBudgetException> { runBlocking { BudgetedDecoder(source, Options(context)).decode() } }
    }

    @Test
    fun aMissingFileFails() {
        assertIs<ErrorResult>(load("http://127.0.0.1:${server.address.port}/missing"))
    }

    /** A hide and show composes the image again. A cached image must draw on that first frame. */
    @Test
    fun aCachedImageDrawsOnTheFirstFrame() {
        val url = serve("cached.gif", gif(64, 64, frames = 2))
        assertIs<SuccessResult>(load(url))
        val loads = AnimatedImages.loadsStarted
        assertEquals(RED, firstFramePixel(url), "a cached image draws at once")
        // A load would mean a loading state: on a device its result arrives a frame later.
        assertEquals(loads, AnimatedImages.loadsStarted, "a cache hit starts no load")
    }

    @Test
    fun anImageThatIsNotLoadedYetDrawsNothingOnTheFirstFrame() {
        // The other side of the rule above: the scene really shows the first frame only.
        val url = serve("cold.gif", gif(64, 64, frames = 2))
        assertEquals(0, firstFramePixel(url) ushr 24, "nothing drawn before the load")
    }

    @Test
    fun aSecondShowDownloadsAndDecodesNothing() {
        val url = serve("again.gif", gif(64, 64, frames = 2))
        val first = assertIs<SuccessResult>(load(url)).image
        val before = requests.get()
        assertTrue(first === AnimatedImages.cached(url), "the memory cache holds the decoded frames")
        assertTrue(isAnimatedImageReady(url))
        assertEquals(before, requests.get())
    }

    /** The files stay on disk, under a bound, so a restart downloads nothing again. */
    @Test
    fun theFilesStayOnDiskUnderABound() {
        val url = serve("disk.gif", gif(32, 32, frames = 2))
        assertIs<SuccessResult>(load(url))
        val disk = assertNotNull(loader.diskCache, "the loader keeps a disk cache")
        assertTrue(disk.maxSize in 1..250L * 1024 * 1024, "disk bound ${disk.maxSize}")
        assertNotNull(disk.openSnapshot(url)).close()
    }

    /**
     * A typical GIF panel: 24 small GIFs of 220 by 165 pixels and 40 frames, like the small size of
     * the GIF service. The whole panel must stay in memory, so reopening it decodes nothing.
     */
    @Test
    fun aFullPanelStaysInMemory() {
        val urls = (0 until 24).map { serve("panel-$it.gif", gif(220, 165, frames = 40)) }
        val images = urls.map { assertIs<FramesImage>(assertIs<SuccessResult>(load(it)).image) }
        val total = images.sumOf { it.size }
        val one = images.first()
        println("PANEL one tile ${one.width}x${one.height}, ${one.frames.size} frames, ${one.size} bytes; 24 tiles $total bytes")
        assertTrue(images.all { it.size <= AnimatedImageBudget.MAX_DECODED_BYTES })
        // The strong part of the cache counts: a weak entry can go at the next garbage collection.
        val held = loader.memoryCache!!.size
        assertTrue(held >= total, "the memory cache holds $held of the panel's $total bytes")
        assertTrue(urls.all { AnimatedImages.cached(it) != null }, "every tile of the panel is still in memory")
    }

    /** The pixel at the centre of the first frame that the scene renders. */
    private fun firstFramePixel(url: String): Int {
        val density = Density(1f)
        val scene = DesignHarness.onUiThread {
            ImageComposeScene(64, 64, density, coroutineContext = Dispatchers.Main.immediate) {
                AnimatedImage(url, Modifier.size(64.dp))
            }
        }
        try {
            val image = DesignHarness.onUiThread { scene.render(0L) }
            return Bitmap.makeFromImage(image).getColor(32, 32)
        } finally {
            DesignHarness.onUiThread { scene.close() }
        }
    }

    private fun ImageBitmap.pixel(x: Int, y: Int): Int = toPixelMap()[x, y].toArgb()

    private fun png(width: Int, height: Int): ByteArray = ByteArrayOutputStream().also {
        ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", it)
    }.toByteArray()

    private companion object {
        const val RED = 0xFFFF0000.toInt()
    }
}

/**
 * An animated GIF that loops forever. Frame `i` is a flat red of `255 - 80 i`, and shows for its
 * entry of [delaysCs] in hundredths of a second.
 */
internal fun gif(width: Int, height: Int, frames: Int, delaysCs: List<Int> = List(frames) { 10 }): ByteArray {
    val writer = ImageIO.getImageWritersByFormatName("gif").next()
    val out = ByteArrayOutputStream()
    ImageIO.createImageOutputStream(out).use { stream ->
        writer.output = stream
        writer.prepareWriteSequence(null)
        repeat(frames) { index ->
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            image.graphics.apply { color = java.awt.Color((255 - index * 80).coerceAtLeast(0), 0, 0); fillRect(0, 0, width, height); dispose() }
            val metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
            val format = metadata.nativeMetadataFormatName
            val root = metadata.getAsTree(format) as IIOMetadataNode
            root.appendChild(IIOMetadataNode("GraphicControlExtension").apply {
                setAttribute("disposalMethod", "none")
                setAttribute("userInputFlag", "FALSE")
                setAttribute("transparentColorFlag", "FALSE")
                setAttribute("delayTime", delaysCs[index].toString())
                setAttribute("transparentColorIndex", "0")
            })
            if (index == 0) {
                // The NETSCAPE2.0 block with a repeat count of 0: loop forever.
                root.appendChild(IIOMetadataNode("ApplicationExtensions").apply {
                    appendChild(IIOMetadataNode("ApplicationExtension").apply {
                        setAttribute("applicationID", "NETSCAPE")
                        setAttribute("authenticationCode", "2.0")
                        userObject = byteArrayOf(1, 0, 0)
                    })
                })
            }
            metadata.setFromTree(format, root)
            writer.writeToSequence(IIOImage(image, null, metadata), null)
        }
        writer.endWriteSequence()
    }
    return out.toByteArray()
}
