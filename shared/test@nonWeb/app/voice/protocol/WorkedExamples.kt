package app.voice.protocol

import app.voice.crypto.VoiceCrypto
import app.voice.crypto.hex

/**
 * The two worked examples of `docs/VOICE_PROTOCOL.md`. Every key, number and payload is fixed, so
 * every platform must give the same bytes. Each step is a label and its bytes or text.
 */
object WorkedExamples {

    class User(val name: String, privateHex: String, crypto: VoiceCrypto) {
        val private = hex(privateHex)
        val public = crypto.publicKeyOf(private)
    }

    private fun ipv4(a: Int, b: Int, c: Int, d: Int, port: Int) =
        Candidate(CandidateOrigin.Reflexive, byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte()), port)

    private fun ipv6Doc(last: Int, port: Int) =
        Candidate(CandidateOrigin.Host, ByteArray(16).also { it[0] = 0x20; it[1] = 0x01; it[2] = 0x0d; it[3] = 0xb8.toByte(); it[15] = last.toByte() }, port)

    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    /** An Opus payload stand-in. The examples fix it so the bytes do not depend on an encoder. */
    private val OPUS = hex("fcfffe")

    fun twoUsers(crypto: VoiceCrypto): List<Pair<String, String>> {
        val steps = mutableListOf<Pair<String, String>>()
        val alice = User("Alice", "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a", crypto)
        val bob = User("Bob", "5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb", crypto)
        steps += "Alice voice entry" to VoiceEntry(alice.public).encode()
        steps += "Bob voice entry" to VoiceEntry(bob.public).encode()

        val aliceRequest = Descriptor(request = true, session = 1, sequence = 1, candidates = listOf(ipv4(203, 0, 113, 10, 50_000), ipv6Doc(0x0a, 50_000)))
        val line = ControlLine.encode(aliceRequest)
        steps += "Alice control line (request), lost" to line
        steps += "Alice control line, sent again after 3 s" to ControlLine.encode(aliceRequest)
        val bobAnswer = Descriptor(request = false, session = 1, sequence = 1, candidates = listOf(ipv4(198, 51, 100, 20, 40_000)))
        steps += "Bob control line (answer)" to ControlLine.encode(bobAnswer)

        steps += "Link info (side A is Alice)" to KeySchedule.linkInfo(alice.public, bob.public, 1, 1).hex()
        val a = KeySchedule.link(crypto, alice.private, alice.public, 1, bob.public, 1)!!
        val b = KeySchedule.link(crypto, bob.private, bob.public, 1, alice.public, 1)!!
        steps += "Key A to B" to a.sendKey.hex()
        steps += "Key B to A" to a.receiveKey.hex()
        steps += "Link id A to B" to a.sendLinkId.toUInt().toString(16).padStart(8, '0')
        steps += "Link id B to A" to a.receiveLinkId.toUInt().toString(16).padStart(8, '0')

        val probe = a.seal(Body.Probe(probeId = 1, nominate = false))
        steps += "Alice probe 1 (counter 0)" to probe.hex()
        check(b.open(probe, probe.size) != null)
        val reply = b.seal(Body.ProbeReply(probeId = 1))
        steps += "Bob probe reply 1 (counter 0)" to reply.hex()
        check(a.open(reply, reply.size) != null)
        val nominate = a.seal(Body.Probe(probeId = 2, nominate = true))
        steps += "Alice probe 2, nominates the path (counter 1)" to nominate.hex()
        check(b.open(nominate, nominate.size) != null)

        val start = a.seal(Body.State(VoiceMode.Speak, StateEvent.TalkStart, 0, 0, 0))
        steps += "Alice talk start (counter 2)" to start.hex()
        val s0 = a.seal(Body.Sound(0, OPUS))
        steps += "Alice sound, timestamp 0 (counter 3)" to s0.hex()
        val s1 = a.seal(Body.Sound(960, OPUS))
        steps += "Alice sound, timestamp 960 (counter 4), lost" to s1.hex()
        val s2 = a.seal(Body.Sound(1920, OPUS))
        steps += "Alice sound, timestamp 1920 (counter 5)" to s2.hex()
        val end = a.seal(Body.State(VoiceMode.Speak, StateEvent.TalkEnd, 2880, 0, 0))
        steps += "Alice talk end, timestamp 2880 (counter 6)" to end.hex()
        listOf(start, s0, s2, end).forEach { check(b.open(it, it.size) != null) }
        val report = b.seal(Body.State(VoiceMode.Hear, StateEvent.None, 0, received = 2, lost = 1))
        steps += "Bob loss report: 2 received, 1 lost (counter 1)" to report.hex()
        check(a.open(report, report.size) != null)
        return steps
    }

    fun groupJoin(crypto: VoiceCrypto): List<Pair<String, String>> {
        val steps = mutableListOf<Pair<String, String>>()
        val alice = User("Alice", "77076d0a7318a57d3c16c17251b26645df4c2f87ebc0992ab177fba51db92c2a", crypto)
        val bob = User("Bob", "5dab087e624a8a4b79e17f8b83800ee66f3bb1292618b6fd1c2f8b27ff88e0eb", crypto)
        val carol = User("Carol", "c0c1c2c3c4c5c6c7c8c9cacbcccdcecfd0d1d2d3d4d5d6d7d8d9dadbdcdddedf", crypto)
        val dave = User("Dave", "d0d1d2d3d4d5d6d7d8d9dadbdcdddedfe0e1e2e3e4e5e6e7e8e9eaebecedeeef", crypto)
        listOf(carol, dave).forEach { steps += "${it.name} voice entry" to VoiceEntry(it.public).encode() }

        val daveRequest = Descriptor(request = true, session = 1, sequence = 1, candidates = listOf(ipv4(192, 0, 2, 44, 41_000)))
        steps += "Dave control line (request)" to ControlLine.encode(daveRequest)
        val aliceAnswer = Descriptor(request = false, session = 1, sequence = 2, candidates = listOf(ipv4(203, 0, 113, 10, 50_000)))
        steps += "Alice control line (answer at once, first by name)" to ControlLine.encode(aliceAnswer)

        val bobDescriptor = Descriptor(request = false, session = 1, sequence = 1, candidates = listOf(ipv4(198, 51, 100, 20, 40_000)))
        val bobBlob = SealedDescriptor.seal(crypto, bob.private, bob.public, bob.name, dave.public, dave.name, 1, bobDescriptor)!!
        steps += "Bob sealed descriptor for Dave" to bobBlob.hex()
        val carolDescriptor = Descriptor(request = false, session = 1, sequence = 1, candidates = listOf(ipv4(198, 51, 100, 30, 42_000)))
        val carolBlob = SealedDescriptor.seal(crypto, carol.private, carol.public, carol.name, dave.public, dave.name, 1, carolDescriptor)!!
        steps += "Carol sealed descriptor for Dave" to carolBlob.hex()

        fun link(from: User, to: User) = KeySchedule.link(crypto, from.private, from.public, 1, to.public, 1)!!
        val bobToAlice = link(bob, alice)
        val aliceFromBob = link(alice, bob)
        val carolToAlice = link(carol, alice)
        val aliceFromCarol = link(alice, carol)
        val aliceToDave = link(alice, dave)
        val daveFromAlice = link(dave, alice)

        val bobRequest = bobToAlice.seal(Body.Relay(RelayKind.ForwardRequest, dave.name, 1, 1, bobBlob))
        steps += "Bob to Alice: forward request for Dave (counter 0)" to bobRequest.hex()
        check(aliceFromBob.open(bobRequest, bobRequest.size) != null)
        val carolRequest = carolToAlice.seal(Body.Relay(RelayKind.ForwardRequest, dave.name, 1, 1, carolBlob))
        steps += "Carol to Alice: forward request for Dave (counter 0)" to carolRequest.hex()
        check(aliceFromCarol.open(carolRequest, carolRequest.size) != null)

        val forwardBob = aliceToDave.seal(Body.Relay(RelayKind.Forward, bob.name, 1, 1, bobBlob))
        steps += "Alice to Dave: Bob's descriptor (counter 0), lost" to forwardBob.hex()
        val forwardCarol = aliceToDave.seal(Body.Relay(RelayKind.Forward, carol.name, 1, 1, carolBlob))
        steps += "Alice to Dave: Carol's descriptor (counter 1)" to forwardCarol.hex()
        val received = daveFromAlice.open(forwardCarol, forwardCarol.size) as Body.Relay
        val opened = SealedDescriptor.open(crypto, dave.private, dave.public, dave.name, 1, carol.public, carol.name, received.blob)
        check(opened == carolDescriptor)
        val delivered = daveFromAlice.seal(Body.Relay(RelayKind.Delivered, carol.name, 1, 1, ByteArray(0)))
        steps += "Dave to Alice: Carol's descriptor opened (counter 0)" to delivered.hex()
        val aliceToCarol = link(alice, carol)
        val report = aliceToCarol.seal(Body.Relay(RelayKind.DeliveryReport, dave.name, 1, 1, ByteArray(0)))
        steps += "Alice to Carol: delivery report (counter 0)" to report.hex()

        val bobOwn = Descriptor(request = false, session = 1, sequence = 1, candidates = bobDescriptor.candidates)
        steps += "Bob control line after 5 s without a delivery report" to ControlLine.encode(bobOwn)
        return steps
    }
}
