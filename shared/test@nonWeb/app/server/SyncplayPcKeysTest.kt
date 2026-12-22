package app.server

import app.protocol.WireMessage
import app.protocol.wire.FileData
import app.protocol.wire.FileSize
import app.protocol.wire.HelloData
import app.protocol.wire.PingData
import app.protocol.wire.PlaystateData
import app.protocol.wire.Room
import app.protocol.wire.StateData
import app.server.model.ServerConfig
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The raw JSON of the hosted server, checked for each key that Syncplay PC reads without a default
 * (syncplay/protocols.py). The app's own parser forgives a missing key, and Syncplay PC stops on
 * one, so a test that decodes the line first never sees the fault (#255, #328).
 */
class SyncplayPcKeysTest {

    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    @AfterTest
    fun teardown() = scope.cancel()

    private class RawClient(server: SyncplayServer) {
        private val lock = SynchronizedObject()
        private val captured = mutableListOf<JsonObject>()
        val lines: List<JsonObject> get() = synchronized(lock) { captured.toList() }

        val connection = ClientConnection(
            server = server,
            sendFn = { line -> synchronized(lock) { captured += Json.parseToJsonElement(line).jsonObject } },
            dropFn = {},
        )

        suspend fun send(message: WireMessage) = connection.handlePacket(message.toJson())

        suspend fun hello(name: String, room: String = "lobby") =
            send(WireMessage.Hello(HelloData(username = name, room = Room(room), version = "1.2.255", realversion = "1.7.5")))

        fun bodies(command: String): List<JsonObject> = lines.mapNotNull { it[command] as? JsonObject }

        fun sets(part: String): List<JsonObject> = bodies("Set").mapNotNull { it[part] as? JsonObject }

        fun clear() = synchronized(lock) { captured.clear() }
    }

    private fun server() = SyncplayServer(ServerConfig(isolateRooms = false), scope)

    private fun List<JsonObject>.eachHas(what: String, vararg keys: String) {
        assertTrue(isNotEmpty(), "the server sent $what")
        for (body in this) for (key in keys) assertTrue(key in body, "$what needs '$key': $body")
    }

    private val movie = FileData(name = "movie.mkv", duration = 7200.0, size = FileSize.bytes("1024"))

    @Test
    fun everyMemberInTheListHasAFileKey(): Unit = runBlocking {
        val srv = server()
        val alice = RawClient(srv).apply { hello("alice") }
        val bob = RawClient(srv).apply { hello("bob") }
        alice.send(WireMessage.file(movie))
        bob.send(WireMessage.listRequest())

        val members = bob.bodies("List").last()["lobby"]!!.jsonObject
        assertEquals(JsonObject(emptyMap()), members["bob"]!!.jsonObject["file"], "no file is an empty object")
        members.values.map { it.jsonObject }.eachHas("a list row", "file")
        listOf(members["alice"]!!.jsonObject["file"]!!.jsonObject).eachHas("a file", "name", "duration", "size")
    }

    @Test
    fun theHelloAnswerHasWhatSyncplayPcNeeds(): Unit = runBlocking {
        val alice = RawClient(server()).apply { hello("alice") }
        alice.bodies("Hello").eachHas("a Hello", "username", "room", "version", "realversion", "features", "motd")
        assertTrue("name" in alice.bodies("Hello").single()["room"]!!.jsonObject)
    }

    @Test
    fun everySetMessageHasItsKeys(): Unit = runBlocking {
        val srv = server()
        val alice = RawClient(srv).apply { hello("alice") }
        val bob = RawClient(srv).apply { hello("bob") }
        alice.send(WireMessage.readiness(isReady = true, manuallyInitiated = true))
        alice.send(WireMessage.playlistChange(listOf("a.mkv")))
        alice.send(WireMessage.playlistIndex(0))
        bob.sets("ready").eachHas("ready", "username", "isReady")
        bob.sets("playlistChange").eachHas("playlistChange", "user", "files")
        bob.sets("playlistIndex").eachHas("playlistIndex", "user", "index")

        alice.send(WireMessage.controllerAuth(room = "lobby", password = "AB-123-456"))
        val created = assertNotNull(alice.sets("newControlledRoom").lastOrNull())
        listOf(created).eachHas("newControlledRoom", "password", "roomName")

        val managed = created["roomName"].toString().trim('"')
        alice.send(WireMessage.roomChange(managed))
        alice.send(WireMessage.controllerAuth(room = managed, password = "AB-123-456"))
        alice.send(WireMessage.controllerAuth(room = managed, password = "ZZ-999-999"))
        alice.sets("controllerAuth").eachHas("controllerAuth", "success", "user", "room")
    }

    @Test
    fun chatErrorsAndTlsAnswersHaveTheirKeys(): Unit = runBlocking {
        val srv = server()
        val alice = RawClient(srv)
        alice.send(WireMessage.tlsRequest())
        alice.bodies("TLS").eachHas("TLS", "startTLS")
        alice.hello("alice")
        alice.send(WireMessage.chatRequest("hi"))
        alice.bodies("Chat").eachHas("Chat", "username", "message")
        alice.hello("alice")
        alice.bodies("Error").eachHas("Error", "message")
    }

    /** Syncplay PC reads serverRtt whenever clientLatencyCalculation is there. */
    @Test
    fun aPingThatEchoesTheClientsClockAlsoHasTheServersRtt(): Unit = runBlocking {
        val alice = RawClient(server()).apply { hello("alice") }
        val state = StateData(
            playstate = PlaystateData(position = 0.0, paused = true),
            ping = PingData(clientLatencyCalculation = 5.0, clientRtt = 0.0),
        )
        withTimeout(10_000) {
            while (alice.bodies("State").none { "clientLatencyCalculation" in it["ping"]!!.jsonObject }) {
                alice.send(WireMessage.State(state))
                delay(100)
            }
        }
        alice.bodies("State").map { it["ping"]!!.jsonObject }
            .filter { "clientLatencyCalculation" in it }.eachHas("the ping", "serverRtt")
    }

    /** Edits over the cap wait, and the last one still reaches everyone (#271). */
    @Test
    fun theLastOfManyQuickPlaylistEditsReachesTheRoom(): Unit = runBlocking {
        val srv = server()
        val alice = RawClient(srv).apply { hello("alice") }
        val bob = RawClient(srv).apply { hello("bob") }
        repeat(10) { alice.send(WireMessage.playlistChange(List(it + 1) { n -> "$n.mkv" })) }
        alice.send(WireMessage.playlistIndex(9))
        assertTrue(bob.sets("playlistChange").size < 10, "the cap still holds")
        withTimeout(10_000) { while (bob.sets("playlistIndex").none { it["index"].toString() == "9" }) delay(50) }
        val last = bob.sets("playlistChange").last()["files"].toString()
        assertTrue("9.mkv" in last, last)
    }
}
