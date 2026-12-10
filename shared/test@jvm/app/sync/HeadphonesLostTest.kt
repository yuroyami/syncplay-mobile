package app.sync

import app.player.Playback
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Lost headphones on screen pause only this phone, so the sound never moves to its speaker. The
 * room keeps playing, and the user's own Play brings this phone back to the room.
 */
class HeadphonesLostTest {

    @Test
    fun lostHeadphonesPauseOnlyThisPhoneUntilItsPlay() {
        TwoClientRoom().use { room ->
            room.joinAndLoad()
            room.alice.play()
            room.waitUntil("both play") { room.alice.player.playing && room.bob.player.playing }

            runOnMain { room.alice.viewmodel.uiState.headphonesLost() }
            room.waitUntil("alice pauses") { !room.alice.player.playing }
            Thread.sleep(1_000)
            assertTrue(room.bob.player.playing, "the room keeps playing")

            runOnMain { room.alice.viewmodel.dispatcher.controlPlayback(Playback.PLAY, tellServer = true) }
            room.waitUntil("alice plays with the room again") { room.alice.player.playing }
            assertFalse(room.alice.viewmodel.uiState.isHeld)
        }
    }

    @Test
    fun lostHeadphonesDoNothingToAPausedRoom() {
        TwoClientRoom().use { room ->
            room.joinAndLoad()
            runOnMain { room.alice.viewmodel.uiState.headphonesLost() }
            assertFalse(room.alice.viewmodel.uiState.isHeld, "a paused phone has no sound to move")
        }
    }
}
