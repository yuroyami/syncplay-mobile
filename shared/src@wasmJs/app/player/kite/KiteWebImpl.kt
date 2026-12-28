package app.player.kite

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputComponent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import app.i18n.Localization
import app.player.PlayerEngine
import app.player.PlayerImpl
import app.player.models.Chapter
import app.player.models.MediaFile
import app.player.models.MediaFileLocation
import app.player.models.Track
import app.player.web.cssColor
import app.player.web.jsFileUrl
import app.player.web.jsRevokeUrl
import app.player.web.placeUnder
import app.preferences.PrefExtraConfig
import app.preferences.Preferences.KITE_AUDIO_DELAY_MS
import app.preferences.Preferences.KITE_EQ_BRIGHTNESS
import app.preferences.Preferences.KITE_EQ_CONTRAST
import app.preferences.Preferences.KITE_EQ_HUE
import app.preferences.Preferences.KITE_EQ_SATURATION
import app.preferences.Preferences.KITE_PRESERVE_PITCH
import app.preferences.Preferences.KITE_SUBTITLE_DELAY_MS
import app.preferences.Preferences.KITE_SUBTITLE_POS
import app.preferences.Preferences.SUBTITLE_SIZE
import app.preferences.Preferences.VIDEO_BACKGROUND_COLOR
import app.preferences.settings.SettingCategory
import app.preferences.settings.withControl
import app.preferences.value
import app.preferences.watchPref
import app.room.OSDCategory
import app.room.RoomViewmodel
import app.utils.generateTimestampMillis
import app.utils.loggy
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.WebFile
import io.github.vinceglb.filekit.name
import io.github.yuroyami.kiteplayer.KitePlayer
import io.github.yuroyami.kiteplayer.KitePlayerWorker
import io.github.yuroyami.kiteplayer.MediaItem
import io.github.yuroyami.kiteplayer.PlaybackError
import io.github.yuroyami.kiteplayer.PlaybackException
import io.github.yuroyami.kiteplayer.PlaybackStatus
import io.github.yuroyami.kiteplayer.PlayerSnapshot
import io.github.yuroyami.kiteplayer.SeekMode
import io.github.yuroyami.kiteplayer.SubtitleSource
import io.github.yuroyami.kiteplayer.TrackKind
import io.github.yuroyami.kiteplayer.VideoAdjustments
import io.github.yuroyami.kiteplayer.VideoScale
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * KitePlayer in a web worker, which draws on a canvas of its own under the Compose canvas, as
 * [app.player.web.WebVideoImpl] does with its `<video>`.
 *
 * The worker downloads when the room opens. A load that comes earlier waits for it, and a start
 * that failed is tried again with the next file.
 */
internal class KiteWebImpl(viewmodel: RoomViewmodel, engine: PlayerEngine) : PlayerImpl(viewmodel, engine) {

    override val supportsChapters: Boolean = true
    override val supportsPictureInPicture: Boolean = false
    override val supportsVideoTrackSelection: Boolean = true
    override val trackerJobInterval: Duration = 250.milliseconds

    /** [onState] reports the file. */
    override val announcesFileLoadViaEvent: Boolean = true

    private var kite: KitePlayerWorker? = null
    private var starting: Deferred<KitePlayerWorker>? = null
    private var watcher: Job? = null

    /** The worker owns the drawing of a canvas for good, so each worker gets a new one. */
    private var canvas: HTMLCanvasElement? = null
    private var bounds: Rect = Rect.Zero

    private class Opened(val item: MediaItem, val file: MediaFile?)

    /** The item last given to the worker, and the room's file that it stands for. */
    private var opened: Opened? = null

    /** The blob address of the current local file. It holds memory until it is revoked. */
    private var blobUrl: String? = null

    /** False after "Video off". A new file shows its picture again. */
    private val pictureShown = MutableStateFlow(true)

    private val playhead = KitePlayhead(::generateTimestampMillis)
    private var ended = false
    private var reportedError: PlaybackError? = null
    private var roomWantsPlaying = false
    private var gestureListener: ((Event) -> Unit)? = null

    override fun initialize() {
        if (isInitialized) return
        isInitialized = true
        startTrackingProgress()
        val _ = startWorker()
    }

    /* ---- the worker ----------------------------------------------------------------------- */

    private fun startWorker(): Deferred<KitePlayerWorker> =
        playerScopeMain.async { newWorker() }.also { starting = it }

