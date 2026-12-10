package app.player

import app.player.kite.announcesOwnJump
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A skip key of the iOS picture-in-picture window moves the whole room, not only this player. */
class KitePipSkipTest {

    @Test
    fun aJumpInThePictureInPictureWindowIsAnnounced() = assertTrue(announcesOwnJump(pictureInPicture = true, sinceOwnSeekMs = 10_000))

    @Test
    fun theRoomsOwnSeekIsNotAnnouncedAgain() = assertFalse(announcesOwnJump(pictureInPicture = true, sinceOwnSeekMs = 200))

    @Test
    fun outsideThePictureInPictureWindowNothingIsAnnounced() = assertFalse(announcesOwnJump(pictureInPicture = false, sinceOwnSeekMs = 10_000))
}
