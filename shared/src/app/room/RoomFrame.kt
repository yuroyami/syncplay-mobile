package app.room

import androidx.compose.foundation.background
import app.room.ui.rightcards.sidePanelWidth
import app.theme.Motion
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeGestures
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import app.theme.Space
import app.theme.Type
import app.theme.palette
import app.uicomponents.LocalIsTelevision
import app.utils.platformCallback

/**
 * The top insets of the room screen: the status bars and the top of the display cutout (the
 * notch). A room is the group of people watching together. The room screen hides the system bars,
 * so the status bars report zero. The cutout inset still keeps content clear of the notch.
 */
@Composable
fun roomTopInsets(): WindowInsets =
    WindowInsets.statusBars.union(WindowInsets.displayCutout.only(WindowInsetsSides.Top))

/**
 * The display cutout on the left and the right, the same on both sides: each side takes the deeper
 * of the two. A phone turned either way then keeps the same margin, also on the side without the
 * notch, so a key at the edge does not touch the screen corner.
 */
@Composable
fun mirroredCutoutInsets(): WindowInsets {
    val cutout = WindowInsets.displayCutout
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val side = maxOf(cutout.getLeft(density, direction), cutout.getRight(density, direction))
    return WindowInsets(left = side, right = side)
}

/** The least height of the status strip of the portrait room, for a screen without a notch. */
private val PortraitStripMin = 28.dp

/**
 * The top inset that the status strip of the portrait room covers: the status bar at rest (its
 * height when it shows, whether or not it shows now, see [app.PlatformCallback.statusBarsAtRest])
 * or the top of the display cutout, whichever is taller. It does not change when the system shows
 * or hides its bars.
 */
@Composable
fun portraitTopInset(): Dp {
    val density = LocalDensity.current
    val bar = platformCallback.statusBarsAtRest().getTop(density)
    val cutout = WindowInsets.displayCutout.getTop(density)
    return with(density) { maxOf(bar, cutout).toDp() }
}

/**
 * The height of the status strip of the portrait room, above the stage: [portraitTopInset], and at
 * least as tall as the room name with a margin, so the strip also has a place on a screen without
 * a notch. A solo room has the strip too, for its clock. The room screen reads it once and gives
 * the one value to the strip, the stage, the video layer and the notices, so they always line up.
 */
@Composable
fun portraitStripHeight(): Dp {
    val line = with(LocalDensity.current) { Type.label.lineHeight.toDp() }
    return maxOf(portraitTopInset(), PortraitStripMin, line + Space.gapTight + 2.dp)
}

/**
 * Places the docks of the room screen (the areas that hold the controls) and pads each dock for
 * the window insets once:
 * - [rail]: the strip of buttons that opens the panels, at the top end. It is a column, or a row
 *   when [railHorizontal] is true.
 * - [status]: the status line, on the top center.
 * - [chat]: the start side, from the top down.
 * - [side]: the panels and the control strip, beside a column rail or under a row rail. On a
 *   [tall] window, a full-width sheet.
 * - [bottom]: the bottom bar, which pads its own gesture inset.
 * - [center]: the play button and the jump keys.
 *
 * [controls] goes on the rail, the status line, the bottom bar and the center keys: the docks
 * that hold only controls. The chat and the panels are left out, because they cover the video.
 *
 * On a wide window, [chatWide] (the chat field has focus) stretches the chat dock to the rail, or
 * to an open panel when [panelOpen] is true, so a long message stays in view. The status line
 * slides up out of the way meanwhile. The message list keeps its width ([LocalChatListWidth]).
 *
 * The chat dock ends above the [keyboard] while it is open, so the newest message stays readable.
 * The other docks stay where they are.
 *
 * The video under the docks and the notices over them are not part of this frame.
 */