    private suspend fun newWorker(): KitePlayerWorker {
        val element = document.createElement("canvas") as HTMLCanvasElement
        element.style.apply {
            position = "fixed"
            display = "none"
            // The canvas above takes every click.
            setProperty("pointer-events", "none")
        }
        // First in the page, so the canvas of the app is drawn over it.
        document.body?.insertBefore(element, document.body?.firstChild)
        val player = try {
            withTimeoutOrNull(START_TIMEOUT) {
                KitePlayerWorker.start(element, "./kite-worker.mjs", "./player/kite.mjs", "./kite-libass.mjs")
            } ?: error("The worker did not start in time")
        } catch (cancelled: CancellationException) {
            element.remove()
            throw cancelled
        } catch (e: Throwable) {
            // An error of the browser is no Exception, and the load that waits catches only those.
            element.remove()
            throw IllegalStateException("KitePlayer did not start: ${e.message}", e)
        }
        canvas = element
        kite = player
        player.setSubtitleDelay(KITE_SUBTITLE_DELAY_MS.value().milliseconds)
        player.setAudioDelay(KITE_AUDIO_DELAY_MS.value().milliseconds)
        player.setPreservePitch(KITE_PRESERVE_PITCH.value())
        player.setSubtitlePosition(subtitlePosition(KITE_SUBTITLE_POS.value()))
        player.setVideoAdjustments(adjustmentsFromPrefs())
        changeSubtitleSize(SUBTITLE_SIZE.value())
        place()
        watch(player)
        return player
    }

    private suspend fun awaitWorker(): KitePlayerWorker {
        if (kite == null) playerManager.isBuffering.value = true
        return try {
            (starting ?: startWorker()).await()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            starting = null
            playerManager.isBuffering.value = false
            warn { Localization.strings.roomWebKiteNotLoaded }
            throw e
        }
    }

    /** Forgets a worker that died. The next file starts a new one. */
    private fun dropWorker() {
        kite?.close()
        kite = null
        starting = null
        opened = null
        canvas?.remove()
        canvas = null
    }

    private fun watch(player: KitePlayerWorker) {
        watcher?.cancel()
        watcher = playerScopeMain.launch {
            launch { player.progress.collect { playhead.reported(it.positionMillis) } }
            player.state.collect { if (player === kite) onState(it) }
        }
    }

    private fun onState(snapshot: PlayerSnapshot) {
        playhead.runsAt(if (snapshot.status == PlaybackStatus.Playing) snapshot.speed else 0.0)
        // A report about the last file must not count for the new one.
        val file = opened?.takeIf { it.item === snapshot.media }?.file
        if (snapshot.media != null && file !== viewmodel.media) return

        val mirror = mirrorOf(snapshot.status)
        playerManager.isBuffering.value = mirror.buffering
        if (mirror.ownStop) viewmodel.protocol.noteExpectedPlaybackState(paused = true)
        mirror.playing?.let { playerManager.isNowPlaying.value = it }

        val durationMs = snapshot.durationMillis ?: 0L
        when (snapshot.status) {
            PlaybackStatus.Failed -> onFailed(snapshot.error)
            PlaybackStatus.Idle, PlaybackStatus.Opening -> Unit
            else -> if (file != null) onEngineFileReady(durationMs, file)
        }
        val endedNow = snapshot.status == PlaybackStatus.Ended
        if (endedNow && !ended) onPlaybackEnded()
        ended = endedNow
    }

    private fun onFailed(error: PlaybackError?) {
        if (error == null || error === reportedError) return
        reportedError = error
        loggy("KitePlayer failed: ${error.message}")
        warn { Localization.strings.roomPlaybackError(error.message) }
        onEngineLoadFailed()
        if (error is PlaybackError.Internal) dropWorker()
    }

    private fun warn(text: () -> String) {
        viewmodel.dispatchOSD(OSDCategory.WARNING) { text() }
        viewmodel.dispatcher.broadcastMessage(isChat = false, isError = true) { text() }
    }

    override suspend fun destroy() {
        if (!isInitialized) return
        // The destroy contract, in the order that the checkDestroyContract build gate enforces.
        isInitialized = false
        playerSupervisorJob.cancel()
        stopWaitingForGesture()
        val player = kite
        kite = null
        starting = null
        try {
            withContext(NonCancellable) { player?.closeAndAwait() }
        } finally {
            canvas?.remove()
            canvas = null
            opened = null
            blobUrl?.let(::jsRevokeUrl)
            blobUrl = null
        }
    }

