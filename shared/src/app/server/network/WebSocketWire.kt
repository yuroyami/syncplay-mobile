package app.server.network

import org.kotlincrypto.hash.sha1.SHA1
import kotlin.io.encoding.Base64

/**
 * The server side of a WebSocket (RFC 6455), as far as the Syncplay protocol needs it. A browser
 * cannot open a TCP socket, so the built-in server also takes a WebSocket on its one port. The
 * lines inside are the same.
 */
internal object WebSocketWire {

    /** How a browser starts. A Syncplay client starts with a JSON object instead. */
    const val HTTP_START = "GET "

    /** The longest HTTP request accepted, headers included. */
    const val MAX_REQUEST = 8 * 1024

    private const val KEY_SUFFIX = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

    /** The answer that turns the connection into a WebSocket, or null when [request] asks for no WebSocket. */
    fun answer(request: String): String? {
        val headers = request.lineSequence().drop(1)
            .mapNotNull { line -> line.indexOf(':').takeIf { it > 0 }?.let { line.take(it).trim().lowercase() to line.substring(it + 1).trim() } }
            .toMap()
        if (!headers["upgrade"].equals("websocket", ignoreCase = true)) return null
        if (headers["sec-websocket-version"] != "13") return null
        val key = headers["sec-websocket-key"]?.takeIf { it.isNotEmpty() } ?: return null
        val accept = Base64.encode(SHA1().digest((key + KEY_SUFFIX).encodeToByteArray()))
        return "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
    }

    const val REFUSAL = "HTTP/1.1 400 Bad Request\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"

    fun text(line: String): ByteArray = frame(OP_TEXT, line.encodeToByteArray())

    fun pong(payload: ByteArray): ByteArray = frame(OP_PONG, payload)

    fun close(): ByteArray = frame(OP_CLOSE, ByteArray(0))

    /** One whole frame. A server never masks its frames. */
    private fun frame(opcode: Int, payload: ByteArray): ByteArray {
        val size = payload.size
        val head = when {
            size < 126 -> byteArrayOf((0x80 or opcode).toByte(), size.toByte())
            size <= 0xFFFF -> byteArrayOf((0x80 or opcode).toByte(), 126, (size shr 8).toByte(), size.toByte())
            else -> byteArrayOf(
                (0x80 or opcode).toByte(), 127, 0, 0, 0, 0,
                (size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte(),
            )
        }
        return head + payload
    }

    const val OP_CONTINUATION = 0
    const val OP_TEXT = 1
    const val OP_CLOSE = 8
    const val OP_PING = 9
    const val OP_PONG = 10
}

/** What a browser sent: a whole message, a ping to answer, or the end. */
internal sealed interface WebSocketEvent {
    class Text(val text: String) : WebSocketEvent
    class Ping(val payload: ByteArray) : WebSocketEvent
    data object Close : WebSocketEvent
}

/** The browser broke the WebSocket rules or sent too much, so its connection ends. */
internal class WebSocketFault(message: String) : Exception(message)

/**
 * Collects the bytes of one browser into events. A frame can arrive in pieces, and a message can
 * be split over several frames.
 */
internal class WebSocketReader(private val maxMessage: Int = 65_536) {
    private var held = ByteArray(0)
    private var message = ByteArray(0)
    private var inMessage = false

    /** Adds [bytes] and returns what they complete. Throws [WebSocketFault] for a connection to drop. */
    fun read(bytes: ByteArray): List<WebSocketEvent> {
        held += bytes
        val events = ArrayList<WebSocketEvent>()
        var at = 0
        while (true) {
            val next = frameAt(at, events)
            if (next < 0) break
            at = next
            if (events.lastOrNull() == WebSocketEvent.Close) break
        }
        held = held.copyOfRange(at, held.size)
        return events
    }

    /** Reads the frame that starts at [start] and returns where the next one starts, or -1 when bytes are missing. */
    private fun frameAt(start: Int, events: MutableList<WebSocketEvent>): Int {
        if (held.size - start < 2) return -1
        val first = held[start].toInt() and 0xFF
        val second = held[start + 1].toInt() and 0xFF
        if (first and 0x70 != 0) throw WebSocketFault("an extension that nobody agreed on")
        if (second and 0x80 == 0) throw WebSocketFault("a frame without a mask")
        val opcode = first and 0x0F
        val last = first and 0x80 != 0

        val lengthBytes = when (second and 0x7F) { 126 -> 2; 127 -> 8; else -> 0 }
        val maskAt = start + 2 + lengthBytes
        if (held.size < maskAt + MASK_BYTES) return -1
        var length = (second and 0x7F).toLong()
        if (lengthBytes > 0) {
            length = 0
            for (i in start + 2 until maskAt) length = (length shl 8) or (held[i].toLong() and 0xFF)
        }
        // A negative length is one with the highest bit set.
        if (length < 0 || length > maxMessage) throw WebSocketFault("a frame of $length bytes")
        val dataAt = maskAt + MASK_BYTES
        val end = dataAt + length.toInt()
        if (held.size < end) return -1
        val payload = ByteArray(length.toInt()) { i ->
            (held[dataAt + i].toInt() xor held[maskAt + i % MASK_BYTES].toInt()).toByte()
        }
        if (opcode >= WebSocketWire.OP_CLOSE && (!last || length > MAX_CONTROL)) throw WebSocketFault("a broken control frame")
        handle(opcode, last, payload, events)
        return end
    }

    private fun handle(opcode: Int, last: Boolean, payload: ByteArray, events: MutableList<WebSocketEvent>) {
        when (opcode) {
            WebSocketWire.OP_TEXT, WebSocketWire.OP_CONTINUATION -> {
                if ((opcode == WebSocketWire.OP_CONTINUATION) != inMessage) throw WebSocketFault("frames out of order")
                if (message.size + payload.size > maxMessage) throw WebSocketFault("a message that is too long")
                message += payload
                inMessage = !last
                if (last) {
                    events += WebSocketEvent.Text(message.decodeToString())
                    message = ByteArray(0)
                }
            }
            WebSocketWire.OP_CLOSE -> events += WebSocketEvent.Close
            WebSocketWire.OP_PING -> events += WebSocketEvent.Ping(payload)
            WebSocketWire.OP_PONG -> Unit
            else -> throw WebSocketFault("frame type $opcode")
        }
    }

    private companion object {
        const val MASK_BYTES = 4
        const val MAX_CONTROL = 125
    }
}