@Composable
fun RoomFrame(
    tall: Boolean,
    railHorizontal: Boolean,
    modifier: Modifier = Modifier,
    controls: Modifier = Modifier,
    status: (@Composable BoxScope.() -> Unit)? = null,
    rail: (@Composable BoxScope.() -> Unit)? = null,
    chat: (@Composable BoxScope.() -> Unit)? = null,
    side: (@Composable BoxScope.() -> Unit)? = null,
    bottom: (@Composable BoxScope.() -> Unit)? = null,
    center: (@Composable BoxScope.() -> Unit)? = null,
    chatWide: Boolean = false,
    panelOpen: Boolean = false,
    keyboard: WindowInsets = WindowInsets.ime,
) {
    // A television cuts off the outer edge of the picture and reports no insets for it. The room
    // keeps its controls inside the margin that Android TV asks for (5 percent of 960x540dp).
    val tvSafe = if (LocalIsTelevision.current) WindowInsets(left = 48.dp, top = 27.dp, right = 48.dp, bottom = 27.dp)
                 else WindowInsets(0)
    val topInsets = roomTopInsets().union(tvSafe.only(WindowInsetsSides.Top))
    val sideInsets = mirroredCutoutInsets().union(tvSafe.only(WindowInsetsSides.Horizontal))
    val bottomInsets = WindowInsets.safeGestures.only(WindowInsetsSides.Bottom).union(tvSafe.only(WindowInsetsSides.Bottom))
    val transport = Space.rowTall + Space.gapTight
    // The chat dock keeps clear of the bottom bar, or of the keyboard when that is taller.
    val chatBottom = keyboard.only(WindowInsetsSides.Bottom).union(bottomInsets.add(WindowInsets(bottom = transport)))
    val density = LocalDensity.current
    var railWidth by remember { mutableStateOf(0.dp) }
    val wide = chatWide && !tall
    val away by animateFloatAsState(if (wide) 1f else 0f, Motion.move())

    BoxWithConstraints(modifier.fillMaxSize()) {
        val chatBase = maxWidth * 0.36f
        val edge = with(density) { sideInsets.getRight(density, LocalLayoutDirection.current).toDp() }
        // The rail sits at the edge inset plus gapTight. An open panel sits between the rail and the chat.
        val railStart = edge + Space.gapTight + railWidth + Space.gap
        val chatEnd = if (panelOpen && !railHorizontal) edge + railWidth + Space.gap + sidePanelWidth(maxWidth) + Space.gap else railStart
        val chatWidth by animateDpAsState(if (wide) (maxWidth - chatEnd).coerceAtLeast(chatBase) else chatBase, Motion.move())
        if (rail != null) {
            Box(
                Modifier.align(Alignment.TopEnd).focusGroup()
                    .zIndex(12f)
                    .windowInsetsPadding(topInsets)
                    .windowInsetsPadding(sideInsets)
                    .padding(end = Space.gapTight, top = Space.gapTight)
                    .onSizeChanged { railWidth = with(density) { it.width.toDp() } }
                    .then(controls),
            ) { rail() }
        }
        // The status line sits on the exact center, under the rail row on a tall window. On a
        // wide window the chat takes 36 percent and the status line 26 percent, so they never meet.
        if (status != null) {
            var bottom by remember { mutableStateOf(0f) }
            Box(
                Modifier.align(Alignment.TopCenter).focusGroup()
                    // While the chat field is wide, the status line slides up past the top edge.
                    .graphicsLayer { translationY = -away * bottom; alpha = 1f - away }
                    .windowInsetsPadding(topInsets)
                    .padding(top = if (tall) Space.row + Space.gap else Space.gapTight)
                    .then(if (tall) Modifier.fillMaxWidth(0.6f) else Modifier.fillMaxWidth(0.26f))
                    .onPlaced { bottom = it.positionInParent().y + it.size.height }
                    .then(controls),
                contentAlignment = Alignment.TopCenter,
            ) { if (away < 1f) status() }
        }
        if (chat != null) {
            Box(
                Modifier.align(Alignment.TopStart).focusGroup()
                    .then(if (tall) Modifier.fillMaxWidth() else Modifier.width(chatWidth))
                    .fillMaxHeight()
                    .windowInsetsPadding(topInsets)
                    .padding(top = if (tall) Space.row + Space.gap else Space.gapTight)
                    .windowInsetsPadding(chatBottom),
            ) {
                CompositionLocalProvider(LocalChatListWidth provides if (tall) Dp.Unspecified else chatBase) { chat() }
            }
        }
        if (side != null) {
            Box(
                Modifier.align(Alignment.CenterEnd).focusGroup()
                    .then(if (tall) Modifier.fillMaxWidth() else Modifier)
                    .fillMaxHeight()
                    .zIndex(10f)
                    .windowInsetsPadding(topInsets)
                    .windowInsetsPadding(sideInsets)
                    .windowInsetsPadding(bottomInsets)
                    .padding(
                        top = if (railHorizontal) Space.row + Space.gap else Space.gapTight,
                        bottom = transport,
                        end = if (tall) 0.dp else if (railHorizontal) Space.gapTight else railWidth + Space.gap,
                    ),
            ) { side() }
        }
        if (bottom != null) {
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().focusGroup().then(controls)) { bottom() }
        }
        if (center != null) {
            Box(Modifier.align(Alignment.Center).focusGroup().then(controls)) { center() }
        }
    }
}

