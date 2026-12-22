package app.player

import androidx.lifecycle.viewModelScope
import app.AbstractManager
import app.player.models.MediaFile
import app.player.models.TrackChoice
import app.player.models.TrackChoices
import app.room.RoomViewmodel
import app.utils.generateTimestampMillis
import app.utils.platformCallback
import app.voice.MovieSilence
import app.voice.engineOutput
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.TimeSource
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull
import app.utils.loggy
import kotlin.concurrent.Volatile

class PlayerManager(val viewmodel: RoomViewmodel) : AbstractManager(viewmodel) {

    lateinit var player: PlayerImpl

    /** Silences the current engine while the user talks. The volume control goes through it. */
    val movieSilence = MovieSilence { if (::player.isInitialized) player.engineOutput() else null }

    val isPlayerReady = MutableStateFlow(false)
    val media = MutableStateFlow<MediaFile?>(null)

    val hasVideo = media.map { it != null }
        .stateIn(
            scope = viewmodel.viewModelScope,
            started = SharingStarted.WhileSubscribed(),
            initialValue = false
        )

    val isNowPlaying = MutableStateFlow(false)

    /** The media that the engine last reported as open. */
    @Volatile
    private var openedMedia: MediaFile? = null

    /**
     * True once the engine has opened the current file. It is false while a file loads and after
     * a failure, and then this device has no position and no play state that the room may hear.
     */
    val isFileOpen: Boolean get() = media.value.let { it != null && it === openedMedia }

    /** A load starts, so the last file no longer speaks for this device. */
    fun noteLoading() {
        openedMedia = null
        isNowPlaying.value = false
        isBuffering.value = true
    }

    /** The engine opened [file]. */
    fun noteOpened(file: MediaFile) {
        openedMedia = file
        isBuffering.value = false
    }

    /** The engine could not open or play [file]. */
    fun noteFailed(file: MediaFile) {
        if (openedMedia === file) openedMedia = null
        if (media.value === file) isBuffering.value = false
    }

    /**
     * Whether the room shows a picture now: a file is loaded and its video is not switched off. The
     * engine's track list decides once it is known, so the cover art of a sound file counts as no
     * picture. Before the list, only a picture that the engine measured ([videoAspect]) counts. A
     * file that is still opening or failed to open shows none. [hasVideo] only says that a file is
     * loaded.
     */
    fun showsPicture(): Boolean {
        val file = media.value ?: return false
        if (currentTrackChoices.video == TrackChoice.Off) return false
        val listsVideo = ::player.isInitialized && player.supportsVideoTrackSelection
        if (listsVideo && file.tracks.isNotEmpty()) return file.tracks.any { it.type == PlayerImpl.TrackType.VIDEO }
        return videoAspect.value != null
    }

    /**
     * Whether leaving the app opens the picture-in-picture window, while the room is on screen: the
     * room shows a picture ([showsPicture]), or no file is loaded in a room with other people, so
     * the window shows the room artwork and the newest chat lines. A solo room with no file has
     * nothing to show. A sound file and a file with its video switched off open no window.
     */
    fun opensWindowOnLeave(): Boolean = showsPicture() || (media.value == null && !viewmodel.isSoloMode)

    /**
     * True while the engine fills its buffer or opens media, instead of showing frames.
     *
     * Every engine reports this in its own way (a state constant, a cache property, a status
     * enum). Each engine copies it here, so the room shows one indicator for every engine. It is
     * for display only: nothing in the sync path reads it, because a stalled buffer is not a
     * pause and must never be broadcast as one.
     */
    val isBuffering = MutableStateFlow(false)

    //TODO Remove in favor of media.fileDuration
    val timeFullMillis = MutableStateFlow<Long>(0L)

    //TODO Remove in favor of media.fileTimePos
    val timeCurrentMillis = MutableStateFlow<Long>(0L)

