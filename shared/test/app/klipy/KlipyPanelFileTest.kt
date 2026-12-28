package app.klipy

import app.klipy.KlipyUtils.toPagedResult
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Chat sends the file that the GIF panel shows: the sm file of Klipy (the GIF service). Chat draws
 * a GIF at the size of a panel tile, so a larger file only costs data.
 */
class KlipyPanelFileTest {

    private fun file(name: String, size: Int, ext: String = "gif") = KlipyFormat(url = "https://static.klipy.com/$name.$ext", size = size)

    @Test
    fun theSmFileGoesAlsoWhenTheLargerFilesAreSmall() {
        val sm = file("sm", 300_000)
        assertEquals(sm, KlipyUtils.panelFile(sm, file("md", 900_000), file("hd", 2_000_000)))
    }

    @Test
    fun withoutAnSmLinkTheMdFileGoes() {
        val md = file("md", 900_000)
        assertEquals(md, KlipyUtils.panelFile(KlipyFormat(size = 1_000), md, file("hd", 2_000_000)))
    }

    @Test
    fun withOnlyAnHdLinkTheHdFileGoes() {
        val hd = file("hd", 2_000_000)
        assertEquals(hd, KlipyUtils.panelFile(KlipyFormat(), KlipyFormat(), hd))
    }

    @Test
    fun aGifAndAStickerSendTheLinkThatTheirTileShows() {
        fun resolution(name: String) = KlipyResolution(gif = file(name, 1_000), webp = file(name, 1_000, "webp"))
        val item = KlipyItem(id = 7, slug = "cat", file = KlipyFile(hd = resolution("hd"), md = resolution("md"), sm = resolution("sm")))
        val response = KlipySearchResponse(data = KlipySearchWrapper(data = listOf(item)))

        val gif = response.toPagedResult(KlipyMediaType.GIF).items.single()
        assertEquals("https://static.klipy.com/sm.gif", gif.previewUrl)
        assertEquals("", gif.fullUrl, "a new item keeps no second link")

        val sticker = response.toPagedResult(KlipyMediaType.STICKER).items.single()
        assertEquals("https://static.klipy.com/sm.webp", sticker.previewUrl)
    }

    @Test
    fun aLightTileShowsTheXsFileAndChatStillSendsTheSmFile() {
        fun resolution(name: String) = KlipyResolution(gif = file(name, 1_000), webp = file(name, 1_000, "webp"))
        fun media(file: KlipyFile, light: Boolean) =
            KlipySearchResponse(data = KlipySearchWrapper(data = listOf(KlipyItem(id = 7, file = file))))
                .toPagedResult(KlipyMediaType.GIF, lightTiles = light).items.single()

        val full = KlipyFile(sm = resolution("sm"), xs = resolution("xs"))
        assertEquals("https://static.klipy.com/xs.gif", media(full, light = true).shownUrl)
        assertEquals("https://static.klipy.com/sm.gif", media(full, light = true).previewUrl)
        assertEquals("https://static.klipy.com/sm.gif", media(full, light = false).shownUrl)
        assertEquals("https://static.klipy.com/sm.gif", media(KlipyFile(sm = resolution("sm")), light = true).shownUrl, "without an xs file")
    }
}
