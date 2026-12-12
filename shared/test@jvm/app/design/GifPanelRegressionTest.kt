package app.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import app.klipy.KlipyFile
import app.klipy.KlipyFormat
import app.klipy.KlipyItem
import app.klipy.KlipyMedia
import app.klipy.KlipyMediaType
import app.klipy.KlipyPagedResult
import app.klipy.KlipyResolution
import app.klipy.KlipySearchResponse
import app.klipy.KlipySearchWrapper
import app.klipy.KlipyUtils
import app.klipy.KlipyUtils.toPagedResult
import app.preferences.Pref
import app.preferences.Preferences.GIF_PANEL_SOURCE
import app.preferences.Preferences.GIF_PANEL_TYPE
import app.preferences.flow
import app.preferences.set
import app.protocol.models.RoomFeatures
import app.room.ui.chat.GifPageFetcher
import app.room.ui.chat.GifPanel
import app.room.ui.chat.GifResults
import app.room.ui.chat.sendChatMedia
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The GIF drawer with a fake Klipy: paging, tiles that do not load, and the share report. */
class GifPanelRegressionTest {
    private val pool = Executors.newFixedThreadPool(4)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { it.executor = pool }
    private val answered = ConcurrentHashMap.newKeySet<String>()

    @BeforeTest
    fun start() {
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            if (path.startsWith("/good")) {
                exchange.sendResponseHeaders(200, ONE_PIXEL.size.toLong())
                exchange.responseBody.use { it.write(ONE_PIXEL) }
            } else {
                exchange.sendResponseHeaders(404, -1)
            }
            exchange.close()
            answered += path
        }
        server.start()
        setAndWait(GIF_PANEL_SOURCE, "TRENDING")
        setAndWait(GIF_PANEL_TYPE, KlipyMediaType.GIF.name)
    }

    @AfterTest
    fun stop() {
        server.stop(0)
        pool.shutdownNow()
        setAndWait(GIF_PANEL_SOURCE, GIF_PANEL_SOURCE.default)
    }

    private fun media(id: Long, good: Boolean = true, slug: String = "s$id") = KlipyMedia(
        id = id,
        slug = slug,
        title = "Tile $id",
        previewUrl = "http://127.0.0.1:${server.address.port}/${if (good) "good" else "bad"}$id-${System.nanoTime()}.gif",
    )

    private fun page(vararg items: KlipyMedia, hasNext: Boolean = true) = KlipyPagedResult(items.toList(), hasNext)

    private fun panel(pages: GifPageFetcher, onSent: (String) -> Unit = {}, drive: DesignHarness.Driver.() -> Unit) =
        DesignHarness.drive(widthDp = 400, heightDp = 600, television = false, content = {
            GifPanel(query = "", onGifSelected = onSent, fetchPage = pages)
        }, drive = drive)

    @Test
    fun itemsWithNoFileOrTheSameIdDoNotCrashTheGrid() {
        fun item(id: Long, name: String) = KlipyItem(id = id, file = KlipyFile(sm = KlipyResolution(gif = KlipyFormat(url = "https://static.klipy.com/$name.gif"))))
        val response = KlipySearchResponse(data = KlipySearchWrapper(data = listOf(KlipyItem(), KlipyItem(), item(7, "a"), item(7, "b"), item(0, "c"), item(0, "d"))))
        val items = response.toPagedResult(KlipyMediaType.GIF).items
        DesignHarness.drive(370, 460, false, content = {
            Box {
                GifResults(false, false, items, isLoadingMore = false, moreFailed = false, gridState = rememberLazyGridState(), isHUDVisible = true,
                    untitledGif = "GIF", onRetry = {}, onRetryMore = {}, onSend = {}, onLongPress = {})
            }
        }) { frames(4) }
        assertEquals(3, items.size, "no item without a file, one item for id 7, and the two items with no id keep their own links")
    }

    @Test
    fun aPageWithNothingNewStillLeadsToTheNextPage() {
        val asked = Collections.synchronizedList(mutableListOf<Int>())
        val first = arrayOf(media(1), media(2), media(3), media(4))
        panel({ _, _, _, number ->
            asked += number
            when (number) {
                1 -> page(*first)
                // Klipy repeats items across page boundaries, here a whole page of them.
                2 -> page(*first)
                else -> page(media(10L + number), hasNext = number < 4)
            }
        }) {
            frames(40)
        }
        assertEquals(listOf(1, 2, 3, 4), asked.toList())
    }

    @Test
    fun aFailedNextPageOffersARetryThatLoadsIt() {
        val asked = Collections.synchronizedList(mutableListOf<Int>())
        var failNext = true
        panel({ _, _, _, number ->
            asked += number
            when {
                number == 1 -> page(media(1), media(2))
                failNext -> {
                    failNext = false
                    KlipyPagedResult(emptyList(), hasNext = false, failed = true)
                }
                else -> page(media(3), media(4), hasNext = false)
            }
        }) {
            frames(30)
            val retry = assertNotNull(node(EnAppStrings.roomGifRetry), "the end of the grid offers a retry")
            click(retry)
            frames(30)
            assertNotNull(node("Tile 3"), "the retry loaded the page")
        }
        assertEquals(listOf(1, 2, 2), asked.toList())
    }

    @Test
    fun aTileThatDidNotLoadSendsNothing() {
        val bad = media(1, good = false)
        val good = media(2)
        val sent = Collections.synchronizedList(mutableListOf<String>())
        panel({ _, _, _, number -> if (number == 1) page(bad, good, hasNext = false) else page() }, onSent = { sent += it }) {
            waitFor { answered.any { it.startsWith("/bad1") } }
            repeat(10) {
                frames(2)
                Thread.sleep(30)
            }
            click(assertNotNull(node("Tile 1")))
            frames(5)
            click(assertNotNull(node("Tile 2")))
            frames(5)
        }
        assertEquals(listOf(good.previewUrl), sent.toList())
    }

    @Test
    fun theShareReportRunsOnAfterTheDrawerCloses() {
        val shared = Collections.synchronizedList(mutableListOf<String>())
        val before = KlipyUtils.shareSender
        KlipyUtils.shareSender = { slug, _ ->
            delay(300)
            shared += slug
        }
        try {
            var open by mutableStateOf(true)
            val tile = media(5, slug = "cat")
            DesignHarness.drive(widthDp = 400, heightDp = 600, television = false, content = {
                if (open) GifPanel(query = "", onGifSelected = { open = false }, fetchPage = { _, _, _, number -> if (number == 1) page(tile, hasNext = false) else page() })
            }) {
                frames(10)
                click(assertNotNull(node("Tile 5")))
                frames(10)
                waitFor { "cat" in shared }
            }
            assertEquals(listOf("cat"), shared.toList())
        } finally {
            KlipyUtils.shareSender = before
        }
    }

    @Test
    fun aGifLinkLongerThanTheServerAllowsIsNotSent() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            viewmodel.session.roomFeatures = RoomFeatures(maxChatMessageLength = 20)
            ui.toggleGifPanel(true)
            driver.frames(5)
            val link = "https://static.klipy.com/ii/abc/def.gif"
            viewmodel.sendChatMedia(link)
            driver.frames(10)
            assertTrue(ui.gifPanelVisible.value, "the drawer stays open, so another GIF can be picked")
            assertTrue(driver.shows(EnAppStrings.roomGifTooLong(20, link.length)), "the room says why nothing was sent")
            assertFalse(viewmodel.session.messageSequence.value.any { it.content == link })
        }

    private fun DesignHarness.Driver.node(name: String): SemanticsNode? = DesignHarness.onUiThread {
        scene.semanticsOwners.firstNotNullOfOrNull { find(it.rootSemanticsNode, name) }
    }

    private fun find(node: SemanticsNode, name: String): SemanticsNode? {
        val described = node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { name in it } == true
        val says = node.config.getOrNull(SemanticsProperties.Text)?.any { name in it.text } == true
        if ((described || says) && node.config.getOrNull(SemanticsActions.OnClick) != null) return node
        return node.children.firstNotNullOfOrNull { find(it, name) }
    }

    private fun click(node: SemanticsNode) {
        DesignHarness.onUiThread { node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
    }

    private fun DesignHarness.Driver.waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition() && System.currentTimeMillis() < until) {
            frames(1)
            Thread.sleep(20)
        }
        assertTrue(condition(), "timed out")
    }

    private inline fun <reified T> setAndWait(pref: Pref<T>, value: T) = runBlocking {
        DesignHarness.initDatastore()
        pref.set(value)
        withTimeout(2_000) { pref.flow().first { it == value } }
    }

    private companion object {
        /** A GIF of one white pixel. */
        val ONE_PIXEL: ByteArray = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==")
    }
}