    /** Wall clock (ms) of the last [timeCurrentMillis] sample, for [estimatedPositionMs]. */
    @Volatile
    private var timeCurrentSampledAtMs: Long = 0L

    /** Records a new engine position. Every position update goes through here. */
    fun samplePosition(positionMs: Long) {
        timeCurrentSampledAtMs = generateTimestampMillis()
        timeCurrentMillis.value = positionMs
    }

    /**
     * The playhead now: the last sample, plus the time since that sample while the engine reports
     * that it plays. Safe to call from any thread. The protocol reads this, so it never has to ask
     * the engine on the main thread. It mirrors `getPlayerPosition` of the Syncplay PC client.
     */
    fun estimatedPositionMs(): Long {
        val sampled = timeCurrentMillis.value
        if (!isNowPlaying.value) return sampled
        val sampledAt = timeCurrentSampledAtMs
        if (sampledAt <= 0L) return sampled
        val age = generateTimestampMillis() - sampledAt
        // Do not extrapolate a stale sample forever. After two seconds, the tracker has stopped.
        return if (age in 0L..2_000L) sampled + age else sampled
    }

    /** Buffered position in ms, or -1 when the engine cannot say. */
    val timeBufferedMillis = MutableStateFlow(-1L)

    /** The shape of the picture as shown (width divided by height), or null before the engine knows it. */
    val videoAspect = MutableStateFlow<Float?>(null)

    /**
     * The user's track choices. They stay across media changes, so a chosen track (for example
     * Japanese audio) carries over to the next playlist item.
     */
    var currentTrackChoices: TrackChoices = TrackChoices()

    @OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
    override fun invalidate() {
        // GlobalScope, because viewModelScope is already cancelled at this point.
        // The destroy call must catch its own failures. GlobalScope has no parent to absorb an
        // exception, so an engine that throws during teardown would crash the app while the
        // user leaves the room.
        platformCallback.mediaSessionFinalize()
        val closingPlayer = if (::player.isInitialized) player else null
        if (closingPlayer != null) {
            pendingDestroy = GlobalScope.launch {
                runCatching { closingPlayer.destroyAndReleaseMedia() }
                    .onFailure { app.utils.loggy("Player destroy failed: ${it.stackTraceToString()}") }
            }
        }
        media.value = null
        isNowPlaying.value = false
        timeFullMillis.value = 0L
        timeCurrentMillis.value = 0L
        timeBufferedMillis.value = -1L
        currentTrackChoices = TrackChoices()
        isBuffering.value = false
    }

    companion object {
        /**
         * The teardown of the last room's engine, still running after its ViewModel is gone. The
         * next room waits for it before building its own engine. mpv's handle is process-global,
         * so a fast leave and rejoin would otherwise create the new core while the old one is
         * still being destroyed.
         */
        @Volatile
        private var pendingDestroy: Job? = null

        /**
         * Waits for the previous room's engine to finish its teardown, for at most [teardownWait].
         *
         * The next room builds its engine after this and only then opens its connection. Without
         * the limit, a teardown that hangs would mean a room that never connects, with nothing on
         * screen to say why. The wait exists because mpv's handle is process-global. After the
         * limit, going ahead is a better failure than never joining.
         */
        suspend fun awaitPendingDestroy() {
            val pending = pendingDestroy ?: return
            val waited = TimeSource.Monotonic.markNow()
            val finished = withTimeoutOrNull(teardownWait) { pending.join() } != null
            if (finished) {
                loggy("Previous player torn down in ${waited.elapsedNow().inWholeMilliseconds}ms")
            } else {
                loggy("Previous player still tearing down after ${teardownWait.inWholeSeconds}s; starting the room anyway")
            }
            pendingDestroy = null
        }

        /**
         * How long a new room waits for the last room's engine before it goes ahead. A test can
         * raise it, so that a slow test run never reaches the limit.
         */
        internal var teardownWait = 6.seconds
    }
}
