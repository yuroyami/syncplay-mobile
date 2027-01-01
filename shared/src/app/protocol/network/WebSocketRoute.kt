package app.protocol.network

import app.utils.loggy
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The way of one room of the web app to its Syncplay server. A browser can open only a WebSocket, so
 * a bridge (the webBridge module) has to stand in between.
 *
 * The page asks its own bridge first, which serves only the servers in its list. For another server,
 * the page then asks the bridge that the people behind that server run next to it, as
 * docs/WEB_BRIDGE.md tells them.
 *
 * [open] opens an address and returns whether the whole way to the server is encrypted. When
 * `bridged` is true, it throws [BridgeFailure] if the bridge does not answer within the given time,
 * or ends the connection before the server took it.
 */
internal class WebSocketRoute(
    private val pageBridge: String?,
    private val pageIsSecure: Boolean,
    private val open: suspend (address: String, bridged: Boolean, answersWithin: Duration) -> Boolean,
) {
    /** True once the server's bridge has answered. A later failure there is temporary, so the room keeps trying. */
    private var serverHasBridge = false

    suspend fun connect(host: String, port: Int): Boolean {
        if (serverHasBridge) return open(WebSocketBridge.serverBridgeUrl(host, port), true, Duration.INFINITE)
        val direct = WebSocketBridge.directUrl(pageIsSecure, host, port)
        val bridge = WebSocketBridge.url(pageBridge, host, port) ?: return open(direct, false, Duration.INFINITE)
        return try {
            open(bridge, true, Duration.INFINITE)
        } catch (refusal: BridgeFailure) {
            when {
                refusal.closeCode != WebSocketBridge.SERVER_NOT_ALLOWED -> throw refusal
                pageIsSecure -> askServerBridge(host, port, refusal)
                else -> {
                    loggy("The bridge may not connect to this server, so the page dials it")
                    open(direct, false, Duration.INFINITE)
                }
            }
        }
    }

    /** Without a bridge at the server, the [refusal] of the page's bridge stands, and it ends the retries. */
    private suspend fun askServerBridge(host: String, port: Int, refusal: BridgeFailure): Boolean {
        loggy("The bridge may not connect to this server, so the page looks for a bridge at the server")
        return try {
            open(WebSocketBridge.serverBridgeUrl(host, port), true, FIRST_ANSWER).also { serverHasBridge = true }
        } catch (failure: BridgeFailure) {
            if (!failure.isFromBridge) throw refusal
            serverHasBridge = failure.closeCode != WebSocketBridge.SERVER_NOT_ALLOWED
            throw failure
        }
    }

    private companion object {
        /** Many firewalls drop a connection without an answer. Then the person should not wait for the whole dial. */
        val FIRST_ANSWER = 5.seconds
    }
}
