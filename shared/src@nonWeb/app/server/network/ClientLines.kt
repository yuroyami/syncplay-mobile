package app.server.network

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readUTF8Line
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The protocol lines of one client of the Ktor server, over plain TCP or over the WebSocket of a
 * browser. The first line tells which one it is. The Netty servers do the same in WebSocketGate.
 */
internal class ClientLines(
    private val input: ByteReadChannel,
    private val output: ByteWriteChannel,
    private val maxLine: Int = 65_536,
) {
    private var started = false

    /** Set before the first line is handed out, so before the server answers anything. */
    private var browser: WebSocketReader? = null

    /** Lines that arrived in one message or read. */
    private val waiting = ArrayDeque<String>()

    /** The answer to a ping comes from the reading side, and must not land inside another frame. */
    private val writing = Mutex()

    /** The next line, or null at the end. Throws for a client that breaks the rules. */
    suspend fun read(): String? {
        val open = browser
        if (open != null) return readMessage(open)
        val line = input.readUTF8Line(maxLine) ?: return null
        if (started || !line.startsWith(WebSocketWire.HTTP_START)) {
            started = true
            return line
        }
        return openWebSocket(line)
    }

    private suspend fun openWebSocket(firstLine: String): String? {
        val request = StringBuilder(firstLine)
        while (true) {
            val header = input.readUTF8Line(WebSocketWire.MAX_REQUEST) ?: return null
            if (header.isEmpty()) break
            request.append("\r\n").append(header)
            if (request.length > WebSocketWire.MAX_REQUEST) throw WebSocketFault("a request that is too long")
        }
        val answer = WebSocketWire.answer(request.toString())
        writing.withLock { output.writeStringUtf8(answer ?: WebSocketWire.REFUSAL) }
        if (answer == null) return null
        val reader = WebSocketReader(maxLine)
        browser = reader
        return readMessage(reader)
    }

    private suspend fun readMessage(reader: WebSocketReader): String? {
        val buffer = ByteArray(READ_BYTES)
        while (waiting.isEmpty()) {
            val count = input.readAvailable(buffer, 0, buffer.size)
            if (count < 0) return null
            for (event in reader.read(buffer.copyOf(count))) when (event) {
                is WebSocketEvent.Text -> waiting += event.text.lines().filter { it.isNotBlank() }
                is WebSocketEvent.Ping -> writing.withLock { output.writeFully(WebSocketWire.pong(event.payload)) }
                WebSocketEvent.Close -> {
                    writing.withLock { output.writeFully(WebSocketWire.close()) }
                    return waiting.removeFirstOrNull()
                }
            }
        }
        return waiting.removeFirst()
    }

    suspend fun write(line: String) = writing.withLock {
        if (browser == null) output.writeStringUtf8(line + "\r\n") else output.writeFully(WebSocketWire.text(line + "\r\n"))
    }

    private companion object {
        const val READ_BYTES = 4 * 1024
    }
}
