@file:OptIn(AudioVizAuthoringApi::class)

package app.player.kite

import androidx.annotation.UiThread
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SettingsInputComponent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.i18n.Localization
import app.player.Playback
import app.player.PlayerImpl
import app.player.models.Chapter
import app.player.models.MediaFile
import app.player.models.MediaFileLocation
import app.player.models.Track
import app.player.models.TrackTrait
import app.preferences.Preferences.KITE_AUDIO_DELAY_MS
import app.preferences.Preferences.AUDIO_VISUALIZATION
import app.preferences.Preferences.KITE_AUDIO_VIZ_DIRECTOR
import app.preferences.Preferences.KITE_DEBUG_STATS
import app.preferences.Preferences.KITE_EQ_BRIGHTNESS
import app.preferences.Preferences.KITE_EQ_CONTRAST
import app.preferences.Preferences.KITE_EQ_HUE
import app.preferences.Preferences.KITE_EQ_SATURATION
import app.preferences.Preferences.KITE_COMPOSE_RENDERER
import app.preferences.Preferences.KITE_HARDWARE_ACCELERATION
import app.preferences.Preferences.KITE_PRESERVE_PITCH
import app.preferences.Preferences.KITE_SUBTITLE_AUTOSELECT
import app.preferences.Preferences.KITE_SUBTITLE_DELAY_MS
import app.preferences.Preferences.KITE_SUBTITLE_POS
import app.preferences.Preferences.SUBTITLE_SIZE
import app.preferences.PrefExtraConfig
import app.preferences.settings.SettingCategory
import app.preferences.settings.withControl
import app.preferences.value
import app.preferences.watchPref
import io.github.yuroyami.kiteplayer.audioviz.KiteAudioViz
import app.player.models.VisualizerControls
import app.player.models.shouldShowAudioVisualization
import app.preferences.set
import io.github.yuroyami.kiteplayer.audioviz.AudioVizAuthoringApi
import io.github.yuroyami.kiteplayer.audioviz.AudioVizState
import io.github.yuroyami.kiteplayer.audioviz.SongMapStore
import io.github.yuroyami.kiteplayer.audioviz.SongScanPolicy
import io.github.yuroyami.kiteplayer.audioviz.rememberAudioVizState
import io.github.yuroyami.kiteplayer.audioviz.viz.Visualization
import io.github.yuroyami.kiteplayer.compose.KitePlayerVideo
import io.github.yuroyami.kiteplayer.compose.KiteRenderPath
import app.room.OSDCategory
import app.room.RoomViewmodel
import app.room.ui.misc.AfterVisualizerNotice
import app.room.ui.misc.rememberVisualizerCalm
import app.uicomponents.glassEnabled
import app.utils.generateTimestampMillis
import app.utils.getCacheDirectoryPath
import app.utils.getFileName
import app.utils.loggy
import app.utils.writeFileBytes
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.readBytes
import io.github.yuroyami.kiteplayer.HwdecPolicy
import io.github.yuroyami.kiteplayer.KitePlayer
import io.github.yuroyami.kiteplayer.MediaItem
import io.github.yuroyami.kiteplayer.PlaybackError
import io.github.yuroyami.kiteplayer.PlaybackStatus
import io.github.yuroyami.kiteplayer.PlayerConfig
import io.github.yuroyami.kiteplayer.SeekMode
import kotlinx.coroutines.CancellationException
import io.github.yuroyami.kiteplayer.SubtitleConfig
import io.github.yuroyami.kiteplayer.SubtitleSource
import io.github.yuroyami.kiteplayer.TrackInfo
import io.github.yuroyami.kiteplayer.TrackKind
import io.github.yuroyami.kiteplayer.VideoAdjustments
import io.github.yuroyami.kiteplayer.VideoScale
import io.github.yuroyami.kiteplayer.supportsPictureInPicture
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The KitePlayer engine (one of the video players the app can drive), written once for Android,
 * iOS and desktop.
 *
 * This file has no per-platform split. KitePlayer's own engine is common code, so Syncplay's whole
 * player contract maps onto it in shared source. The only per-platform piece is
 * [KiteMediaResolver]: Android hands out `content://` URIs that FFmpeg cannot open, while iOS and
 * desktop hand out real paths that it can. Each platform's engine list passes that resolver in
 * when it constructs [KiteEngine].
 *
 * The suspend contract fits without a blocking bridge. Everything Syncplay declares as suspend
 * (open, destroy, track selection) is suspend in KitePlayer too. The two members that Syncplay
 * needs synchronously, [currentPositionMs] and [seekTo], map onto KitePlayer's non-suspending
 * `position()` and `requestSeek()`. No `runBlocking` is needed here.
 */
