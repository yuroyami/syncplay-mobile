package app.klipy

import app.design.DesignHarness
import app.preferences.Preferences.KLIPY_FAVORITES
import app.preferences.datastore
import app.preferences.flow
import app.preferences.prefKey
import app.preferences.set
import app.preferences.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** The stored favourites: no change is lost, and a read with no change decodes nothing. */
class KlipyFavoritesStoreTest {

    private fun reset(to: Set<String>) = runBlocking {
        DesignHarness.initDatastore()
        KLIPY_FAVORITES.set(to)
        withTimeout(2_000) { KLIPY_FAVORITES.flow().first { it == to } }
    }

    private fun stored(): Set<String> = runBlocking {
        DesignHarness.initDatastore()
        KLIPY_FAVORITES.value()
    }

    @Test
    fun favouritesAddedAtTheSameTimeAreAllKept() {
        val before = stored()
        reset(emptySet())
        try {
            val links = (1..20).map { "https://static.klipy.com/fav-$it.gif" }
            runBlocking {
                links.map { link -> async(Dispatchers.Default) { KlipyFavorites.add(KlipyFavorites.fromChatLink(link)) } }.awaitAll()
            }
            val kept = runBlocking { datastore.data.first()[KLIPY_FAVORITES.prefKey()] ?: emptySet() }
            assertEquals(20, kept.size, "every favourite is stored")
        } finally {
            reset(before)
        }
    }

    @Test
    fun aSecondReadWithNoChangeDecodesNothing() {
        val before = stored()
        reset(setOf("""{"id":42,"slug":"cat","previewUrl":"https://static.klipy.com/cat.gif","type":"GIF"}"""))
        try {
            assertSame(KlipyFavorites.load(), KlipyFavorites.load())
        } finally {
            reset(before)
        }
    }
}
