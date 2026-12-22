package app.utils

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

/** The desktop window opens where it was closed, as long as that display is still there (#324). */
class WindowFitTest {
    private val main = Rectangle(0, 0, 1920, 1080)
    private val right = Rectangle(1920, 0, 2560, 1440)
    private val left = Rectangle(-1280, 0, 1280, 1024)

    @Test
    fun aWindowOnASecondDisplayStaysThere() {
        val saved = Rectangle(2200, 200, 1280, 800)
        assertEquals(saved, fitWindow(saved, listOf(main, right)))
        val negative = Rectangle(-1100, 100, 900, 600)
        assertEquals(negative, fitWindow(negative, listOf(main, right, left)))
    }

    @Test
    fun aWindowWhoseDisplayIsGoneOpensInsideTheMainOne() {
        assertEquals(Rectangle(640, 200, 1280, 800), fitWindow(Rectangle(2200, 200, 1280, 800), listOf(main)))
    }

    @Test
    fun aWindowLargerThanItsDisplayShrinksToIt() {
        assertEquals(Rectangle(0, 0, 1920, 1080), fitWindow(Rectangle(-10, -10, 3000, 2000), listOf(main)))
    }

    @Test
    fun withoutAKnownDisplayTheSavedPlaceIsKept() {
        assertEquals(Rectangle(50, 60, 800, 480), fitWindow(Rectangle(50, 60, 100, 100), emptyList()))
    }
}
