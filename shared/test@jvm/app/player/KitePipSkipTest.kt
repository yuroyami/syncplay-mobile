package app.player

import app.player.kite.MIN_OWN_JUMP_MS
import app.player.kite.OWN_SEEK_WINDOW_MS
import app.player.kite.announcesOwnJump
import app.player.kite.isWindowKey
import io.github.yuroyami.kiteplayer.PlaybackStatus
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A skip key of the iOS picture-in-picture window moves the whole room, not only this player. */
class KitePipSkipTest {

    @Test
    fun aJumpInThePictureInPictureWindowIsAnnounced() =
        assertTrue(announcesOwnJump(pictureInPicture = true, fromMs = 60_000, toMs = 75_000, sinceOwnSeekMs = 10_000, ownSeekTargetMs = 0))

    @Test
    fun theRoomsOwnSeekIsNotAnnouncedAgain() =
        assertFalse(announcesOwnJump(pictureInPicture = true, fromMs = 60_000, toMs = 120_000, sinceOwnSeekMs = 200, ownSeekTargetMs = 120_000))

    @Test
    fun outsideThePictureInPictureWindowNothingIsAnnounced() =
        assertFalse(announcesOwnJump(pictureInPicture = false, fromMs = 60_000, toMs = 75_000, sinceOwnSeekMs = 10_000, ownSeekTargetMs = 0))

    /** A skip key pressed right after the room's seek goes somewhere else than that seek, so it counts. */
    @Test
    fun aSkipRightAfterTheRoomsSeekIsStillAnnounced() =
        assertTrue(announcesOwnJump(pictureInPicture = true, fromMs = 120_000, toMs = 135_000, sinceOwnSeekMs = OWN_SEEK_WINDOW_MS - 500, ownSeekTargetMs = 120_000))

    /** KitePlayer starts a new generation for other events too. Those leave the playhead in place. */
    @Test
    fun aNewGenerationThatDoesNotMoveThePlayheadIsNoJump() =
        assertFalse(announcesOwnJump(pictureInPicture = true, fromMs = 60_000, toMs = 60_000 + MIN_OWN_JUMP_MS - 500, sinceOwnSeekMs = 10_000, ownSeekTargetMs = 0))

    /** The window's play key on a paused room goes through the room, so readiness applies. */
    @Test
    fun aPlayFromTheWindowOnAPausedRoomIsAKey() =
        assertTrue(isWindowKey(playing = true, status = PlaybackStatus.Playing, windowShows = true, held = false, roomPlays = false))

    @Test
    fun aPauseFromTheWindowOnAPlayingRoomIsAKey() =
        assertTrue(isWindowKey(playing = false, status = PlaybackStatus.Paused, windowShows = true, held = false, roomPlays = true))

    /** The room's own play notes its expectation first, so the engine's move agrees with it. */
    @Test
    fun theRoomsOwnCommandIsNoKey() {
        assertFalse(isWindowKey(playing = true, status = PlaybackStatus.Playing, windowShows = true, held = false, roomPlays = true))
        assertFalse(isWindowKey(playing = false, status = PlaybackStatus.Paused, windowShows = true, held = false, roomPlays = false))
    }

    /** A held phone is paused on purpose. Its play key ends the hold, and the hold's own pause is no key. */
    @Test
    fun onAHeldPhoneOnlyAPlayIsAKey() {
        assertTrue(isWindowKey(playing = true, status = PlaybackStatus.Playing, windowShows = true, held = true, roomPlays = true))
        assertFalse(isWindowKey(playing = false, status = PlaybackStatus.Paused, windowShows = true, held = true, roomPlays = true))
    }

    /** The end of the file and a failure stop KitePlayer by themselves, and without the window nothing counts. */
    @Test
    fun aStopByTheEngineOrWithoutTheWindowIsNoKey() {
        assertFalse(isWindowKey(playing = false, status = PlaybackStatus.Ended, windowShows = true, held = false, roomPlays = true))
        assertFalse(isWindowKey(playing = false, status = PlaybackStatus.Failed, windowShows = true, held = false, roomPlays = true))
        assertFalse(isWindowKey(playing = true, status = PlaybackStatus.Playing, windowShows = false, held = false, roomPlays = false))
    }
}
