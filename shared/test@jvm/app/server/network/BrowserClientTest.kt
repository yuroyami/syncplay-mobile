package app.server.network

import app.server.SyncplayServer
import app.server.model.ServerConfig
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletionStage
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A browser joins the built-in server through a WebSocket on the port that everyone else uses (#218). */
class BrowserClientTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val port = ServerSocket(0).use { it.localPort }

    @AfterTest
    fun stop() = scope.cancel()

    private fun hello(name: String) =
        """{"Hello": {"username": "$name", "room": {"name": "den"}, "version": "1.7.3", "features": {"chat": true}}}""" + "\r\n"

    private class Lines : WebSocket.Listener {
        val received = LinkedBlockingQueue<String>()
        val pongs = LinkedBlockingQueue<String>()
        override fun onText(socket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            received += data.toString()
            socket.request(1)
            return null
        }
        override fun onPong(socket: WebSocket, message: ByteBuffer): CompletionStage<*>? {
            pongs += Charsets.UTF_8.decode(message).toString()
            socket.request(1)
            return null
        }
        fun waitFor(text: String): String? {
            while (true) {
                val line = received.poll(5, TimeUnit.SECONDS) ?: return null
                if (text in line) return line
            }
        }
    }

    private fun browser(lines: Lines): WebSocket =
        HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI("ws://127.0.0.1:$port"), lines).get(5, TimeUnit.SECONDS)

    private fun withServer(test: () -> Unit): Unit = runBlocking {
        val engine = ServerNetworkEngine(SyncplayServer(ServerConfig(), scope), scope)
        engine.startListening(port)
        try {
            test()
        } finally {
            engine.stop()
        }
    }

    @Test
    fun aBrowserAndATcpClientShareARoom() = withServer {
        val lines = Lines()
        val socket = browser(lines)
        socket.sendText(hello("Web"), true).get(5, TimeUnit.SECONDS)
        assertNotNull(lines.waitFor("\"Hello\""), "the server greets the browser")

        Socket("127.0.0.1", port).use { tcp ->
            tcp.soTimeout = 5_000
            tcp.getOutputStream().run { write(hello("Phone").toByteArray()); flush() }
            val fromServer = tcp.getInputStream().bufferedReader()
            assertTrue(fromServer.readLine().startsWith("{"), "the TCP client gets plain lines")
            assertNotNull(lines.waitFor("Phone"), "the browser hears the other client join")

            socket.sendText("""{"Chat": "hé"}""" + "\r\n", true).get(5, TimeUnit.SECONDS)
            assertTrue(generateSequence { fromServer.readLine() }.any { "Chat" in it && "Web" in it }, "the TCP client reads the browser's chat")

            socket.sendPing(ByteBuffer.wrap("hi".toByteArray())).get(5, TimeUnit.SECONDS)
            assertEquals("hi", lines.pongs.poll(5, TimeUnit.SECONDS))

            // Leaving goes through too: the room hears it.
            socket.sendClose(WebSocket.NORMAL_CLOSURE, "").get(5, TimeUnit.SECONDS)
            assertTrue(generateSequence { fromServer.readLine() }.any { "left" in it && "Web" in it }, "the room hears the browser leave")
        }
    }

    @Test
    fun aPageRequestIsRefused() = withServer {
        Socket("127.0.0.1", port).use { tcp ->
            tcp.soTimeout = 5_000
            tcp.getOutputStream().run { write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); flush() }
            assertTrue(tcp.getInputStream().bufferedReader().readText().startsWith("HTTP/1.1 400"))
        }
    }

    /** The iOS server reads its clients through [ClientLines]. The JVM can run it without a socket. */
    @Test
    fun theKtorServerReadsBothKindsOfClient() = runBlocking {
        val plainIn = ByteChannel(autoFlush = true)
        val plainOut = ByteChannel(autoFlush = true)
        plainIn.writeStringUtf8("{\"a\": 1}\r\nGET me\r\n")
        plainIn.close()
        val plain = ClientLines(plainIn, plainOut)
        assertEquals("{\"a\": 1}", plain.read())
        assertEquals("GET me", plain.read(), "only the first line can open a WebSocket")
        assertNull(plain.read())
        plain.write("{}")
        assertEquals("{}", plainOut.readUTF8Line())

        val webIn = ByteChannel(autoFlush = true)
        val webOut = ByteChannel(autoFlush = true)
        webIn.writeStringUtf8("GET / HTTP/1.1\r\nUpgrade: websocket\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n")
        // "{}" with a mask of zeros.
        webIn.writeFully(byteArrayOf(0x81.toByte(), 0x82.toByte(), 0, 0, 0, 0, '{'.code.toByte(), '}'.code.toByte()))
        webIn.close()
        val web = ClientLines(webIn, webOut)
        assertEquals("{}", web.read())
        assertEquals("HTTP/1.1 101 Switching Protocols", webOut.readUTF8Line())
        assertNull(web.read())
    }
}
