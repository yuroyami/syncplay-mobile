package app.voice.signal

import app.voice.protocol.Candidate
import app.voice.protocol.CandidateOrigin
import app.voice.protocol.ControlLine
import app.voice.protocol.Descriptor
import app.voice.protocol.VoiceEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceSignallingTest {

    private fun key(n: Int) = ByteArray(32) { n.toByte() }
    private fun entry(n: Int) = VoiceEntry(key(n)).encode()
    private val v4 = Candidate(CandidateOrigin.Reflexive, byteArrayOf(203.toByte(), 0, 113, 1), 50_000)
    private val v6 = Candidate(CandidateOrigin.Host, ByteArray(16) { 0x20 }, 50_000)

    private class Out : SignallingOutput {
        val lines = mutableListOf<String>()
        var listRequests = 0
        val peers = mutableMapOf<String, Descriptor>()
        val gone = mutableListOf<String>()
        override fun sendControlLine(text: String) { lines += text }
        override fun requestList() { listRequests++ }
        override fun peerDescriptor(name: String, entry: VoiceEntry, descriptor: Descriptor) { peers[name] = descriptor }
        override fun peerGone(name: String) { gone += name; peers.remove(name) }
    }

    private var now = 0L
    private val out = Out()
    private fun signalling(name: String = "me", maxUsers: Int = 2) =
        VoiceSignalling(ownName = name, ownEntry = entry(1), output = out, clock = { now }, maxVoiceUsers = maxUsers)

    private fun VoiceSignalling.ready(vararg others: Pair<String, String?>) =
        onList(mapOf(ownName to ownEntry) + others.toMap())

    private fun line(request: Boolean, session: Int = 1, sequence: Int = 1, full: Boolean = false, vararg c: Candidate) =
        ControlLine.encode(Descriptor(request, full, session, sequence, c.toList()))

    @Test
    fun theOwnRowCheckPasses() {
        val s = signalling()
        s.ready("bob" to entry(2))
        assertEquals(EntryStatus.Ok, s.entryStatus)
    }

    @Test
    fun aServerThatDropsTheEntryMakesVoiceUnavailable() {
        val s = signalling()
        s.onList(mapOf("me" to null, "bob" to null))
        assertEquals(EntryStatus.Dropped, s.entryStatus)
        assertEquals(0, out.listRequests)
    }

    @Test
    fun aMissingRowAsksForOneMoreList() {
        val s = signalling()
        s.onList(mapOf("bob" to entry(2)))
        assertEquals(1, out.listRequests)
        assertEquals(EntryStatus.Unknown, s.entryStatus)
        s.onList(mapOf("bob" to entry(2)))
        assertEquals(1, out.listRequests)
        assertEquals(EntryStatus.Dropped, s.entryStatus)
    }

    @Test
    fun voiceOnSendsARequestOnlyWhenAnotherMemberCanDoVoice() {
        val s = signalling()
        s.ready()
        s.voiceOn(listOf(v4))
        assertEquals(emptyList(), out.lines)
        s.ready("carol" to entry(3))
        assertEquals(listOf(line(true, 1, 1, false, v4)), out.lines)
    }

    // ---- A member without voice stops every control line on a server without relay ----

    @Test
    fun aMemberWithoutVoiceStopsTheRequest() {
        val s = signalling()
        s.ready("bob" to entry(2), "pat" to null)
        s.voiceOn(listOf(v4))
        assertEquals(emptyList(), out.lines)
        assertEquals(listOf("pat"), s.waitingFor)
    }

    @Test
    fun aMemberWithoutVoiceStopsTheAnswerButTheRequestIsStillStored() {
        val s = signalling()
        s.ready("bob" to entry(2), "pat" to null)
        s.voiceOn(listOf(v4))
        assertTrue(s.onChat("bob", line(true, 1, 1, false, v6)), "the line is still hidden")
        assertEquals(listOf(v6), out.peers["bob"]?.candidates)
        assertEquals(emptyList(), out.lines)
    }

    @Test
    fun aMemberWithoutVoiceStopsTheRetries() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        assertEquals(1, out.lines.size)
        s.onMembers(mapOf("me" to s.ownEntry, "bob" to entry(2), "pat" to null))
        now = 3_000; s.tick()
        now = 6_000; s.tick()
        now = 9_000; s.tick()
        assertEquals(1, out.lines.size)
        assertNull(s.problem, "a held back retry is not a lost line")
        assertEquals(listOf("pat"), s.waitingFor)
    }

    @Test
    fun aMemberWithoutVoiceStopsTheFollowUpAndANewDescriptor() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.chatLimit = 45
        s.voiceOn(listOf(v4, v6))
        s.onChat("me", out.lines.last())
        s.onMembers(mapOf("me" to s.ownEntry, "bob" to entry(2), "pat" to null))
        s.noPathYet()
        s.updateCandidates(listOf(v4.copy(port = 1234)))
        assertEquals(1, out.lines.size)
    }

    @Test
    fun aMemberWithoutVoiceStopsTheGroupAnswer() {
        val s = signalling(name = "bob", maxUsers = 5)
        s.ready("anna" to entry(2), "carol" to entry(3))
        s.voiceOn(listOf(v4))
        s.onChat("bob", out.lines.last())
        s.onChat("anna", line(false, 1, 1, false, v6))
        s.onChat("carol", line(false, 1, 1, false, v6))
        s.ready("anna" to entry(2), "carol" to entry(3), "dave" to entry(4), "pat" to null)
        s.onChat("dave", line(true, 1, 1, false, v6))
        now = 5_000; s.tick()
        assertEquals(1, out.lines.size, "bob's answer to dave waits")
        s.ready("anna" to entry(2), "carol" to entry(3), "dave" to entry(4))
        assertEquals(line(true, 1, 2, false, v4), out.lines.last(), "the descriptor goes once pat leaves")
    }

    @Test
    fun aMemberWithoutVoiceStopsTheFullAnswer() {
        val s = signalling(name = "anna")
        s.ready("bob" to entry(2), "carol" to entry(3))
        s.voiceOn(listOf(v4))
        s.onChat("anna", out.lines.last())
        s.onChat("bob", line(true, 1, 1, false, v6))
        val before = out.lines.size
        s.onMembers(mapOf("anna" to s.ownEntry, "bob" to entry(2), "carol" to entry(3), "pat" to null))
        s.onChat("carol", line(true, 1, 1, false, v6))
        assertEquals(before, out.lines.size)
        assertEquals(emptyList(), s.waitingFor, "a full answer is not a line that the own voice needs")
    }

    @Test
    fun aLinkThatIsUpStaysUpWhenAMemberWithoutVoiceJoins() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("me", out.lines.last())
        s.onChat("bob", line(false, 1, 1, false, v6))
        s.onMembers(mapOf("me" to s.ownEntry, "bob" to entry(2), "pat" to null))
        now = 60_000; s.tick()
        assertEquals(listOf(v6), out.peers["bob"]?.candidates)
        assertEquals(emptyList(), out.gone)
        assertEquals(emptyList(), s.waitingFor, "nothing waits while the link works")
    }

    @Test
    fun theDescriptorGoesWhenTheLastMemberWithoutVoiceLeaves() {
        val s = signalling()
        s.ready("bob" to entry(2), "pat" to null, "quinn" to null)
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(true, 1, 1, false, v6))
        s.ready("bob" to entry(2), "quinn" to null)
        assertEquals(emptyList(), out.lines)
        assertEquals(listOf("quinn"), s.waitingFor)
        s.onMembers(mapOf("me" to s.ownEntry, "bob" to entry(2)))
        assertEquals(listOf(line(true, 1, 2, false, v4)), out.lines, "a request with the next sequence number")
        assertEquals(emptyList(), s.waitingFor)
        assertTrue(s.onChat("me", out.lines.last()))
        now = 10_000; s.tick()
        assertEquals(1, out.lines.size, "the echo ends the retries as before")
    }

    @Test
    fun aloneWithAMemberWithoutVoiceNothingWaits() {
        val s = signalling()
        s.ready("pat" to null)
        s.voiceOn(listOf(v4))
        assertEquals(emptyList(), out.lines)
        assertEquals(emptyList(), s.waitingFor)
        s.ready()
        assertEquals(emptyList(), out.lines, "still alone, so nothing to send")
        s.ready("bob" to entry(2))
        assertEquals(listOf(line(true, 1, 1, false, v4)), out.lines)
    }

    @Test
    fun aRelayServerHasNoLimit() {
        val s = signalling()
        s.relay = true
        s.ready("bob" to entry(2), "pat" to null)
        s.voiceOn(listOf(v4))
        assertEquals(listOf(line(true, 1, 1, false, v4)), out.lines)
        assertEquals(emptyList(), s.waitingFor)
    }

    @Test
    fun theOwnLineIsSentAgainWithoutAnEcho() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        now = 2_999; s.tick()
        assertEquals(1, out.lines.size)
        now = 3_000; s.tick()
        assertEquals(2, out.lines.size)
        now = 6_000; s.tick()
        assertEquals(3, out.lines.size)
        now = 9_000; s.tick()
        assertEquals(3, out.lines.size)
        assertEquals(VoiceProblem.ControlLineLost, s.problem)
    }

    @Test
    fun theEchoStopsTheRetries() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        assertTrue(s.onChat("me", out.lines.last()), "the own echo is hidden")
        now = 10_000; s.tick()
        assertEquals(1, out.lines.size)
        assertNull(s.problem)
    }

    @Test
    fun aRequestGetsAnAnswerAndTheDescriptorIsStored() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("me", out.lines.last())
        assertTrue(s.onChat("bob", line(true, 1, 1, false, v6)))
        assertEquals(listOf(v6), out.peers["bob"]?.candidates)
        assertEquals(line(false, 1, 1, false, v4), out.lines.last())
    }

    @Test
    fun noAnswerWhenTheOwnDescriptorWentThroughAfterTheRequest() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(true, 1, 1, false, v6))
        s.onChat("me", out.lines.first())
        now = 1_000; s.tick()
        assertEquals(1, out.lines.size, "the request line itself carried the answer")
    }

    @Test
    fun withVoiceOffLinesAreHiddenAndNothingIsStored() {
        val s = signalling()
        s.ready("bob" to entry(2))
        assertTrue(s.onChat("bob", line(true, 1, 1, false, v6)))
        assertTrue(out.peers.isEmpty())
        assertTrue(out.lines.isEmpty())
        assertFalse(s.onChat("bob", "[voice] not a token!"), "a broken line is normal chat")
    }

    @Test
    fun theHigherNumbersWinAndEqualNumbersKeepTheFirst() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(false, 2, 1, false, v6))
        s.onChat("bob", line(false, 1, 9, false, v4))
        assertEquals(2, out.peers["bob"]?.session)
        s.onChat("bob", line(false, 2, 1, false, v4))
        assertEquals(listOf(v6), out.peers["bob"]?.candidates)
        s.onChat("bob", line(false, 2, 2, false, v4))
        assertEquals(listOf(v4), out.peers["bob"]?.candidates)
    }

    @Test
    fun aLineFromAnUnknownMemberWaitsForOneList() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        assertTrue(s.onChat("dan", line(false, 1, 1, false, v6)))
        assertEquals(1, out.listRequests)
        assertNull(out.peers["dan"])
        s.ready("bob" to entry(2), "dan" to entry(4))
        assertEquals(listOf(v6), out.peers["dan"]?.candidates)
    }

    @Test
    fun aRoomSwitchEndsTheSessionAndIgnoresLinesUntilTheNewList() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(false, 1, 1, false, v6))
        s.onRoomSwitch()
        assertEquals(listOf("bob"), out.gone)
        s.onChat("bob", line(true, 1, 1, false, v6))
        now = 5_000; s.tick()
        assertEquals(1, out.lines.size, "no retry and no answer after the switch")
        s.ready("carol" to entry(3))
        assertEquals(line(true, 2, 1, false, v4), out.lines.last(), "a new session in the new room")
    }

    @Test
    fun aMemberWhoLeavesIsDropped() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(false, 1, 1, false, v6))
        s.ready()
        assertEquals(listOf("bob"), out.gone)
    }

    @Test
    fun aNewKeyDropsTheOldDescriptors() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(false, 5, 1, false, v6))
        s.ready("bob" to entry(7))
        assertEquals(listOf("bob"), out.gone)
        s.onChat("bob", line(false, 1, 1, false, v4))
        assertEquals(listOf(v4), out.peers["bob"]?.candidates, "session 1 of the new connection counts")
    }

    @Test
    fun twoUsersWithOneKeyAreBothRefused() {
        val s = signalling()
        s.ready("bob" to entry(2), "eve" to entry(2))
        s.voiceOn(listOf(v4))
        s.onChat("bob", line(false, 1, 1, false, v6))
        assertNull(out.peers["bob"])
    }

    @Test
    fun theRateLimitKeepsTheNewestLine() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.voiceOn(listOf(v4))
        repeat(10) { i ->
            s.onChat("me", out.lines.last())
            s.updateCandidates(listOf(v4.copy(port = 1000 + i)))
        }
        assertEquals(6, out.lines.size)
        now = 60_000; s.tick()
        assertEquals(7, out.lines.size)
        assertEquals(ControlLine.parse(out.lines.last())?.candidates, listOf(v4.copy(port = 1009)))
    }

    @Test
    fun aThirdUserIsToldThatVoiceIsFull() {
        val s = signalling(name = "anna")
        s.ready("bob" to entry(2), "carol" to entry(3))
        s.voiceOn(listOf(v4))
        s.onChat("anna", out.lines.last())
        s.onChat("bob", line(true, 1, 1, false, v6))
        s.onChat("carol", line(true, 1, 1, false, v6))
        val answer = ControlLine.parse(out.lines.last())!!
        assertTrue(answer.full && answer.candidates.isEmpty(), "anna sorts first in the pair")
        assertNull(out.peers["carol"])
    }

    @Test
    fun aFullAnswerTellsTheRequesterThatVoiceIsFull() {
        val s = signalling(name = "carol")
        s.ready("anna" to entry(2), "bob" to entry(3))
        s.voiceOn(listOf(v4))
        s.onChat("anna", line(false, 1, 1, true))
        assertEquals(VoiceProblem.Full, s.problem)
    }

    @Test
    fun leftOutCandidatesFollowAfterTenSeconds() {
        val s = signalling()
        s.ready("bob" to entry(2))
        s.chatLimit = 45
        s.voiceOn(listOf(v4, v6))
        assertEquals(listOf(v4), ControlLine.parse(out.lines.last())?.candidates)
        s.onChat("me", out.lines.last())
        now = 10_000
        s.noPathYet()
        val follow = ControlLine.parse(out.lines.last())!!
        assertEquals(listOf(v6), follow.candidates.take(1))
        assertEquals(2, follow.sequence)
    }
}
