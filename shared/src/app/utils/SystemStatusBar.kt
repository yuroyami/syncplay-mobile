package app.utils

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the system shows its own status bar over the top of the app window now, as the window
 * insets say before the room hides the bars from the app. The status strip of the portrait room
 * hides its content while the bar shows, so two clocks never overlap. Android 11 and later report
 * it. Older Android and the other platforms report nothing, and the strip then always shows its
 * content.
 */
object SystemStatusBar {
    private val current = MutableStateFlow(false)

    val shown: StateFlow<Boolean> = current.asStateFlow()

    fun report(shown: Boolean) {
        current.value = shown
    }
}
