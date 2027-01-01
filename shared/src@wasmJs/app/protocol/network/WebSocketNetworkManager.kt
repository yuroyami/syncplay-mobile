package app.protocol.network

import app.preferences.Preferences.TLS_REQUIRED
import app.preferences.value
import app.protocol.models.ConnectionState
import app.utils.loggy
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.WebSocket
import org.w3c.dom.events.Event
import kotlin.time.Duration

/**
 * The Syncplay protocol over a WebSocket, because a browser tab cannot open a TCP socket. A
 * network manager carries the Syncplay protocol lines between the room and the server.
 *
 * The lines are the same as on every other transport: one JSON object each, with CRLF at the end.
 * One WebSocket message can hold several lines, so inbound text is split on newlines.
 *
 * **Servers.** The official servers and Syncplay PC take only TCP. For them, the page names a
 * bridge (see [WebSocketBridge]). When that bridge may not connect to a server, a page over https
 * looks for a bridge at the server itself (see [WebSocketRoute]). The app's own hosted server takes a
 * WebSocket on its TCP port, so a page over http, or a page without a bridge, dials it directly. A
 * page over https cannot: that server has no certificate that a browser trusts.
 *
 * **Encryption.** The page's scheme and the bridge decide it before the first protocol line, so
 * [supportsTLS] is false and there is no upgrade inside the connection.
 */
class WebSocketNetworkManager(viewmodel: app.room.RoomViewmodel) : NetworkManager(viewmodel) {

    override val engine = NetworkEngine.WEBSOCKET

    private var socket: WebSocket? = null

    /** The socket that finished its dial, so that a failed dial is reported once. */
    private var dialled: WebSocket? = null

    /** One for the whole room, because it remembers that the server has a bridge. */
    private val route = WebSocketRoute(bridgeOfPage(), pageIsSecure(), ::open)

    override suspend fun connectSocket() {
        terminateExistingConnection()
        val safe = route.connect(viewmodel.session.serverHost, viewmodel.session.serverPort)
        if (TLS_REQUIRED.value() && !safe) {
            terminateExistingConnection()
            throw BridgeFailure(ENCRYPTION_MISSING)
        }
        encrypted.value = safe
    }

    /**
     * Opens [url] and returns whether the whole way to the server is encrypted. A [bridged] socket
     * is open only when the bridge says that it reached the server. The other side has to answer
     * within [answersWithin]. The bridge can need longer than that to reach the server.
     */
    private suspend fun open(url: String, bridged: Boolean, answersWithin: Duration): Boolean {
        val secure = url.startsWith("wss://")
        val answered = CompletableDeferred<Unit>()
        val opened = CompletableDeferred<Boolean>()
        // The browser throws on an address that is no URL, such as a server name with a space.
        val ws = runCatching { WebSocket(url) }.getOrElse { throw notAnswered(bridged) }
        ws.onopen = { _: Event ->
            answered.complete(Unit)
            if (!bridged) opened.complete(secure)
        }
        ws.onmessage = { event ->
            val payload = event.asDynamicText()
            if (payload != null) {
                if (opened.isCompleted) {
                    receive(ws, payload)
                } else {
                    val bridgeEncrypts = WebSocketBridge.readyMessage(payload)
                    if (bridgeEncrypts != null) opened.complete(secure && bridgeEncrypts)
                }
            }
        }
        ws.onerror = { _: Event ->
            // The close event follows and carries the code of the bridge.
            if (!bridged) opened.completeExceptionally(SocketGoneException())
        }
        ws.onclose = { event: Event ->
            val failure = if (bridged) BridgeFailure(jsCloseCode(event)) else SocketGoneException()
            answered.completeExceptionally(failure)
            opened.completeExceptionally(failure)
            lost(ws)
        }
        socket = ws
        withTimeoutOrNull(answersWithin) { answered.await() } ?: run {
            terminateExistingConnection()
            throw notAnswered(bridged)
        }
        return opened.await().also { dialled = ws }
    }

    private fun notAnswered(bridged: Boolean): Exception =
        if (bridged) BridgeFailure(BridgeFailure.NO_ANSWER) else SocketGoneException()

    private fun receive(ws: WebSocket, payload: String) {
        for (line in payload.split("\n")) {
            val trimmed = line.trim('\r', '\n', ' ')
            // The same 64 KiB cap as the TCP transports: a longer line is not the Syncplay protocol.
            if (trimmed.length > MAX_LINE_CHARS) {
                loggy("Closing a WebSocket that sent a line of ${trimmed.length} characters.")
                val _ = runCatching { ws.close() }
                break
            }
            if (trimmed.isNotEmpty()) handlePacket(trimmed)
        }
    }

    /**
     * Handles a socket that the other side closed after [connectSocket] returned. A close during
     * the dial fails [connectSocket] instead, and [connect] reports it, so it is not reported here.
     */
    private fun lost(ws: WebSocket) {
        if (socket !== ws) return
        socket = null
        when (state.value) {
            ConnectionState.CONNECTING -> if (dialled === ws) viewmodel.callback.onConnectionFailed()
            ConnectionState.CONNECTED -> viewmodel.callback.onDisconnected()
            else -> Unit
        }
    }

    override fun supportsTLS(): Boolean = false

    /** A page over https opens only encrypted sockets. [connectSocket] also checks the bridge's link to the server. */
    override fun encryptsItself(): Boolean = pageIsSecure()

    override suspend fun upgradeTls() {
        loggy("A TLS upgrade was requested on a WebSocket, where the page's scheme has already settled it.")
    }

    override fun terminateExistingConnection() {
        val ws = socket ?: return
        socket = null
        val _ = runCatching {
            ws.onopen = null
            ws.onmessage = null
            ws.onerror = null
            ws.onclose = null
            ws.close()
        }
    }

    /** Writes [s]. Nothing is written before the socket opens: [connectSocket] returns only then, and Hello comes after it. */
    override suspend fun writeActualString(s: String) {
        val ws = socket ?: throw SocketGoneException()
        if (ws.readyState != WebSocket.OPEN) throw SocketGoneException()
        ws.send(s)
    }

    private companion object {
        /** The longest line accepted, the same 64 KiB as the framers of the TCP transports. */
        const val MAX_LINE_CHARS = 65_536

        /** The code of the bridge for a server without encryption. */
        const val ENCRYPTION_MISSING = 4525
    }
}

private fun pageIsSecure(): Boolean = window.location.protocol == "https:"

/** The bridge that the page names, or null. The person who hosts the page writes it into index.html. */
private fun bridgeOfPage(): String? =
    document.querySelector("meta[name=synkplay-bridge]")?.getAttribute("content")?.takeIf { it.isNotBlank() }

/** A WebSocket frame is text or binary; this transport only sends and expects text. */
private fun org.w3c.dom.MessageEvent.asDynamicText(): String? = runCatching {
    jsMessageText(this)
}.getOrNull()?.takeIf { it.isNotEmpty() }

private fun jsMessageText(event: org.w3c.dom.MessageEvent): String =
    js("(typeof event.data === 'string' ? event.data : '')")

private fun jsCloseCode(event: Event): Int = js("(event.code || 0)")
