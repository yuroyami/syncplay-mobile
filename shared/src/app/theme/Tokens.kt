package app.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

/*
 * The design tokens: the sizes, radii, durations, text styles and colors that surfaces read. App
 * code should take these values from here. A lint test in test@jvm (DesignLintTest) enforces this
 * for text sizes only.
 */

/** Spacing and sizes, mostly in steps of 6dp. A row is 42dp on purpose, so lists stay dense. */
object Space {
    val u = 6.dp
    val rowCompact = 36.dp
    val row = 42.dp
    val rowTall = 54.dp
    val bar = 54.dp
    val hero = 60.dp
    val gutter = 18.dp
    val gap = 12.dp
    val gapTight = 6.dp
    val valueCol = 90.dp
    val valueMax = 160.dp
    val groupHead = 30.dp
    val glyph = 20.dp
    val glyphLarge = 24.dp
    val hair = 1.dp
    val touchMin = 48.dp
    /** The height of a field drawn as a well, and of the keys beside it in the portrait composer. */
    val well = 40.dp
    /** The maximum width of a notice and of the chat over the video, so lines stay short. */
    val noticeWidth = 420.dp
}

/**
 * The sizes of a list: the row heights, the side margin (gutter), the height of a group heading,
 * the touch height of a control in a row ([touch]) and the top and bottom padding of a row with
 * two lines ([pad]). A dense surface provides [Compact] through [LocalListMetrics], so more rows fit.
 */
@Immutable
data class ListMetrics(val row: Dp, val rowTall: Dp, val gutter: Dp, val groupHead: Dp, val touch: Dp, val pad: Dp) {
    companion object {
        val Regular = ListMetrics(
            row = Space.row, rowTall = Space.rowTall, gutter = Space.gutter, groupHead = Space.groupHead,
            touch = Space.touchMin, pad = Space.gapTight,
        )

        /**
         * For the in-room settings, which share the screen with the video. A switch, a stepper or
         * a swatch there is only as tall as the row, so its row does not grow to 48dp.
         */
        val Compact = ListMetrics(
            row = Space.rowCompact, rowTall = 44.dp, gutter = Space.gap, groupHead = 24.dp,
            touch = Space.rowCompact, pad = 3.dp,
        )
    }
}

/** The list sizes of the surface around: [ListMetrics.Regular], unless a dense surface provides [ListMetrics.Compact]. */
val LocalListMetrics = staticCompositionLocalOf { ListMetrics.Regular }

/** Corner radii. They are small, so shapes stay nearly square and are never pill-shaped. */
object Radius {
    val none = 0.dp
    val tight = 2.dp
    val control = 3.dp
    val panel = 8.dp

    val tightShape = RoundedCornerShape(tight)
    val controlShape = RoundedCornerShape(control)
    val panelShape = RoundedCornerShape(panel)
}

/** Animation timing: three durations, one easing curve and one spring. */
object Motion {
    const val quickMs = 120
    const val moveMs = 220

    /** For things that come and go on their own, such as notices: slow enough to follow, never a jolt. */
    const val fadeMs = 400

    val easing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * True when the platform setting or the Reduce motion switch is on. AdamScreen, the app root,
     * sets it. [quick] and [move] then take 0 ms.
     */
    @kotlin.concurrent.Volatile
    var reduced: Boolean = false

    fun <T> quick(): TweenSpec<T> = tween(if (reduced) 0 else quickMs, easing = easing)
    fun <T> move(): TweenSpec<T> = tween(if (reduced) 0 else moveMs, easing = easing)
    fun <T> fade(): TweenSpec<T> = tween(if (reduced) 0 else fadeMs, easing = easing)
    fun <T> drag(): SpringSpec<T> = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
}

