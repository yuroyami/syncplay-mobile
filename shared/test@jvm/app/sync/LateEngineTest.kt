package app.sync

import app.protocol.ProtocolManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Engines that report late, report nothing, or still report the last file, and members with no
 * file at all. None of them may move the room (#253, #254, #256, #260 to #265, #268, #273 to #275).
 */
class LateEngineTest {

    private val twoWatchdogTicks = ProtocolManager.WATCHDOG_INTERVAL_SECONDS * 2_000 + 1_000

    private fun TwoClientRoom.announcements(name: String) = bob.viewmodel.session.messageSequence.value
        .filter { "alice" in it.content && "is playing" in it.content && name in it.content }

    private fun TwoClientRoom.connected() = waitUntil("both clients connect") { alice.connected && bob.connected }

    private fun TwoClientRoom.dropAlice() {
        (alice.viewmodel.networkManager as LoopbackTransport).sever()
        waitUntil("alice loses the connection") { !alice.connected }
        waitUntil("alice is back", timeoutMs = 30_000) { alice.connected }
    }

    @Test
    fun aMemberWithNoFileDoesNotPauseTheRoom() = TwoClientRoom().use { room ->
        room.connected()
        drive { room.alice.player.injectVideoURL(TwoClientRoom.CLIP) }
        room.alice.play()
        room.waitUntil("alice plays") { room.alice.player.playing }
        pause(twoWatchdogTicks)
        assertTrue(room.alice.player.playing, "bob has no file, and that is not a pause")
    }

    @Test
    fun aPlayerThatBuffersFirstDoesNotPauseTheRoom() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        room.bob.player.startDelayMs = 8_000
        room.alice.play()
        room.waitUntil("alice plays") { room.alice.player.playing }
        pause(twoWatchdogTicks)
        assertTrue(room.alice.player.playing, "bob was only buffering")
        room.waitUntil("bob plays in the end") { room.bob.player.playing }
    }

    @Test
    fun openingTheRoomsFileAgainDoesNotPauseTheRoom() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        room.alice.play()
        room.waitUntil("both play") { room.alice.player.playing && room.bob.player.playing }
        room.alice.player.openDelayMs = 2_000
        drive { room.alice.player.injectVideoURL(TwoClientRoom.CLIP) }
        assertFalse(room.alice.viewmodel.playerManager.isNowPlaying.value, "a new file starts as not playing")
        assertTrue(room.alice.viewmodel.playerManager.isBuffering.value)
        pause(1_000)
        assertTrue(room.bob.player.playing, "the new player's first report is no pause")
        room.waitUntil("alice follows the room again") { room.alice.player.playing }
        assertTrue(room.bob.player.playing)
    }

    @Test
    fun aFileThatOpensDuringAReconnectIsAnnouncedOnceWithItsLength() = TwoClientRoom().use { room ->
        room.connected()
        room.alice.player.openDelayMs = 20_000
        drive { room.alice.player.injectVideoURL(TwoClientRoom.CLIP) }
        room.dropAlice()
        room.waitUntil("bob hears the file", timeoutMs = 30_000) { room.announcements("clip.mp4").isNotEmpty() }
        pause(500)
        assertEquals(1, room.announcements("clip.mp4").size)
        assertFalse("00:00" in room.announcements("clip.mp4").single().content)
    }

    @Test
    fun aReportAboutTheLastFileIsNotTakenForTheNewOne() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        room.alice.player.reportsOldFileFirst = true
        room.alice.player.readyDurationMs = 90_000
        drive { room.alice.player.injectVideoURL("https://example.com/other.mp4") }
        room.waitUntil("bob hears the new file") { room.announcements("other.mp4").isNotEmpty() }
        pause(500)
        assertTrue("01:30" in room.announcements("other.mp4").single().content)
    }

    @Test
    fun aLengthThatOnlyFollowsThePlayheadIsNotAnnounced() = TwoClientRoom().use { room ->
        room.connected()
        room.alice.player.readyDurationMs = 12_000
        drive { room.alice.player.injectVideoURL(TwoClientRoom.CLIP) }
        room.waitUntil("bob hears the file") { room.announcements("clip.mp4").size == 1 }
        for (second in 12..30 step 3) {
            room.alice.player.seekTo(second * 1_000L)
            room.alice.player.onEngineDurationChanged(second * 1_000L + 2_000)
        }
        pause(500)
        assertEquals(1, room.announcements("clip.mp4").size)
        assertEquals(32_000, room.alice.viewmodel.playerManager.timeFullMillis.value, "this device still shows it")
    }

    @Test
    fun aReconnectKeepsTheUserNotReady() = TwoClientRoom().use { room ->
        room.connected()
        val session = room.alice.viewmodel.session
        assertTrue(session.ready.value, "ready at start is on by default")
        session.ready.value = false
        room.dropAlice()
        pause(500)
        assertFalse(session.ready.value)
        val seen = room.bob.viewmodel.session.userList.value.map { it.name to it.readiness }
        assertFalse((room.alice.viewmodel.session.currentUsername to true) in seen, "the room hears the state from before the drop: $seen")
    }

    @Test
    fun aFileThatNeverOpensReportsTheRoomsPosition() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        room.alice.seek(300_000)
        room.waitUntil("bob follows") { room.bob.positionMs() == 300_000L }
        room.bob.player.failNextLoad = true
        drive { room.bob.player.injectVideoURL(TwoClientRoom.CLIP) }
        // Longer than the time that a loading file may hide its position.
        pause(60_000)
        assertEquals(300.0, room.bob.viewmodel.protocol.reportableStatePositionSec(), 1.0)
        assertEquals(300_000L, room.alice.positionMs(), "nobody moved the room back")
    }

    @Test
    fun aPauseThatTheEngineNeverReportsIsStillAPause() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        room.alice.play()
        room.waitUntil("both play") { room.alice.player.playing && room.bob.player.playing }
        room.bob.player.skipNextReport = true
        room.alice.pause()
        room.waitUntil("both pause") { !room.alice.player.playing && !room.bob.player.playing }
        pause(twoWatchdogTicks)
        assertFalse(room.alice.player.playing, "bob's stale play state must not start the room")
    }
}