    /** Sends [command] to the player, if there is one. A closed player refuses it, see [playerCommand]. */
    private inline fun toPlayer(command: KitePlayerWorker.() -> Unit) {
        val player = kite ?: return
        playerCommand { player.command() }
    }

    /* ---- loading -------------------------------------------------------------------------- */

    override suspend fun injectVideoFileImpl(location: MediaFileLocation.Local) {
        val file = (location.file.webFile as? WebFile.FileWrapper)?.file ?: error("Not a file of this page")
        // The worker reads the parts it needs from the disk, so a large film is never copied into memory.
        val url = jsFileUrl(file)
        open(url, blob = url)
    }

    override suspend fun injectVideoURLImpl(location: MediaFileLocation.Remote) {
        try {
            open(location.url, blob = null)
        } catch (refused: PlaybackException) {
            warn { Localization.strings.roomWebKiteLinkRefused }
            throw refused
        }
    }

    private suspend fun open(url: String, blob: String?) {
        val previousBlob = blobUrl
        blobUrl = blob
        try {
            val player = awaitWorker()
            // The stop is this client's own, so the room must not hear it as a pause.
            viewmodel.protocol.noteExpectedPlaybackState(paused = true)
            roomWantsPlaying = false
            stopWaitingForGesture()
            player.stop()
            pictureShown.value = true
            player.setVideoEnabled(true)
            playhead.reset()
            reportedError = null
            val item = MediaItem(uri = url)
            opened = Opened(item, viewmodel.media)
            player.open(item)
            checkTracks(player.state.value)
        } finally {
            previousBlob?.let(::jsRevokeUrl)
        }
    }

    /** The web version has fewer decoders than the native one. It plays the rest of such a file and says nothing. */
    private fun checkTracks(snapshot: PlayerSnapshot) {
        val name = viewmodel.media?.fileName ?: return
        val tracks = snapshot.tracks
        if (tracks.video.any { !it.isCoverArt } && tracks.selectedVideo == null) warn { Localization.strings.roomWebKiteNoPicture(name) }
        if (tracks.audio.isNotEmpty() && tracks.selectedAudio == null) warn { Localization.strings.roomWebKiteNoSound(name) }
    }

    override suspend fun loadExternalSubImpl(uri: PlatformFile, extension: String) {
        val player = kite ?: error("KitePlayer is not running")
        val file = (uri.webFile as? WebFile.FileWrapper)?.file ?: error("Not a file of this page")
        val url = jsFileUrl(file)
        try {
            val _ = player.addExternalSubtitle(SubtitleSource(uri = FILE_PREFIX + url, title = uri.name, selectImmediately = true))
        } finally {
            jsRevokeUrl(url)
        }
    }

    override suspend fun hasMedia(): Boolean = kite?.state?.value?.media != null

    override suspend fun isPlaying(): Boolean = kite?.state?.value?.status?.isActive == true

    /* ---- tracks and chapters -------------------------------------------------------------- */

    override suspend fun analyzeTracks(mediafile: MediaFile) {
        val tracks = kite?.state?.value?.tracks ?: return
        tracks.selectedAspect?.let { playerManager.videoAspect.value = it }
        mediafile.tracks.clear()
        mediafile.tracks.addAll(tracks.toRoomTracks(pictureShown = pictureShown.value))
    }

    override suspend fun selectTrack(track: Track?, type: TrackType) {
        val player = kite ?: return
        playerManager.currentTrackChoices.remember(type, track)
        val requested = (track as? KiteTrack)?.trackId
        val kind = when (type) {
            TrackType.VIDEO -> TrackKind.Video
            TrackType.AUDIO -> TrackKind.Audio
            TrackType.SUBTITLE -> TrackKind.Subtitle
        }
        if (kind == TrackKind.Video) {
            showPicture(requested != null)
            if (requested == null || requested == player.state.value.tracks.selectedVideo) return
        }
        try {
            val _ = player.selectTrack(kind, requested)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: Exception) {
            loggy("KitePlayer: selectTrack($kind) refused: ${refused.message}")
            viewmodel.dispatchWarning { Localization.strings.roomTrackChangeRefused }
        }
    }

    private fun showPicture(shown: Boolean) {
        if (pictureShown.value == shown) return
        pictureShown.value = shown
        if (!videoSuspended) enableVideo(shown)
    }

