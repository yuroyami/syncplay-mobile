package app.protocol.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * How the web app reaches a Syncplay server. A server that takes only TCP needs the bridge (the
 * webBridge module), which takes the WebSocket of a browser and dials the server.
 *
 * The page names its bridge in `<meta name="synkplay-bridge">`. This code is common, not web code,
 * so that the desktop tests run it.
 */
internal object WebSocketBridge {

    /** The address that asks [bridge] for a server. Null when the page names no usable bridge. */
    fun url(bridge: String?, host: String, port: Int): String? {
        val base = bridge?.trim()?.trimEnd('/')?.takeIf { it.startsWith("wss://") || it.startsWith("ws://") } ?: return null
        return "$base/?server=${bracketed(host)}:$port"
    }

    /** The address of a server that takes a WebSocket itself, such as the app's built-in server. */
    fun directUrl(pageIsSecure: Boolean, host: String, port: Int): String =
        "${if (pageIsSecure) "wss" else "ws"}://${bracketed(host)}:$port"

    /**
     * The bridge that runs next to a Syncplay server, on the server's own host and the https port.
     * People set it up at this path (docs/WEB_BRIDGE.md), so the path can never change.
     */
    fun serverBridgeUrl(host: String, port: Int): String =
        "wss://${bracketed(host)}/synkplay-bridge/?server=${bracketed(host)}:$port"

    /** An IPv6 address needs brackets before a port. */
    private fun bracketed(host: String): String = if (':' in host && !host.startsWith("[")) "[$host]" else host

    /**
     * The first message of the bridge, `{"Bridge": {"encrypted": true}}`: the server is connected.
     * Returns whether the bridge encrypts its link to the server, or null for any other message.
     */
    fun readyMessage(line: String): Boolean? = runCatching {
        Json.parseToJsonElement(line).jsonObject["Bridge"]?.jsonObject?.get("encrypted")?.jsonPrimitive?.booleanOrNull
    }.getOrNull()

    /** The close code of a server that the bridge may not dial. */
    const val SERVER_NOT_ALLOWED = 4403

    /** The reason behind a close code of the bridge (`End` in BrowserLink.kt), or null when it names none. */
    fun failureOf(closeCode: Int): ConnectionFailure? = when (closeCode) {
        SERVER_NOT_ALLOWED -> ConnectionFailure.NotOnBridge
        4501 -> ConnectionFailure.NameNotFound
        4502 -> ConnectionFailure.Refused
        4504 -> ConnectionFailure.TimedOut
        4525 -> ConnectionFailure.Encryption
        else -> null
    }
}

/** The bridge ended the connection before the server took it, or no bridge answered. */
internal class BridgeFailure(val closeCode: Int) : Exception("The bridge closed the connection with code $closeCode") {

    /** Whether a bridge chose the code. A browser reports a missing bridge as [NO_ANSWER]. */
    val isFromBridge: Boolean get() = closeCode in 4000..4999

    companion object {
        /** The code that a browser gives to a WebSocket that never opened. */
        const val NO_ANSWER = 1006
    }
}
