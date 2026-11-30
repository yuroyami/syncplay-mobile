package app.design

import app.i18n.EnAppStrings
import app.uicomponents.LocalNetworkNotice
import app.utils.LocalNetworkAccess
import app.utils.LocalNetworkAccess.Purpose
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Android 17 blocks the local network until the person grants a permission. The app asks only
 * for an address on that network. Its notice says why it asks, and after a refusal it says where
 * to allow the permission.
 */
class LocalNetworkNoticeTest {

    private val title = EnAppStrings.localNetworkTitle

    /** A phone that blocks the local network, and that grants or refuses when it is asked. */
    private class Phone(override var blocked: Boolean, val grants: Boolean = false) : LocalNetworkAccess.SystemGate {
        var questions = 0
        var settingsOpened = false

        override suspend fun isLocal(host: String) = host == LOCAL_HOST

        override suspend fun ask(): Boolean {
            questions++
            if (grants) blocked = false
            return !blocked
        }

        override fun openSettings() {
            settingsOpened = true
        }
    }

    @Test
    fun anOpenNetworkAsksNothing() = onPhone(Phone(blocked = false)) { phone ->
        assertTrue(runBlocking { LocalNetworkAccess.ensure(Purpose.Join, LOCAL_HOST) })
        assertEquals(0, phone.questions)
    }

    @Test
    fun aServerOnTheInternetAsksNothing() = onPhone(Phone(blocked = true)) { phone ->
        assertTrue(runBlocking { LocalNetworkAccess.ensure(Purpose.Join, "syncplay.example") })
        assertFalse(runBlocking { LocalNetworkAccess.blocks("syncplay.example") })
        assertEquals(0, phone.questions)
    }

    @Test
    fun aGrantOpensTheLocalNetwork() = onPhone(Phone(blocked = true, grants = true)) { phone ->
        DesignHarness.drive(widthDp = 480, television = false, content = { LocalNetworkNotice() }) {
            val answer = ask(Purpose.Join, LOCAL_HOST)
            until("the notice shows") { shows(title) }
            assertTrue(shows(EnAppStrings.localNetworkJoin), "the notice says why the app asks")
            click(EnAppStrings.localNetworkContinue)
            assertTrue(runBlocking { answer.await() }, "the grant opens the local network")
            until("the notice closes") { !shows(title) }
            assertEquals(1, phone.questions)
            assertFalse(LocalNetworkAccess.blocked.value)
        }
    }

    @Test
    fun aRefusalSaysWhereToAllowThePermission() = onPhone(Phone(blocked = true)) { phone ->
        DesignHarness.drive(widthDp = 480, television = false, content = { LocalNetworkNotice() }) {
            // A null host stands for the whole local network, as for a hosted server.
            val answer = ask(Purpose.Host, null)
            until("the notice shows") { shows(title) }
            assertTrue(shows(EnAppStrings.localNetworkHost), "the notice says why the app asks")
            click(EnAppStrings.localNetworkContinue)
            until("the refusal shows") { shows(EnAppStrings.localNetworkRefused) }
            click(EnAppStrings.localNetworkOpenSettings)
            assertTrue(phone.settingsOpened, "the key opens the system settings")
            assertFalse(runBlocking { answer.await() }, "the local network stays blocked")
            until("the notice closes") { !shows(title) }
            assertTrue(LocalNetworkAccess.blocked.value, "a screen can say that the network is blocked")
        }
    }

    @Test
    fun cancelLeavesTheLocalNetworkBlocked() = onPhone(Phone(blocked = true, grants = true)) { phone ->
        DesignHarness.drive(widthDp = 480, television = false, content = { LocalNetworkNotice() }) {
            val answer = ask(Purpose.Join, LOCAL_HOST)
            until("the notice shows") { shows(title) }
            click(EnAppStrings.cancel)
            assertFalse(runBlocking { answer.await() })
            assertEquals(0, phone.questions, "the system is not asked")
        }
    }

    private fun ask(purpose: Purpose, host: String?): Deferred<Boolean> =
        CoroutineScope(Dispatchers.Default).async { LocalNetworkAccess.ensure(purpose, host) }

    /** Gives the scene frames until [condition] holds. */
    private fun DesignHarness.Driver.until(what: String, condition: () -> Boolean) {
        var tries = 0
        while (!condition() && tries++ < 100) {
            frames(2)
            Thread.sleep(10)
        }
        assertTrue(condition(), what)
    }

    /** Runs [body] with [phone] as the system's side of the gate, and removes it afterwards. */
    private fun onPhone(phone: Phone, body: (Phone) -> Unit) {
        DesignHarness.initDatastore()
        LocalNetworkAccess.systemGate = phone
        try {
            body(phone)
        } finally {
            LocalNetworkAccess.systemGate = null
            LocalNetworkAccess.refresh()
        }
    }

    private companion object {
        const val LOCAL_HOST = "192.168.1.20"
    }
}
