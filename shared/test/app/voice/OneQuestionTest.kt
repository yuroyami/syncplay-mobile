package app.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class OneQuestionTest {

    @Test
    fun aSecondAskWaitsForTheSameAnswer() {
        val question = OneQuestion()
        var shown = 0
        val first = question.ask { shown++; true }
        val second = question.ask { shown++; true }
        assertSame(first, second, "a second tap must not replace the open question")
        assertEquals(1, shown)
        question.answer()
        assertTrue(first.isCompleted)
        assertFalse(question.isOpen)
    }

    @Test
    fun aQuestionThatCannotShowIsAnsweredAtOnce() {
        val question = OneQuestion()
        val answer = question.ask { false }
        assertTrue(answer.isCompleted)
        assertFalse(question.isOpen)
    }

    @Test
    fun aNewQuestionCanOpenAfterAnAnswer() {
        val question = OneQuestion()
        val first = question.ask { true }
        question.answer()
        val second = question.ask { true }
        assertFalse(second.isCompleted)
        assertTrue(first !== second)
    }
}
