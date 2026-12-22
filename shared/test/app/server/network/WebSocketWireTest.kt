package app.server.network

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The WebSocket rules that a browser holds the built-in server to (#218). */
class WebSocketWireTest {

    private fun request(vararg headers: String) = (listOf("GET / HTTP/1.1", "Host: localhost") + headers).joinToString("\r\n")

    /** A frame as a browser sends it, with a mask. */
    private fun frame(text: String, opcode: Int = 1, last: Boolean = true): ByteArray {
        val data = text.encodeToByteArray()
        val mask = byteArrayOf(1, 2, 3, 4)
        val size = if (data.size < 126) byteArrayOf((0x80 or data.size).toByte())
        else byteArrayOf((0x80 or 126).toByte(), (data.size shr 8).toByte(), data.size.toByte())
        val masked = ByteArray(data.size) { (data[it].toInt() xor mask[it % 4].toInt()).toByte() }
        return byteArrayOf(((if (last) 0x80 else 0) or opcode).toByte()) + size + mask + masked
    }

    private fun List<WebSocketEvent>.texts() = filterIsInstance<WebSocketEvent.Text>().map { it.text }

    @Test
    fun theAnswerCarriesTheKeyOfTheStandardsExample() {
        val answer = WebSocketWire.answer(
            request("Upgrade: websocket", "Connection: Upgrade", "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==", "Sec-WebSocket-Version: 13"),
        )
        assertTrue(answer!!.contains("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo=\r\n"), answer)
        assertTrue(answer.startsWith("HTTP/1.1 101 ") && answer.endsWith("\r\n\r\n"))
    }

    @Test
    fun aPlainPageRequestIsNoWebSocket() {
        assertNull(WebSocketWire.answer(request()))
        assertNull(WebSocketWire.answer(request("Upgrade: websocket", "Sec-WebSocket-Version: 13")))
    }

    @Test
    fun aFrameThatArrivesByteByByteIsOneMessage() {
        val reader = WebSocketReader()
        val long = "é".repeat(200)
        val events = (frame("one") + frame(long)).flatMap { reader.read(byteArrayOf(it)) }
        assertEquals(listOf("one", long), events.texts())
    }

    @Test
    fun aMessageInSeveralFramesIsJoinedAroundAPing() {
        val events = WebSocketReader().read(frame("ab", last = false) + frame("hi", opcode = 9) + frame("cd", opcode = 0))
        assertContentEquals("hi".encodeToByteArray(), (events[0] as WebSocketEvent.Ping).payload)
        assertEquals(listOf("abcd"), events.texts())
    }

    @Test
    fun aBrokenOrHugeFrameEndsTheConnection() {
        assertFailsWith<WebSocketFault> { WebSocketReader().read(byteArrayOf(0x81.toByte(), 2, 65, 66)) }
        assertFailsWith<WebSocketFault> { WebSocketReader(maxMessage = 200).read(frame("x".repeat(201))) }
        assertFailsWith<WebSocketFault> { WebSocketReader(maxMessage = 200).read(frame("x".repeat(150), last = false) + frame("x".repeat(150), opcode = 0)) }
        val endless = byteArrayOf(0x81.toByte(), 0xFF.toByte()) + ByteArray(8) { 0xFF.toByte() } + ByteArray(4)
        assertFailsWith<WebSocketFault> { WebSocketReader().read(endless) }
    }

    @Test
    fun aLongLineOfTheServerStatesItsLengthInTwoBytes() {
        val frame = WebSocketWire.text("x".repeat(300))
        assertContentEquals(byteArrayOf(0x81.toByte(), 126, 1, 44), frame.copyOf(4))
        assertEquals(304, frame.size)
    }
}
