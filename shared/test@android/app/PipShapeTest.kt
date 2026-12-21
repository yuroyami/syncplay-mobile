package app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The picture-in-picture window takes the picture's shape, inside the range that Android accepts. */
class PipShapeTest {

    @Test
    fun anUnknownShapeIsWide() = assertEquals(17_778, pipAspectTenThousandths(null))

    @Test
    fun theWindowFollowsThePicture() {
        assertEquals(13_333, pipAspectTenThousandths(4f / 3))
        assertEquals(5_625, pipAspectTenThousandths(9f / 16))
    }

    @Test
    fun anExtremeShapeStaysInsideTheRange() {
        assertTrue(pipAspectTenThousandths(5f) / 10_000.0 <= 2.39)
        assertTrue(pipAspectTenThousandths(0.1f) / 10_000.0 >= 1 / 2.39)
    }

    @Test
    fun theHintIsThePictureInsideItsLayer() {
        // A 4:3 picture in a 1920 x 1080 layer has black bars at the sides.
        assertEquals(listOf(240, 0, 1680, 1080), fittedBounds(0, 0, 1920, 1080, 4f / 3))
        // A 2.39:1 picture has bars at the top and bottom.
        val (l, t, r, b) = fittedBounds(0, 0, 1920, 1080, 2.39f)
        assertEquals(1920, r - l)
        assertTrue(t > 0 && b < 1080)
    }

    /**
     * With no file, the window is 16:9, set every time, so it never keeps the shape of the last
     * video. A file without a picture sets no shape.
     */
    @Test
    fun aRoomWithNoFileGetsAWideWindow() {
        assertEquals(17_778, pipWindowShape(hasVideo = false, noFile = true, aspect = 4f / 3))
        assertEquals(13_333, pipWindowShape(hasVideo = true, noFile = false, aspect = 4f / 3))
        assertNull(pipWindowShape(hasVideo = false, noFile = false, aspect = 4f / 3))
    }

    /** The window has its play key whenever a video is loaded, also when the room screen was locked. */
    @Test
    fun theWindowHasItsKeyWithAVideo() {
        assertEquals(listOf("play"), pipKeys(hasVideo = true, key = "play"))
        assertEquals(emptyList(), pipKeys(hasVideo = false, key = "play"))
    }

    /** The window's key speaks the app's language of this moment, also after a change in the room. */
    @Test
    fun theKeyLabelFollowsTheAppLanguage() {
        try {
            app.i18n.Localization.apply("fr")
            assertEquals("Lecture", pipActionLabel(playing = false))
            app.i18n.Localization.apply("en")
            assertEquals("Play", pipActionLabel(playing = false))
            assertEquals("Pause", pipActionLabel(playing = true))
        } finally {
            app.i18n.Localization.apply("en")
        }
    }
}
