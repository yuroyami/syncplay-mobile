package app.protocol.event

import androidx.lifecycle.viewModelScope
import app.AbstractManager
import app.i18n.Localization
import app.player.Playback
import app.player.models.MediaFile
import app.preferences.Preferences
import app.preferences.Preferences.UNPAUSE_ACTION
import app.preferences.value
import app.protocol.ProtocolManager.Companion.SYNCPLAY_LEGACY_VERSION
import app.protocol.ProtocolManager.Companion.SYNCPLAY_PROTOCOL_VERSION
import app.protocol.Session
import app.protocol.WireMessage
import app.protocol.models.RoomFeatures
import app.protocol.sync.localToRoomSeconds
import app.protocol.sync.LocalSeek
import app.protocol.wire.HelloData
import app.protocol.wire.Room
import app.room.HoldReason
import app.room.OSDCategory
import app.room.RoomViewmodel
import app.room.models.Message
import app.room.models.collapsedForChat
import app.utils.loggy
import app.utils.md5
import app.utils.platformCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Handles user-initiated actions and outbound protocol messages for playback control,
 * seeking, and chat. Counterpart to [RoomCallback]. All send operations do nothing in solo mode
 * (watching alone, with no server).
 */
class RoomEventDispatcher(val viewmodel: RoomViewmodel) : AbstractManager(viewmodel) {
    val network = viewmodel.networkManager
    val session = viewmodel.session

    suspend fun sendHello() {
        val passwordHash = session.currentPassword.takeIf { it.isNotEmpty() }
            ?.let { md5(it).toHexString(HexFormat.Default) }
        session.helloRoom = session.currentRoom
        network.send(
            WireMessage.Hello(
                HelloData(
                    username = session.currentUsername,
                    password = passwordHash,
                    room = Room(session.currentRoom),
                    // PC wire shape: `version` carries the 1.2.X compatibility constant, and
                    // `realversion` the actual protocol version (`sendHello` in protocols.py).
                    version = SYNCPLAY_LEGACY_VERSION,
                    realversion = SYNCPLAY_PROTOCOL_VERSION,
                    // A new key pair for each connection. The voice entry rides in the features.
                    features = clientFeatures.copy(voice = viewmodel.voice?.controller?.newConnection())
                )
            )
        )
    }

    /** Announces this exact seek gesture. A queued seek keeps its own origin for the self echo. */
    fun sendSeek(newPosMs: Long, fromMs: Long, recordUndo: Boolean = true) {
        if (viewmodel.isSoloMode) return
        // Capture and enqueue before moving the engine. Independent IO launches could reorder
        // this seek with the next pause/seek even though the socket writer itself is ordered.
        viewmodel.protocol.sendLocalState(
            position = localToRoomSeconds(newPosMs, viewmodel.protocol.userTimeOffsetSeconds()),
            play = viewmodel.protocol.expectedPlaying,
            seek = LocalSeek(fromMs, newPosMs, recordUndo),
        )
    }

    fun sendMessage(msg: String) {
        if (viewmodel.isSoloMode) return
        network.sendAsync(WireMessage.chatRequest(msg))
    }

    /**
     * Sends an operator password for the current room. As in Syncplay PC (`identifyAsController`),
     * chat shows the password that was sent. The attempt is kept, so a success can save it.
     */
    fun identifyAsOperator(password: String) {
        if (viewmodel.isSoloMode) return
        session.lastControlPasswordAttempt = password
        broadcastMessage(isChat = false) { Localization.strings.roomIdentifyingAsOperator(password) }
        network.sendAsync(WireMessage.controllerAuth(room = session.currentRoom, password = password))
    }

