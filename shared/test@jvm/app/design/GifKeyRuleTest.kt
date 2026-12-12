package app.design

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.i18n.EnAppStrings
import app.klipy.KlipyMediaType
import app.preferences.Preferences.GIF_PANEL_SOURCE
import app.preferences.Preferences.GIF_PANEL_TYPE
import app.preferences.Preferences.KLIPY_FAVORITES
import app.preferences.Pref
import app.preferences.flow
import app.preferences.set
import app.protocol.models.RoomFeatures
import app.protocol.models.User
import app.room.ui.chat.GifPanel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetSocketAddress
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The GIF key is blocked only when the room has other members and none of them can show GIFs. A
 * tap on the blocked key opens nothing and says why. The GIF drawer sends the link that its tile
 * shows, also for a favourite that an older version saved.
 */
class GifKeyRuleTest {
    private val synkplay = RoomFeatures(gifs = true)
    private val pc = RoomFeatures(uiMode = "GUI")

    private fun RoomRig.Room.roster(vararg others: Pair<String, RoomFeatures>) {
        val me = User(name = viewmodel.session.currentUsername, readiness = false, file = null, isController = false, features = synkplay)
        viewmodel.session.userList.value = listOf(me) + others.map { (name, features) ->
            User(name = name, readiness = false, file = null, isController = false, features = features)
        }
        driver.frames(10)
    }

    private fun RoomRig.Room.pressGifKey() {
        val key = assertNotNull(described(EnAppStrings.roomGifOpen), "The composer shows the GIF key")
        DesignHarness.onUiThread { key.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
        driver.frames(10)
    }

    private fun RoomRig.Room.saysNobodyCanSee() = viewmodel.notices.items.any { it.text == EnAppStrings.roomGifNobodyCanSee }

    @Test
    fun withOnlySyncplayPcMembersTheKeyOpensNothingAndSaysWhy() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            roster("pat" to pc)
            // The user info card finishes its slide, so the saved picture is at rest.
            driver.frames(60)
            pressGifKey()
            assertFalse(ui.gifPanelVisible.value, "The blocked key opens no drawer")
            assertTrue(saysNobodyCanSee(), "The blocked key says why")
            driver.frames(40)
            driver.save("gif-key-blocked")
        }

    @Test
    fun inAMixedRoomTheKeyOpensTheDrawer() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            roster("pat" to pc, "sam" to synkplay)
            driver.frames(60)
            driver.save("gif-key-on")
            pressGifKey()
            assertTrue(ui.gifPanelVisible.value, "One member who can see GIFs is enough")
            assertFalse(saysNobodyCanSee())
        }

    @Test
    fun aloneTheKeyOpensTheDrawer() =
        RoomRig.drive(solo = false, television = false, withVideo = true) {
            roster()
            pressGifKey()
            assertTrue(ui.gifPanelVisible.value, "Alone in the room, GIFs stay on")
        }

    @Test
    fun theOpenDrawerClosesWhenOnlySyncplayPcMembersStay() =
        RoomRig.drive(solo = false, television = false, withVideo = true, widthDp = 400, heightDp = 860) {
            roster("pat" to pc, "sam" to synkplay)
            ui.toggleGifPanel(true)
            driver.frames(10)
            assertTrue(ui.gifPanelVisible.value)
            roster("pat" to pc)
            assertFalse(ui.gifPanelVisible.value, "The drawer closes when the last member who can see GIFs leaves")
        }

    @Test
    fun anOlderSavedFavouriteSendsTheLinkOfItsTile() {
        // A tile that does not load takes no tap, so the small file is served here.
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val gif = Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==")
            exchange.sendResponseHeaders(200, gif.size.toLong())
            exchange.responseBody.use { it.write(gif) }
            exchange.close()
        }
        server.start()
        val small = "http://127.0.0.1:${server.address.port}/old/sm-${System.nanoTime()}.gif"
        val saved = """{"id":42,"title":"Old cat","previewUrl":"$small","fullUrl":"https://static.klipy.com/old/hd.gif","type":"GIF"}"""
        setAndWait(GIF_PANEL_SOURCE, "FAVORITES")
        setAndWait(GIF_PANEL_TYPE, KlipyMediaType.GIF.name)
        setAndWait(KLIPY_FAVORITES, setOf(saved))
        val sent = mutableListOf<String>()
        try {
            DesignHarness.drive(widthDp = 400, heightDp = 600, television = false, content = {
                GifPanel(query = "", onGifSelected = { sent += it })
            }) {
                frames(20)
                val tile = assertNotNull(
                    DesignHarness.onUiThread { scene.semanticsOwners.firstNotNullOfOrNull { tile(it.rootSemanticsNode, "Old cat") } },
                    "The saved favourite shows as a tile",
                )
                DesignHarness.onUiThread { tile.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() }
                frames(5)
            }
            assertEquals(listOf(small), sent, "The tap sends the link that the tile shows")
        } finally {
            server.stop(0)
            setAndWait(GIF_PANEL_SOURCE, GIF_PANEL_SOURCE.default)
            setAndWait(KLIPY_FAVORITES, KLIPY_FAVORITES.default)
        }
    }

    private fun tile(node: SemanticsNode, name: String): SemanticsNode? {
        val named = node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(name) == true
        if (named && node.config.getOrNull(SemanticsActions.OnClick) != null) return node
        return node.children.firstNotNullOfOrNull { tile(it, name) }
    }

    private inline fun <reified T> setAndWait(pref: Pref<T>, value: T) = runBlocking {
        DesignHarness.initDatastore()
        pref.set(value)
        withTimeout(2_000) { pref.flow().first { it == value } }
    }
}