/** The width of the message list in the chat dock, or [Dp.Unspecified] for the full dock. */
val LocalChatListWidth = compositionLocalOf { Dp.Unspecified }

/** The height of the tab row under the stage of the portrait room. */
val PortraitTabRowHeight = Space.touchMin

/**
 * The bounds of the stage, the video area of the room in a window taller than wide: the full width
 * in 16:9, under the status strip, which is [stripHeight] tall ([portraitStripHeight]). The video
 * layer and the controls over it both take these bounds.
 */
fun Modifier.portraitStage(stripHeight: Dp): Modifier =
    fillMaxWidth().padding(top = stripHeight).aspectRatio(16f / 9f)

/**
 * The room in a window taller than wide, top to bottom: the [strip] (the status strip,
 * [stripHeight] tall, see [portraitStripHeight]), the [stage] (see [portraitStage]), the [tabs],
 * the main box ([main]: chat, or one page in place of chat) and the [composer] (the chat input
 * row). The strip and the composer share one colour ([app.theme.Palette.roomBar]).
 *
 * The composer bar runs to the bottom edge of the screen: its colour fills the bottom inset, and
 * only its content keeps above the inset. With the keyboard open, the tab row folds away, and the
 * composer rides on the keyboard. The main box clips what it holds, so a page that slides in never
 * shows over the composer. Without a composer, the content above keeps clear of the bottom inset.
 * [lower] goes on everything under the stage. [mainTop] moves the main box down by that many
 * pixels, for the notices that sit over its top edge.
 */
@Composable
fun RoomPortraitFrame(
    keyboardOpen: Boolean,
    stripHeight: Dp,
    modifier: Modifier = Modifier,
    lower: Modifier = Modifier,
    mainTop: () -> Int = { 0 },
    strip: @Composable BoxScope.() -> Unit,
    stage: @Composable BoxScope.() -> Unit,
    tabs: @Composable () -> Unit,
    main: @Composable BoxScope.() -> Unit,
    composer: (@Composable () -> Unit)? = null,
) {
    // Above the keyboard while it is open, and above the bottom gesture area otherwise.
    val bottomInsets = WindowInsets.ime.union(WindowInsets.safeGestures).only(WindowInsetsSides.Bottom)
    val bar = palette.roomBar
    Column(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(stripHeight).background(bar)) { strip() }
        // The strip takes the top insets, so nothing in the stage pads for the notch again.
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).consumeWindowInsets(WindowInsets(top = stripHeight))) { stage() }
        Column(lower.weight(1f).fillMaxWidth().then(if (composer == null) Modifier.windowInsetsPadding(bottomInsets) else Modifier)) {
            // The composer pads for the bottom insets, so the tab row and the pages above it must not.
            Column(Modifier.weight(1f).fillMaxWidth().then(if (composer != null) Modifier.consumeWindowInsets(bottomInsets) else Modifier)) {
                if (!keyboardOpen) tabs()
                Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().pushedDown(mainTop)) { main() }
            }
            if (composer != null) {
                Box(Modifier.fillMaxWidth().background(bar).windowInsetsPadding(bottomInsets)) { composer() }
            }
        }
    }
}

/**
 * Moves the content down by [top] pixels and makes it that much shorter. [top] is read while
 * laying out, so a change moves the content and recomposes nothing.
 */
private fun Modifier.pushedDown(top: () -> Int): Modifier = layout { measurable, constraints ->
    val shift = top().coerceIn(0, constraints.maxHeight)
    val placeable = measurable.measure(constraints.offset(vertical = -shift))
    layout(placeable.width, placeable.height + shift) { placeable.place(0, shift) }
}
