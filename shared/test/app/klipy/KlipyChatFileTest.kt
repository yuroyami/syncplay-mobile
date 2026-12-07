package app.klipy

import app.uicomponents.AnimatedImageBudget
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Chat sends one of the sizes that Klipy (the GIF service) offers. A receiver refuses a file over
 * [AnimatedImageBudget.MAX_FILE_BYTES], and its chat line then shows no picture.
 */
class KlipyChatFileTest {
    private val limit = AnimatedImageBudget.MAX_FILE_BYTES.toInt()

    private fun file(name: String, size: Int) = KlipyFormat(url = "https://static.klipy.com/$name.gif", size = size)

    @Test
    fun theHdFileGoesWhenItFits() {
        val hd = file("hd", 2_000_000)
        assertEquals(hd, KlipyUtils.chatFile(hd, file("md", 900_000), file("sm", 300_000)))
    }

    @Test
    fun anHdFileOverTheLimitGivesWayToTheMdFile() {
        val md = file("md", 2_900_000)
        assertEquals(md, KlipyUtils.chatFile(file("hd", 11_400_000), md, file("sm", 430_000)))
    }

    @Test
    fun theSmFileGoesWhenNoLargerFileFits() {
        val sm = file("sm", 430_000)
        assertEquals(sm, KlipyUtils.chatFile(file("hd", limit + 1), file("md", limit + 1), sm))
    }

    @Test
    fun aFileOfUnknownSizeCountsAsTooLarge() {
        val sm = file("sm", 300_000)
        assertEquals(sm, KlipyUtils.chatFile(file("hd", 0), file("md", 0), sm))
    }

    @Test
    fun aFileWithNoLinkIsSkipped() {
        val sm = file("sm", 300_000)
        assertEquals(sm, KlipyUtils.chatFile(KlipyFormat(size = 1_000), KlipyFormat(), sm))
    }

    @Test
    fun withNoFileUnderTheLimitTheSmFileGoes() {
        val sm = file("sm", limit + 10)
        assertEquals(sm, KlipyUtils.chatFile(file("hd", limit + 30), file("md", limit + 20), sm))
    }
}
