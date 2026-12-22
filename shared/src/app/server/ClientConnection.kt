package app.server

import app.voice.protocol.ControlLine
import SyncplayMobile.shared.KiteBuildConfig
import app.protocol.ProtocolManager.Companion.SYNCPLAY_PROTOCOL_VERSION
import app.protocol.WireMessage
import app.protocol.WireMessageDeserializer
import app.protocol.WireMessageHandler
import app.protocol.models.PingService
import app.protocol.models.RoomFeatures
import app.protocol.registerLogIdentifiers
import app.protocol.syncplayJson
import app.protocol.wire.ControllerAuthData
import app.protocol.wire.FileData
import app.protocol.wire.HelloData
import app.protocol.wire.IgnoringOnTheFlyData
import app.protocol.wire.ListUserData
import app.protocol.wire.PingData
import app.protocol.wire.PlaystateData
import app.protocol.wire.ReadyData
import app.protocol.wire.Room
import app.protocol.wire.StateData
import app.protocol.wire.UserEvent
import app.protocol.wire.UserSetData
import app.server.model.RateLimiter
import app.server.model.ServerConfig.Companion.MAX_FILENAME_LENGTH
import app.server.model.ServerRoom
import app.server.model.ServerWatcher
import app.utils.SyncClock
import app.utils.loggy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException

/**
 * The protocol handler for one client of the built-in server (the Syncplay server that the app can
 * host). A watcher is one user in a room.
 *
 * It implements [WireMessageHandler] for inbound messages: typed payloads from the shared
 * [WireMessage] hierarchy, decoded by [WireMessageDeserializer]. Outbound messages use the same
 * hierarchy, serialized with [syncplayJson], and the client decodes them the same way. So both
 * directions share one Kotlinx Serialization pipeline.
 */
