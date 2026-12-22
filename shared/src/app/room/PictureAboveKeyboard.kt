package app.room

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

/** The keyboard has this long to stop moving before the picture resizes, so it resizes once. */
private val KEYBOARD_SETTLES = 120.milliseconds

/** A picture lower than this is too small to read, so it keeps its full size under the keyboard. */
private val LOWEST_PICTURE = 96.dp

/** [rememberPictureLift] for the room's chat field, its keyboard and its window. */
@Composable
internal fun pictureLift(ui: RoomUiStateManager, isInPipMode: Boolean): Dp {
    val typing by ui.composerFocused.collectAsState()
    return rememberPictureLift(
        typing = typing && !isInPipMode,
        keyboardPx = WindowInsets.ime.getBottom(LocalDensity.current),
        windowPx = LocalWindowInfo.current.containerSize.height,
    )
}

/**
 * How far the bottom of the picture moves up in the landscape room, so that the whole picture and
 * its subtitles stay in view while the person types (#160). The engine draws the subtitles inside
 * the picture, so this works for every engine.
 */
@Composable
internal fun rememberPictureLift(typing: Boolean, keyboardPx: Int, windowPx: Int): Dp {
    val density = LocalDensity.current
    val fits = windowPx - keyboardPx >= with(density) { LOWEST_PICTURE.roundToPx() }
    val wanted = if (typing && fits) keyboardPx else 0
    var settled by remember { mutableStateOf(0) }
    LaunchedEffect(wanted) {
        delay(KEYBOARD_SETTLES)
        settled = wanted
    }
    return with(density) { settled.toDp() }
}
