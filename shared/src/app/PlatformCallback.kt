package app

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow
import app.home.HomeViewmodel
import app.home.JoinConfig

/**
 * The system operations that each platform (Android, iOS, desktop, web) implements in its own
 * way, such as brightness, shortcuts, the media session and the file picker.
 */
interface PlatformCallback {


    /**
     * Saves the join details of a room as a shortcut. A room is the group of people who watch
     * together. Android adds a launcher shortcut and asks to pin it; iOS adds a Quick Action.
     *
     * @receiver The home screen's view model
     * @param joinInfo The join details to save as a shortcut
     */
    fun HomeViewmodel.onSaveConfigShortcut(joinInfo: JoinConfig)

    /**
     * Removes all saved room shortcuts.
     */
    fun onEraseConfigShortcuts()

    /**
     * Gets the current screen brightness.
     *
     * @return The brightness, from 0 to [getMaxBrightness]
     */
    fun getCurrentBrightness(): Float

    /**
     * Gets the highest brightness value that [changeCurrentBrightness] accepts.
     *
     * @return The highest brightness value. Every platform returns 1.
     */
    fun getMaxBrightness(): Float

    /**
     * Sets the screen brightness.
     *
     * @param v The new brightness, from 0 to [getMaxBrightness]
     */
    fun changeCurrentBrightness(v: Float)

    /**
     * The device's own music volume. [deviceVolumeSteps] is its number of steps, or 0 where the
     * platform gives no way to set it (iOS, desktop, web). The other two functions are called only
     * when it is above 0.
     */
    fun deviceVolumeSteps(): Int = 0
    fun getDeviceVolume(): Int = 0
    fun setDeviceVolume(step: Int) {}


    /**
     * Puts the room on the lock screen. It takes the room because the player behind the media
     * session is whichever engine (video player) the room built.
     */
    fun mediaSessionInitialize(viewmodel: app.room.RoomViewmodel)
    fun mediaSessionFinalize()

    fun serverServiceStart(port: Int)
    fun serverServiceStop()

    /** The hosted server's client count changed; a platform notification may show it. */
    fun serverClientsChanged(port: Int, clients: Int) {}

    /** Whether the platform lets the app change screen brightness; the swipe is hidden where it cannot. */
    val supportsBrightness: Boolean get() = true

    /**
     * Called when the room asks for a pause or a play, and again each time the engine reports a
     * new play state, a file loads or the track list of the file changes. Android uses it to
     * update the Picture-in-Picture controls from the state that the engine reports.
     *
     * @param paused True if playback is paused, false if playing
     */
    fun onPlayback(paused: Boolean)

    /**
     * Whether the device has picture-in-picture at all. Many televisions have none, and there the
     * system refuses the window, so the room does not offer it.
     */
    val supportsPictureInPicture: Boolean get() = true

    /**
     * Whether the room offers a key for picture-in-picture. Android needs none: the window opens by
     * itself whenever the person leaves the app from a room that shows a picture, playing or
     * paused. iOS opens it by itself only while the video plays, and KitePlayer there cannot open
     * it by itself, so iOS keeps the key.
     */
    val offersPictureInPictureKey: Boolean get() = supportsPictureInPicture

    /**
     * Whether the app can turn the screen itself, so the room offers its full-screen key: Android
     * phones and tablets, and iPhone and iPad. A television, a desktop window and a browser cannot.
     */
    val canHoldLandscape: Boolean get() = false

    /**
     * Whether the app window is in full screen, on a platform where the room's full-screen key
     * switches the window between full screen and windowed: the desktop app and most browsers.
     * Null elsewhere.
     */
    val windowFullScreen: StateFlow<Boolean>? get() = null

    /** Switches the app window between full screen and windowed. Only where [windowFullScreen] is set. */
    fun toggleWindowFullScreen() {}

    /** Whether the room shows its full-screen key. A television shows none. */
    val showsRoomViewKey: Boolean get() = canHoldLandscape || windowFullScreen != null