class ClientConnection(
    val server: SyncplayServer,
    private val sendFn: (String) -> Unit,
    private val dropFn: () -> Unit,
    /**
     * Sends the given line in plain text, then switches the socket to TLS. Null for an engine
     * that cannot switch a socket in the middle of a connection.
     */
    private val upgradeFn: ((String) -> Unit)? = null,
) : WireMessageHandler {

    var watcher: ServerWatcher? = null
    private var version: String? = null
    private var features: RoomFeatures? = null

    /**
     * What this connection may send per second. The threat is griefing (floods and spam), not a
     * compromise of the server, so a simple cap is enough. Both buckets start full, so an
     * ordinary session never notices them.
     */
    private val chatLimiter = RateLimiter(
        RateLimiter.CHAT_BURST, RateLimiter.CHAT_PER_SECOND, SyncClock.nowSeconds()
    )
    private val voiceLimiter = RateLimiter(
        RateLimiter.VOICE_BURST, RateLimiter.VOICE_PER_SECOND, SyncClock.nowSeconds()
    )
    private val playlistLimiter = RateLimiter(
        RateLimiter.PLAYLIST_BURST, RateLimiter.PLAYLIST_PER_SECOND, SyncClock.nowSeconds()
    )
    private var logged: Boolean = false
    var clientIgnoringOnTheFly: Int = 0
    var serverIgnoringOnTheFly: Int = 0

    private val pingService = PingService()
    private var clientLatencyCalculation: Double = 0.0
    private var clientLatencyCalculationArrivalTime: Double = 0.0

    val isLogged: Boolean get() = logged

    init {
        server.armHandshakeDeadline(this)
    }

    /** The handshake deadline has passed. A client that has not sent a valid Hello is dropped. */
    fun onHandshakeDeadline() {
        if (!logged) dropWithError("No Hello within the handshake deadline")
    }

    fun getFeatures(): RoomFeatures? = features
    fun getVersion(): String? = version

    /**
     * Encodes a [WireMessage] and writes it to the wire. It goes through [WireMessage.toJson], so
     * the serializer of the concrete subclass is used. Encoding through the interface type would
     * add a `"type"` discriminator, which the protocol does not allow.
     */
    private fun sendTyped(message: WireMessage) {
        write(message.toJson())
    }

    /**
     * Writes a line the caller has already encoded. A broadcast sends byte-identical JSON to
     * every watcher, so the server encodes it once and hands the same string to each connection
     * instead of running the serializer once per recipient.
     */
    fun sendEncoded(json: String) {
        write(json)
    }

    /** Set when a write to this socket failed. Later writes are skipped, not retried. */
    private var writeFailed = false

    /**
     * Writes one line. A failed write drops this connection alone: a broadcast or another client's
     * handler that reaches this socket must not fail with it.
     */
    private fun write(line: String) {
        if (writeFailed) return
        try {
            sendFn(line)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            writeFailed = true
            loggy("Server: write to a client failed, dropping it — $e")
            drop()
        }
    }

    /**
     * Set by the first drop. The mailbox behind this connection may still hold lines that arrived
     * before the drop. Dispatching them would put a watcher back into a room that the server has
     * just removed it from.
     */
    private var dropped = false

    fun dropWithError(error: String) {
        if (dropped) return
        dropped = true
        loggy("Server: Dropping client - $error")
        sendTyped(WireMessage.error(error))
        dropFn()
    }

    /** Closes the socket with no error line, like the Syncplay PC server's plain `drop()`. */
    fun drop() {
        if (dropped) return
        dropped = true
        logged = false
        dropFn()
    }

    fun onConnectionLost() {
        heldEdits?.cancel()
        // Called from raw transport threads (Netty, iOS). It goes through the server's
        // single-thread dispatcher, so the shared-map change in removeWatcher cannot race the
        // state timer or inbound work.
        server.disconnectWatcher(watcher)
    }

    /**
     * Decodes a raw wire-JSON line with [WireMessageDeserializer] and dispatches it to the
     * matching `on…` method through [WireMessage.dispatch].
     */
    suspend fun handlePacket(jsonString: String) {
        if (KiteBuildConfig.DEBUG_SYNCPLAY_PROTOCOL) loggy("**CLIENT** $jsonString")
        // All inbound dispatch, and the shared-state changes it causes, run on the server's single
        // thread. This matches the PC server's single-reactor model.
        server.onServerThread {
            // Ignore lines that were buffered before a drop.
            if (dropped) return@onServerThread
            try {
                val message = syncplayJson.decodeFromString(WireMessageDeserializer, jsonString)
                message.registerLogIdentifiers()
                message.dispatch(this)
            } catch (e: SerializationException) {
                // A bounded excerpt: an unauthenticated peer must not write 64 KiB frames into the log.
                loggy("Server: failed to decode line '${jsonString.take(LOGGED_LINE_MAX)}' — ${e.message?.take(LOGGED_LINE_MAX)}")
                dropWithError("Failed to parse message")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Any other failure is this line's alone: drop its sender, keep the server running.
                loggy("Server: handler failed on '${jsonString.take(LOGGED_LINE_MAX)}' — $e")
                dropAfterFailure()
            }
        }
    }

    /** [dropWithError] for a line that broke a handler. The error line may fail too, and the drop must not. */
    private fun dropAfterFailure() {
        if (dropped) return
        dropped = true
        logged = false
        val _ = runCatching { sendTyped(WireMessage.error("Internal server error")) }
        dropFn()
    }

    // -----------------------------------------------------------
    // WireMessageHandler: inbound dispatch (client to server only)
    // -----------------------------------------------------------

    override suspend fun onHello(message: WireMessage.Hello) {
        val data = message.data
        val username = data.username?.trim()
        val roomName = data.room?.name?.trim()
        val clientVersion = data.realversion ?: data.version

        if (username.isNullOrEmpty() || roomName.isNullOrEmpty() || clientVersion == null) {
            dropWithError("Hello command does not have enough parameters")
            return
        }
        // A second Hello on a live connection would register a second watcher for one socket.
        if (logged) {
            dropWithError("Already logged in")
            return
        }

        if (!checkPassword(data.password)) return

        version = clientVersion
        features = data.features

        server.addWatcher(this, username, roomName)
        logged = true
        sendHello(clientVersion)
    }

    override suspend fun onState(message: WireMessage.State) {
        if (!requireLogged()) return
        val state = message.data

        state.ignoringOnTheFly?.let { ignore ->
            ignore.server?.let { srv ->
                if (serverIgnoringOnTheFly == srv) serverIgnoringOnTheFly = 0
            }
            ignore.client?.let { cl -> clientIgnoringOnTheFly = cl }
        }

        // A missing value stays missing: a ping-only State (no playstate) must not rewind this
        // watcher to 0. The PC server's updateState takes None for the same reason.
        val playstate = state.playstate
        val position = playstate?.position
        val paused = playstate?.paused
        val doSeek = playstate?.doSeek

        state.ping?.let { ping ->
            val clientRtt = ping.clientRtt ?: 0.0
            clientLatencyCalculation = ping.clientLatencyCalculation ?: 0.0
            clientLatencyCalculationArrivalTime = currentTimeSeconds()
            // A missing echo is null, never 0: PingService ignores it instead of computing an RTT
            // against the epoch.
            pingService.receiveMessage(ping.latencyCalculation, clientRtt)
        }

        if (serverIgnoringOnTheFly == 0) {
            watcher?.updateState(position, paused, doSeek, pingService.forwardDelay)
        }
    }

    override suspend fun onSet(message: WireMessage.Set) {
        if (!requireLogged()) return
        val w = watcher ?: return
        val set = message.data

        set.room?.let { server.setWatcherRoom(w, it.name) }
        set.file?.let { w.setFile(truncateFileName(it)) }
        set.ready?.let { handleReady(w, it) }
        set.controllerAuth?.let { handleControllerAuth(w, it) }
        // A playlistChange with no files, or an index with no number, is malformed, not a wipe.
        handlePlaylist(w, set.playlistChange?.files, set.playlistIndex?.index)
        // Features must be written to the WATCHER, not just this connection's copy: List
        // responses read the watcher's features.
        set.features?.let {
            features = it
            w.features = it
        }
    }

    /** The newest playlist edits over the cap, held until the cap allows them. */
    private var heldFiles: List<String>? = null
    private var heldIndex: Int? = null
    private var heldEdits: Job? = null

    /**
     * Playlist edits reach the whole room, so they are capped more tightly than chat. An edit over
     * the cap waits, and a newer one replaces it. Dropping it would leave the sender with a
     * playlist that nobody else has (#271).
     */
    private fun handlePlaylist(w: ServerWatcher, files: List<String>?, index: Int?) {
        if (files == null && index == null) return
        if (heldEdits?.isActive != true && playlistLimiter.allow(SyncClock.nowSeconds())) {
            files?.let { server.setPlaylist(w, it) }
            index?.let { server.setPlaylistIndex(w, it) }
            return
        }
        files?.let { heldFiles = it }
        index?.let { heldIndex = it }
        if (heldEdits?.isActive == true) return
        val room = w.room
        heldEdits = server.launchOnServerThread {
            while (!playlistLimiter.allow(SyncClock.nowSeconds())) delay(HELD_EDIT_RETRY_MS)
            val newestFiles = heldFiles.also { heldFiles = null }
            val newestIndex = heldIndex.also { heldIndex = null }
            // The edit belongs to the room that it was made in.
            if (dropped || w.room !== room) return@launchOnServerThread
            newestFiles?.let { server.setPlaylist(w, it) }
            newestIndex?.let { server.setPlaylistIndex(w, it) }
        }
    }

    override suspend fun onListRequest(message: WireMessage.ListRequest) {
        if (!requireLogged()) return
        sendList()
    }

    /** A voice descriptor. Only a client with a voice entry may send one, and it never becomes chat. A server without voice drops it. */
    override suspend fun onVoice(message: WireMessage.Voice) {
        if (!app.voice.voiceEnabled || !requireLogged()) return
        val sender = watcher ?: return
        if (sender.features?.voice == null) return
        val token = message.data.token
        if (token.isEmpty() || token.length > MAX_VOICE_TOKEN) return
        if (!voiceLimiter.allow(SyncClock.nowSeconds())) return
        server.sendVoice(sender, token)
    }

    override suspend fun onChatRequest(message: WireMessage.ChatRequest) {
        if (!requireLogged()) return
        if (server.config.disableChat) return
        // A peer sending chat in a loop reaches everyone in the room as fast as its socket
        // allows. Over the cap, the message is dropped, not broadcast. The sender is not told,
        // because a rate limit that answers can be measured.
        val limiter = if (message.message.startsWith(ControlLine.PREFIX)) voiceLimiter else chatLimiter
        if (!limiter.allow(SyncClock.nowSeconds())) return
        server.sendChat(watcher ?: return, message.message)
    }

    /** Answers a client's TLS request. Yes needs the host to have turned it on, and an engine that can switch. */
    override suspend fun onTLS(message: WireMessage.TLS) {
        val upgrade = upgradeFn
        if (server.config.offerTls && upgrade != null && watcher == null && !tlsStarted) {
            tlsStarted = true
            upgrade(WireMessage.tlsResponse(true).toJson())
        } else {
            sendTyped(WireMessage.tlsResponse(false))
        }
    }

    /** Set once the socket switched to TLS: a second request must not switch it again. */
    private var tlsStarted = false

    override suspend fun onError(message: WireMessage.Error) {
        dropWithError(message.data.message ?: "Unknown error")
    }

    private fun handleReady(w: ServerWatcher, ready: ReadyData) {
        server.setReady(
            watcher = w,
            isReady = ready.isReady ?: false,
            manuallyInitiated = ready.manuallyInitiated ?: false,
            username = ready.username
        )
    }

    private fun handleControllerAuth(w: ServerWatcher, auth: ControllerAuthData) {
        val password = auth.password?.takeIf { it.isNotEmpty() } ?: return
        server.authRoomController(w, password, auth.room)
    }

    private fun checkPassword(clientPassword: String?): Boolean {
        val serverHash = server.config.hashedPassword
        if (serverHash.isEmpty()) return true

        if (clientPassword.isNullOrEmpty()) {
            dropWithError("Password required but not provided")
            return false
        }
        if (clientPassword != serverHash) {
            dropWithError("Wrong password supplied")
            return false
        }
        return true
    }

    private fun truncateFileName(file: FileData): FileData {
        val name = file.name ?: return file
        if (name.length <= MAX_FILENAME_LENGTH) return file
        return file.copy(name = name.take(MAX_FILENAME_LENGTH))
    }

    // -----------------------------------------------------------
    // Outbound: typed [WireMessage]s encoded with [syncplayJson]
    // -----------------------------------------------------------

    fun sendHello(clientVersion: String) {
        val w = watcher ?: return
        val room = w.room ?: return

        sendTyped(
            WireMessage.Hello(
                HelloData(
                    username = w.name,
                    room = Room(name = room.name),
                    version = clientVersion,
                    realversion = SYNCPLAY_PROTOCOL_VERSION,
                    features = server.buildServerFeatures(),
                    motd = server.config.motd
                )
            )
        )
    }

    /**
     * Writes a `State` packet, with the same `ignoringOnTheFly` and forced-update bookkeeping as
     * the Python reference server.
     */
    fun sendState(
        position: Double,
        paused: Boolean,
        doSeek: Boolean,
        setBy: ServerWatcher?,
        forced: Boolean
    ) {
        val processingTime = if (clientLatencyCalculationArrivalTime > 0) {
            currentTimeSeconds() - clientLatencyCalculationArrivalTime
        } else 0.0

        if (forced) {
            serverIgnoringOnTheFly += 1
        }

        val clientLatCalc = if (clientLatencyCalculation > 0) clientLatencyCalculation else null
        if (clientLatencyCalculation > 0) clientLatencyCalculation = 0.0

        // Feedback suppression, as in the Python reference server. The client counter is cleared
        // as soon as it goes into the ignoringOnTheFly data. If this State is then not sent (the
        // server counter is set and the update is not forced), that client counter is lost.
        val ignoring = if (serverIgnoringOnTheFly != 0 || clientIgnoringOnTheFly != 0) {
            val data = IgnoringOnTheFlyData(
                server = serverIgnoringOnTheFly.takeIf { it != 0 },
                client = clientIgnoringOnTheFly.takeIf { it != 0 }
            )
            // Zero the client counter now that it is in the data.
            if (clientIgnoringOnTheFly != 0) clientIgnoringOnTheFly = 0
            data
        } else null

        val shouldSend = serverIgnoringOnTheFly == 0 || forced

        if (shouldSend) {
            sendTyped(
                WireMessage.State(
                    StateData(
                        playstate = PlaystateData(
                            position = position,
                            paused = paused,
                            doSeek = doSeek,
                            setBy = setBy?.name
                        ),
                        ping = PingData(
                            latencyCalculation = currentTimeSeconds(),
                            serverRtt = pingService.rtt,
                            clientLatencyCalculation = clientLatCalc?.let { it + processingTime }
                        ),
                        ignoringOnTheFly = ignoring
                    )
                )
            )
        }
    }

    /** Sends a user state change (join, leave, file, room) in a `Set.user` envelope. */
    fun sendUserSetting(
        username: String,
        room: ServerRoom?,
        file: FileData?,
        event: UserEvent?
    ) {
        sendTyped(
            WireMessage.userBroadcast(
                mapOf(
                    username to UserSetData(
                        room = room?.let { Room(it.name) },
                        file = file,
                        event = event
                    )
                )
            )
        )
    }

    fun sendSetReady(
        username: String,
        isReady: Boolean?,
        manuallyInitiated: Boolean,
        setByUsername: String? = null
    ) {
        sendTyped(
            WireMessage.readiness(
                isReady = isReady ?: false,
                manuallyInitiated = manuallyInitiated,
                username = username,
                setBy = setByUsername
            )
        )
    }

    fun sendPlaylist(username: String, files: List<String>) {
        sendTyped(WireMessage.playlistChange(files = files, user = username))
    }

    fun sendPlaylistIndex(username: String, index: Int) {
        sendTyped(WireMessage.playlistIndex(index = index, user = username))
    }

    /** A refusal the sender can read, for a request that cannot be carried out. */
    fun sendError(text: String) = sendTyped(WireMessage.error(text))

    fun sendNewControlledRoom(roomName: String, password: String) {
        sendTyped(WireMessage.newControlledRoom(roomName = roomName, password = password))
    }

    fun sendControlledRoomAuthStatus(success: Boolean, username: String, roomName: String) {
        sendTyped(WireMessage.controllerAuth(user = username, room = roomName, success = success))
    }

    /** Sends the full user list, grouped by room, in answer to a `List` request. */
    fun sendList() {
        val w = watcher ?: return
        val watchers = server.getAllWatchersForUser(w)
        val grouped = watchers.filter { it.room != null }.groupBy { it.room!!.name }

        val byRoom = grouped.mapValues { (_, roomWatchers) ->
            roomWatchers.associate { wt ->
                wt.name to ListUserData(
                    position = wt.getPosition() ?: 0.0,
                    isReady = wt.isReady(),
                    file = wt.file ?: FileData(),
                    controller = wt.isController(),
                    features = wt.features
                )
            }
        }
        sendTyped(WireMessage.ListResponse(rooms = byRoom))
    }

    fun sendChatMessage(senderName: String, message: String) {
        sendTyped(WireMessage.chatBroadcast(username = senderName, message = message))
    }

    private fun requireLogged(): Boolean {
        if (!logged) {
            dropWithError("Not authenticated")
            return false
        }
        return true
    }

    private fun currentTimeSeconds(): Double = SyncClock.nowSeconds()

    private companion object {
        const val LOGGED_LINE_MAX = 200

        /** How often a held playlist edit asks the cap again. */
        const val HELD_EDIT_RETRY_MS = 250L

        /** A descriptor with every candidate fits in well under this. */
        const val MAX_VOICE_TOKEN = 200
    }
}