    private fun enableVideo(enabled: Boolean) = toPlayer {
        setVideoEnabled(enabled)
        // Paused, the picture would only come back at the next keyframe.
        val now = state.value
        if (enabled && !now.status.isActive && now.seekable) requestSeek(currentPositionMs().milliseconds, SeekMode.Precise)
    }

    override suspend fun applyVideoSuspended(suspended: Boolean) {
        if (pictureShown.value) enableVideo(!suspended)
    }

    override suspend fun analyzeChapters(mediafile: MediaFile) {
        val chapters = kite?.state?.value?.chapters ?: return
        mediafile.chapters.clear()
        mediafile.chapters.addAll(chapters.toRoomChapters())
    }

    override suspend fun jumpToChapter(chapter: Chapter) {
        super.jumpToChapter(chapter)
        seekTo(chapter.timeOffsetMillis)
    }

    /** KitePlayer keeps its selection until a new file opens. */
    override suspend fun reapplyTrackChoices() = Unit

    /* ---- playback ------------------------------------------------------------------------- */

    override suspend fun play() {
        if (!isInitialized) return
        roomWantsPlaying = true
        waitForGesture()
        if (jsPersonClicked()) {
            toPlayer { play() }
        } else {
            // The room must not hear this as a pause. The first click starts the playback.
            viewmodel.protocol.noteExpectedPlaybackState(paused = true)
            playerManager.isNowPlaying.value = false
            warn { Localization.strings.roomWebClickToPlay }
        }
    }

    override suspend fun pause() {
        roomWantsPlaying = false
        stopWaitingForGesture()
        toPlayer { pause() }
    }

    /**
     * A browser starts sound only after the person clicked in the page, and some browsers only
     * during the click. So the first click after a play sends the play again, which changes
     * nothing when the sound already runs.
     */
    private fun waitForGesture() {
        if (gestureListener != null) return
        val listener: (Event) -> Unit = {
            stopWaitingForGesture()
            if (roomWantsPlaying) {
                viewmodel.protocol.noteExpectedPlaybackState(paused = false)
                toPlayer { play() }
            }
        }
        gestureListener = listener
        GESTURES.forEach { window.addEventListener(it, listener, true) }
    }

    private fun stopWaitingForGesture() {
        val listener = gestureListener ?: return
        gestureListener = null
        GESTURES.forEach { window.removeEventListener(it, listener, true) }
    }

    override suspend fun setSpeed(speed: Double) = toPlayer { setSpeed(speed.coerceIn(KitePlayer.SPEED_MIN, KitePlayer.SPEED_MAX)) }

    override suspend fun isSeekable(): Boolean = kite?.state?.value?.seekable == true

    override fun seekTo(toPositionMs: Long) {
        val player = kite ?: return
        super.seekTo(toPositionMs)
        val end = player.state.value.durationMillis ?: Long.MAX_VALUE
        val target = toPositionMs.coerceIn(0L, end.coerceAtLeast(0L))
        playhead.seeksTo(target)
        toPlayer { requestSeek(target.milliseconds, SeekMode.Precise) }
    }

    override fun currentPositionMs(): Long = playhead.current()

    override fun bufferedPositionMs(): Long? {
        val progress = kite?.progress?.value ?: return null
        return (progress.positionMillis + progress.bufferedAheadMillis).takeIf { progress.bufferedAheadMillis > 0 }
    }

    override fun getEngineVolume(): Int = ((kite?.state?.value?.volume ?: 1f) * 100).roundToInt().coerceIn(0, 100)

    override fun setEngineVolume(percent: Int) = toPlayer { setVolume(percent.coerceIn(0, 100) / 100f) }

    /* ---- settings ------------------------------------------------------------------------- */

