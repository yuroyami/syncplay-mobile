package app.sync

import app.player.PlayerImpl
import app.design.RoomRig
import app.player.models.Track
import app.player.models.TrackChoice
import app.room.HoldReason
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The room's picture-in-picture state against the app's lifecycle: which file may open the window,
 * a window that opens after the app left the screen, and a window that nobody sees.
 */
class PictureInPictureStateTest {

    /** A file that failed to open has no picture, even when the previous file left one on screen. */
    @Test
    fun aFileThatFailedToOpenShowsNoPicture() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        val manager = room.alice.viewmodel.playerManager
        // The engine measures the picture of the file that opened.
        runOnMain { manager.videoAspect.value = 16f / 9 }
        assertTrue(manager.showsPicture())

        room.alice.player.failNextLoad = true
        drive { room.alice.player.injectVideoURL("https://example.com/broken.mp4") }
        room.waitUntil("the load that fails") { !room.alice.player.failNextLoad }
        pause(200)
        assertFalse(manager.showsPicture(), "Leaving the app must not open a window with the last picture of the previous file")
    }

    /**
     * Leaving the app opens the window for a file with a picture, and for a room with other people
     * and no file, where the window shows the room artwork and the newest chat lines. A sound file
     * and a file with its video switched off open none.
     */
    @Test
    fun theWindowOpensOnLeaveForAPictureOrASharedRoomWithNoFile() = TwoClientRoom().use { room ->
        val manager = room.alice.viewmodel.playerManager
        room.waitUntil("alice connects") { room.alice.connected }
        assertTrue(manager.opensWindowOnLeave(), "A room with other people and no file opens the window")
        room.joinAndLoad()
        runOnMain { manager.videoAspect.value = 16f / 9 }
        assertTrue(manager.opensWindowOnLeave(), "A file with a picture opens the window")
        runOnMain { manager.currentTrackChoices.video = TrackChoice.Off }
        assertFalse(manager.opensWindowOnLeave(), "A file with its video switched off opens no window")
        runOnMain {
            manager.currentTrackChoices.video = null
            room.alice.player.listsVideo = true
            manager.media.value?.tracks?.add(SoundTrack)
        }
        assertFalse(manager.opensWindowOnLeave(), "A sound file opens no window")
    }

    /** A solo room with no file has no chat and no picture, so it opens no window. */
    @Test
    fun aSoloRoomWithNoFileOpensNoWindow() = RoomRig.model(solo = true) { viewmodel ->
        viewmodel.playerManager.media.value = null
        assertFalse(viewmodel.playerManager.opensWindowOnLeave())
    }

    /** A file that is still opening has shown no picture yet, and it may hold sound only. */
    @Test
    fun aFileWithNoPictureYetShowsNone() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        val manager = room.alice.viewmodel.playerManager
        assertFalse(manager.showsPicture(), "No picture before the engine measures one")
        runOnMain { manager.videoAspect.value = 4f / 3 }
        assertTrue(manager.showsPicture())
    }

    /** The cover art of a sound file gives the engine a picture shape, but the file has no video track. */
    @Test
    fun aSoundFileWithCoverArtShowsNoPicture() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        val manager = room.alice.viewmodel.playerManager
        runOnMain {
            room.alice.player.listsVideo = true
            manager.videoAspect.value = 1f
            manager.media.value?.tracks?.add(SoundTrack)
        }
        assertFalse(manager.showsPicture(), "A sound file opens no window, even with cover art")
    }

    /** One sound track, as an engine reports it for a music file. */
    private object SoundTrack : Track() {
        override val name = "Stereo"
        override val type = PlayerImpl.TrackType.AUDIO
        override val index = 0
        override val selected = true
    }

    /** iOS can report the window after the app went to the background. The window shows the room. */
    @Test
    fun aWindowThatOpensLateBringsTheRoomBack() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        val ui = room.alice.viewmodel.uiState
        room.alice.play()
        room.waitUntil("both play") { room.alice.player.playing && room.bob.player.playing }
        runOnMain { ui.onLifecycleStop() }
        room.waitUntil("alice holds") { ui.holds.has(HoldReason.LeftScreen) }
        runOnMain { ui.pictureInPictureChanged(true) }
        room.waitUntil("alice plays in the window") { room.alice.player.playing }
        assertFalse(ui.holds.has(HoldReason.LeftScreen), "The window shows the room, so the room is on screen")
        assertTrue(room.bob.player.playing)
    }

    /** Behind the lock screen nobody sees the window. Without background sound, this phone holds. */
    @Test
    fun aHiddenWindowHoldsThisPhoneWithoutBackgroundSound() = TwoClientRoom().use { room ->
        room.joinAndLoad()
        val ui = room.alice.viewmodel.uiState
        room.alice.play()
        room.waitUntil("both play") { room.alice.player.playing && room.bob.player.playing }
        runOnMain {
            ui.hasEnteredPipMode.value = true
            ui.pictureInPictureHidden()
        }
        room.waitUntil("alice holds") { !room.alice.player.playing }
        pause(300)
        assertTrue(room.bob.player.playing, "The room plays on")

        // Unlocked: the window shows again, and this phone follows the room.
        runOnMain { ui.onLifecycleStart() }
        room.waitUntil("alice plays again") { room.alice.player.playing }
    }
}