    fun controlPlayback(playback: Playback, tellServer: Boolean) {
        // A held player is paused on purpose and stays that way: nothing here reaches the
        // engine, and nothing is told to the room (broadcasting that pause would pause everyone).
        // Inbound pause and play are skipped too; the end of the hold re-anchors in one step.
        // The user's own Play on screen ends a hold of lost headphones: they chose the speaker.
        if (viewmodel.uiState.isHeld && playback == Playback.PLAY && tellServer && !viewmodel.uiState.isAway) {
            viewmodel.uiState.release(HoldReason.Route)
        }
        if (viewmodel.uiState.isHeld) return
        // A room away from the screen follows the room and never moves it.
        if (viewmodel.uiState.isAway && tellServer) return

        /* If this is a user-initiated play request, check readiness gating */
        if (playback == Playback.PLAY && tellServer && !viewmodel.isSoloMode
            && viewmodel.session.roomFeatures.supportsReadiness
        ) {
            // A follower in a managed room can never unpause it, so Play toggles readiness and
            // names the new state. "Unpause again" would never come true for a follower.
            if (session.isInControlledRoomWithoutController()) {
                val nowReady = !viewmodel.session.ready.value
                loggy("SYNCPLAY Readiness: follower pressed Play, ready=$nowReady")
                viewmodel.session.ready.value = nowReady
                viewmodel.readiness.evaluate()
                network.sendAsync(WireMessage.readiness(isReady = nowReady, manuallyInitiated = true))
                val line: suspend () -> String = {
                    if (nowReady) Localization.strings.roomYouAreReady else Localization.strings.roomYouAreNotReady
                }
                broadcastMessage(isChat = false, message = line)
                viewmodel.dispatchOSD(getter = line)
                return
            }
            if (!instaplayConditionsMet()) {
                /* Block the unpause. Set as ready instead, and say so where the user is looking. */
                loggy("SYNCPLAY Readiness: Conditions not met, setting as ready instead of unpausing")
                viewmodel.session.ready.value = true
                viewmodel.readiness.evaluate()
                network.sendAsync(WireMessage.readiness(isReady = true, manuallyInitiated = true))
                broadcastMessage(isChat = false) { Localization.strings.roomSetAsReady }
                viewmodel.dispatchOSD(OSDCategory.WARNING) { Localization.strings.roomSetAsReady }
                return
            }
        }

        // Set the expectation BEFORE touching the player. On some engines (notably
        // ExoPlayer) the isNowPlaying callback fires synchronously inside pause() or play(),
        // and the protocol's flow collector reads this expectation to decide whether to
        // broadcast the change. Set AFTER, the collector can see the engine update against
        // the stale expectation and broadcast a redundant State packet.
        viewmodel.protocol.noteExpectedPlaybackState(paused = !playback.play)

        /* Skip native playback without media. The cookie-jar patch in the bundled VLCKit
         * dereferences the media descriptor inside native play before checking it; the
         * player handle itself need not be null. VLCKit's queued play makes that boundary
         * asynchronous. The user's room intent is still announced below. */
        if (viewmodel.media != null) {
            // A pause is the natural place to write down where we are.
            if (playback == Playback.PAUSE) viewmodel.resume.record()
            onMainThread {
                when (playback) {
                    Playback.PAUSE -> viewmodel.player.pause()
                    Playback.PLAY -> viewmodel.player.play()
                }
            }
        }

        platformCallback.onPlayback(!playback.play)

        if (viewmodel.isSoloMode || !tellServer) return

        /* Readiness follows a deliberate pause or play, like PC's
         * `changeReadyState(not self.getPlayerPaused(), ...)`. Otherwise a watcher who pauses
         * and walks away shows as ready forever. A follower in a controlled room cannot control
         * playback, so its readiness is left alone. */
        if (session.roomFeatures.supportsReadiness && !session.isInControlledRoomWithoutController()) {
            if (session.ready.value != playback.play) {
                session.ready.value = playback.play
                network.sendAsync(WireMessage.readiness(isReady = playback.play, manuallyInitiated = false))
            }
        }

        // During loading this advertises the room position instead of the engine's ~0.
        viewmodel.protocol.sendLocalState(
            position = viewmodel.protocol.reportableStatePositionSec(),
            play = playback.play,
        )
    }

