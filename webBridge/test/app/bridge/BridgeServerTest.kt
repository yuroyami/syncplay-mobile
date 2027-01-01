package app.bridge

import io.netty.handler.ssl.SslContextBuilder
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.WebSocket
import java.nio.file.Files
import java.security.KeyStore
import java.util.concurrent.CompletionStage
import java.util.concurrent.ExecutionException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private const val PAGE = "https://watch.example"
private const val HELLO = """{"Hello": {"username": "web"}}"""

/** The bridge between a real WebSocket client and a small server that speaks the start of the protocol. */
class BridgeServerTest {
    private val open = ArrayList<AutoCloseable>()

    @AfterTest
    fun closeAll() = open.asReversed().forEach { runCatching { it.close() } }

    /** Echoes each line. With [answersTls], it first answers the TLS request, and upgrades when it has [tls]. */
    private inner class FakeServer(private val tls: SSLContext? = null, private val answersTls: Boolean = tls != null) {
        val lines = LinkedBlockingQueue<String>()
        private val socket = ServerSocket(0).also(open::add)
        val port = socket.localPort
        val clients = LinkedBlockingQueue<Socket>()

        init {
            thread(isDaemon = true) { runCatching { while (true) socket.accept().let { thread(isDaemon = true) { runCatching { serve(it) } } } } }
        }

        private fun serve(plain: Socket) {
            clients += plain
            var client = plain
            if (answersTls) {
                // Byte by byte, so no byte of the TLS handshake ends up in a buffer.
                lines += generateSequence { plain.getInputStream().read().toChar() }.takeWhile { it != '\n' }.joinToString("").trim()
                client.getOutputStream().write("""{"TLS": {"startTLS": "${tls != null}"}}${"\r\n"}""".encodeToByteArray())
                if (tls == null) return
                client = (tls.socketFactory.createSocket(plain, null, plain.port, true) as SSLSocket).apply { useClientMode = false; startHandshake() }
            }
            val out = client.getOutputStream()
            client.getInputStream().bufferedReader().forEachLine { line ->
                lines += line
                out.write("$line\r\n".encodeToByteArray())
            }
        }
    }

    private inner class Browser(bridge: BridgeServer, server: String, origin: String = PAGE) : WebSocket.Listener {
        val messages = LinkedBlockingQueue<String>()
        val closed = LinkedBlockingQueue<Int>()
        val socket: WebSocket = HttpClient.newHttpClient().newWebSocketBuilder().header("Origin", origin)
            .buildAsync(URI("ws://127.0.0.1:${bridge.port}/?server=$server"), this).get(5, TimeUnit.SECONDS)

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            messages += data.toString()
            webSocket.request(1)
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            closed += statusCode
            return null
        }