    /** The settings that reach a running worker. It takes no settings at its start. */
    override suspend fun configurableSettings() = SettingCategory(
        key = "engine-kite",
        title = { it.uisettingCategKite },
        icon = Icons.Filled.SettingsInputComponent,
    ) {
        +KITE_SUBTITLE_DELAY_MS.withControl(PrefExtraConfig.Slider(maxValue = 10_000, minValue = -10_000) { ms ->
            toPlayer { setSubtitleDelay(ms.milliseconds) }
        })
        +KITE_AUDIO_DELAY_MS.withControl(PrefExtraConfig.Slider(maxValue = 1_000, minValue = -1_000) { ms ->
            toPlayer { setAudioDelay(ms.milliseconds) }
        })
        +KITE_PRESERVE_PITCH.withControl(PrefExtraConfig.BooleanCallback { preserve -> toPlayer { setPreservePitch(preserve) } })
        +KITE_SUBTITLE_POS.withControl(PrefExtraConfig.Slider(maxValue = 100, minValue = 10) { percent ->
            toPlayer { setSubtitlePosition(subtitlePosition(percent)) }
        })
        +KITE_EQ_BRIGHTNESS.withControl(PrefExtraConfig.Slider(maxValue = 100, minValue = -100) { _ -> applyAdjustments() })
        +KITE_EQ_CONTRAST.withControl(PrefExtraConfig.Slider(maxValue = 200, minValue = 0) { _ -> applyAdjustments() })
        +KITE_EQ_SATURATION.withControl(PrefExtraConfig.Slider(maxValue = 200, minValue = 0) { _ -> applyAdjustments() })
        +KITE_EQ_HUE.withControl(PrefExtraConfig.Slider(maxValue = 180, minValue = -180) { _ -> applyAdjustments() })
    }

    private fun applyAdjustments() = toPlayer { setVideoAdjustments(adjustmentsFromPrefs()) }

    private fun adjustmentsFromPrefs() = VideoAdjustments(
        brightness = (KITE_EQ_BRIGHTNESS.value() / 100f).coerceIn(-1f, 1f),
        contrast = (KITE_EQ_CONTRAST.value() / 100f).coerceIn(0f, 2f),
        saturation = (KITE_EQ_SATURATION.value() / 100f).coerceIn(0f, 2f),
        hueDegrees = KITE_EQ_HUE.value().toFloat().coerceIn(-180f, 180f),
    )

    private fun subtitlePosition(percent: Int) = (percent / 100f).coerceIn(0.1f, 1f)

    /* ---- the picture ---------------------------------------------------------------------- */

    override suspend fun switchAspectRatio(): String {
        val player = kite ?: return ""
        val next = when (player.state.value.videoScale) {
            VideoScale.Fit -> VideoScale.Fill
            VideoScale.Fill -> VideoScale.Stretch
            VideoScale.Stretch -> VideoScale.Fit
        }
        toPlayer { setVideoScale(next) }
        return when (next) {
            VideoScale.Fit -> Localization.strings.roomAspectFit
            VideoScale.Fill -> Localization.strings.roomAspectFill
            VideoScale.Stretch -> Localization.strings.roomAspectStretch
        }
    }

    override suspend fun changeSubtitleSize(newSize: Int) = toPlayer { setSubtitleScale((newSize / 16f).coerceAtLeast(0.05f)) }

    private fun place() {
        if (bounds.isEmpty) return
        (canvas as HTMLElement?)?.placeUnder(bounds)
        val scale = window.devicePixelRatio
        toPlayer { setViewport((bounds.width / scale).roundToInt(), (bounds.height / scale).roundToInt(), scale.toFloat()) }
    }

    @Composable
    override fun VideoPlayer(modifier: Modifier, onPlayerReady: () -> Unit) {
        val media by playerManager.media.collectAsState()
        val opening by playerManager.isBuffering.collectAsState()
        val shown by pictureShown.collectAsState()
        val letterbox by VIDEO_BACKGROUND_COLOR.watchPref()
        LaunchedEffect(Unit) {
            initialize()
            onPlayerReady()
        }
        // The buffering state is a key because the canvas can arrive after the file.
        LaunchedEffect(media, shown, letterbox, opening) {
            canvas?.style?.apply {
                display = if (media != null && shown) "block" else "none"
                backgroundColor = cssColor(letterbox)
            }
        }
        DisposableEffect(Unit) { onDispose { (canvas as HTMLElement?)?.style?.display = "none" } }
        Box(
            modifier
                .fillMaxSize()
                .onGloballyPositioned {
                    bounds = it.boundsInWindow()
                    place()
                }
                // The page behind the canvas shows through here.
                .drawBehind { if (media != null && shown) drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
        )
    }

    private companion object {
        /** Lets the worker read a subtitle file of this page, see `webApp/resources/kite-worker-files.mjs`. */
        const val FILE_PREFIX = "https://synkplay.invalid/"

        /** Long, because a slow connection needs a while for the files of the worker. */
        val START_TIMEOUT = 3.minutes
        val GESTURES = listOf("pointerup", "keydown")
    }
}

/** True once the person clicked or typed in the page. A browser that cannot say counts as true. */
private fun jsPersonClicked(): Boolean = js("(navigator.userActivation ? navigator.userActivation.hasBeenActive : true)")