    /**
     * Checks whether the user is allowed to unpause based on the readiness unpause mode.
     * Mirrors the PC client's `instaplayConditionsMet()`.
     */
    private fun instaplayConditionsMet(): Boolean {
        // A follower never gets here: controlPlayback handles that case first (Python's canControl gate).
        val unpauseAction = UNPAUSE_ACTION.value()
        val session = viewmodel.session

        return when (unpauseAction) {
            "IfAlreadyReady" -> session.ready.value
            "IfOthersReady" -> session.ready.value || session.areAllOtherUsersReady()
            "IfMinUsersReady" -> {
                // PC's instaplayConditionsMet puts ALL modes behind "if you are ready, you can
                // always unpause" (the leading `if self.userlist.currentUser.isReady() or ...`
                // in client.py). Without this short-circuit, a user who is already ready but
                // alone, or whose peers are not all ready, is silently blocked and marked ready
                // again, where PC would just play. The other modes have the same short-circuit.
                session.ready.value ||
                    (session.areAllOtherUsersReady() && session.usersInRoomCount() >= 2)
            }
            "Always" -> true
            else -> true
        }
    }

    /**
     * Seeks to [targetMs] for the user. Every user seek, from here or from [seekBy], runs the
     * same steps in [seekNow], in this order: record the origin, announce it (a no-op in solo
     * mode), move the engine, and in solo mode record the pair for undo (online, the inbound
     * echo records it). A chapter jump, which the engine makes on its own, uses [announceSeek]
     * instead. [fromMs] is the position before the user's gesture. The seekbar captures it on
     * the first drag event, because by the time the finger lifts, the preview has moved even
     * though the engine has not.
     */
    fun seek(targetMs: Long, fromMs: Long? = null, recordUndo: Boolean = true) {
        // Chat commands and hardware media keys remain reachable during room startup.
        if (!viewmodel.playerManager.isPlayerReady.value) return
        val media = viewmodel.media ?: return
        dropSteps()
        viewmodel.player.playerScopeMain.launch {
            if (viewmodel.media !== media) return@launch
            seekNow(targetMs, fromMs, recordUndo)
        }
    }

    /** Announces and records a seek whose move the engine makes on its own (a chapter jump). */
    fun announceSeek(targetMs: Long, fromMs: Long) {
        sendSeek(targetMs, fromMs)
        rememberForUndo(fromMs, targetMs)
    }

    fun seekBckwd() = seekBy(-Preferences.SEEK_BACKWARD_JUMP.value())
    fun seekFrwrd() = seekBy(Preferences.SEEK_FORWARD_JUMP.value())

    /** Where the arrow-key jumps that still add up will land, or null when none are waiting. */
    val steppingTo = MutableStateFlow<Long?>(null)
    private var stepJob: Job? = null
    private var stepFromMs = 0L
    private var stepMedia: MediaFile? = null

    fun stepBckwd() = stepBy(-Preferences.SEEK_BACKWARD_JUMP.value())
    fun stepFrwrd() = stepBy(Preferences.SEEK_FORWARD_JUMP.value())

    /**
     * One jump of an arrow key. A held key repeats many times a second, so the jumps add up and the
     * room gets one seek once the key rests (#309). Call it on the main thread.
     */
    fun stepBy(deltaSeconds: Int) {
        if (!viewmodel.playerManager.isPlayerReady.value) return
        val media = viewmodel.media ?: return
        val waiting = steppingTo.value.takeIf { stepMedia === media }
        if (waiting == null) stepFromMs = viewmodel.player.currentPositionMs()
        val duration = viewmodel.playerManager.timeFullMillis.value
        steppingTo.value = ((waiting ?: stepFromMs) + deltaSeconds * 1000L)
            .coerceIn(0L, if (duration > 0L) duration else Long.MAX_VALUE)
        stepMedia = media
        stepJob?.cancel()
        stepJob = viewmodel.player.playerScopeMain.launch {
            delay(STEP_REST_MS)
            val target = steppingTo.value
            steppingTo.value = null
            if (target != null && viewmodel.media === media) seekNow(target, stepFromMs, recordUndo = true)
        }
    }

    /** A seek to a named place wins over jumps that still add up. */
    private fun dropSteps() {
        stepJob?.cancel()
        stepJob = null
        steppingTo.value = null
    }

    override fun invalidate() = dropSteps()