/** The five text roles for one font family, built once per family and provided by [LocalType]. */
@Immutable
class TypeRoles(
    val display: TextStyle,
    val label: TextStyle,
    val value: TextStyle,
    val group: TextStyle,
    val note: TextStyle,
    regular: TypeRoles? = null,
) {
    /** The roles of the screen. [compact] roles keep them, so a dialog over a dense list uses them again. */
    val regular: TypeRoles = regular ?: this

    /**
     * Smaller and lighter roles for a dense list, such as the in-room settings: the label at 13sp
     * and the value at 12sp, both at normal weight. The group heading keeps 11sp, the smallest
     * readable size ([AutoSize.readableFloor]), at a lighter weight. The display role stays.
     */
    fun compact(): TypeRoles = TypeRoles(
        display = display,
        label = label.copy(fontSize = 13.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp, lineHeight = 17.sp),
        value = value.copy(fontSize = 12.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.2.sp, lineHeight = 15.sp),
        group = group.copy(fontWeight = FontWeight.Medium, letterSpacing = 1.sp, lineHeight = 13.sp),
        note = note.copy(fontSize = 12.sp, lineHeight = 17.sp),
        regular = this.regular,
    )

    companion object {
        fun from(family: FontFamily): TypeRoles {
            fun role(size: Int, weight: FontWeight, tracking: Float, line: Int, features: String? = null) = TextStyle(
                fontFamily = family,
                fontSize = size.sp,
                fontWeight = weight,
                letterSpacing = tracking.sp,
                lineHeight = line.sp,
                fontFeatureSettings = features,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
            )
            return TypeRoles(
                display = role(24, FontWeight.Bold, -0.5f, 28),
                label = role(15, FontWeight.Medium, -0.1f, 19),
                value = role(13, FontWeight.Medium, 0.3f, 16, features = "tnum"),
                group = role(11, FontWeight.SemiBold, 1.5f, 14),
                note = role(13, FontWeight.Normal, 0f, 19),
            )
        }
    }
}

/**
 * The limits for auto-sizing a label that does not fit its width.
 *
 * A control rarely chooses its own width. For example, an engine badge (an engine is one of the
 * video players that the app can drive) gets a third of the engine picker, and a segment gets its
 * share of the row. English words are short there, but other languages need more room, so the
 * size range must be wide. A label shrinks down to [floor] before it is cut off, and it never
 * gets smaller than [floor].
 */
object AutoSize {
    val floor = 5.sp

    /** The lowest floor, for a label that must shrink to fit whole and never end with an ellipsis. */
    val lowest = 1.sp

    /**
     * The floor for text that people read, such as the state on the room's status line: the
     * smallest standard text size on Android and iOS.
     */
    val readableFloor = 11.sp

    /** Auto-sizing moves in 0.5sp steps, so fitted sizes stay on a regular scale. */
    val step = 0.5.sp
}

/** Defaults to the system font family, so a composable drawn outside AdamScreen still lays out. */
val LocalType = staticCompositionLocalOf { TypeRoles.from(FontFamily.Default) }

/** Reads a text role: `Type.label`. GroupHeading uppercases its text, not the [group] style. */
object Type {
    val display: TextStyle @Composable @ReadOnlyComposable get() = LocalType.current.display
    val label: TextStyle @Composable @ReadOnlyComposable get() = LocalType.current.label
    val value: TextStyle @Composable @ReadOnlyComposable get() = LocalType.current.value
    val group: TextStyle @Composable @ReadOnlyComposable get() = LocalType.current.group
    val note: TextStyle @Composable @ReadOnlyComposable get() = LocalType.current.note
}

/**
 * The semantic palette: the colors that surfaces read, never the Material scheme roles. Over the
 * video, the room screen (where the group watches together) provides [overVideo] instead. That
 * palette fixes the grounds dark and the inks white, and keeps only the theme's accent and brand
 * ramp, both made for the dark ground. The status colors are fixed, so no theme changes them.
 */
