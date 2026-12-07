package app.design

import app.i18n.EnAppStrings
import app.room.models.Message
import app.uicomponents.AnimatedImages
import app.uicomponents.gif
import coil3.PlatformContext
import coil3.request.SuccessResult
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

/**
 * A GIF in a chat line keeps its own shape: every GIF has the same height, and its width follows
 * its aspect ratio. A very thin GIF stays at least half as wide as it is tall, so it stays visible.
 */
class ChatGifSizeTest {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val files = mutableMapOf<String, ByteArray>()

    @BeforeTest
    fun start() {
        server.createContext("/") { exchange ->
            val body = synchronized(files) { files[exchange.requestURI.path] }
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

    /** Serves [body] at a new link that ends in .gif, so the chat line reads it as an image. */
    private fun serve(name: String, body: ByteArray): String {
        val path = "/$name-${System.nanoTime()}.gif"
        synchronized(files) { files[path] = body }
        return "http://127.0.0.1:${server.address.port}$path"
    }

    @Test
    fun aSentGifKeepsItsOwnShapeAtOneHeight() {
        val wide = serve("wide", gif(200, 100, frames = 2))
        val tall = serve("tall", gif(60, 120, frames = 2))
        val thin = serve("thin", gif(20, 200, frames = 2))
        // Loaded first, so the chat lines know each size on their first frame.
        for (url in listOf(wide, tall, thin)) {
            assertIs<SuccessResult>(runBlocking { AnimatedImages.load(PlatformContext.INSTANCE, url) })
        }
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            // The links are not from the GIF service, so each one waits for a tap. The test reveals them.
            viewmodel.uiState.revealedImages.addAll(listOf(wide, tall, thin))
            viewmodel.session.messageSequence.value = listOf(
                Message(sender = "Sam", content = wide, timestamp = DesignHarness.CHAT_TIME),
                Message(sender = "Leo", content = tall, timestamp = DesignHarness.CHAT_TIME),
                Message(sender = "Ari", content = thin, timestamp = DesignHarness.CHAT_TIME),
            )
            driver.frames(30)
            driver.save("chat-gif-shapes")
            val (w, t, n) = listOf("Sam", "Leo", "Ari").map { sender ->
                boundsOf(assertNotNull(described(EnAppStrings.roomChatImageFrom(sender)), "The GIF from $sender shows"))
            }
            assertEquals(w.height, t.height, 1f, "Every GIF has the same height")
            assertEquals(w.height, n.height, 1f, "Every GIF has the same height")
            assertEquals(2f, w.width / w.height, 0.05f, "A wide GIF stays wide")
            assertEquals(0.5f, t.width / t.height, 0.05f, "A tall GIF stays tall")
            assertEquals(0.5f, n.width / n.height, 0.05f, "A very thin GIF stays half as wide as it is tall")
        }
    }
}
