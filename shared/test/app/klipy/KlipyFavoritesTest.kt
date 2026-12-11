package app.klipy

import app.klipy.KlipyFavorites.isSameAs
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * A favourite saved from a chat link must land in the right tab of the GIF panel (Klipy is the GIF
 * service). Its id must never match a real Klipy id or the id of another saved link. The panel's
 * grid keys its tiles by id, and a duplicate key crashes the grid.
 */
class KlipyFavoritesTest {

    @Test
    fun webpLinkIsASticker() {
        assertEquals(KlipyMediaType.STICKER, KlipyFavorites.fromChatLink("https://static.klipy.com/a/b.webp").type)
        assertEquals(KlipyMediaType.STICKER, KlipyFavorites.fromChatLink("https://static.klipy.com/a/b.WEBP?x=1").type)
    }

    @Test
    fun gifLinkIsAGif() {
        assertEquals(KlipyMediaType.GIF, KlipyFavorites.fromChatLink("https://static.klipy.com/a/b.gif").type)
        // The query is not the path: a ".webp" there says nothing about the file.
        assertEquals(KlipyMediaType.GIF, KlipyFavorites.fromChatLink("https://static.klipy.com/a/b.gif?f=.webp").type)
    }

    @Test
    fun theChatLinkIsTheLinkThatTheFavouriteSends() {
        val link = "https://static.klipy.com/a/b.gif"
        val media = KlipyFavorites.fromChatLink(link)
        assertEquals(link, media.previewUrl)
        assertEquals("", media.fullUrl)
        assertEquals("", media.slug)
    }

    @Test
    fun anOlderSavedFavouriteStillDecodesAndSendsTheSmallLink() {
        // An older version saved the larger file that chat sent then in fullUrl.
        val saved = Json.decodeFromString<KlipyMedia>(
            """{"id":42,"slug":"cat","previewUrl":"https://static.klipy.com/sm.gif","fullUrl":"https://static.klipy.com/hd.gif","type":"GIF"}""",
        )
        assertEquals("https://static.klipy.com/sm.gif", saved.previewUrl)
        val fromPanel = KlipyMedia(id = 42, slug = "cat", previewUrl = "https://static.klipy.com/sm.gif")
        assertTrue(saved.isSameAs(fromPanel))
        // A chat line of an older sender still holds the larger file.
        assertTrue(KlipyFavorites.holds(listOf(saved), KlipyFavorites.fromChatLink("https://static.klipy.com/hd.gif")))
        assertTrue(KlipyFavorites.holds(listOf(saved), KlipyFavorites.fromChatLink("https://static.klipy.com/sm.gif")))
    }

    @Test
    fun anOlderFavouriteFromAChatLinkStillMatchesThatLink() {
        val link = "https://static.klipy.com/a/b.gif"
        val saved = Json.decodeFromString<KlipyMedia>("""{"id":-5,"previewUrl":"$link","fullUrl":"$link","type":"GIF"}""")
        assertEquals(link, saved.previewUrl)
        assertTrue(KlipyFavorites.holds(listOf(saved), KlipyFavorites.fromChatLink(link)))
    }

    @Test
    fun idIsNegativeAndStable() {
        val links = listOf("", "a", "https://static.klipy.com/a/b.gif", "https://x.example/" + "z".repeat(500))
        for (link in links) {
            val id = KlipyFavorites.fromChatLink(link).id
            assertTrue(id < 0, "id for '$link' is $id")
            assertEquals(id, KlipyFavorites.fromChatLink(link).id)
        }
    }

    @Test
    fun differentLinksGetDifferentIds() {
        val ids = (0 until 2000).map { KlipyFavorites.fromChatLink("https://static.klipy.com/g/$it.gif").id }
        assertEquals(ids.size, ids.toSet().size)
        assertNotEquals(
            KlipyFavorites.fromChatLink("https://static.klipy.com/a.gif").id,
            KlipyFavorites.fromChatLink("https://static.klipy.com/b.gif").id,
        )
    }

    @Test
    fun aSavedGifStillMatchesWhenThePanelLinkChanges() {
        // The same Klipy id is the same GIF, whatever link each copy holds.
        val saved = KlipyMedia(id = 42, previewUrl = "https://static.klipy.com/sm.gif")
        val picked = saved.copy(previewUrl = "https://static.klipy.com/md.gif")
        assertTrue(saved.isSameAs(picked))
        assertTrue(KlipyFavorites.holds(listOf(saved), picked))
    }

    @Test
    fun chatLinksMatchOnlyByTheirLink() {
        val a = KlipyFavorites.fromChatLink("https://static.klipy.com/a.gif")
        val b = KlipyFavorites.fromChatLink("https://static.klipy.com/b.gif")
        assertFalse(KlipyFavorites.holds(listOf(a), b))
        assertTrue(KlipyFavorites.holds(listOf(a), KlipyFavorites.fromChatLink("https://static.klipy.com/a.gif")))
    }
}