    fun seekBy(deltaSeconds: Int) {
        if (!viewmodel.playerManager.isPlayerReady.value) return
        val media = viewmodel.media ?: return
        viewmodel.player.playerScopeMain.launch {
            if (viewmodel.media !== media) return@launch
            seekByMillis(deltaSeconds * 1000L)
        }
    }

    /**
     * Submits a relative seek in main-thread request order, preserving subsecond offsets from
     * system controls. Returns the clamped target after [app.player.PlayerImpl.seekTo] returns,
     * or null when the player is unavailable. This reports submission, not native completion.
     */
    suspend fun seekByMillis(deltaMs: Long): Long? {
        val media = viewmodel.media ?: return null
        return withContext(Dispatchers.Main.immediate) {
            if (!viewmodel.playerManager.isPlayerReady.value || viewmodel.media !== media) return@withContext null
            val currentMs = viewmodel.player.currentPositionMs()
            seekNow(currentMs + deltaMs, currentMs, recordUndo = true)
        }
    }

    /** Undoes a recorded seek: back to where it started, announced like any other seek. */
    fun undoSeek(seek: Pair<Long, Long>) {
        viewmodel.seeks.remove(seek)
        seek(targetMs = seek.first, fromMs = seek.second, recordUndo = false)
    }

    private suspend fun seekNow(targetMs: Long, fromMs: Long?, recordUndo: Boolean): Long? {
        // Prepare only for the currently loaded file; an unavailable seek must not move peers.
        if (!viewmodel.playerManager.isPlayerReady.value) return null
        // A room away from the screen follows the room and never moves it.
        if (viewmodel.uiState.isAway) return null
        val media = viewmodel.media ?: return null
        val player = viewmodel.player
        val origin = fromMs ?: player.currentPositionMs()
        val duration = viewmodel.playerManager.timeFullMillis.value
        val target = if (duration > 0L) targetMs.coerceIn(0L, duration) else targetMs.coerceAtLeast(0L)
        val preparedTarget = player.prepareSeekTarget(target) ?: return null
        if (viewmodel.media !== media || viewmodel.player !== player || !viewmodel.playerManager.isPlayerReady.value) return null
        sendSeek(preparedTarget, origin, recordUndo)
        player.seekTo(preparedTarget)
        if (recordUndo) rememberForUndo(origin, preparedTarget)
        return preparedTarget
    }

    /** Online the inbound echo records the seek; solo mode has no echo, so it is recorded here. */
    private fun rememberForUndo(fromMs: Long, toMs: Long) {
        if (!viewmodel.isSoloMode) return
        if (abs(toMs - fromMs) < RoomCallback.SEEK_NOOP_THRESHOLD_MS) return
        viewmodel.seeks.add(Pair(fromMs, toMs))
    }

    /** Adds a line to the room's chat. An event lists the [people] it names, so chat can colour them. */
    fun broadcastMessage(
        isChat: Boolean,
        chatter: String = "",
        isError: Boolean = false,
        people: List<String> = emptyList(),
        message: suspend () -> String,
    ) {
        if (viewmodel.isSoloMode) return

        viewmodel.viewModelScope.launch {
            val text = message.invoke().collapsedForChat()
            // A notice that was only blank lines has nothing to show.
            if (text.isEmpty()) return@launch
            val me = viewmodel.session.currentUsername
            val msg = Message(
                sender = if (isChat) chatter else null,
                isMainUser = chatter == me,
                content = text,
                isError = isError,
                people = people.associateWith { it == me },
            )
            // Bounded: a long session must not keep every line ever shown.
            viewmodel.session.messageSequence.update { (it + msg).takeLast(Session.MAX_MESSAGES) }
        }
    }

    companion object {
        /** Longer than the wait before a held key starts to repeat, so a hold is one seek. */
        const val STEP_REST_MS = 600L

        /**
         * Static feature manifest the client advertises in its `Hello`. The persistentRooms claim
         * tells a Syncplay server that this client shows the persistent rooms notice itself. The
         * gifs claim tells the other members that this client shows GIFs. It never sends `uiMode`.
         */
        val clientFeatures = RoomFeatures(persistentRooms = true, gifs = true)
    }
}
