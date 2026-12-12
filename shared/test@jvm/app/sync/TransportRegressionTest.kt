package app.sync

import app.protocol.WireMessage
import app.protocol.models.ConnectionState
import app.room.RoomViewmodel
import app.room.switchRoom
import app.server.SyncplayServer
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TransportRegressionTest {
    private class Link(vm: RoomViewmodel, server: SyncplayServer) : LoopbackTransport(vm, server) {
        var valid = true
        var retryDelay = 0L
        var opens = 0
        var closeAfterHello = false
        var withholdHello = false
        var holdHello = false
        var refuse = false
        private var heldHello: String? = null
        val writes = mutableListOf<String>()

        /** Hands over the server's Hello that [holdHello] kept back. */
        fun releaseHello() {
            holdHello = false
            heldHello?.let { heldHello = null; super.deliver(it) }
        }

        override suspend fun connectSocket() {
            opens++
            if (refuse) throw java.io.IOException("Simulated: no network")
            super.connectSocket()
        }

        override fun deliver(line: String) {
            if (withholdHello && "\"Hello\"" in line) return
            if (holdHello && "\"Hello\"" in line) { heldHello = line; return }
            super.deliver(line)
            if (closeAfterHello && "\"Hello\"" in line) {
                closeAfterHello = false
                sever()
            }
        }

        override suspend fun writeActualString(s: String) {
            if ("retry-marker" in s && valid) {
                delay(retryDelay)
                valid = false
                throw java.io.IOException("Simulated failed write")
            }
            if ("\"Chat\"" in s) writes += "$opens ${state.value} $s"
            super.writeActualString(s)
        }
    }

    private fun exercise(check: (RoomViewmodel, Link) -> Unit) {
        TwoClientRoom(::Link).use { room ->
            room.joinAndLoad()
            val vm = room.alice.viewmodel
            val link = vm.networkManager as Link
            link.writes.clear()
            check(vm, link)
        }
    }

    private fun Link.rejoin() {
        sever()
        pause(50)
        reconnectNow()
        pause(150)
    }

    @Test
    fun aRetryMustRecheckTheValidityOfItsMessage() = exercise { _, link ->
        link.sendAsync(WireMessage.chatRequest("retry-marker")) { link.valid }
        pause(600)
        assertFalse(link.writes.any { "retry-marker" in it }, link.writes.toString())
    }

    @Test
    fun anOfflineMessageCannotFollowTheSenderIntoAnotherRoom() = exercise { vm, link ->
        link.sever()
        pause(100)
        vm.dispatcher.sendMessage("offline-chat")
        pause(100)
        vm.switchRoom("other-room")
        pause(100)
        link.reconnectNow()
        pause(1_500)
        assertTrue(link.state.value == ConnectionState.CONNECTED)
        assertFalse(link.writes.any { it.startsWith("2 ") && "offline-chat" in it }, link.writes.toString())
    }

    @Test
    fun closingAnOverloadedConnectionChangesTheStatus() = exercise { _, link ->
        repeat(5_001) { link.handlePacket("""{"Chat":{"username":"bob","message":"test"}}""") }
        pause(500)
        assertTrue(link.opens > 1 || link.state.value != ConnectionState.CONNECTED)
    }

    @Test
    fun aCloseImmediatelyAfterHelloCannotLeaveADeadConnectionOnline() = exercise { _, link ->
        link.closeAfterHello = true
        link.rejoin()
        pause(1_600)
        assertTrue(link.opens > 2 || link.state.value != ConnectionState.CONNECTED)
    }

    @Test
    fun chatWaitsForTheServerHello() = exercise { vm, link ->
        link.withholdHello = true
        link.rejoin()
        vm.dispatcher.sendMessage("waiting-line")
        pause(1_600)
        assertFalse(link.writes.any { "waiting-line" in it }, link.writes.toString())
    }

    @Test
    fun aRoomSwitchDuringTheHandshakeReachesTheServer() = TwoClientRoom(::Link).use { room ->
        room.joinAndLoad()
        val vm = room.alice.viewmodel
        val link = vm.networkManager as Link
        link.holdHello = true
        link.rejoin()
        // The Hello asked for the old room, and the room change cannot go out before the login.
        vm.switchRoom("other-room")
        link.releaseHello()
        pause(1_000)
        room.bob.viewmodel.networkManager.sendAsync(WireMessage.listRequest())
        val me = vm.session.currentUsername
        pause(1_000)
        val seen = room.bob.viewmodel.session.userList.value.map { it.name }
        assertFalse(me in seen, "bob still has $me in his room: $seen; alice is in ${vm.session.currentRoom}")
    }

    @Test
    fun longLinesOverflowTheBacklogBeforeTheLineCountDoes() = exercise { _, link ->
        val long = "x".repeat(60_000)
        repeat(200) { link.handlePacket("""{"Chat":{"username":"bob","message":"$long"}}""") }
        pause(500)
        assertTrue(link.opens > 1 || link.state.value != ConnectionState.CONNECTED)
    }

    @Test
    fun aReturningNetworkEndsTheBackoffAtOnce() = exercise { vm, link ->
        link.refuse = true
        link.sever()
        // Three failed attempts: the backoff before the fourth is about 16 seconds.
        pause(15_000)
        assertTrue(link.opens >= 4 && link.state.value == ConnectionState.SCHEDULING_RECONNECT, "opens ${link.opens}, ${link.state.value}")
        link.refuse = false
        val before = link.opens
        link.networkReturned()
        pause(1_000)
        assertTrue(link.opens > before && link.state.value == ConnectionState.CONNECTED, "opens ${link.opens}, ${link.state.value}")
    }

    @Test
    fun aReturningNetworkDoesNotRestartARefusedRoom() = exercise { _, link ->
        link.abortConnection()
        link.sever()
        pause(500)
        val before = link.opens
        link.networkReturned()
        pause(3_000)
        assertTrue(link.opens == before, "opens ${link.opens}, before $before")
    }

    @Test
    fun aWriteRetryCannotOvertakeTheNewLogin() = exercise { _, link ->
        link.withholdHello = true
        link.retryDelay = 600
        link.sendAsync(WireMessage.chatRequest("retry-marker"))
        pause(50)
        link.rejoin()
        pause(1_600)
        assertFalse(link.writes.any { "CONNECTING" in it && "retry-marker" in it }, link.writes.toString())
    }
}
