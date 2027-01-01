package app.bridge

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LimitsTest {

    @Test
    fun aVisitorAndTheWholeBridgeHaveACap() {
        val limits = ConnectionLimits(maxTotal = 3, maxPerAddress = 2)
        assertTrue(limits.enter("a") && limits.enter("a"))
        assertFalse(limits.enter("a"), "the third of one address")
        assertTrue(limits.enter("b"))
        assertFalse(limits.enter("c"), "the fourth of the bridge")
        limits.leave("a")
        assertTrue(limits.enter("c"))
        assertEquals(3, limits.open())
    }

    @Test
    fun dialsToOneHostWaitForTheirTurn() {
        var now = 1_000L
        val gate = DialGate(maxWaitMillis = 7_000) { now }
        fun turn(host: String) = gate.reserve(host, gapMillis = 3_000)
        assertEquals(listOf(0L, 3_000L, 6_000L, null), List(4) { turn("a") })
        assertEquals(0L, turn("b"), "another host has its own turns")
        now += 4_000
        assertEquals(5_000L, turn("a"))
        now += 60_000
        assertEquals(0L, turn("a"))
    }

    @Test
    fun onlyTheOfficialServerNeedsAGap() {
        fun gaps(vararg more: String): List<Long> {
            val config = parseArguments(listOf("--origin", "http://localhost", "--server", "Syncplay.pl:8997", "--server", "own.example:8999", *more))
            return config.targets.map(config::dialGap)
        }
        assertEquals(listOf(3_100L, 0L), gaps())
        assertEquals(listOf(50L, 50L), gaps("--dial-gap", "50"), "the operator's own value counts for every server")
        val gate = DialGate(maxWaitMillis = 7_000) { 0 }
        assertEquals(List<Long?>(20) { 0L }, List(20) { gate.reserve("own.example", gapMillis = 0) })
    }

    @Test
    fun aFloodOfLinesRunsOutAndRecovers() {
        var now = 0L
        val budget = LineBudget(burst = 5.0, perSecond = 2.0) { now }
        assertEquals(5, (1..20).count { budget.take() })
        now += 1_000
        assertEquals(2, (1..20).count { budget.take() })
    }

    @Test
    fun anIpv6VisitorCountsByItsNetwork() {
        assertEquals(addressKey("2001:db8:1:2::1"), addressKey("2001:db8:1:2:ffff::9"))
        assertNotEquals(addressKey("2001:db8:1:2::1"), addressKey("2001:db8:1:3::1"))
        assertEquals("10.0.0.7", addressKey("10.0.0.7"))
    }

    @Test
    fun onlySyncplayMessagesPass() {
        assertTrue(isSyncplayLine("""{"Hello": {"username": "a"}}""", first = true))
        assertTrue(isSyncplayLine("""{"State": {}}""", first = false))
        assertFalse(isSyncplayLine("""{"State": {}}""", first = true), "a connection starts with Hello")
        val refused = listOf("GET / HTTP/1.1", "EHLO me", "[]", "{}", "\"Hello\"", """{"TLS": {"startTLS": "send"}}""", """{"Set": {}, "Other": 1}""")
        assertEquals(emptyList(), refused.filter { isSyncplayLine(it, first = false) })
        assertFalse(isSyncplayLine("[".repeat(60_000), first = true), "deep nesting must not end the bridge")
    }

    @Test
    fun theCommandLineNamesPagesAndServers() {
        val config = parseArguments(listOf("--origin", "https://Watch.Example.com/", "--server", "a.example:8999", "--plain-server", "[::1]:9000"))
        assertEquals(setOf("https://watch.example.com"), config.origins)
        assertEquals(listOf(Target("a.example", 8999, tls = true), Target("::1", 9000, tls = false)), config.targets)
        assertEquals(config.targets[0], config.target("A.example:8999"))
        assertNull(config.target("a.example:22"))
        assertNull(config.target("b.example:8999"))
        assertEquals("127.0.0.1", config.bind, "nobody outside reaches it unless the operator says so")
        assertEquals(BridgeConfig.OFFICIAL_SERVERS, parseArguments(listOf("--origin", "http://localhost")).targets)
        listOf(listOf(), listOf("--origin"), listOf("--origin", "x", "--server", "nohost"), listOf("--open")).forEach {
            assertFailsWith<IllegalArgumentException>("$it") { parseArguments(it) }
        }
    }
}
