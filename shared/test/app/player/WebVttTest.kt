package app.player

import app.player.web.webVttOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The browser reads WebVTT only, so the web engine converts every other subtitle file (#217). */
class WebVttTest {

    @Test
    fun aSubRipFileBecomesWebVtt() {
        val srt = "\uFEFF1\r\n00:00:01,500 --> 00:00:03,000\r\nHello\r\n<i>there</i>\r\n\r\n2\r\n01:02:03,4 --> 01:02:05,000\r\nBye\r\n"
        assertEquals(
            "WEBVTT\n\n00:00:01.500 --> 00:00:03.000\nHello\n<i>there</i>\n\n01:02:03.400 --> 01:02:05.000\nBye\n",
            webVttOf(srt, "srt"),
        )
    }

    @Test
    fun aWebVttFileStaysAsItIs() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:02.000\nHello\n"
        assertEquals(vtt, webVttOf(vtt, "vtt"))
    }

    @Test
    fun anAssFileKeepsItsWordsInTimeOrder() {
        val ass = """
            [Script Info]
            [V4+ Styles]
            Format: Name, Fontname
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:05.00,0:00:06.50,Default,,0,0,0,,Second, with a comma
            Dialogue: 0,0:00:01.25,0:00:02.00,Default,,0,0,0,,{\i1}First{\i0}\Nline
        """.trimIndent()
        assertEquals(
            "WEBVTT\n\n00:00:01.250 --> 00:00:02.000\nFirst\nline\n\n00:00:05.000 --> 00:00:06.500\nSecond, with a comma\n",
            webVttOf(ass, "ass"),
        )
    }

    @Test
    fun aFileWithNoCueIsRefused() {
        assertNull(webVttOf("just some words", "txt"))
        assertNull(webVttOf("", "srt"))
        assertNull(webVttOf("[Events]\nDialogue: broken", "ass"))
    }
}
