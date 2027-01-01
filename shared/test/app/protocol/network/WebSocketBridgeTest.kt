package app.protocol.network

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** How the web app addresses the bridge, and what it makes of the bridge's answers. */
class WebSocketBridgeTest {

    @Test
    fun theBridgeAddressCarriesTheServer() {
        assertEquals("wss://b.example/?server=syncplay.pl:8997", WebSocketBridge.url(" wss://b.example/ ", "syncplay.pl", 8997))
        assertEquals("wss://b.example/bridge/?server=[::1]:8999", WebSocketBridge.url("wss://b.example/bridge", "::1", 8999))
        for (unusable in listOf(null, "", "https://b.example", "b.example")) assertNull(WebSocketBridge.url(unusable, "syncplay.pl", 8997), "$unusable")
    }

    @Test
    fun theBridgeOfAServerIsOnItsOwnHost() {
        assertEquals("wss://own.example/synkplay-bridge/?server=own.example:8999", WebSocketBridge.serverBridgeUrl("own.example", 8999))
        assertEquals("wss://[::1]/synkplay-bridge/?server=[::1]:8999", WebSocketBridge.serverBridgeUrl("::1", 8999))
    }

    @Test
    fun aDirectSocketFollowsTheSchemeOfThePage() {
        assertEquals("ws://192.168.1.5:8999", WebSocketBridge.directUrl(pageIsSecure = false, "192.168.1.5", 8999))
        assertEquals("wss://[fe80::1]:8999", WebSocketBridge.directUrl(pageIsSecure = true, "fe80::1", 8999))
    }

    @Test
    fun onlyTheMessageOfTheBridgeMeansReady() {
        assertEquals(true, WebSocketBridge.readyMessage("""{"Bridge": {"encrypted": true}}"""))
        assertEquals(false, WebSocketBridge.readyMessage("""{"Bridge": {"encrypted": false}}"""))
        for (other in listOf("""{"Hello": {}}""", """{"Bridge": 1}""", "[]", "x")) assertNull(WebSocketBridge.readyMessage(other), other)
    }

    @Test
    fun aCloseCodeNamesTheFailure() {
        fun reason(code: Int) = classifyDialFailure(BridgeFailure(code))
        assertEquals(ConnectionFailure.NotOnBridge, reason(4403))
        assertEquals(ConnectionFailure.NameNotFound, reason(4501))
        assertEquals(ConnectionFailure.Refused, reason(4502))
        assertEquals(ConnectionFailure.TimedOut, reason(4504))
        assertEquals(ConnectionFailure.Encryption, reason(4525))
        assertNull(reason(1006), "the bridge itself is gone")
    }
}
