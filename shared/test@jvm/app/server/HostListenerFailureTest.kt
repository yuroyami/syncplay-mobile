package app.server

import app.design.DesignHarness
import app.design.RoomRig
import app.preferences.Preferences
import app.preferences.set
import app.preferences.value
import app.utils.platformCallback
import kotlinx.coroutines.runBlocking
import java.net.ServerSocket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A hosted server whose listener gives up must say so, not show Running while it takes nobody. */
class HostListenerFailureTest {

    @Test
    fun aListenerThatGivesUpEndsTheServerInAnError() {
        DesignHarness.initDatastore()
        val callbackField = Class.forName("app.utils.PlatformUtilsKt")
            .getDeclaredField("platformCallback").apply { isAccessible = true }
        val previousCallback = callbackField.get(null)
        val portBefore = Preferences.SERVER_PORT.value()
        val port = ServerSocket(0).use { it.localPort }
        try {
            platformCallback = RoomRig.inertPlatform(pictureInPicture = false)
            runBlocking { Preferences.SERVER_PORT.set(port.toString()) }
            await { Preferences.SERVER_PORT.value() == port.toString() }
            ServerHostSession.startServer()
            await { ServerHostSession.serverStatus.value == ServerStatus.Running }

            ServerHostSession.currentServer!!.listenerFailure.value = "Bad file descriptor"

            await { ServerHostSession.serverStatus.value == ServerStatus.Error }
            val failure = ServerLogEvent.ListenerFailed("Bad file descriptor")
            assertEquals(failure, ServerHostSession.statusDetail.value)
            assertTrue(ServerHostSession.serverLogs.any { it.event == failure })
            // The stop closed the listener, so the port is free for the next start.
            ServerSocket(port).close()
        } finally {
            ServerHostSession.stopServer()
            await { ServerHostSession.serverStatus.value == ServerStatus.Stopped }
            runBlocking { Preferences.SERVER_PORT.set(portBefore) }
            callbackField.set(null, previousCallback)
        }
    }

    private fun await(condition: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "Timed out" }
            Thread.sleep(20)
        }
    }
}