internal class KiteImpl(
    viewmodel: RoomViewmodel,
    private val kiteEngine: KiteEngine,
    private val mediaResolver: KiteMediaResolver,
) : PlayerImpl(viewmodel, kiteEngine) {

    /**
     * A StateFlow, not a plain field, and on purpose not Compose snapshot state.
     *
     * Not a plain field, because [VideoPlayer] passes it to its presentation and [initialize]
     * assigns it inside that composable's first pass. A plain `var` is read once as null and never
     * again, so video output stays detached from a player that is otherwise running.
     *
     * Not `mutableStateOf`, because this impl is constructed on RoomViewmodel's IO launch. A
     * composition whose snapshot is older than a snapshot-state object created off the main
     * thread can still read that object, and on iOS that crashes room entry with "Reading a state
     * that was created after the snapshot was taken". A StateFlow has no snapshot identity, so
     * the construction thread does not matter.
     */
    private val kiteFlow = MutableStateFlow<KitePlayer?>(null)

    /** Set by the video composable while the visualizer state exists, cleared when it goes. */
    private val visualizerFlow = MutableStateFlow<VisualizerControls?>(null)
    override val visualizer: StateFlow<VisualizerControls?> get() = visualizerFlow

    /**
     * Whether the picture shows. "Video off" and the visualizer switch hide it without changing
     * the engine's track (see [videoPickOf]), and a new file shows it again, as a new file used to
     * come with its video track selected.
     */
    private val pictureShown = MutableStateFlow(true)

    /**
     * True while KitePlayer's video decoding is parked (see [shouldParkVideo]). Read and written on
     * the main thread only, where the parking effect in [VideoPlayer] also runs.
     */
    private var videoParked = false

    private var kite: KitePlayer?
        get() = kiteFlow.value
        set(value) {
            kiteFlow.value = value
        }

    /**
     * Completed only after the active presentation has attached video output to [kite]. Media from
     * the room can arrive before the first composition. Suspending the load here keeps it, and
     * makes sure the renderer exists before KitePlayer chooses its decoder path.
     */
    private val presentedPlayer = CompletableDeferred<KitePlayer>()

    /**
     * The resolution behind the media currently loaded, kept alive exactly as long as the engine
     * may read from it. It is released when the next media replaces it or the player is torn
     * down. On Android that release closes a file descriptor; on iOS and desktop it does nothing.
     */
    private var mediaPath: KiteMediaPath? = null

    /**
     * The job that mirrors the engine's state flow (see [watchEngineState]). KitePlayer publishes
     * a duration once the container is parsed, so nothing is polled for it.
     */
    private var durationWatcher: Job? = null

    /** The engine-statistics log, active while KITE_DEBUG_STATS is on (see [watchEngineStats]). */
    private var statsWatcher: Job? = null

    /**
     * KitePlayer publishes the position through its own progress flow, but Syncplay's shared
     * tracker reads [currentPositionMs] on a timer, and one read costs one atomic load. The same
     * interval as mpv keeps the room's position reports at the resolution the protocol expects.
     */
    override val trackerJobInterval: Duration = 250.milliseconds

    override val supportsVideoTrackSelection = true
    override val supportsAudioVisualization = true

    /** KitePlayer's state snapshot carries the chapters, so the UI may offer chapter jumps. */
    override val supportsChapters: Boolean = true

    /** A pitch-preserving tempo stage from 0.25x to 4x. */
    override val supportsSpeedAdjustment: Boolean = true

    /** Android hosts PiP (picture-in-picture) for the whole screen; iOS uses [pictureInPicture]. */
    override val supportsPictureInPicture: Boolean
        get() = KitePlayer.supportsPictureInPicture

    /** The small window on iOS, which needs a video layer of its own. Null on the other platforms. */
    private val pictureInPicture: KitePictureInPicture? by lazy {
        kitePictureInPicture { active -> viewmodel.uiState.pictureInPictureChanged(active) }
    }

    /** When the room last moved this player, so its own jumps are never announced again. */
    @Volatile
    private var ownSeekAtMs = 0L

    /** Where the room last moved this player. */
    @Volatile
    private var ownSeekTargetMs = 0L

    /** Opens the small window where the engine hosts it itself (iOS). */
    fun enterPictureInPicture() {
        if (viewmodel.media != null) pictureInPicture?.start()
    }

    fun exitPictureInPicture() {
        pictureInPicture?.stop()
    }

    /** Fit, Fill and Stretch, cycled in [switchAspectRatio]; every renderer follows the mode. */
    override val canChangeAspectRatio: Boolean = true

    @UiThread
    override fun initialize() {
        if (isInitialized) return
        // The engine-level settings are read once, at creation. The runtime ones (delays, subtitle
        // scale) are also set here, so a new room starts where the sliders are.
        val config = PlayerConfig(
            hardwareDecode = if (KITE_HARDWARE_ACCELERATION.value()) HwdecPolicy.Auto else HwdecPolicy.Off,
            subtitles = SubtitleConfig(
                autoSelect = KITE_SUBTITLE_AUTOSELECT.value(),
                // The shared subtitle-size setting, on the 16-to-1.0 scale of changeSubtitleSize.
                fontScale = (SUBTITLE_SIZE.value() / 16f).coerceAtLeast(0.05f),
                delay = KITE_SUBTITLE_DELAY_MS.value().milliseconds,
            ),
        )
        // Throws PlaybackException when this build has no default stack. KiteEngine.isAvailable
        // hides the engine in that case, so this never runs there.
        val player = KitePlayer(config)
        player.setAudioDelay(KITE_AUDIO_DELAY_MS.value().milliseconds)
        player.setPreservePitch(KITE_PRESERVE_PITCH.value())
        player.setSubtitlePosition(subtitlePositionFromPref(KITE_SUBTITLE_POS.value()))
        player.setVideoAdjustments(adjustmentsFromPrefs())
        kite = player
        isInitialized = true
        loggy("KitePlayer: engine created")
        startTrackingProgress()
        watchEngineState()
        if (KITE_DEBUG_STATS.value()) watchEngineStats()
    }

    /**
     * Logs engine statistics while the KITE_DEBUG_STATS setting is on. KitePlayer publishes stats
     * once a second, and each line shows which layer stalls when playback misbehaves:
     *  - decodedVideoFrames stops: the decoder stalls.
     *  - submittedFrames stops: the schedule or the renderer refuses frames.
     *  - Both advance while the screen is static: nothing draws the frames (the Compose or UIKit
     *    drawing side).
     *
     * To diagnose a video slowdown after a return from the background, turn the setting on
     * before reproducing it on a device.
     */
    private fun watchEngineStats() {
        val player = kite ?: return
        statsWatcher?.cancel()
        statsWatcher = playerScopeMain.launch {
            var lastDecoded = -1L
            var lastSubmitted = -1L
            player.stats.collect { s ->
                if (s.decodedVideoFrames == lastDecoded && s.submittedFrames == lastSubmitted) return@collect
                lastDecoded = s.decodedVideoFrames
                lastSubmitted = s.submittedFrames
                loggy(
                    "KiteStats: status=${player.state.value.status}" +
                        " pos=${player.position().inWholeMilliseconds}" +
                        " decoded=${s.decodedVideoFrames} submitted=${s.submittedFrames}" +
                        " headless=${s.headlessFrames} droppedLate=${s.droppedFramesLate}" +
                        " repeated=${s.repeatedFrames} underruns=${s.audioUnderruns}" +
                        // These three show which layer falls behind when playback is slow. A
                        // decoder that cannot keep up shows a low fps with a full video queue. A
                        // reader that cannot keep up shows both queues near empty and a rising
                        // rebuffer count. Without them, both cases look the same.
                        " fps=${s.videoDecodeFps.toInt()} videoQms=${s.videoQueueDepth.inWholeMilliseconds}" +
                        " audioQms=${s.audioQueueDepth.inWholeMilliseconds} rebuffers=${s.rebuffers}" +
                        " drift=${s.avDrift} hwdec=${s.hardwareDecode} master=${s.masterClock}",
                )
            }
        }
    }

    /**
     * KitePlayer knows a file's real duration as soon as its container is parsed, and publishes it
     * on the snapshot flow. So the file is announced to the room from that event, not from
     * [parseMedia]. Without this flag, the iOS path announces the file a second time with no
     * duration.
     */
    override val announcesFileLoadViaEvent: Boolean = true

    private class Opened(val item: MediaItem, val file: MediaFile?)

    /** The item last given to the engine, and the room's file that it stands for. */
    @Volatile
    private var opened: Opened? = null

    /**
     * Mirrors the engine's state onto the room: the play/pause state that every engine reports
     * through [app.player.PlayerManager.isNowPlaying], the duration from the container, the file
     * announcement that re-anchors sync, and the end of playback that advances the shared
     * playlist (the file list that everyone in the room follows). All of it comes from the
     * snapshot flow, not from polling, so [trackerJobInterval] only carries the position.
     */
    private fun watchEngineState() {
        val player = kite ?: return
        durationWatcher?.cancel()
        durationWatcher = playerScopeMain.launch {
            var wasEnded = false
            var reportedError: PlaybackError? = null
            var lastGeneration = player.state.value.generation
            var lastMedia = player.state.value.media
            var lastPlaying = mirrorOf(player.state.value.status).playing
            player.state.collect { snapshot ->
                // The room switches files a moment before the engine lets go of the old one. A
                // report about the old file in that gap must not count for the new one (#261).
                val reported = snapshot.media
                val file = opened?.takeIf { reported != null && it.item === reported }?.file
                if (reported != null && file !== viewmodel.media) {
                    lastGeneration = snapshot.generation
                    lastMedia = reported
                    mirrorOf(snapshot.status).playing?.let { lastPlaying = it }
                    wasEnded = snapshot.status == PlaybackStatus.Ended
                    return@collect
                }
                // A jump in the same file that the room did not ask for comes from the iOS
                // picture-in-picture window's skip keys. The window moves only this player, so
                // the room hears about it here, as it does for a chapter jump.
                if (snapshot.generation != lastGeneration && snapshot.media != null && snapshot.media === lastMedia) {
                    val toMs = player.position().inWholeMilliseconds
                    val fromMs = playerManager.timeCurrentMillis.value
                    if (announcesOwnJump(pictureInPicture?.drawing?.value == true, fromMs, toMs, generateTimestampMillis() - ownSeekAtMs, ownSeekTargetMs)) {
                        viewmodel.dispatcher.announceSeek(toMs, fromMs)
                    }
                }
                lastGeneration = snapshot.generation
                lastMedia = snapshot.media
                // The play button and the protocol's divergence broadcast both collect
                // isNowPlaying, so mirror the engine's status as every other engine mirrors its
                // events. See mirrorOf for what each status means for the room.
                val mirror = mirrorOf(snapshot.status)
                playerManager.isBuffering.value = mirror.buffering
                // Marked before the stop shows, so the room is not told about it.
                if (mirror.ownStop) viewmodel.protocol.noteExpectedPlaybackState(paused = true)
                val playing = mirror.playing
                if (playing != null) {
                    val changed = playing != lastPlaying
                    lastPlaying = playing
                    // The iOS window's play and pause keys drive KitePlayer itself. Such a change goes
                    // through the room like a press on screen, so a play passes the readiness check.
                    val key = changed && isWindowKey(
                        playing = playing,
                        status = snapshot.status,
                        windowShows = pictureInPicture?.drawing?.value == true,
                        held = viewmodel.uiState.isHeld,
                        roomPlays = viewmodel.protocol.expectedPlaying,
                    )
                    val refused = key && !windowKeyPressed(playing)
                    if (!refused) playerManager.isNowPlaying.value = playing
                }
                if (snapshot.status == PlaybackStatus.Failed) {
                    val error = snapshot.error
                    if (error != null && error !== reportedError) {
                        reportedError = error
                        val reason = error.message
                        viewmodel.dispatchOSD(OSDCategory.WARNING) { Localization.strings.roomPlaybackError(reason) }
                        viewmodel.dispatcher.broadcastMessage(isChat = false, isError = true) {
                            Localization.strings.roomPlaybackError(reason)
                        }
                        onEngineLoadFailed()
                    }
                }
                val durationMs = snapshot.duration?.inWholeMilliseconds ?: 0L
                if (durationMs > 0) playerManager.timeFullMillis.value = durationMs

                // The first opened snapshot of a file announces it, with whatever duration is
                // known (a live stream has none). A later HLS or DASH refinement only updates the
                // room, and never raises the offer to continue again.
                val isOpen = snapshot.status != PlaybackStatus.Idle && snapshot.status != PlaybackStatus.Opening
                if (file != null && isOpen && snapshot.status != PlaybackStatus.Failed) {
                    onEngineFileReady(durationMs, file)
                }

                val ended = snapshot.status == PlaybackStatus.Ended
                if (ended && !wasEnded) onPlaybackEnded()
                wasEnded = ended
            }
        }
    }

    override suspend fun destroy() {
        // The destroy contract that every engine follows (checked by checkDestroyContract): stop
        // every job that captures RoomViewmodel before the player goes away, then finish the
        // native teardown even if the caller is cancelled.
        isInitialized = false
        playerSupervisorJob.cancel()
        presentedPlayer.cancel()
        withContext(Dispatchers.Main.immediate + NonCancellable) { pictureInPicture?.close() }
        durationWatcher?.cancel()
        durationWatcher = null
        statsWatcher?.cancel()
        statsWatcher = null

        // The cancellation above is still needed when teardown races a load that waits for the
        // first video output. Only the resource teardown can be skipped in the empty state.
        if (kite == null && mediaPath == null) return

        val player = kite
        kite = null
        val path = mediaPath
        mediaPath = null

        withContext(NonCancellable) {
            try {
                player?.closeAndAwait()
            } finally {
                path?.release()
            }
        }
    }

    override fun onClosing() {
        // An early load can be suspended, waiting for the first video output, while the base
        // teardown waits for the media transaction mutex. Wake the load before that wait.
        presentedPlayer.cancel()
        playerSupervisorJob.cancel()
    }

    override suspend fun configurableSettings() = SettingCategory(
        key = "engine-kite",
        title = { it.uisettingCategKite },
        icon = Icons.Filled.SettingsInputComponent,
    ) {
        // Creation-time settings: their summaries say so, and they apply at the next load.
        +KITE_HARDWARE_ACCELERATION
        +KITE_SUBTITLE_AUTOSELECT
        // Runtime: a change recomposes VideoPlayer, which swaps the presentation over the running
        // player (a KitePlayerVideo path change; the engine keeps position and play state).
        +KITE_COMPOSE_RENDERER
        // Runtime settings: the callbacks reach the live engine at once. Subtitle size is the
        // shared player setting (SUBTITLE_SIZE); a second slider here would fight it on every
        // file load.
        +KITE_SUBTITLE_DELAY_MS.withControl(PrefExtraConfig.Slider(maxValue = 10_000, minValue = -10_000) { ms ->
                toPlayer { setSubtitleDelay(ms.milliseconds) }
            })
        +KITE_AUDIO_DELAY_MS.withControl(PrefExtraConfig.Slider(maxValue = 1_000, minValue = -1_000) { ms ->
                toPlayer { setAudioDelay(ms.milliseconds) }
            })
        +KITE_PRESERVE_PITCH.withControl(PrefExtraConfig.BooleanCallback { preserve ->
                // At 1.0x both pitch modes are the same bypass. At other speeds the engine
                // switches through an internal precise seek, and on an unseekable source it
                // refuses with UnsupportedOperationException.
                try {
                    toPlayer { setPreservePitch(preserve) }
                } catch (refused: UnsupportedOperationException) {
                    loggy("KitePlayer: pitch-law change refused: ${refused.message}")
                }
            })
        +KITE_SUBTITLE_POS.withControl(PrefExtraConfig.Slider(maxValue = 100, minValue = 10) { percent ->
                toPlayer { setSubtitlePosition(subtitlePositionFromPref(percent)) }
            })
        +KITE_EQ_BRIGHTNESS.withControl(PrefExtraConfig.Slider(maxValue = 100, minValue = -100) { _ ->
                toPlayer { setVideoAdjustments(adjustmentsFromPrefs()) }
            })
        +KITE_EQ_CONTRAST.withControl(PrefExtraConfig.Slider(maxValue = 200, minValue = 0) { _ ->
                toPlayer { setVideoAdjustments(adjustmentsFromPrefs()) }
            })
        +KITE_EQ_SATURATION.withControl(PrefExtraConfig.Slider(maxValue = 200, minValue = 0) { _ ->
                toPlayer { setVideoAdjustments(adjustmentsFromPrefs()) }
            })
        +KITE_EQ_HUE.withControl(PrefExtraConfig.Slider(maxValue = 180, minValue = -180) { _ ->
                toPlayer { setVideoAdjustments(adjustmentsFromPrefs()) }
            })
        +KITE_DEBUG_STATS.withControl(PrefExtraConfig.BooleanCallback { enabled ->
                if (enabled) watchEngineStats() else {
                    statsWatcher?.cancel()
                    statsWatcher = null
                }
            })
    }

    /**
     * Builds the engine's VideoAdjustments from the four equalizer sliders, which use percent-like
     * ints. The value is rebuilt whole on every slider move, because the engine computes the
     * colour matrix once per setting call, so partial updates would save nothing.
     */
    private fun adjustmentsFromPrefs() = VideoAdjustments(
        brightness = (KITE_EQ_BRIGHTNESS.value() / 100f).coerceIn(-1f, 1f),
        contrast = (KITE_EQ_CONTRAST.value() / 100f).coerceIn(0f, 2f),
        saturation = (KITE_EQ_SATURATION.value() / 100f).coerceIn(0f, 2f),
        hueDegrees = KITE_EQ_HUE.value().toFloat().coerceIn(-180f, 180f),
    )

    /** The slider gives a percent from the top of the allowed band; the engine takes a fraction. */
    private fun subtitlePositionFromPref(percent: Int) = (percent / 100f).coerceIn(0.1f, 1f)

    override suspend fun hasMedia(): Boolean =
        isInitialized && kite?.state?.value?.media != null

    override suspend fun isPlaying(): Boolean =
        kite?.state?.value?.status?.isActive == true

    override suspend fun analyzeTracks(mediafile: MediaFile) {
        if (!isInitialized) return
        val tracks = kite?.state?.value?.tracks ?: return
        mediafile.tracks.clear()

        tracks.video.firstOrNull { it.id == tracks.selectedVideo }?.videoSize
            ?.takeIf { it.width > 0 && it.height > 0 }
            ?.let { playerManager.videoAspect.value = it.width.toFloat() / it.height }
        tracks.video.filterNot { it.isCoverArt }.forEachIndexed { position, info ->
            mediafile.tracks.add(KiteTrack(
                name = info.title ?: info.codec,
                type = TrackType.VIDEO,
                index = position,
                // A hidden picture reads as "Video off", although the engine keeps the track.
                selected = info.id == tracks.selectedVideo && pictureShown.value,
                trackId = info.id,
                codec = info.codec,
                videoDescription = info.videoSize?.let { "${it.width} × ${it.height}" },
            ))
        }
        tracks.audio.forEachIndexed { position, info ->
            mediafile.tracks.add(
                KiteTrack(
                    name = info.title?.takeIf { it.isNotBlank() } ?: info.language ?: info.codec,
                    type = TrackType.AUDIO,
                    index = position,
                    selected = info.id == tracks.selectedAudio,
                    trackId = info.id,
                    language = info.language,
                    trait = info.traitOrNull(),
                    channelCount = info.channels,
                    codec = info.codec,
                ),
            )
        }
        tracks.subtitles.forEachIndexed { position, info ->
            mediafile.tracks.add(
                KiteTrack(
                    name = info.title?.takeIf { it.isNotBlank() } ?: info.language ?: info.codec,
                    type = TrackType.SUBTITLE,
                    index = position,
                    selected = info.id == tracks.selectedSubtitle,
                    trackId = info.id,
                    language = info.language,
                    trait = info.traitOrNull(),
                    channelCount = info.channels,
                    codec = info.codec,
                ),
            )
        }
    }

    /** KitePlayer sets both flags on the track itself, so nothing is read from the label. */
    private fun TrackInfo.traitOrNull(): TrackTrait? = when {
        isAccessibility -> TrackTrait.ACCESSIBILITY
        isForced -> TrackTrait.FORCED
        else -> null
    }

    override suspend fun selectTrack(track: Track?, type: TrackType) {
        if (!isInitialized) return
        val kind = when (type) {
            TrackType.VIDEO -> TrackKind.Video
            TrackType.AUDIO -> TrackKind.Audio
            TrackType.SUBTITLE -> TrackKind.Subtitle
        }
        // The language pass in analyzeTracks skips a type that has a recorded pick. Without this
        // record it selects the preferred-language track again right after every pick, "off"
        // included.
        playerManager.currentTrackChoices.remember(type, track)
        // A null track means "none", which the engine expresses as a null id. A track that is not
        // a KiteTrack cannot be resolved to a stream, so it is treated the same way instead of
        // being guessed at.
        val requested = (track as? KiteTrack)?.trackId
        if (kind == TrackKind.Video) {
            val player = kite ?: return
            // On the main thread, like the parking effect in VideoPlayer, so the two never interleave.
            val pick = withContext(Dispatchers.Main.immediate) {
                videoPickOf(requested, player.state.value.tracks.selectedVideo).also { pick ->
                    if (pick == VideoPick.Hide) pictureShown.value = false else showPicture(player)
                }
            }
            loggy("KitePlayer: video pick $pick (${track?.name ?: "none"})")
            if (pick != VideoPick.Switch) return
        }
        try {
            val change = kite?.selectTrack(kind, requested)
            loggy("KitePlayer: selectTrack($kind, ${track?.name ?: "none"}) -> $change")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (refused: Exception) {
            // The engine refuses with a typed exception (an unseekable source, a backend without
            // a subtitle decoder, an id the media does not have). A silent failure reads as
            // "nothing happens", so a warning shows. The engine's own reason goes to the log.
            loggy("KitePlayer: selectTrack($kind) refused: ${refused.message}")
            viewmodel.dispatchWarning { Localization.strings.roomTrackChangeRefused }
        }
    }

    /**
     * Parks video decoding while the room is away, at once and without the parking delay, because
     * nothing draws the picture then. On return the picture comes back only if it was showing.
     */
    override suspend fun applyVideoSuspended(suspended: Boolean) {
        withContext(Dispatchers.Main.immediate) {
            val player = kite ?: return@withContext
            if (!suspended) {
                if (pictureShown.value) showPicture(player)
                return@withContext
            }
            if (videoParked) return@withContext
            try {
                player.setVideoEnabled(false)
                videoParked = true
            } catch (_: IllegalStateException) {
                // A closed player refuses every command, and it decodes nothing anyway.
            }
        }
    }

    /** Shows the picture, and wakes video decoding first when it was parked. Main thread only. */
    private fun showPicture(player: KitePlayer) {
        pictureShown.value = true
        if (!videoParked) return
        videoParked = false
        try {
            player.setVideoEnabled(true)
            // Playing, KitePlayer seeks to where it is, so the picture returns on the right frame.
            // Paused, it only waits for the next keyframe, and the frame from before the park stays.
            val state = player.state.value
            if (!state.status.isActive && state.seekable) player.requestSeek(player.position(), SeekMode.Precise)
        } catch (_: IllegalStateException) {
            // A closed player refuses every command, and it has no picture left to show.
        }
    }

    override suspend fun analyzeChapters(mediafile: MediaFile) {
        if (!isInitialized) return
        val chapters = kite?.state?.value?.chapters ?: return
        mediafile.chapters.clear()
        chapters.forEachIndexed { index, chapter ->
            mediafile.chapters.add(
                Chapter(
                    index = index,
                    name = chapter.title ?: "Chapter ${index + 1}",
                    timeOffsetMillis = chapter.start.inWholeMilliseconds,
                ),
            )
        }
    }

    override suspend fun jumpToChapter(chapter: Chapter) {
        // The base class broadcasts the seek to the room; this override makes the local jump.
        super.jumpToChapter(chapter)
        seekTo(chapter.timeOffsetMillis)
    }

    /**
     * Re-selects whatever the user last chose, after a reload replaced the track list.
     *
     * KitePlayer keeps its selection across a seek and loses it only when new media is opened, and
     * a new file has no previous choice to restore. So this is a no-op on purpose, not a missing
     * implementation.
     */
    override suspend fun reapplyTrackChoices() = Unit

    /**
     * Loads a subtitle file into the running engine: the track appears in the list, is selected at
     * once, and its cues use the same timing path as container subtitles. The engine's text path
     * reads SubRip and WebVTT.
     *
     * The resolver makes Android's content URIs openable, as for video. The resolution is released
     * as soon as the call returns, because the engine reads the file once, when it adds the track.
     */
    override suspend fun loadExternalSubImpl(uri: PlatformFile, extension: String) {
        val player = kite ?: return
        val resolved = mediaResolver.resolve(uri)
            ?: error("KitePlayer cannot open the subtitle file $uri")
        try {
            // The video path passes the engine an fd through its demuxer open options. The
            // subtitle reader is a plain file read with no options, and the kernel refuses to
            // reopen a SAF descriptor by its /proc path (the Android resolver explains why). So an
            // fd resolution is copied once into the app cache, and the engine reads the copy. iOS
            // and desktop resolutions are real paths and skip this step.
            val readablePath = if (resolved.openOptions.containsKey("fd")) {
                val dir = getCacheDirectoryPath("subtitles") ?: error("no cache directory for subtitles")
                val name = (getFileName(uri) ?: "subtitle.$extension").substringAfterLast('/')
                val copy = "$dir/$name"
                withContext(Dispatchers.IO) { writeFileBytes(copy, uri.readBytes()) }
                copy
            } else resolved.uri
            withContext(Dispatchers.IO) {
                val id = player.addExternalSubtitle(SubtitleSource(uri = readablePath))
                loggy("KitePlayer: external subtitle added as $id")
            }
            loggy("KitePlayer: tracks=${player.state.value.tracks}")
            loggy("KitePlayer: warnings=${player.warningHistory().joinToString { it.warning.toString() }}")
        } finally {
            resolved.release()
        }
    }

    override suspend fun injectVideoFileImpl(location: MediaFileLocation.Local) {
        val player = awaitPresentedPlayer()
        val resolved = mediaResolver.resolve(location.file)
        if (resolved == null) {
            loggy("KitePlayer: no openable path for ${location.commonUri}")
            error("KitePlayer cannot open ${location.commonUri}")
        }
        openAndKeep(player, resolved)
    }

    override suspend fun injectVideoURLImpl(location: MediaFileLocation.Remote) {
        val player = awaitPresentedPlayer()
        openAndKeep(player, kiteEngine.streamPath(location.url, location.pageUrl) ?: kiteMediaPathOf(location.url))
    }

    /**
     * Waits until the player exists and its video output is attached, instead of dropping an early
     * load. The wait has a time limit: a renderer that never attaches must fail the load, not hold
     * the media transaction mutex forever.
     */
    private suspend fun awaitPresentedPlayer(): KitePlayer =
        withTimeoutOrNull(RENDERER_ATTACH_TIMEOUT_MS) { presentedPlayer.await() }
            ?: error("KitePlayer video output did not attach in time")

    /**
     * Opens [path] and only then releases the previous one. The order matters on Android: the old
     * resolution may own a file descriptor that the engine still reads while the new open probes
     * its container. Closing it first would break a running demuxer.
     */
    private suspend fun openAndKeep(player: KitePlayer, path: KiteMediaPath) {
        val previous = mediaPath
        mediaPath = path
        loggy("KitePlayer: opening ${path.uri} options=${path.openOptions}")
        try {
            // The stop below drops the engine to Idle, which mirrors as "not playing". This client
            // caused it, so it is not news for the room: note it before the engine can report it,
            // or every file switch broadcasts a pause to the whole room. The room's real state
            // comes back with the first sync after the new file announces itself.
            viewmodel.protocol.noteExpectedPlaybackState(paused = true)
            // A new file shows its picture. The main thread keeps this apart from the parking effect.
            withContext(Dispatchers.Main.immediate) {
                pictureShown.value = true
                videoParked = false
            }
            withContext(Dispatchers.IO) {
                // KitePlayer's open() is strict: it is legal only from Idle, Ended and Failed, and
                // a second file loaded while the first is Paused throws. stop() is legal from every
                // state (a no-op when there is nothing to stop). So calling stop() first, always,
                // is how the caller says "replace whatever is playing".
                player.stop()
                // No file opens parked. After the stop no session is open, so this costs no seek.
                player.setVideoEnabled(true)
                val item = MediaItem(uri = path.uri, openOptions = path.openOptions, io = path.io)
                opened = Opened(item, viewmodel.media)
                player.open(item)
            }
            loggy("KitePlayer: opened, status=${player.state.value.status} duration=${player.state.value.duration}")
        } catch (e: Exception) {
            // PlayerImpl.inject catches this and shows the load-failure OSD. This log line says
            // which uri failed and why, which the OSD cannot.
            loggy("KitePlayer: open failed for ${path.uri}: ${e.stackTraceToString()}")
            throw e
        } finally {
            previous?.release()
        }
    }

    /** Sends [command] to the player, if there is one. A closed player refuses it, see [playerCommand]. */
    private inline fun toPlayer(command: KitePlayer.() -> Unit) {
        val player = kite ?: return
        playerCommand { player.command() }
    }

    override suspend fun pause() {
        toPlayer { pause() }
    }

    /**
     * The window's play or pause key moved KitePlayer to [playing]. The room hears it as a press
     * on screen, which also ends a hold of lost headphones. True when the room took it. A press
     * that the room refuses (readiness, or a phone that stays held) is undone here.
     */
    private fun windowKeyPressed(playing: Boolean): Boolean {
        viewmodel.dispatcher.controlPlayback(if (playing) Playback.PLAY else Playback.PAUSE, tellServer = true)
        val taken = !viewmodel.uiState.isHeld && viewmodel.protocol.expectedPlaying == playing
        if (!taken) toPlayer { if (playing) pause() else play() }
        return taken
    }

    override suspend fun play() {
        toPlayer { play() }
    }

    override suspend fun setSpeed(speed: Double) {
        // A pitch-preserving tempo stage. The engine refuses a live change on an unseekable
        // source, because there is no epoch boundary to switch at. The room's 0.95x slowdown
        // then does not happen, which is the correct outcome for a live stream.
        try {
            toPlayer { setSpeed(speed.coerceIn(KitePlayer.SPEED_MIN, KitePlayer.SPEED_MAX)) }
        } catch (refused: UnsupportedOperationException) {
            loggy("KitePlayer: speed change refused: ${refused.message}")
        }
    }

    override suspend fun isSeekable(): Boolean = kite?.state?.value?.seekable == true

    @UiThread
    override fun seekTo(toPositionMs: Long) {
        if (!isInitialized) return
        super.seekTo(toPositionMs)
        ownSeekTargetMs = toPositionMs.coerceAtLeast(0L)
        ownSeekAtMs = generateTimestampMillis()
        // requestSeek is KitePlayer's non-suspending seek: it hands the request to the engine's seek
        // machine and returns, which fits this UiThread member. Precise lands on the exact frame
        // in one step. Do not use the two-phase KeyframeThenRefine: the engine seeks almost at
        // once, so the keyframe and the exact frame arrive a moment apart and the picture flashes
        // twice for every seek. With either mode, KitePlayer's position() reports the target
        // until the seek lands. requestSeek throws on a negative position.
        toPlayer { requestSeek(toPositionMs.coerceAtLeast(0L).milliseconds, SeekMode.Precise) }
    }

    @UiThread
    override fun currentPositionMs(): Long = kite?.position()?.inWholeMilliseconds ?: 0L

    /** The playhead plus what KitePlayer has read ahead of it, or null before it has read anything. */
    override fun bufferedPositionMs(): Long? {
        val progress = kite?.progress?.value ?: return null
        if (!progress.bufferedAhead.isPositive()) return null
        return (progress.position + progress.bufferedAhead).inWholeMilliseconds
    }

    override suspend fun switchAspectRatio(): String {
        val player = kite ?: return ""
        val next = when (player.state.value.videoScale) {
            VideoScale.Fit -> VideoScale.Fill
            VideoScale.Fill -> VideoScale.Stretch
            VideoScale.Stretch -> VideoScale.Fit
        }
        playerCommand { player.setVideoScale(next) }
        return when (next) {
            VideoScale.Fit -> Localization.strings.roomAspectFit
            VideoScale.Fill -> Localization.strings.roomAspectFill
            VideoScale.Stretch -> Localization.strings.roomAspectStretch
        }
    }

    /**
     * The shared subtitle-size control uses the app's own units, with 16 as the default; the
     * engine takes a multiplier over the authored size. Mapping 16 to 1.0 keeps the one slider
     * meaning the same thing on every engine.
     */
    override suspend fun changeSubtitleSize(newSize: Int) {
        toPlayer { setSubtitleScale((newSize / 16f).coerceAtLeast(0.05f)) }
    }

    @Composable
    override fun VideoPlayer(modifier: Modifier, onPlayerReady: () -> Unit) {
        // Construct from the composition that owns the output. KitePlayerVideo reports when its
        // renderer is attached, so an early media load waits for the same condition on the
        // native-view path and the pure-Compose path. A change of the setting swaps the
        // presentation over the running player: the engine rebuilds a coupled decoder at the
        // same position by itself.
        LaunchedEffect(Unit) {
            initialize()
        }
        val composedKite by kiteFlow.collectAsState()
        val composeRenderer by KITE_COMPOSE_RENDERER.watchPref()
        // The frosted-glass panels cannot sample the native view, which is why the other engines
        // swap their view type with the same switch. Here glass can read only the Compose path,
        // so glass being on picks that path, and otherwise the preference decides. Desktop
        // overrides both: its native view takes every click meant for the HUD.
        val path = if (kiteEngine.forcesComposeCanvas || composeRenderer || glassEnabled()) {
            KiteRenderPath.ComposeCanvas
        } else {
            KiteRenderPath.NativeView
        }
        val audioVizEnabled by AUDIO_VISUALIZATION.watchPref()
        val pip = pictureInPicture
        val pipDrawing by (pip?.drawing ?: noPictureInPicture).collectAsState()
        Box(modifier) {
            val drawing = composedKite
            if (pip != null && pipDrawing && drawing != null) {
                // The small window takes its picture from a layer of its own, for as long as it shows.
                pip.Surface(drawing, Modifier.fillMaxSize())
            } else {
                // Keep output attached across music/video changes and while the visualizer is disabled.
                KitePlayerVideo(
                    player = composedKite,
                    modifier = Modifier.fillMaxSize(),
                    path = path,
                    onRendererAttached = { presented ->
                        if (presented === kiteFlow.value && presentedPlayer.complete(presented)) {
                            onPlayerReady()
                        }
                    },
                )
            }
            composedKite?.let { player ->
                val videoDisabled by remember(player) {
                    combine(player.state, pictureShown) { snapshot, shown ->
                        snapshot.tracks.video.isNotEmpty() && (snapshot.tracks.selectedVideo == null || !shown)
                    }.distinctUntilChanged()
                }.collectAsState(initial = false)
                // A retained renderer frame must not stay visible once the picture is hidden or the
                // video track is disabled.
                if (videoDisabled) Box(Modifier.fillMaxSize().background(Color.Black))
                val showVisualization by remember(player) {
                    combine(player.state, pictureShown) { snapshot, shown ->
                        shouldShowAudioVisualization(
                            enabled = true,
                            audioSelected = snapshot.tracks.selectedAudio != null,
                            videoSelected = shown && snapshot.tracks.video.any { !it.isCoverArt && it.id == snapshot.tracks.selectedVideo },
                        )
                    }.distinctUntilChanged()
                }.collectAsState(initial = false)
                val hasVideo by remember(player) {
                    player.state.map { snapshot -> snapshot.tracks.video.any { !it.isCoverArt } }.distinctUntilChanged()
                }.collectAsState(initial = false)
                val shown by pictureShown.collectAsState()
                val visualizerDrawing = audioVizEnabled && showVisualization
                LaunchedEffect(player, hasVideo, shown, visualizerDrawing) {
                    if (!shouldParkVideo(hasVideo, shown, visualizerDrawing)) return@LaunchedEffect
                    // The visualizer switch hides the picture before its setting is stored, and a
                    // quick switch back should not pay for a wake. The wait covers both.
                    delay(VIDEO_PARK_DELAY)
                    if (pictureShown.value || videoParked) return@LaunchedEffect
                    try {
                        player.setVideoEnabled(false)
                        videoParked = true
                    } catch (_: IllegalStateException) {
                        // A closed player refuses every command, and it decodes nothing anyway.
                    }
                }
                if (audioVizEnabled) {
                    // Listen before media opens, so short clips keep their first audio buffers.
                    // Turning the preference off detaches the audio tap as well as removing the
                    // drawing. The default scan policy reads plain file paths only. Nearly
                    // everything here is a URI (a picked file, a link, a YouTube stream), so the
                    // scan is opened to any source, and its maps stay in the cache directory.
                    val viz = rememberAudioVizState(player, songScan = SONG_SCAN, songMapStore = songMapStore)
                    val scope = rememberCoroutineScope()
                    LaunchedEffect(viz) {
                        // Zero waits for a musical boundary however long that takes, and a lot of
                        // music has none for minutes. KitePlayer's sample uses the same number.
                        viz.director.maximumHoldSeconds = DIRECTOR_MAX_HOLD_SECONDS
                        // Every display frame on a 120 Hz phone costs battery for no visible gain.
                        viz.framesPerSecond = VISUALIZER_FRAMES_PER_SECOND
                        viz.directed = KITE_AUDIO_VIZ_DIRECTOR.value()
                    }
                    // Reduce motion, the app's or the platform's, takes the visualizer's flashes away.
                    val calm = rememberVisualizerCalm()
                    LaunchedEffect(viz, calm) { viz.reducedMotion = calm }
                    DisposableEffect(viz) {
                        val controls = KiteVisualizerControls(viz, scope)
                        visualizerFlow.value = controls
                        onDispose { visualizerFlow.compareAndSet(controls, null) }
                    }
                    if (showVisualization) {
                        AfterVisualizerNotice { KiteAudioViz(viz, Modifier.fillMaxSize()) }
                    }
                }
            }
        }
    }

    /**
     * KitePlayer's gain stops at 1.0: a higher value is refused, not clipped. So this engine keeps
     * the default [gainMax] and adds no gain step to the volume ladder.
     */
    override fun getEngineVolume(): Int =
        ((kite?.state?.value?.volume ?: 1f) * 100).toInt().coerceIn(0, 100)

    override fun setEngineVolume(percent: Int) {
        toPlayer { setVolume(percent.coerceIn(0, 100) / 100f) }
    }

    private companion object {
        /** The window state of a platform with no small window of its own. */
        val noPictureInPicture = MutableStateFlow(false)

        /** How long a load waits for the renderer before it fails, instead of holding the mutex. */
        const val RENDERER_ATTACH_TIMEOUT_MS = 15_000L

        /** Max seconds the director holds one drawing with no boundary before a beat changes it. */
        const val DIRECTOR_MAX_HOLD_SECONDS = 30f

        /** The visualizer redraws at most this often, whatever the display's rate. */
        const val VISUALIZER_FRAMES_PER_SECOND = 60

        /** How long a hidden picture waits, with nothing drawn in its place, before decoding parks. */
        val VIDEO_PARK_DELAY = 2.seconds

        /** Every source the player can open may be scanned a second time for its song map. */
        val SONG_SCAN = SongScanPolicy(localFiles = true, network = true, customReaders = true)

        /** Finished song maps, kept between runs; a map is about ten kilobytes. */
        val songMapStore: SongMapStore by lazy {
            LoggedSongMapStore(getCacheDirectoryPath("songmaps")?.let { SongMapStore.inDirectory(it) } ?: SongMapStore.None)
        }
    }
}

/**
 * Logs each use of the kept song maps. A song map is what the visualizer learns from a second,
 * silent read of the whole song: a loudness reference and where the sections and drops are. The
 * visualizer shows nothing while it studies a song, so this log says when a study began and ended.
 */
private class LoggedSongMapStore(private val kept: SongMapStore) : SongMapStore {
    override suspend fun read(key: String): ByteArray? = kept.read(key).also { bytes ->
        loggy(if (bytes != null) "Visualizer: using the kept study of this song" else "Visualizer: studying this song")
    }

    override suspend fun write(key: String, bytes: ByteArray) {
        loggy("Visualizer: song study finished")
        kept.write(key, bytes)
    }

    override suspend fun remove(key: String) {
        loggy("Visualizer: song study dropped, because the live sound did not match it")
        kept.remove(key)
    }
}

/**
 * What one engine status means for the room. [playing] is the play state to mirror, or null to
 * leave it as it is. [ownStop] marks a stop that the engine made by itself, so the room is not
 * told about it: a failure is local, shown to the user and never broadcast as a pause.
 */
internal data class KiteStatusMirror(val playing: Boolean?, val buffering: Boolean, val ownStop: Boolean)

/**
 * Buffering counts as playing: the engine is trying to advance, and KitePlayer never pauses by
 * itself on underrun, so a stall must not look like a pause. Opening is the media's lifecycle,
 * not a playback intent, so the play state stays as it is, as with VLCKit's transitional states.
 */
internal fun mirrorOf(status: PlaybackStatus): KiteStatusMirror = when (status) {
    PlaybackStatus.Playing -> KiteStatusMirror(playing = true, buffering = false, ownStop = false)
    PlaybackStatus.Buffering -> KiteStatusMirror(playing = true, buffering = true, ownStop = false)
    PlaybackStatus.Opening -> KiteStatusMirror(playing = null, buffering = true, ownStop = false)
    PlaybackStatus.Paused, PlaybackStatus.Ended, PlaybackStatus.Idle -> KiteStatusMirror(playing = false, buffering = false, ownStop = false)
    PlaybackStatus.Failed -> KiteStatusMirror(playing = false, buffering = false, ownStop = true)
}

/** The tracks card's view of the visualizer: reads are snapshot state, the director switch persists. */
private class KiteVisualizerControls(private val viz: AudioVizState, private val scope: CoroutineScope) : VisualizerControls {
    /**
     * The whole catalogue, which the director also draws from. Held once: the library builds its
     * catalogue at construction and never changes it.
     */
    private val offered: List<Visualization> = viz.catalogue

    override val drawings: List<String> = offered.map { it.name }

    override val showing: Int get() = offered.indexOf(viz.showing)

    override fun show(index: Int) {
        viz.drawing = offered.getOrNull(index) ?: return
    }
    override var directed: Boolean
        get() = viz.directed
        set(value) {
            viz.directed = value
            scope.launch { KITE_AUDIO_VIZ_DIRECTOR.set(value) }
        }
}

/**
 * Whether a jump of the player that the room did not ask for is announced to the room. That is a
 * jump from [fromMs] to [toMs] while the picture-in-picture window shows, by [MIN_OWN_JUMP_MS] or
 * more. A jump that lands where the room's own seek sent the player ([ownSeekTargetMs]) in the
 * last [OWN_SEEK_WINDOW_MS] is that seek, not a new one. KitePlayer counts other events than
 * seeks as a new generation too, and those leave the playhead where it was.
 */
internal fun announcesOwnJump(pictureInPicture: Boolean, fromMs: Long, toMs: Long, sinceOwnSeekMs: Long, ownSeekTargetMs: Long): Boolean {
    if (!pictureInPicture || abs(toMs - fromMs) < MIN_OWN_JUMP_MS) return false
    return sinceOwnSeekMs > OWN_SEEK_WINDOW_MS || abs(toMs - ownSeekTargetMs) >= MIN_OWN_JUMP_MS
}

/**
 * Whether KitePlayer's move to [playing] came from a key of the iOS picture-in-picture window,
 * which drives KitePlayer directly. The room notes what it expects before it commands the player,
 * so its own commands agree with [roomPlays] and never count. A play also counts on a [held]
 * phone, where it ends the hold, as a press on screen does. KitePlayer is [PlaybackStatus.Paused]
 * only when playback was paused on purpose, so a paused seek is no key.
 */
internal fun isWindowKey(playing: Boolean, status: PlaybackStatus, windowShows: Boolean, held: Boolean, roomPlays: Boolean): Boolean {
    if (!windowShows) return false
    if (status != PlaybackStatus.Playing && status != PlaybackStatus.Buffering && status != PlaybackStatus.Paused) return false
    return if (playing) held || !roomPlays else !held && roomPlays
}

/** The smallest move of the playhead that counts as a jump. The window's skip keys move 10 s or more. */
internal const val MIN_OWN_JUMP_MS = 2_000L

/** How long after the room's own seek a jump to its target still counts as that seek. */
internal const val OWN_SEEK_WINDOW_MS = 1_500L
