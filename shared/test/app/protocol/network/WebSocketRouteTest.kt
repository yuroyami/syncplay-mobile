package app.protocol.network

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration

private const val PAGE = "wss://page.example/bridge/?server="
private const val AT_SERVER = "wss://own.example/synkplay-bridge/?server=own.example:8999"

/** Which addresses the web app opens for a server, and when it gives up on one. */
class WebSocketRouteTest {
    private val opened = ArrayList<String>()
    private val limits = ArrayList<Duration>()

    /** What answers at an address: true or false opens it (encrypted or not), and a code closes it. */
    private val answers = HashMap<String, Any>()

    private fun route(bridge: String? = "wss://page.example/bridge", secure: Boolean = true) = WebSocketRoute(bridge, secure) { address, bridged, limit ->
        opened += address
        limits += limit
        assertEquals("?server=" in address, bridged, address)
        when (val answer = answers[address] ?: if (address.startsWith(PAGE)) 4403 else BridgeFailure.NO_ANSWER) {
            is Int -> throw BridgeFailure(answer)
            else -> answer as Boolean
        }
    }

    private suspend fun WebSocketRoute.failure(): Int = assertFailsWith<BridgeFailure> { connect("own.example", 8999) }.closeCode

    private fun openedNow() = opened.toList().also { opened.clear() }

    @Test
    fun theBridgeOfThePageComesFirst() = runTest {
        answers[PAGE + "syncplay.pl:8997"] = true
        assertEquals(true, route().connect("syncplay.pl", 8997))
        answers[PAGE + "own.example:8999"] = 4502
        assertEquals(4502, route().failure(), "a server on its list that is down")
        assertEquals(listOf(PAGE + "syncplay.pl:8997", PAGE + "own.example:8999"), opened)
    }

    @Test
    fun anotherServerIsReachedThroughItsOwnBridge() = runTest {
        answers[AT_SERVER] = true
        val route = route()
        assertEquals(true, route.connect("own.example", 8999))
        assertEquals(listOf(PAGE + "own.example:8999", AT_SERVER), openedNow())
        assertEquals(5, limits.last().inWholeSeconds, "a firewall that stays silent must not cost the whole dial")

        // The server restarts: the room asks its bridge alone, and the failure does not end the retries.
        answers[AT_SERVER] = BridgeFailure.NO_ANSWER
        assertEquals(BridgeFailure.NO_ANSWER, route.failure())
        answers[AT_SERVER] = false
        assertEquals(false, route.connect("own.example", 8999))
        assertEquals(listOf(AT_SERVER, AT_SERVER), openedNow())
    }

    @Test
    fun aServerWithoutABridgeKeepsTheRefusal() = runTest {
        val route = route()
        repeat(2) { assertEquals(4403, route.failure()) }
        assertEquals(listOf(PAGE + "own.example:8999", AT_SERVER), openedNow().distinct())
    }

    @Test
    fun theBridgeOfTheServerNamesItsOwnReason() = runTest {
        answers[AT_SERVER] = 4504
        val route = route()
        assertEquals(4504, route.failure())
        answers[AT_SERVER] = 4403
        assertEquals(4403, route.failure(), "its list misses this address")
        assertEquals(listOf(PAGE + "own.example:8999", AT_SERVER, AT_SERVER), openedNow())
    }

    @Test
    fun aPageOverHttpDialsTheServerItself() = runTest {
        answers["ws://own.example:8999"] = false
        assertEquals(false, route(secure = false).connect("own.example", 8999))
        assertEquals(listOf(PAGE + "own.example:8999", "ws://own.example:8999"), openedNow())
        assertEquals(false, route(bridge = null, secure = false).connect("own.example", 8999))
        assertEquals(listOf("ws://own.example:8999"), openedNow())
    }
}
