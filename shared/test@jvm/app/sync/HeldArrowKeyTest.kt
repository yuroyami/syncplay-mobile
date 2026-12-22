package app.sync

import app.preferences.Preferences.SEEK_FORWARD_JUMP
import app.preferences.value
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A held arrow key adds its jumps up and seeks the room once (#309). */
class HeldArrowKeyTest {

    @Test
    fun aHeldKeyIsOneSeek() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        val dispatcher = room.alice.viewmodel.dispatcher
        val step = SEEK_FORWARD_JUMP.value() * 1_000L
        val jumpsBefore = room.bob.viewmodel.session.messageSequence.value.size
        repeat(20) {
            drive { dispatcher.stepFrwrd() }
            pause(50)
        }
        assertEquals(20 * step, dispatcher.steppingTo.value, "the seek bar shows the landing point")
        assertEquals(0L, room.alice.positionMs(), "nothing moved yet")

        room.waitUntil("bob follows the one seek") { room.bob.positionMs() == 20 * step }
        pause(2_000)
        assertNull(dispatcher.steppingTo.value)
        assertEquals(1, room.bob.viewmodel.session.messageSequence.value.size - jumpsBefore, "one line in the chat")
    }

    @Test
    fun aSeekToANamedPlaceWinsOverWaitingJumps() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        drive { room.alice.viewmodel.dispatcher.stepFrwrd() }
        room.alice.seek(200_000)
        pause(2_000)
        assertEquals(200_000L, room.alice.positionMs())
    }
}
