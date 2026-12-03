package app.sync

import app.protocol.WireMessage
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A line can wait in the send queue while the state it describes ends, such as a voice line of a
 * session that ended with a room switch. The writer checks such a line right before the write.
 */
class StaleLineTest {

    @Test
    fun aStaleLineIsDroppedAndTheNextLineStillGoesOut() = TwoClientRoom().use { room ->
        room.waitUntil("both connect", timeoutMs = 10_000) { room.alice.connected && room.bob.connected }
        fun bobCopies(text: String) = room.bob.viewmodel.session.messageSequence.value.count { it.content == text }
        val network = room.alice.viewmodel.networkManager

        network.sendAsync(WireMessage.chatRequest("stale line"), stillValid = { false })
        network.sendAsync(WireMessage.chatRequest("broken check"), stillValid = { error("the check failed") })
        network.sendAsync(WireMessage.chatRequest("fresh line"), stillValid = { true })
        room.waitUntil("the fresh line lands", timeoutMs = 5_000) { bobCopies("fresh line") == 1 }

        // One writer keeps the order, so a line written before the fresh one would have landed first.
        assertEquals(0, bobCopies("stale line"), "a line whose check fails must not be written")
        assertEquals(0, bobCopies("broken check"), "a check that throws counts as stale")
    }
}