@Immutable
data class Palette(
    val ground: Color,
    val panel: Color,
    val ink: Color,
    val inkDim: Color,
    val inkFaint: Color,
    val rule: Color,
    val trackOff: Color,
    /** The theme's primary seed, moved in lightness until it reads at 4.5:1 on [ground]. */
    val accent: Color,
    /** The brand ramp ([buildBrandRamp]). Draw it with [brandBrush], with [brandInk] on top. */
    val brandField: List<Color>,
    val ok: Color,
    /**
     * The readiness green for text. [ok] is the same green for a filled shape.
     *
     * [ok] is fixed on purpose and fills a readiness square on its own ground. Text sits on the
     * theme's own surface. On the light theme, that surface is so pale that the bright [ok] green
     * has a contrast of roughly 1:1 against it. This color stays readable there.
     */
    val okText: Color,
    /** The blue of a neutral message, as text on the surface. */
    val infoText: Color,
    /** The warning amber, fixed like [ok] and [bad]. */
    val warn: Color,
    val bad: Color,
    val disabled: Color,
    val isDark: Boolean,
    /** The brand ramp for dark ink, which [overVideo] uses, because the room is always dark. */
    val videoField: List<Color> = brandField,
    /** The theme's primary seed as stored. [overVideo] fits it again, for the dark ground. */
    val accentSeed: Color = accent,
) {
    /**
     * The ink color for text on a filled control, computed from [fill] instead of stored.
     *
     * A stored color goes stale when a palette repurposes [accent]. The add-media button does
     * that: it paints itself with the brand ramp and turns [accent] into [brandInk], the ink that
     * reads on the ramp. A label that used a stored token would then match its own button.
     * The 0.19 cut is where white and near-black give the same contrast against the fill.
     */
    fun inkOn(fill: Color): Color = if (fill.luminance() > 0.19f) VideoGround else Color.White

    /**
     * The ink for text and glyphs on the brand ramp: white or [VideoGround], whichever reads
     * better on the ramp's weakest colour. The ramp gives this ink at least 4.6:1.
     */
    val brandInk: Color by lazy {
        val dark = brandField.minOf { contrastRatio(it, VideoGround) }
        val light = brandField.minOf { contrastRatio(it, Color.White) }
        if (dark >= light) VideoGround else Color.White
    }

    /**
     * The ground of the two bars of the portrait room: the status strip above the video and the
     * composer at the bottom. It is the panel colour laid on the ground, so it is always opaque.
     */
    val roomBar: Color get() = panel.compositeOver(ground)

    fun overVideo(): Palette = copy(
        ground = VideoGround,
        panel = VideoPanel,
        ink = Color.White,
        inkDim = Color.White.copy(alpha = 0.62f),
        inkFaint = Color.White.copy(alpha = 0.42f),
        rule = Color.White.copy(alpha = 0.10f),
        trackOff = Color.White.copy(alpha = 0.12f),
        accent = readableOn(accentSeed, VideoGround),
        brandField = videoField,
        okText = Ok,
        infoText = Info,
        warn = Warn,
        disabled = Color.White.copy(alpha = 0.38f),
        isDark = true,
    )

    companion object {
        /** The readiness green, fixed like [Bad] so no theme can make "not ready" look ready. */
        val Ok = Color(0xFF6ECB5A)

        /** A dark green for text on a light ground: about 4.6:1 against the Daylight surface. */
        val OkOnLight = Color(0xFF14532D)

        /** The blue of a neutral message, bright for a dark surface and deep for a light one. */
        val Info = Color(0xFF7EA6FF)
        val InfoOnLight = Color(0xFF173F8A)
        val Bad = Color(0xFFE85455)

        /** The warning amber on a dark ground. A theme seed made warnings coral or charcoal. */
        val Warn = Color(0xFFE5A13A)

        /** The warning amber for a light ground: about 6:1 against the Daylight surface. */
        val WarnOnLight = Color(0xFF8A5300)
        val VideoGround = Color(0xFF0E0E12)
        val VideoPanel = Color(0xFF1B1B21)

        fun from(scheme: ColorScheme, theme: SaveableTheme): Palette {
            return Palette(
                ground = scheme.background,
                panel = scheme.surfaceContainerHigh,
                ink = scheme.onSurface,
                inkDim = scheme.onSurface.copy(alpha = 0.62f),
                inkFaint = scheme.onSurface.copy(alpha = 0.42f),
                rule = scheme.outlineVariant,
                trackOff = scheme.onSurface.copy(alpha = 0.12f),
                accent = readableOn(Color(theme.primaryColor), scheme.background),
                brandField = theme.brandRamp,
                ok = Ok,
                okText = if (theme.isDark) Ok else OkOnLight,
                infoText = if (theme.isDark) Info else InfoOnLight,
                warn = if (theme.isDark) Warn else WarnOnLight,
                bad = Bad,
                disabled = scheme.onSurface.copy(alpha = 0.38f),
                isDark = theme.isDark,
                videoField = theme.videoRamp,
                accentSeed = Color(theme.primaryColor),
            )
        }
    }
}

/** Defaults to the brand theme ([TRINITY]), so previews need no provider. */
val LocalPalette = staticCompositionLocalOf { Palette.from(TRINITY.dynamicScheme, TRINITY) }

/**
 * The palette of the surface that a screen draws on. A dialog switches back to this palette.
 *
 * [LocalPalette] is not always the screen's palette: a control that fills itself with the brand
 * gradient provides a palette whose ink reads on that gradient. A dialog opened from inside such a
 * control is its own surface. Without this palette, the dialog would draw that control's dark ink
 * on its own dark panel. AdamScreen and the room screen provide it next to [LocalPalette].
 */
val LocalSurfacePalette = staticCompositionLocalOf { Palette.from(TRINITY.dynamicScheme, TRINITY) }

val palette: Palette @Composable @ReadOnlyComposable get() = LocalPalette.current

/** Which kind of surface something is. The treatment per tier is in GlassSurface.kt. */
enum class Tier { Flat, Panel, Chrome, Scrim }

/** A room key that cannot work now (the GIF key or the voice key): a little below [Palette.disabled], so it reads as off next to the dim keys around it. */
val Palette.blockedKey: Color get() = disabled.copy(alpha = disabled.alpha * 0.75f)
