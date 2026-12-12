package app.uicomponents

import androidx.compose.ui.ImageComposeScene
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.design.DesignHarness
import coil3.PlatformContext
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The downloads of animated images: shared by callers, a few at a time, and stopped at the byte cap. */
class AnimatedImageDownloadTest {
    private val context = PlatformContext.INSTANCE
    private val pool = Executors.newFixedThreadPool(16)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.executor = pool }
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    private val active = AtomicInteger()
    private val peak = AtomicInteger()

    @AfterTest
    fun stop() {
        server.stop(0)
        pool.shutdownNow()
    }

    /** Serves [body] at a new path, after [delayMs]. With [declareLength] false, the body goes out in chunks. */
    private fun serve(name: String, body: ByteArray, delayMs: Long = 0, declareLength: Boolean = true): String {
        val path = "/$name-${System.nanoTime()}"
        server.createContext(path) { exchange ->
            hits.getOrPut(path) { AtomicInteger() }.incrementAndGet()
            val now = active.incrementAndGet()
            peak.updateAndGet { maxOf(it, now) }
            try {
                if (delayMs > 0) Thread.sleep(delayMs)
                exchange.sendResponseHeaders(200, if (declareLength) body.size.toLong() else 0L)
                // The client hangs up when a body goes over the cap, so the write can fail here.
                val _ = runCatching { exchange.responseBody.use { out -> body.inputStream().copyTo(out, 64 * 1024) } }
            } finally {
                active.decrementAndGet()
                exchange.close()
            }
        }
        return "http://127.0.0.1:${server.address.port}$path"
    }

    private fun start() = server.start()

    @Test
    fun callersOfTheSameLinkShareOneDownloadAndOneDecode() {
        val url = serve("same.gif", gif(48, 48, frames = 3), delayMs = 400)
        start()
        val results = runBlocking {
            AnimatedImages.loader(context)
            List(12) { async(Dispatchers.Default) { AnimatedImages.load(context, url) } }.awaitAll()
        }
        assertTrue(results.all { it is SuccessResult })
        assertEquals(1, hits.values.sumOf { it.get() }, "one download for twelve callers")
        assertEquals(1, results.map { (it as SuccessResult).image }.distinct().size, "one decode for twelve callers")
    }

    @Test
    fun atMostFourDownloadsRunAtOnce() {
        val urls = List(12) { serve("tile-$it.gif", gif(16, 16, frames = 2), delayMs = 400) }
        start()
        runBlocking {
            AnimatedImages.loader(context)
            val results = urls.map { async(Dispatchers.Default) { AnimatedImages.load(context, it) } }.awaitAll()
            assertTrue(results.all { it is SuccessResult })
        }
        assertTrue(peak.get() <= AnimatedImageBudget.DOWNLOADS, "${peak.get()} downloads ran at once")
    }

    @Test
    fun aFileThatSaysItIsOverTheCapIsNotDownloaded() {
        val url = serve("declared.gif", ByteArray(AnimatedImageBudget.MAX_FILE_BYTES.toInt() + 512 * 1024), declareLength = true)
        start()
        val result = runBlocking { AnimatedImages.load(context, url) }
        assertIs<ErrorResult>(result)
        assertNull(AnimatedImages.loader(context).diskCache?.openSnapshot(url), "an oversized file never reaches the disk cache")
    }

    @Test
    fun aFileThatGrowsOverTheCapStopsWhileItDownloads() {
        val url = serve("chunked.gif", ByteArray(AnimatedImageBudget.MAX_FILE_BYTES.toInt() + 512 * 1024), declareLength = false)
        start()
        val result = runBlocking { AnimatedImages.load(context, url) }
        assertIs<ErrorResult>(result)
        assertNull(AnimatedImages.loader(context).diskCache?.openSnapshot(url), "the download stopped at the cap")
    }

    /** A slow animation sleeps between its frames, so the app does not draw on every display refresh. */
    @Test
    fun aSlowAnimationAsksForNoFrameWhileItsPictureStaysTheSame() {
        val url = serve("slow.gif", gif(32, 32, frames = 2, delaysCs = listOf(200, 200)))
        start()
        assertIs<SuccessResult>(runBlocking { AnimatedImages.load(context, url) })
        val scene = DesignHarness.onUiThread {
            ImageComposeScene(64, 64, Density(1f), coroutineContext = Dispatchers.Main.immediate) {
                AnimatedImage(url, Modifier.size(32.dp))
            }
        }
        try {
            var nanos = 0L
            fun render() {
                DesignHarness.onUiThread { scene.render(nanos).close() }
                nanos += 16_000_000L
            }
            repeat(3) { render() }
            Thread.sleep(50)
            repeat(3) { render() }
            assertFalse(DesignHarness.onUiThread { scene.hasInvalidations() }, "no frame is due for two seconds")
        } finally {
            DesignHarness.onUiThread { scene.close() }
        }
    }
}
