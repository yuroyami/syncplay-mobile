package app.voice.signal

import app.voice.protocol.Candidate
import app.voice.protocol.CandidateOrigin
import app.voice.protocol.ControlLine
import app.voice.protocol.Descriptor
import app.voice.protocol.VoiceEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The group rules: members answer a newcomer in name order, 5 seconds apart, until a sealed descriptor arrives. */
class VoiceGroupSignallingTest {

    private fun entry(n: Int) = VoiceEntry(ByteArray(32) { n.toByte() }).encode()
    private val v4 = Candidate(CandidateOrigin.Reflexive, byteArrayOf(203.toByte(), 0, 113, 1), 50_000)

    private class Out : SignallingOutput {
        val lines = mutableListOf<String>()
        val peers = mutableMapOf<String, Descriptor>()
        val sealed = mutableListOf<Pair<String, Int>>()
        override fun sendControlLine(text: String) { lines += text }
        override fun requestList() {}
        override fun peerDescriptor(name: String, entry: VoiceEntry, descriptor: Descriptor) { peers[name] = descriptor }
        override fun peerGone(name: String) { peers.remove(name) }
        override fun sealFor(newcomer: String, entry: VoiceEntry, session: Int) { sealed += newcomer to session }
    }

    private var now = 0L
    private val out = Out()

    private fun line(request: Boolean, session: Int = 1, sequence: Int = 1) =
        ControlLine.encode(Descriptor(request, false, session, sequence, listOf(v4)))

    /** [own] in a voice group with [members], each of whom already sent a line. */
    private fun group(own: String, vararg members: String): VoiceSignalling {
        val s = VoiceSignalling(own, entry(1), out, { now }, maxVoiceUsers = 5)
        val rows = mapOf(own to entry(1)) + members.mapIndexed { i, m -> m to entry(i + 2) } + ("zed" to entry(9))
        s.onList(rows)
        s.voiceOn(listOf(v4))
        s.onChat(own, out.lines.last())
        members.forEach {
            s.onChat(it, line(request = true))
            // The server echoes each own line, as in a real room.
            out.lines.lastOrNull()?.let { own -> s.onChat(ownName(s), own) }
        }
        // The setup joins answer each other too. Their seals count as delivered.
        members.forEach { s.delivered(it) }
        out.lines.clear()
        out.sealed.clear()
        return s
    }

    private fun ownName(s: VoiceSignalling) = s.ownName

    @Test
    fun theFirstMemberByNameAnswersAtOnce() {
        val s = group("amy", "bob")
        s.onChat("zed", line(request = true))
        assertEquals(1, out.lines.size)
        assertTrue(out.sealed.isEmpty(), "the first member answers in chat and seals nothing")
    }

    @Test
    fun aLaterMemberSealsAtOnceAndAnswersInChatAfterFiveSeconds() {
        val s = group("bob", "amy")
        s.onChat("zed", line(request = true, session = 3))
        assertEquals(emptyList(), out.lines)
        assertEquals(listOf("zed" to 3), out.sealed)
        now += 4_900; s.tick()
        assertEquals(emptyList(), out.lines)
        now += 200; s.tick()
        assertEquals(1, out.lines.size)
    }

    @Test
    fun aDeliveredSealStopsTheChatAnswer() {
        val s = group("bob", "amy")
        s.onChat("zed", line(request = true))
        s.delivered("zed")
        now += 20_000; s.tick()
        assertEquals(emptyList(), out.lines)
    }

    @Test
    fun theThirdMemberWaitsTenSeconds() {
        val s = group("cid", "amy", "bob")
        s.onChat("zed", line(request = true))
        now += 9_900; s.tick()
        assertEquals(emptyList(), out.lines)
        now += 200; s.tick()
        assertEquals(1, out.lines.size)
    }

    @Test
    fun aNewcomerTakesASealedDescriptorLikeAnAnswer() {
        val s = VoiceSignalling("zed", entry(9), out, { now }, maxVoiceUsers = 5)
        s.onList(mapOf("zed" to entry(9), "amy" to entry(2), "bob" to entry(3)))
        s.voiceOn(listOf(v4))
        s.onChat("zed", out.lines.last())
        val sealed = Descriptor(false, false, 4, 2, listOf(v4))
        s.onSealed("bob", sealed)
        assertEquals(sealed, out.peers["bob"])
    }

    @Test
    fun aLeftMemberCancelsItsPendingAnswer() {
        val s = group("bob", "amy")
        s.onChat("zed", line(request = true))
        s.onList(mapOf("bob" to entry(1), "amy" to entry(2)))
        now += 10_000; s.tick()
        assertEquals(emptyList(), out.lines)
    }

    @Test
    fun aFullAnswerForSomeoneElseIsIgnored() {
        val s = group("eve", "amy")
        s.onChat("amy", ControlLine.encode(Descriptor(false, true, 1, 1, emptyList())))
        assertEquals(null, s.problem, "eve already has an answer, so the full line is for another member")
    }
}
