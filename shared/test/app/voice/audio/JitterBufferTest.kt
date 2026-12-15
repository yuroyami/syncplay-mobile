package app.voice.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class JitterBufferTest {

    // The first byte of each test packet is its frame number, so a pop shows which packet came out.
    private fun packet(timestamp: Long) = byteArrayOf((timestamp / 960).toByte())

    private fun JitterBuffer.add(vararg timestamps: Long) = timestamps.forEach { push(it, packet(it)) }

    private fun Playout.frame(): Int = assertIs<Playout.Packet>(this).bytes[0].toInt()

    @Test
    fun itWaitsForTheStartDelay() {
        val buffer = JitterBuffer()
        buffer.add(0, 960)
        assertEquals(Playout.Silent, buffer.pop())
        buffer.add(1920)
        assertEquals(0, buffer.pop().frame())
    }

    @Test
    fun packetsComeOutInOrder() {
        val buffer = JitterBuffer()
        buffer.add(0, 1920, 960)
        assertEquals(listOf(0, 1, 2), List(3) { buffer.pop().frame() })
    }

    @Test
    fun aGapIsLostExactlyOnce() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 2880, 3840)
        val pops = List(5) { buffer.pop() }
        assertEquals(0, pops[0].frame())
        assertEquals(1, pops[1].frame())
        assertEquals(Playout.Lost, pops[2])
        assertEquals(3, pops[3].frame())
        assertEquals(4, pops[4].frame())
        assertEquals(1, buffer.lostCount)
    }

    @Test
    fun aDuplicateIsDropped() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 960, 1920)
        val frames = List(5) { buffer.pop() }.filterIsInstance<Playout.Packet>().map { it.bytes[0].toInt() }
        assertEquals(listOf(0, 1, 2), frames)
    }

    @Test
    fun aLatePacketIsDropped() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920)
        assertEquals(0, buffer.pop().frame())
        buffer.add(0)
        val frames = List(4) { buffer.pop() }.filterIsInstance<Playout.Packet>().map { it.bytes[0].toInt() }
        assertEquals(listOf(1, 2), frames)
    }

    @Test
    fun afterTalkEndedOldSoundIsGone() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920)
        buffer.talkEnded()
        val old = mutableListOf<Playout>()
        while (true) {
            val next = buffer.pop()
            if (next == Playout.Silent) break
            old += next
            assertTrue(old.size <= 3, "the buffer never fell silent after the talk end")
        }
        assertEquals(listOf(0, 1, 2), old.map { it.frame() })

        // A late packet of the old spurt, then a new spurt 1 s later.
        buffer.add(2880)
        buffer.add(48_000, 48_960, 49_920)
        val firstSound = generateSequence { buffer.pop() }.take(20).first { it != Playout.Silent }
        assertEquals(50, firstSound.frame())
    }

    @Test
    fun aLongGapJumpsToTheNewSound() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920)
        repeat(3) { buffer.pop() }
        // The talk end got lost and the next spurt starts 1 s later: no second of concealed frames.
        buffer.add(48_960, 49_920, 50_880)
        assertEquals(51, buffer.pop().frame())
        assertEquals(0, buffer.lostCount)
    }

    @Test
    fun aRestartedSenderIsHeardAgain() {
        val buffer = JitterBuffer()
        buffer.add(960_000, 960_960, 961_920)
        repeat(3) { buffer.pop() }
        buffer.add(0, 960, 1920)
        assertEquals(0, buffer.pop().frame())
    }

    @Test
    fun lateArrivalsRaiseTheDelay() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920)
        repeat(3) { buffer.pop() }
        assertEquals(3, buffer.delayFrames)
        repeat(3) { assertEquals(Playout.Lost, buffer.pop()) }
        assertEquals(4, buffer.delayFrames)

        // The late packet still plays when it arrives, then three more underruns follow, many times.
        var timestamp = 2880L
        repeat(20) {
            buffer.add(timestamp)
            assertEquals((timestamp / 960).toInt(), buffer.pop().frame())
            timestamp += 960
            repeat(3) { buffer.pop() }
        }
        assertEquals(10, buffer.delayFrames)
    }

    /** The gate closed for 100 ms and opened again while the first spurt still played. */
    @Test
    fun aShortTalkPauseIsNotCountedAsLoss() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920, 2880, 3840)
        assertEquals(listOf(0, 1), List(2) { buffer.pop().frame() })
        buffer.talkEnded()
        buffer.talkStarted(9_600)
        buffer.add(9_600, 10_560, 11_520)
        assertEquals(listOf(2, 3, 4, 10, 11, 12), List(6) { buffer.pop().frame() })
        assertEquals(0, buffer.lostCount, "the sender sent nothing in the pause")
    }

    @Test
    fun aLostPacketAfterATalkPauseStillCounts() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920)
        assertEquals(0, buffer.pop().frame())
        buffer.talkEnded()
        buffer.talkStarted(9_600)
        buffer.add(10_560, 11_520)
        val pops = List(5) { buffer.pop() }
        assertEquals(listOf(1, 2), pops.take(2).map { it.frame() })
        assertEquals(Playout.Lost, pops[2], "the first packet of the new spurt is missing")
        assertEquals(listOf(11, 12), pops.drop(3).map { it.frame() })
        assertEquals(1, buffer.lostCount)
    }

    /** Before the fix the old talk end stayed in force, and the first late packet of the new spurt ended it. */
    @Test
    fun anOldTalkEndDoesNotEndTheNewSpurt() {
        val buffer = JitterBuffer()
        buffer.add(0, 960, 1920, 2880)
        assertEquals(0, buffer.pop().frame())
        buffer.talkEnded()
        buffer.talkStarted(4_800)
        buffer.add(4_800)
        assertEquals(listOf(1, 2, 3, 5), List(4) { buffer.pop().frame() })
        assertEquals(Playout.Lost, buffer.pop(), "a late packet of a running spurt is concealed")
        buffer.add(5_760, 6_720)
        assertEquals(6, buffer.pop().frame())
    }
}
