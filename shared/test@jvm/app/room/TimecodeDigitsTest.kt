package app.room

import androidx.compose.ui.text.AnnotatedString
import app.room.ui.rightcards.TimecodeDigits
import kotlin.test.Test
import kotlin.test.assertEquals

/** The seek-to field keeps plain digits and only draws them as a timecode (#266). */
class TimecodeDigitsTest {

    private fun shown(digits: String) = TimecodeDigits.filter(AnnotatedString(digits))

    @Test
    fun digitsTypedOneByOneFillInFromTheRight() {
        val steps = "1234".runningFold("") { typed, digit -> typed + digit }.map { shown(it).text.text }
        assertEquals(listOf("", "00:00:01", "00:00:12", "00:01:23", "00:12:34"), steps)
    }

    @Test
    fun theCursorStaysBehindTheLastDigit() {
        for (digits in listOf("1", "12", "123", "123456")) {
            val mapping = shown(digits).offsetMapping
            assertEquals(8, mapping.originalToTransformed(digits.length), "the end of $digits")
            for (at in 0..8) assertEquals(digits.length, mapping.transformedToOriginal(at), "a tap at $at")
            val places = (0..digits.length).map(mapping::originalToTransformed)
            assertEquals(places.sorted(), places)
        }
    }
}
