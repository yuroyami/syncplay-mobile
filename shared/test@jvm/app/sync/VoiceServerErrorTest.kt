package app.sync

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** A server Error ends the connection for good. The voice links run beside it, so they end too. */
class VoiceServerErrorTest {
    // Releases may ship without voice. These tests check voice, so their rooms build it.
    init { app.voice.roomVoiceEnabled = true }


    @Test
    fun aServerErrorEndsTheVoiceSession() = TwoClientRoom().use { room ->
        room.waitUntil("both connect", timeoutMs = 10_000) { room.alice.connected && room.bob.connected }
        val controller = assertNotNull(room.alice.viewmodel.voice).controller
        assertTrue(controller.hasSession, "the login starts a voice session")
        room.alice.viewmodel.callback.onServerError()
        assertFalse(controller.hasSession, "voice must not outlive the server connection")
    }
}
