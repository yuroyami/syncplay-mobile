package app

import app.home.HomeViewmodel
import app.home.JoinConfig
import app.room.RoomViewmodel
import app.utils.loggy
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent
import kotlin.js.Promise

/**
 * The web implementation of [PlatformCallback]: what the page can and cannot do for the app.
 *
 * Most of this interface describes an operating system, and a tab does not have one. Brightness
 * belongs to the device, a launcher shortcut to a launcher, a foreground service to Android.
 * Those calls do nothing, and say so: [supportsBrightness] is false, so the room hides the
 * brightness swipe instead of offering a control that does nothing.
 *
 * The calls with a browser equivalent are the clipboard, sharing and vibration. The browser may
 * refuse them or run them asynchronously, so they are best-effort.
 */
object WebPlatformCallback : PlatformCallback {

    /** A bookmark is the browser's shortcut, and only the person at the keyboard can make one. */
    override fun HomeViewmodel.onSaveConfigShortcut(joinInfo: JoinConfig) {
        loggy("Saving a shortcut is the browser's own bookmark on this platform.")
    }

    override fun onEraseConfigShortcuts() = Unit

    /** A page cannot read or set screen brightness, so the room's swipe is hidden entirely. */
    override val supportsBrightness: Boolean = false
    override fun getCurrentBrightness(): Float = 1f
    override fun getMaxBrightness(): Float = 1f
    override fun changeCurrentBrightness(v: Float) = Unit

    /** The volume belongs to the video element; there is no device stream to change. */
    override fun deviceVolumeSteps(): Int = 0

    /** Not implemented. The Media Session API is the browser's way to reach the OS media keys. */
    override fun mediaSessionInitialize(viewmodel: RoomViewmodel) = Unit
    override fun mediaSessionFinalize() = Unit

    /** A tab cannot listen on a port, so hosting is not offered here. */
    override fun serverServiceStart(port: Int) = Unit
    override fun serverServiceStop() = Unit

    override fun onPlayback(paused: Boolean) = Unit

    /** Document picture-in-picture needs a user gesture, so it belongs on the room's own control. */
    override val supportsPictureInPicture: Boolean = false
    override fun onPictureInPicture(enable: Boolean) = Unit

    /**
     * Whether the page is in full screen. The browser reports each change, so Escape counts too.
     * Null where a page cannot go full screen, as in Safari on an iPhone, so the room shows no key.
     */
    override val windowFullScreen: StateFlow<Boolean>? =
        if (!jsCanFullScreen()) null else MutableStateFlow(jsIsFullScreen()).also { state ->
            document.addEventListener("fullscreenchange", { state.value = jsIsFullScreen() })
        }

    /** The browser accepts this only from a click or a key press. */
    override fun toggleWindowFullScreen() = if (jsIsFullScreen()) jsExitFullScreen() else jsRequestFullScreen {}

    override val keepsRoomActionsOpen: Boolean = true

    /** Goes full screen with the room. Where the browser wants a click first, the next click does it. */
    fun enterFullScreen() {
        if (windowFullScreen == null || jsIsFullScreen()) return
        jsRequestFullScreen(onRefused = ::enterFullScreenOnNextGesture)
    }

    /** Leaves full screen with the room, as the desktop window does. */
    fun leaveFullScreen() {
        stopWaitingForGesture()
        returnAfterFileDialog = false
        if (jsIsFullScreen()) jsExitFullScreen()
    }

    private var gestureListener: ((Event) -> Unit)? = null

    private fun enterFullScreenOnNextGesture() {
        if (gestureListener != null) return
        val listener: (Event) -> Unit = {
            // Escape means "leave full screen", and a browser does not count it as a gesture.
            if ((it as? KeyboardEvent)?.key != "Escape") {
                stopWaitingForGesture()
                enterFullScreen()
            }
        }
        gestureListener = listener
        GESTURES.forEach { window.addEventListener(it, listener, true) }
    }

    private fun stopWaitingForGesture() {
        val listener = gestureListener ?: return
        gestureListener = null
        GESTURES.forEach { window.removeEventListener(it, listener, true) }
    }

    /** Chrome leaves full screen when a file dialog opens, so the page returns to it after the dialog. */
    private var returnAfterFileDialog = false

    init {
        document.addEventListener("click", {
            if (it.isOfFileInput()) returnAfterFileDialog = jsIsFullScreen() || gestureListener != null
        }, true)
        val closed: (Event) -> Unit = {
            if (it.isOfFileInput() && returnAfterFileDialog) {
                returnAfterFileDialog = false
                enterFullScreen()
            }
        }
        document.addEventListener("change", closed, true)
        document.addEventListener("cancel", closed, true)
    }

    private fun Event.isOfFileInput(): Boolean = (target as? HTMLInputElement)?.type == "file"

    override fun performHapticFeedback() {
        // navigator.vibrate exists only in Chrome on Android; elsewhere it is silently missing.
        val _ = runCatching { jsVibrate(20) }
    }

    /** The unfiltered picker is an Android workaround for SMB providers; the web needs none. */
    override fun launchSystemFilePicker(onResult: (String?) -> Unit) = onResult(null)

    override fun copyText(text: String) {
        runCatching { jsCopyText(text) }
            .onFailure { loggy("Clipboard write was refused by the browser: $it") }
    }

    /** Null when the browser or the person refuses. The keyboard paste of a text field still works then. */
    override suspend fun clipboardText(): String? =
        runCatching { jsReadClipboard().await<JsString>().toString() }
            .onFailure { loggy("Clipboard read was refused by the browser: $it") }
            .getOrNull()?.takeIf { it.isNotBlank() }

    /** Web Share where the browser has it, the clipboard where it does not. */
    override fun shareText(text: String) {
        val shared = runCatching { jsShareText(text) }.getOrDefault(false)
        if (!shared) copyText(text)
    }
}

private fun jsVibrate(ms: Int): Boolean =
    js("(typeof navigator.vibrate === 'function' ? navigator.vibrate(ms) : false)")

private fun jsCopyText(text: String): Boolean =
    js("(navigator.clipboard ? (navigator.clipboard.writeText(text), true) : false)")

private fun jsReadClipboard(): Promise<JsString> =
    js("(navigator.clipboard && navigator.clipboard.readText ? navigator.clipboard.readText() : Promise.resolve(''))")

private fun jsShareText(text: String): Boolean =
    js("(navigator.share ? (navigator.share({text: text}), true) : false)")

private fun jsCanFullScreen(): Boolean = js("(document.fullscreenEnabled === true)")

private fun jsIsFullScreen(): Boolean = js("(document.fullscreenElement != null)")

/** The whole page goes full screen, not the video alone, so the room controls stay on screen. */
private fun jsRequestFullScreen(onRefused: () -> Unit): Unit =
    js("{ document.documentElement.requestFullscreen({navigationUI: 'hide'}).catch(() => onRefused()); }")

private fun jsExitFullScreen(): Unit = js("{ document.exitFullscreen().catch(() => {}); }")

private val GESTURES = listOf("pointerup", "keydown")

/** Nothing calls this. It keeps the kotlinx.browser.window import in use. */
internal fun pageOrigin(): String = runCatching { window.location.origin }.getOrDefault("")