        fun send(text: String) { socket.sendText(text, true).get(5, TimeUnit.SECONDS) }
    }

    private fun <T> LinkedBlockingQueue<T>.next(): T = poll(5, TimeUnit.SECONDS) ?: error("nothing arrived in 5 seconds")

    private fun bridge(vararg targets: Target, change: (BridgeConfig) -> BridgeConfig = { it }): BridgeServer {
        val config = change(BridgeConfig(targets.toList(), setOf(PAGE), port = 0, dialGapMillis = 1))
        val trust = SslContextBuilder.forClient().trustManager(certificate.trust).build()
        return BridgeServer(config, trust).also { it.start(); open += it }
    }

    /** A bridge without a port must not stay alive, or the service manager never starts it again. */
    @Test
    fun aTakenPortEndsTheBridge() {
        val taken = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also(open::add)
        val bridge = BridgeServer(BridgeConfig(emptyList(), setOf(PAGE), port = taken.localPort))
        assertFailsWith<BindException> { bridge.start() }
        waitUntil { bridge.isStopped }
    }

    @Test
    fun linesTravelBothWaysAndTheEndReachesTheServer() {
        val server = FakeServer()
        val bridge = bridge(Target("127.0.0.1", server.port, tls = false))
        val browser = Browser(bridge, "127.0.0.1:${server.port}")
        assertEquals("""{"Bridge": {"encrypted": false}}""", browser.messages.next())
        browser.send("$HELLO\r\n")
        browser.send("""{"Chat": "é"}${"\r\n"}{"List": null}${"\r\n"}""")
        val sent = listOf(HELLO, """{"Chat": "é"}""", """{"List": null}""")
        assertEquals(sent, List(3) { server.lines.next() })
        assertEquals(sent, List(3) { browser.messages.next() }, "one message for each line")
        assertEquals(1, bridge.openConnections)
        browser.socket.sendClose(1000, "").get(5, TimeUnit.SECONDS)
        assertEquals(-1, server.clients.next().getInputStream().let { runCatching { it.read() }.getOrDefault(-1) })
        waitUntil { bridge.openConnections == 0 }
    }

    @Test
    fun theBridgeEncryptsBeforeHello() {
        val server = FakeServer(certificate.server)
        val browser = Browser(bridge(Target("localhost", server.port)), "localhost:${server.port}")
        assertEquals("""{"Bridge": {"encrypted": true}}""", browser.messages.next())
        browser.send(HELLO)
        assertEquals("""{"TLS": {"startTLS": "send"}}""", server.lines.next())
        assertEquals(HELLO, server.lines.next())
        assertEquals(HELLO, browser.messages.next())
    }

    @Test
    fun aCertificateOfAnotherNameEndsTheConnection() {
        val server = FakeServer(certificate.server)
        val browser = Browser(bridge(Target("127.0.0.1", server.port)), "127.0.0.1:${server.port}")
        assertEquals(End.EncryptionFailed.code, browser.closed.next())
    }

    @Test
    fun aServerWithoutEncryptionGetsNoHello() {
        val server = FakeServer(answersTls = true)
        val browser = Browser(bridge(Target("127.0.0.1", server.port)), "127.0.0.1:${server.port}")
        assertEquals(End.EncryptionFailed.code, browser.closed.next())
        assertEquals(1, server.lines.size, "only the TLS request")
    }

    @Test
    fun aServerOffTheListIsNeverDialled() {
        val server = FakeServer()
        val bridge = bridge(Target("127.0.0.1", 9, tls = false))
        for (address in listOf("127.0.0.1:${server.port}", "", "127.0.0.1:9&server=127.0.0.1:${server.port}")) {
            assertEquals(End.ServerNotAllowed.code, Browser(bridge, address).closed.next(), address)
        }
        assertTrue(server.clients.isEmpty())
    }

    @Test
    fun aPageOfAnotherSiteIsRefused() {
        val bridge = bridge(Target("127.0.0.1", 9, tls = false))
        assertFailsWith<ExecutionException> { Browser(bridge, "127.0.0.1:9", origin = "https://evil.example") }
        fun status(path: String) = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()
            .send(HttpRequest.newBuilder(URI("http://127.0.0.1:${bridge.port}$path")).build(), HttpResponse.BodyHandlers.ofString()).statusCode()
        assertEquals(listOf(200, 404), listOf(status("/health"), status("/")))
    }

    @Test
    fun otherProtocolsAndFloodsEndTheConnection() {
        val server = FakeServer()
        val bridge = bridge(Target("127.0.0.1", server.port, tls = false))
        fun joined() = Browser(bridge, "127.0.0.1:${server.port}").also { it.messages.next() }
        assertEquals(End.BadMessage.code, joined().run { send("EHLO me"); closed.next() })
        assertEquals(End.BadMessage.code, joined().run { send(HELLO); send("""{"TLS": {"startTLS": "send"}}"""); closed.next() })
        assertEquals(End.TooMany.code, joined().run { send(HELLO); send("{\"List\": null}\n".repeat(300)); closed.next() })
    }

    @Test
    fun oneAddressGetsOnlyItsShare() {
        val server = FakeServer()
        val address = "127.0.0.1:${server.port}"
        val bridge = bridge(Target("127.0.0.1", server.port, tls = false)) { it.copy(maxPerAddress = 2) }
        repeat(2) { Browser(bridge, address).messages.next() }
        assertEquals(End.TooMany.code, Browser(bridge, address).closed.next())
        assertEquals(2, bridge.openConnections, "a refused browser takes no place")
    }

    @Test
    fun aFailedDialNamesItsReason() {
        val closedPort = ServerSocket(0).use { it.localPort }
        val bridge = bridge(Target("127.0.0.1", closedPort, tls = false), Target("nobody.invalid", 8999))
        assertEquals(End.ServerRefused.code, Browser(bridge, "127.0.0.1:$closedPort").closed.next())
        assertEquals(End.ServerNotFound.code, Browser(bridge, "nobody.invalid:8999").closed.next())
        waitUntil { bridge.openConnections == 0 }
    }

    @Test
    fun aServerThatHangsUpEndsTheBrowserConnection() {
        val server = FakeServer()
        val browser = Browser(bridge(Target("127.0.0.1", server.port, tls = false)), "127.0.0.1:${server.port}")
        browser.messages.next()
        server.clients.next().close()
        assertEquals(End.ServerClosed.code, browser.closed.next())
    }

    private fun waitUntil(met: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!met()) { check(System.nanoTime() < end) { "still not met after 5 seconds" }; Thread.sleep(10) }
    }

    private class Certificate(val server: SSLContext, val trust: TrustManagerFactory)

    private companion object {
        /** A certificate for the name localhost, made once with the keytool of the JDK. */
        val certificate: Certificate by lazy {
            val file = Files.createTempDirectory("bridge-test").resolve("keys.p12")
            val secret = "bridge-test"
            val made = ProcessBuilder(
                System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-alias", "test", "-keyalg", "EC", "-dname", "CN=localhost",
                "-ext", "SAN=dns:localhost", "-validity", "2", "-storetype", "PKCS12", "-keystore", "$file", "-storepass", secret,
            ).inheritIO().start().waitFor()
            check(made == 0) { "keytool failed" }
            val keys = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(file).use { load(it, secret.toCharArray()) } }
            val own = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, secret.toCharArray()) }
            val trusted = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("test", keys.getCertificate("test")) }
            Certificate(
                SSLContext.getInstance("TLS").apply { init(own.keyManagers, null, null) },
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(trusted) },
            )
        }
    }
}
