package app.voice.protocol

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceWireTest {

    private val key = ByteArray(32) { (it + 1).toByte() }

    @Test
    fun theVoiceEntryIs44Characters() {
        val text = VoiceEntry(key).encode()
        assertEquals(44, text.length)
        assertEquals(VoiceEntry(key), VoiceEntry.decode(text))
    }

    @Test
    fun aVoiceEntryOfAnotherVersionOrLengthIsRefused() {
        val bytes = byteArrayOf(2) + key
        assertNull(VoiceEntry.decode(Base64Url.encode(bytes)))
        assertNull(VoiceEntry.decode(Base64Url.encode(byteArrayOf(1) + key.copyOf(31))))
        assertNull(VoiceEntry.decode("not base64 !"))
    }

    private val ipv4 = Candidate(CandidateOrigin.Reflexive, byteArrayOf(203.toByte(), 0, 113, 7), 50_001)
    private val ipv6 = Candidate(CandidateOrigin.Host, ByteArray(16) { (0x20 + it).toByte() }, 443)

    @Test
    fun theControlLineLengthsMatchTheSpec() {
        assertEquals(26, ControlLine.encode(Descriptor(request = true, session = 1, sequence = 1, candidates = listOf(ipv4))).length)
        assertEquals(42, ControlLine.encode(Descriptor(request = false, session = 1, sequence = 1, candidates = listOf(ipv6))).length)
        assertEquals(51, ControlLine.encode(Descriptor(request = true, session = 1, sequence = 1, candidates = listOf(ipv4, ipv6))).length)
    }

    @Test
    fun aDescriptorRoundTripsThroughTheControlLine() {
        val descriptor = Descriptor(request = true, full = false, session = 0xFFFE, sequence = 7, candidates = listOf(ipv4, ipv6))
        val line = ControlLine.encode(descriptor)
        assertTrue(line.startsWith("[voice] "))
        assertEquals(descriptor, ControlLine.parse(line))
    }

    @Test
    fun theDescriptorBytesAreExact() {
        val bytes = Descriptor(request = true, full = true, session = 0x0102, sequence = 0x0304, candidates = listOf(ipv4)).toBytes()
        assertContentEquals(
            byteArrayOf(1, 3, 1, 2, 3, 4, 0x14, 203.toByte(), 0, 113, 7, 0xC3.toByte(), 0x51),
            bytes,
        )
    }

    @Test
    fun aFullAnswerHasNoCandidates() {
        val full = Descriptor(request = false, full = true, session = 3, sequence = 1, candidates = emptyList())
        assertEquals(full, ControlLine.parse(ControlLine.encode(full)))
    }

    @Test
    fun brokenOrForeignLinesAreNotControlLines() {
        val good = ControlLine.encode(Descriptor(request = true, session = 1, sequence = 1, candidates = listOf(ipv4)))
        assertNull(ControlLine.parse(good.dropLast(1)), "a cut candidate")
        assertNull(ControlLine.parse("[voice] hello there"))
        assertNull(ControlLine.parse("[voice]"))
        assertNull(ControlLine.parse("voice " + good.removePrefix("[voice] ")))
        assertNull(ControlLine.parse(" $good"))
        assertNull(ControlLine.parse("[voice] " + Base64Url.encode(byteArrayOf(9, 0, 0, 1, 0, 1))), "unknown version")
        assertNull(ControlLine.parse("[voice] " + Base64Url.encode(byteArrayOf(1, 0, 0, 1, 0, 1, 0x15, 1, 2, 3, 4, 5, 6))), "unknown family")
    }

    @Test
    fun anUnknownOriginIsSkippedButTheRestIsRead() {
        val bytes = byteArrayOf(1, 0, 0, 1, 0, 1, 0x74, 1, 2, 3, 4, 0, 9) + ipv4.toBytes()
        val parsed = ControlLine.parse("[voice] " + Base64Url.encode(bytes))
        assertEquals(listOf(ipv4), parsed?.candidates)
    }

    @Test
    fun unknownFlagBitsAreIgnored() {
        val bytes = byteArrayOf(1, 0xF1.toByte(), 0, 1, 0, 1)
        val parsed = ControlLine.parse("[voice] " + Base64Url.encode(bytes))
        assertEquals(Descriptor(request = true, full = false, session = 1, sequence = 1, candidates = emptyList()), parsed)
    }

    @Test
    fun candidatesAreAddedWhileTheLineFits() {
        val all = listOf(ipv4, ipv6, ipv4.copy(port = 2))
        val fit = ControlLine.fit(Descriptor(request = true, session = 1, sequence = 1, candidates = all), maxLength = 50)
        assertEquals(listOf(ipv4), fit.sent.candidates)
        assertEquals(listOf(ipv6, ipv4.copy(port = 2)), fit.leftOut)
        val none = ControlLine.fit(Descriptor(request = true, session = 1, sequence = 1, candidates = all), maxLength = 20)
        assertEquals(emptyList(), none.sent.candidates)
    }

    @Test
    fun theHeaderIs13BytesBigEndian() {
        val out = ByteArray(PacketHeader.SIZE)
        PacketHeader(PacketType.Sound, linkId = 0x0A0B0C0D, counter = 0x0102030405060708).write(out, 0)
        assertContentEquals(byteArrayOf(3, 10, 11, 12, 13, 1, 2, 3, 4, 5, 6, 7, 8), out)
        assertEquals(PacketHeader(PacketType.Sound, 0x0A0B0C0D, 0x0102030405060708), PacketHeader.read(out, 0, out.size))
        assertNull(PacketHeader.read(out, 0, 12))
        out[0] = 99
        assertNull(PacketHeader.read(out, 0, 13))
    }

    @Test
    fun theBodiesRoundTrip() {
        val bodies = listOf(
            Body.Probe(probeId = 0xFFFF_FFFFL, nominate = true),
            Body.ProbeReply(probeId = 5),
            Body.Sound(timestamp = 0xFFFF_FFF0L, opus = byteArrayOf(1, 2, 3)),
            Body.State(mode = VoiceMode.Speak, event = StateEvent.TalkEnd, timestamp = 960, received = 100, lost = 3),
            Body.Relay(RelayKind.Forward, user = "Alice", session = 4, sequence = 9, blob = byteArrayOf(7, 7)),
            Body.Relay(RelayKind.Delivered, user = "Bob", session = 4, sequence = 9, blob = ByteArray(0)),
        )
        bodies.forEach { body ->
            val bytes = body.toBytes()
            assertEquals(body, Body.read(body.type, bytes, 0, bytes.size), body.toString())
        }
    }

    @Test
    fun aShortOrBrokenBodyIsRefused() {
        assertNull(Body.read(PacketType.Probe, ByteArray(4), 0, 4))
        assertNull(Body.read(PacketType.Sound, ByteArray(4), 0, 4), "a sound needs at least one opus byte")
        assertNull(Body.read(PacketType.State, ByteArray(9), 0, 9))
        val relay = Body.Relay(RelayKind.Forward, "Alice", 1, 1, byteArrayOf(1)).toBytes()
        assertNull(Body.read(PacketType.Relay, relay, 0, 3), "the name is cut")
    }
}
