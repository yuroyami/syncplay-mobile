package app.voice.lab

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class LabPacketTest {

    @Test
    fun aSoundPacketRoundTrips() {
        val payload = ByteArray(80) { (it * 3).toByte() }
        val buffer = ByteArray(LabPacket.MAX_BYTES)
        val length = LabPacket.Sound(0xFFFF_FFF0L, payload).write(buffer)
        assertEquals(85, length)
        val read = assertIs<LabPacket.Sound>(LabPacket.read(buffer, length))
        assertEquals(0xFFFF_FFF0L, read.timestamp)
        assertContentEquals(payload, read.payload)
    }

    @Test
    fun aShortPacketIsIgnored() {
        val buffer = ByteArray(LabPacket.MAX_BYTES)
        LabPacket.Sound(960, ByteArray(80)).write(buffer)
        listOf(0, 1, 4).forEach { assertNull(LabPacket.read(buffer, it), "$it bytes") }
        LabPacket.Ping(123_456_789L).write(buffer)
        assertNull(LabPacket.read(buffer, 4))
    }

    @Test
    fun theOtherTypesRoundTrip() {
        val buffer = ByteArray(LabPacket.MAX_BYTES)
        assertEquals(LabPacket.TalkEnd, LabPacket.read(buffer, LabPacket.TalkEnd.write(buffer)))
        assertEquals(LabPacket.Ping(-5L), LabPacket.read(buffer, LabPacket.Ping(-5L).write(buffer)))
        assertEquals(LabPacket.Pong(1L shl 40), LabPacket.read(buffer, LabPacket.Pong(1L shl 40).write(buffer)))
        buffer[0] = 9
        assertNull(LabPacket.read(buffer, 9))
    }
}
