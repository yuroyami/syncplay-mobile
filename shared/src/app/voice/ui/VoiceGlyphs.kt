package app.voice.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/*
 * The glyphs of voice chat. An ear stands for what you hear, a microphone for what you send, and
 * level bars for a voice that sounds right now. They use a 24 x 24 viewport and a 2 unit round
 * stroke, so they sit next to the Material glyphs of the other room keys. The tint keeps the alpha
 * of the faint parts.
 */

/** The alpha of a part that is there but does not count, such as sound under the send level. */
private const val FAINT = 0.42f

private const val STROKE = 2f

private val Ink = SolidColor(Color.Black)

private fun glyph(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .apply(block)
        .build()

/** A round stroke. */
private fun ImageVector.Builder.line(width: Float = STROKE, alpha: Float = 1f, shape: PathBuilder.() -> Unit) {
    path(
        stroke = Ink,
        strokeAlpha = alpha,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = shape,
    )
}

/** An upright level bar from [top] to [bottom]. */
private fun ImageVector.Builder.bar(x: Float, top: Float, bottom: Float, width: Float = STROKE, alpha: Float = 1f) {
    line(width, alpha) {
        moveTo(x, top)
        lineTo(x, bottom)
    }
}

/** The ear: the outer rim from the front to the lobe, and the inner fold. Its opening faces left. */
private fun ImageVector.Builder.ear(width: Float = STROKE, alpha: Float = 1f) {
    line(width, alpha) {
        moveTo(6.5f, 9.5f)
        curveTo(6.5f, 5.6f, 9.1f, 3f, 12.5f, 3f)
        curveTo(15.9f, 3f, 18.5f, 5.6f, 18.5f, 9f)
        curveTo(18.5f, 11.5f, 17.3f, 12.8f, 15.9f, 14.1f)
        curveTo(14.7f, 15.2f, 14.3f, 16f, 14f, 17.4f)
        curveTo(13.6f, 19.5f, 12.3f, 21f, 10.4f, 21f)
        curveTo(8.8f, 21f, 7.7f, 20.1f, 7.3f, 18.7f)
    }
    line(width, alpha) {
        moveTo(9.9f, 9.4f)
        curveTo(9.9f, 7.7f, 11f, 6.5f, 12.5f, 6.5f)
        curveTo(14f, 6.5f, 15.1f, 7.6f, 15.1f, 9f)
        curveTo(15.1f, 10.3f, 14.3f, 10.9f, 13.4f, 11.7f)
    }
}

/** The whole box without a band along the slash, so the slash has a gap on each side. */
private val AroundSlash = PathData {
    moveTo(0f, 0f)
    lineTo(24f, 0f)
    lineTo(24f, 24f)
    lineTo(0f, 24f)
    close()
    // The band runs against the box, so the nonzero fill rule leaves it out.
    moveTo(1.2f, 4.6f)
    lineTo(19.4f, 22.8f)
    lineTo(22.8f, 19.4f)
    lineTo(4.6f, 1.2f)
    close()
}

/** Hear mode, and a member whose voice can reach you: an ear. */
val VoiceHearGlyph: ImageVector by lazy {
    glyph("voice-hear") { ear() }
}

/** Voice off, and a member that you muted: an ear with a slash. */
val VoiceOffGlyph: ImageVector by lazy {
    glyph("voice-off") {
        group(clipPathData = AroundSlash) { ear() }
        line {
            moveTo(4.2f, 4.2f)
            lineTo(19.8f, 19.8f)
        }
    }
}

/** The microphone: a solid head in a cradle on a stem. */
private fun ImageVector.Builder.mic() {
    path(fill = Ink) {
        moveTo(12f, 2.5f)
        arcTo(3f, 3f, 0f, false, true, 15f, 5.5f)
        lineTo(15f, 11.5f)
        arcTo(3f, 3f, 0f, false, true, 9f, 11.5f)
        lineTo(9f, 5.5f)
        arcTo(3f, 3f, 0f, false, true, 12f, 2.5f)
        close()
    }
    line {
        moveTo(5.8f, 11.2f)
        curveTo(5.8f, 14.7f, 8.5f, 17.4f, 12f, 17.4f)
        curveTo(15.5f, 17.4f, 18.2f, 14.7f, 18.2f, 11.2f)
    }
    line {
        moveTo(12f, 17.6f)
        lineTo(12f, 21f)
    }
}

/** Speak mode, and voice off on the voice key: a microphone. */
val VoiceSpeakGlyph: ImageVector by lazy {
    glyph("voice-speak") { mic() }
}

/**
 * Hear mode on the voice key: the microphone, with a small ear in its bottom end corner. The
 * microphone leaves a gap around the ear, so the ear reads as a badge. The key keeps the
 * microphone in every mode, so it always reads as voice chat.
 */
val VoiceMicHearGlyph: ImageVector by lazy {
    glyph("voice-mic-hear") {
        group(clipPathData = AroundEarMark) { mic() }
        // Its stroke draws at 1.7 units after the scale, a little thinner than the microphone.
        group(scaleX = EAR_MARK_SCALE, scaleY = EAR_MARK_SCALE, translationX = 12.5f, translationY = 13.1f) {
            ear(width = 1.7f / EAR_MARK_SCALE)
        }
    }
}

/** The scale of the small ear on the voice key, against a full-size ear. */
private const val EAR_MARK_SCALE = 0.46f

/** The whole box without its bottom end corner, where the small ear of the voice key sits. */
private val AroundEarMark = PathData {
    moveTo(0f, 0f)
    lineTo(24f, 0f)
    lineTo(24f, 13.5f)
    lineTo(14f, 13.5f)
    lineTo(14f, 24f)
    lineTo(0f, 24f)
    close()
}

/** A member who talks right now: three level bars. They are heavier, because the roster draws them small. */
val VoiceTalkingGlyph: ImageVector by lazy {
    glyph("voice-talking") {
        bar(6f, 10f, 14f, width = 2.8f)
        bar(12f, 5.5f, 18.5f, width = 2.8f)
        bar(18f, 8.5f, 15.5f, width = 2.8f)
    }
}

/** The volume of the voices: sound waves that reach a smaller ear. It is not the volume of the video. */
val VoiceVolumeGlyph: ImageVector by lazy {
    glyph("voice-volume") {
        // The stroke is wider here, so it is 2 units again after the group makes the ear smaller.
        group(scaleX = EAR_SMALL, scaleY = EAR_SMALL, translationX = 6.2f, translationY = 1.8f) { ear(STROKE / EAR_SMALL) }
        line {
            moveTo(6.6f, 8.4f)
            curveTo(7.7f, 10.6f, 7.7f, 13.4f, 6.6f, 15.6f)
        }
        line {
            moveTo(3f, 6f)
            curveTo(5f, 9.6f, 5f, 14.4f, 3f, 18f)
        }
    }
}

/** Microphone sensitivity: level bars over a line. Only the sound above the line is sent, so the rest is faint. */
val VoiceSensitivityGlyph: ImageVector by lazy {
    glyph("voice-sensitivity") {
        line {
            moveTo(2.5f, 14f)
            lineTo(21.5f, 14f)
        }
        bar(5f, 10.5f, 11f)
        bar(9.5f, 6.5f, 11f)
        bar(14.5f, 3.5f, 11f)
        bar(19f, 8.5f, 11f)
        bar(5f, 17f, 17.5f, alpha = FAINT)
        bar(9.5f, 17f, 19.5f, alpha = FAINT)
        bar(14.5f, 17f, 21f, alpha = FAINT)
        bar(19f, 17f, 18.5f, alpha = FAINT)
    }
}

/** Noise suppression: a faint rough wave that turns into a smooth one. */
val VoiceNoiseGlyph: ImageVector by lazy {
    glyph("voice-noise") {
        line(alpha = FAINT) {
            moveTo(2f, 12f)
            lineTo(3.6f, 7.5f)
            lineTo(5.6f, 16f)
            lineTo(7.6f, 6f)
            lineTo(9.6f, 15f)
            lineTo(11f, 12f)
        }
        line {
            moveTo(11f, 12f)
            curveTo(12.4f, 8f, 14.2f, 8f, 15.5f, 12f)
            curveTo(16.8f, 16f, 18.6f, 16f, 20f, 12f)
            lineTo(22f, 12f)
        }
    }
}

/** Lower the movie while others talk: a screen with a play mark, and an arrow down. */
val VoiceLowerMovieGlyph: ImageVector by lazy {
    glyph("voice-lower-movie") {
        line {
            moveTo(4.7f, 5.5f)
            lineTo(13.3f, 5.5f)
            arcTo(2.2f, 2.2f, 0f, false, true, 15.5f, 7.7f)
            lineTo(15.5f, 16.3f)
            arcTo(2.2f, 2.2f, 0f, false, true, 13.3f, 18.5f)
            lineTo(4.7f, 18.5f)
            arcTo(2.2f, 2.2f, 0f, false, true, 2.5f, 16.3f)
            lineTo(2.5f, 7.7f)
            arcTo(2.2f, 2.2f, 0f, false, true, 4.7f, 5.5f)
            close()
        }
        path(fill = Ink) {
            moveTo(7.2f, 8.8f)
            lineTo(12f, 12f)
            lineTo(7.2f, 15.2f)
            close()
        }
        line {
            moveTo(20f, 6.5f)
            lineTo(20f, 16f)
        }
        line {
            moveTo(17.4f, 13.9f)
            lineTo(20f, 17f)
            lineTo(22.6f, 13.9f)
        }
    }
}

/** Voice chat as a whole: a speech bubble with level bars inside. */
val VoiceChatGlyph: ImageVector by lazy {
    glyph("voice-chat") {
        line {
            moveTo(5.2f, 4f)
            lineTo(18.8f, 4f)
            curveTo(20f, 4f, 21f, 5f, 21f, 6.2f)
            lineTo(21f, 14.3f)
            curveTo(21f, 15.5f, 20f, 16.5f, 18.8f, 16.5f)
            lineTo(11.5f, 16.5f)
            lineTo(7.2f, 20.3f)
            lineTo(7.2f, 16.5f)
            lineTo(5.2f, 16.5f)
            curveTo(4f, 16.5f, 3f, 15.5f, 3f, 14.3f)
            lineTo(3f, 6.2f)
            curveTo(3f, 5f, 4f, 4f, 5.2f, 4f)
            close()
        }
        bar(8.2f, 9.4f, 11.1f)
        bar(12f, 7.5f, 13f)
        bar(15.8f, 9f, 11.5f)
    }
}

/** How much smaller the ear of [VoiceVolumeGlyph] is. */
private const val EAR_SMALL = 0.84f
