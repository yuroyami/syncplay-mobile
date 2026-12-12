package app.room

import app.room.ui.misc.levelText
import kotlin.test.Test
import kotlin.test.assertEquals

/** The volume and brightness readout keeps one width from 0 to 100 and beyond. */
class GestureReadoutTextTest {
    @Test
    fun theReadoutKeepsItsLengthAt100() {
        val widths = listOf(0, 5, 99, 100, 200).map { levelText("Volume", it).length }
        assertEquals(1, widths.toSet().size, widths.toString())
    }

    @Test
    fun theNumberIsPaddedWithFigureSpaces() {
        assertEquals("Volume   5%", levelText("Volume", 5))
        assertEquals("Volume 100%", levelText("Volume", 100))
    }
}