    /**
     * Whether a rail that stands as a column always shows its room actions, with no More cell: the
     * desktop app and the web app, where a tall window has the space.
     */
    val keepsRoomActionsOpen: Boolean get() = false

    /**
     * Whether this device can keep the room's sound when the room leaves the screen: Android
     * phones and tablets, and iPhone and iPad. A television is the shared screen, and a desktop
     * window already keeps playing when it is minimized.
     */
    val supportsBackgroundSound: Boolean get() = false

    /**
     * The room is on screen, and it can keep its sound if it leaves now ([ready]), or it no longer
     * can. Android starts its media service in the foreground here, because Android 17 lets an app
     * play in the background only through a service that started while the app was visible.
     */
    fun backgroundSoundReady(ready: Boolean) {}

    /**
     * The room left the screen and keeps playing its sound ([active]), or that ended. The platform
     * keeps the device awake, watches the audio focus and the headphones, and calls
     * [app.room.RoomUiStateManager.hold] on [viewmodel] when the sound must stop on this device.
     */
    fun onListeningAway(viewmodel: app.room.RoomViewmodel, active: Boolean) {}

    /**
     * Voice chat of the room changed to [mode]. While voice is on, the room stays live away from
     * the screen. Android keeps its room service in the foreground then, with the microphone while
     * the user may talk.
     */
    fun onRoomVoice(viewmodel: app.room.RoomViewmodel, mode: app.voice.protocol.VoiceMode) {}

    /**
     * Enters or leaves Picture-in-Picture mode.
     *
     * @param enable True to enter Picture-in-Picture mode, false to leave it
     */
    fun onPictureInPicture(enable: Boolean)

    /**
     * The room screen entered the composition ([shown]) or left it. Android turns off the
     * automatic picture-in-picture of the Home key when the room leaves, because the system keeps
     * the last value it got.
     */
    fun onRoomScreen(shown: Boolean) {}

    /**
     * Whether the picture-in-picture window floats over an app that keeps its full size (iOS).
     * On Android the whole app window becomes the small window, so the room shows only the video.
     */
    val pictureInPictureFloats: Boolean get() = false

    /** Whether the app is in the background now. Only iOS answers, for a PiP window that closes there. */
    val appInBackground: Boolean get() = false

    /**
     * The status bar at rest: its height when it shows, whether or not it shows now. The status
     * strip of the portrait room takes its height from it, so the strip does not move when the
     * system shows or hides the bar. Android overrides it, because the room hides the bar there.
     */
    @Composable
    fun statusBarsAtRest(): WindowInsets = WindowInsets.statusBars

    /** Delivers a touch-feedback pulse on the platform UI thread, respecting device settings. */
    fun performHapticFeedback()

    /**
     * Delivers a pulse for something that happened in the room, such as a chat line or a pause by
     * someone else. Android sends it as a notification vibration, so the touch-feedback setting of
     * the device does not mute it.
     */
    fun performEventHaptic() = performHapticFeedback()

    /**
     * Opens the system file chooser with no extension or MIME filter. Some third-party document
     * providers (for example SMB shares on Android) report MIME types that FileKit's filtered
     * picker hides, and this chooser still shows their files.
     *
     * Only Android implements it. The other platforms pass null to [onResult] at once.
     *
     * @param onResult invoked on the main thread with the picked URI as a string, or null if
     *                 the user cancelled. On Android it is a `content://` URI, and its read
     *                 grant may last only for this session.
     */
    fun launchSystemFilePicker(onResult: (String?) -> Unit)

    /** Asks the store for its own review sheet, or null where the app has no store that offers one. */
    val storeReview: (() -> Unit)? get() = null

    /**
     * The text on the clipboard, where only a suspend call can read it: the web. Null elsewhere,
     * and the paste buttons then read the clipboard of Compose.
     */
    suspend fun clipboardText(): String? = null

    /** Puts [text] on the system clipboard. */
    fun copyText(text: String)

    /** Opens the system share sheet with [text]; desktop copies instead. */
    fun shareText(text: String)
}