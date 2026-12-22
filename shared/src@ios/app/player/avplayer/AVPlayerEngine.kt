package app.player.avplayer

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.interop.UIKitView
import app.i18n.Localization
import app.player.PlayerEngine
import app.player.PlayerImpl
import app.player.models.TrackChoice
import app.player.models.MediaFile
import app.player.models.MediaFileLocation
import platform.AVFoundation.tracks
import platform.AVFoundation.mediaType
import platform.AVFoundation.AVPlayerItemTrack
import platform.AVFoundation.AVMediaTypeVideo
import app.player.PlayerImpl.TrackType
import app.player.models.Track
import app.room.OSDCategory
import app.room.RoomViewmodel
import io.github.vinceglb.filekit.PlatformFile
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import app.utils.loggy
import kotlinx.coroutines.launch
import platform.AVKit.AVPictureInPictureControllerDelegateProtocol
import platform.AVKit.AVPictureInPictureController
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import app.player.Playback
import app.room.HoldReason
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import app.player.configurePlaybackAudioSession
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.DrawableResource
import platform.AVFoundation.AVAsset
import platform.AVFoundation.AVAudioTimePitchAlgorithmTimeDomain
import platform.AVFoundation.audioTimePitchAlgorithm
import platform.AVFoundation.AVLayerVideoGravityResize
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaCharacteristic
import platform.AVFoundation.AVMediaSelectionGroup
import platform.AVFoundation.AVMediaSelectionOption
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.AVMediaTypeText
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerItemStatusUnknown
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVPlayerAudiovisualBackgroundPlaybackPolicyContinuesIfPossible
import platform.AVFoundation.audiovisualBackgroundPlaybackPolicy
import platform.AVFoundation.AVPlayerTimeControlStatusPlaying
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.asset
import platform.AVFoundation.availableMediaCharacteristicsWithMediaSelectionOptions
import platform.AVFoundation.currentItem
import platform.AVFoundation.currentTime
import platform.AVFoundation.mediaSelectionGroupForMediaCharacteristic
import platform.AVFoundation.pause
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.seekableTimeRanges
import platform.AVFoundation.currentMediaSelection
import platform.AVFoundation.selectMediaOption
import platform.AVFoundation.selectedMediaOptionInMediaSelectionGroup
import platform.AVFoundation.setVolume
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.volume
import platform.CoreGraphics.CGRect
import platform.CoreMedia.CMTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSValue
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import platform.CoreMedia.CMTimeRangeGetEnd
import platform.AVFoundation.CMTimeRangeValue
import platform.AVFoundation.loadedTimeRanges
import platform.AVFoundation.duration
import platform.CoreMedia.CMTimeMake
import platform.Foundation.NSError
import platform.darwin.NSObjectProtocol
import platform.Foundation.NSNumber
import platform.Foundation.NSNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionInterruptionTypeEnded
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.Foundation.NSKeyValueObservingOptionNew
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.addObserver
import platform.Foundation.removeObserver
import platform.QuartzCore.CATransaction
import platform.QuartzCore.kCATransactionDisableActions
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.foundation.NSKeyValueObservingProtocol
import syncplaymobile.shared.generated.resources.Res
import syncplaymobile.shared.generated.resources.swift
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How often a load asks AVPlayer whether its item has opened. */
private val OPENING_POLL = 100.milliseconds

/** How long a tap on the window action waits for the controller to be possible. */
private val PIP_READY_TIMEOUT = 2.seconds

/** How long a PiP pause waits for the route note that may explain it. */
private val PIP_ROUTE_WINDOW = 300.milliseconds

/**
 * The AVPlayer engine: Apple's native media player from AVFoundation. An engine is one of the
 * video players the app can drive.
 *
 * AVPlayer is stable, uses little battery and has native Picture-in-Picture. It only plays
 * formats that Apple supports (mainly MP4 and HLS/m3u8), and it cannot load external subtitles.
 * The narrow format support is why it is not the default engine.
 */
object AVPlayerEngine: PlayerEngine {
    override val isAvailable: Boolean = true
    override val isDefault: Boolean = false
    override val isSystem: Boolean = true
    override val name: String = "AVPlayer"
    override val img: DrawableResource = Res.drawable.swift

    override fun createImpl(viewmodel: RoomViewmodel) = AVPlayerImpl(viewmodel)

    class AVPlayerImpl(viewmodel: RoomViewmodel): PlayerImpl(viewmodel, this@AVPlayerEngine) {
        var avPlayer: AVPlayer? = null

        /** The only render surface: a sublayer of the container, and the PiP controller's source. */
        var avPlayerLayer: AVPlayerLayer? = null

        /** The speed to use. [play] applies it, so a speed change never starts a paused player. */
        private var desiredRate: Float = 1f

        /** What the room last asked of the player: true after [play], false after [pause]. */
        private var roomWantsPlaying = false

        /** True while a call or another app holds the audio session, see [onInterruption]. */
        private var interrupted = false

        private var interruptionObserver: NSObjectProtocol? = null

        private var routeObserver: NSObjectProtocol? = null

        /** When the headphones last went away. AVPlayer pauses on its own then. */
        private var routeLostAt: TimeMark? = null

        private var avContainer: UIView? = null

        private var avMedia: AVPlayerItem? = null

        val observer = AVPlayerObserver()

        override val trackerJobInterval: Duration
            get() = 250.milliseconds

        /**
         * Whether [observer] is registered on [avPlayer]. A failed `AVPlayer` gets replaced, and
         * then the observer must leave the old instance and join the new one.
         */
        private var observerAttached = false

        /**
         * Starts progress tracking. The KVO (key-value observing) `timeControlStatus` observer is
         * not attached here, because `avPlayer` is still null at this point. [openItem] creates the
         * player for the first file, then calls [attachTimeControlObserver].
         */
        override fun initialize() {
            configurePlaybackAudioSession()
            interruptionObserver = NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVAudioSessionInterruptionNotification,
                `object` = null,
                queue = NSOperationQueue.mainQueue,
            ) { note -> onInterruption(note) }
            routeObserver = NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVAudioSessionRouteChangeNotification,
                `object` = null,
                queue = NSOperationQueue.mainQueue,
            ) { note ->
                val reason = (note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber)?.unsignedLongValue
                if (reason == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) routeLostAt = TimeSource.Monotonic.markNow()
            }
            startTrackingProgress()
        }

        /**
         * A call or another app took the audio session, and AVPlayer paused. The pause stays on
         * this device. When the session comes back, the player follows the room again.
         */
        private fun onInterruption(note: NSNotification?) {
            if (!isInitialized) return
            val type = (note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber)?.unsignedLongValue ?: return
            when (type) {
                AVAudioSessionInterruptionTypeBegan -> interrupted = true
                AVAudioSessionInterruptionTypeEnded -> {
                    interrupted = false
                    if (roomWantsPlaying) {
                        viewmodel.protocol.noteExpectedPlaybackState(paused = false)
                        avPlayer?.rate = desiredRate
                    }
                }
            }
        }

        /** True when the current item has played to its end, where a pause is the normal stop. */
        @OptIn(ExperimentalForeignApi::class)
        private fun atEndOfItem(): Boolean {
            val item = avPlayer?.currentItem ?: return false
            val duration = CMTimeGetSeconds(item.duration)
            return duration.isFinite() && CMTimeGetSeconds(item.currentTime()) >= duration - 0.5
        }

        /**
         * The picture-in-picture controller of [avPlayerLayer]. It is built once, with the layer,
         * because it reports itself possible only a moment after the layer shows video. Its
         * delegate keeps the room's flag in step, so leaving the app does not pause the window.
         */
        private var pipController: AVPictureInPictureController? = null

        /** Held here: the controller holds its delegate weakly. */
        private val pipDelegate = PipDelegate()

        private fun preparePictureInPicture(layer: AVPlayerLayer) {
            if (!AVPictureInPictureController.isPictureInPictureSupported()) return
            pipController?.delegate = null
            pipController = AVPictureInPictureController(layer).also {
                it.delegate = pipDelegate
                // No skip buttons and no scrubbing: those would move this phone alone, and the
                // room would pull it back.
                it.requiresLinearPlayback = true
                // Leaving the app while the video plays opens the window by itself. iOS does not
                // do it for a paused video. VLCKit sets the same flag in its own controller.
                it.canStartPictureInPictureAutomaticallyFromInline = true
            }
        }

        /** A start that waits for the controller. A new request or an exit replaces it. */
        private var pipStart: Job? = null

        /** Opens the small window. The controller can need a moment before it is possible. */
        fun enterPictureInPicture() {
            val controller = pipController ?: return
            if (viewmodel.media == null) return
            pipStart?.cancel()
            pipStart = playerScopeMain.launch {
                withTimeoutOrNull(PIP_READY_TIMEOUT) { while (!controller.pictureInPicturePossible) delay(100) }
                if (controller.pictureInPicturePossible) controller.startPictureInPicture()
                else loggy("AVPlayer picture-in-picture is not possible right now")
            }
        }

        fun exitPictureInPicture() {
            pipStart?.cancel()
            pipStart = null
            pipController?.stopPictureInPicture()
        }

        /** Reports the small window to the room, so the room does not pause when the app leaves the screen. */
        inner class PipDelegate : NSObject(), AVPictureInPictureControllerDelegateProtocol {
            override fun pictureInPictureControllerDidStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
                viewmodel.uiState.pictureInPictureChanged(true)
            }

            override fun pictureInPictureControllerDidStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
                viewmodel.uiState.pictureInPictureChanged(false)
            }

            /** The window's button that returns to the app. The room is always there to return to. */
            override fun pictureInPictureController(
                pictureInPictureController: AVPictureInPictureController,
                restoreUserInterfaceForPictureInPictureStopWithCompletionHandler: (Boolean) -> Unit,
            ) {
                restoreUserInterfaceForPictureInPictureStopWithCompletionHandler(true)
            }

            override fun pictureInPictureController(
                pictureInPictureController: AVPictureInPictureController,
                failedToStartPictureInPictureWithError: NSError,
            ) {
                loggy("AVPlayer picture-in-picture failed: ${failedToStartPictureInPictureWithError.localizedDescription}")
                viewmodel.uiState.pictureInPictureChanged(false)
            }
        }

        /**
         * Registers [observer] on the current [avPlayer] for `timeControlStatus` KVO events.
         * [observerAttached] prevents a double registration.
         *
         * The observer keeps [app.player.PlayerManager.isNowPlaying] and the buffering indicator
         * in step with AVPlayer, and reports a failure. A change that the room did not ask for,
         * such as a pause after headphones went away, is undone instead: system controls never
         * change the room (the group of people watching together).
         */
        private fun attachTimeControlObserver() {
            if (observerAttached) return
            avPlayer?.addObserver(
                observer = observer,
                forKeyPath = "timeControlStatus",
                options = NSKeyValueObservingOptionNew,
                context = null
            )
            observerAttached = (avPlayer != null)
        }

        /**
         * Removes [observer] from the current [avPlayer] if it is attached. Call this before
         * [avPlayer] gets a new instance, or the old player leaks its observer registration.
         */
        private fun detachTimeControlObserver() {
            if (!observerAttached) return
            try { avPlayer?.removeObserver(observer, "timeControlStatus") } catch (_: Throwable) { }
            observerAttached = false
        }

        /** The end-of-item registration for the current item, kept so it can be removed. */
        private var endOfItemObserver: Any? = null

        /**
         * Tells the base class when the item finishes.
         *
         * AVPlayer has no state callback that says "ended": KVO on `timeControlStatus` reports a
         * finished item as just paused. Without this notification, `onPlaybackEnded` never runs
         * on this engine. The shared playlist (the file list that everyone in a room follows)
         * then stops at the end of every entry, while the other engines move the room on.
         */
        private fun attachEndOfItemObserver() {
            detachEndOfItemObserver()
            val item = avMedia ?: return
            endOfItemObserver = NSNotificationCenter.defaultCenter.addObserverForName(
                name = AVPlayerItemDidPlayToEndTimeNotification,
                `object` = item,
                queue = NSOperationQueue.mainQueue,
            ) { _ ->
                playerManager.isNowPlaying.value = false
                onPlaybackEnded()
            }
        }

        private fun detachEndOfItemObserver() {
            endOfItemObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
            endOfItemObserver = null
        }


        /** The wait of the window's last play or pause key. A newer key press replaces it. */
        private var pipKeyWait: Job? = null

        /**
         * The window's play key. A held phone (lost headphones) plays again on purpose, so the hold
         * ends and the phone follows the room. A play that readiness refuses goes back to pause.
         */
        private fun pipPlayed() {
            pipKeyWait?.cancel()
            if (viewmodel.uiState.isHeld) {
                viewmodel.uiState.release(HoldReason.Route)
                // Another hold (a call) still stands, and a held phone stays paused.
                if (viewmodel.uiState.isHeld) avPlayer?.pause()
                return
            }
            viewmodel.dispatcher.controlPlayback(Playback.PLAY, true)
            pipKeyWait = playerScopeMain.launch {
                delay(PIP_ROUTE_WINDOW)
                if (!roomWantsPlaying && avPlayer?.timeControlStatus == AVPlayerTimeControlStatusPlaying) avPlayer?.pause()
            }
        }

        /**
         * A pause the room did not ask for. Lost headphones pause AVPlayer too, and the room must
         * not hear that one. The route note can arrive after this call, so the choice waits a moment.
         * The window's close key can pause AVPlayer as well, and closing the window moves only this
         * phone. A play during the wait means a newer key press, which decides instead.
         */
        private fun pipPaused() {
            pipKeyWait?.cancel()
            pipKeyWait = playerScopeMain.launch {
                delay(PIP_ROUTE_WINDOW)
                if (!roomWantsPlaying) return@launch
                if (avPlayer?.timeControlStatus == AVPlayerTimeControlStatusPlaying) return@launch
                if (!viewmodel.uiState.hasEnteredPipMode.value) {
                    viewmodel.playerManager.isNowPlaying.value = false
                    return@launch
                }
                val lost = routeLostAt?.let { it.elapsedNow() < PIP_ROUTE_WINDOW * 3 } == true
                if (lost) viewmodel.uiState.hold(HoldReason.Route)
                else viewmodel.dispatcher.controlPlayback(Playback.PAUSE, true)
                viewmodel.playerManager.isNowPlaying.value = false
            }
        }

        /** KVO observer for changes to the AVPlayer `timeControlStatus`. */
        inner class AVPlayerObserver : NSObject(), NSKeyValueObservingProtocol {

            @OptIn(ExperimentalForeignApi::class)
            override fun observeValueForKeyPath(
                keyPath: String?,
                ofObject: Any?,
                change: Map<Any?, *>?,
                context: CPointer<*>?
            ) {
                when (keyPath) {
                    "timeControlStatus" -> {
                        val status = avPlayer?.timeControlStatus
                        val isPlaying = status == AVPlayerTimeControlStatusPlaying

                        // The third status, WaitingToPlayAtSpecifiedRate, is a stalled buffer or
                        // a start that waits for data. It only drives the buffering indicator.
                        val waiting = status == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
                        viewmodel.playerManager.isBuffering.value = waiting

                        // A system control changed playback: headphones that went away, the lock
                        // screen, a headset button. The room never follows it. The player goes back
                        // to what the room asked for, and the room hears nothing.
                        val failed = avPlayer?.error != null || avMedia?.error != null
                        // Away from the screen, a system pause is a lost route or a call, and the
                        // room's hold handles it. Playing again would use the phone's speaker.
                        val away = viewmodel.uiState.isAway
                        // In picture-in-picture, the window's own play and pause key changes the
                        // rate. That key is the user's, so it acts on the room.
                        val pipKey = viewmodel.uiState.hasEnteredPipMode.value && !waiting && !failed && !interrupted &&
                            isPlaying != roomWantsPlaying && !atEndOfItem()
                        if (pipKey) {
                            if (isPlaying) pipPlayed() else {
                                pipPaused()
                                return
                            }
                        }
                        if (!pipKey && !waiting && !failed && !interrupted && !away && isPlaying != roomWantsPlaying && !atEndOfItem()) {
                            if (!roomWantsPlaying) {
                                avPlayer?.pause()
                                return
                            }
                            // Lost headphones pause AVPlayer too, and their route note can come a
                            // moment later. A phone that the note holds stays paused.
                            playerScopeMain.launch {
                                delay(PIP_ROUTE_WINDOW)
                                if (roomWantsPlaying && !viewmodel.uiState.isHeld &&
                                    avPlayer?.timeControlStatus != AVPlayerTimeControlStatusPlaying
                                ) avPlayer?.rate = desiredRate
                            }
                            return
                        }
                        // During a call the pause stays on this device, like a failure below.
                        if (interrupted && !isPlaying && !waiting) {
                            viewmodel.protocol.noteExpectedPlaybackState(paused = true)
                            viewmodel.playerManager.isNowPlaying.value = false
                            return
                        }

                        // A failed player or item pauses by itself. That pause stays local and is
                        // not sent to the room.
                        val failure = avPlayer?.error ?: avMedia?.error
                        if (!isPlaying && failure != null) {
                            viewmodel.protocol.noteExpectedPlaybackState(paused = true)
                            reportFailure(failure)
                        }

                        // A stall is not a pause, and the room must never hear it as one. So while
                        // AVPlayer waits, the play state stays as it was, as on the other engines.
                        // Counting the wait as playing would send a false unpause to a paused room.
                        if (!waiting || failure != null) viewmodel.playerManager.isNowPlaying.value = isPlaying
                    }
                }
            }
        }

        /** The last failure told to the user, so one error is not announced on every KVO tick. */
        private var reportedFailure: NSError? = null

        /** Re-attaches the current [avPlayer] to the render layer after a media switch. */
        private fun hookPlayerAgain() {
            avPlayerLayer?.player = avPlayer
        }

        override suspend fun destroy() {
            /* Before the guard, on purpose. The injection path registers this observer, not
             * initialize(). An engine that never became initialized would otherwise leave
             * NSNotificationCenter holding the block, and through it the whole room, for the life
             * of the process. */
            detachEndOfItemObserver()
            if (!isInitialized) return
            // Destroy contract shared with the Android engines: drop the guard first, then
            // cancel the supervisor. The 250 ms position tracker then stops polling the player
            // that is about to be cleared, and stops holding the RoomViewmodel after room exit.
            isInitialized = false
            playerSupervisorJob.cancel()

            // The AVPlayer is not a notification observer. The only NSNotificationCenter
            // registration this engine holds is the end-of-item one, removed above.
            detachTimeControlObserver()
            interruptionObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
            interruptionObserver = null
            routeObserver?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
            routeObserver = null
            pipController?.let { controller ->
                if (controller.pictureInPictureActive) controller.stopPictureInPicture()
                controller.delegate = null
            }
            pipController = null
            avPlayer?.pause()
            avPlayerLayer?.player = null
            avPlayerLayer?.removeFromSuperlayer()
            avPlayerLayer = null
            avMedia = null
            avPlayer = null
            avContainer = null
        }

        /** AVPlayer exposes no user-configurable settings. */
        override suspend fun configurableSettings() = null

        /**
         * Renders the AVPlayer video surface inside a UIKitView. Resizes are applied inside a
         * Core Animation transaction with implicit actions disabled to avoid frame animations.
         */
        @OptIn(ExperimentalForeignApi::class)
        @Composable
        override fun VideoPlayer(modifier: Modifier, onPlayerReady: () -> Unit) {
            UIKitView(
                modifier = modifier,
                factory = remember {
                    factorylambda@{
                        // Add the AVPlayerLayer once, as the container's sublayer. videoGravity
                        // resizes this layer, and the PiP controller is built on it.
                        val container = UIView().also { it.setBackgroundColor(UIColor.blackColor) }
                        val layer = AVPlayerLayer().also { it.videoGravity = AVLayerVideoGravityResizeAspect }
                        container.layer.addSublayer(layer)
                        avPlayerLayer = layer
                        avContainer = container
                        preparePictureInPicture(layer)
                        initialize()
                        isInitialized = true
                        onPlayerReady()
                        return@factorylambda container
                    }
                },
                onResize = { view: UIView, rect: CValue<CGRect> ->
                    CATransaction.begin()
                    CATransaction.setValue(true, kCATransactionDisableActions)
                    view.layer.setFrame(rect)
                    avPlayerLayer?.setFrame(view.layer.bounds)
                    CATransaction.commit()
                },
                update = { }
            )
        }

        override suspend fun hasMedia(): Boolean {
            if (!isInitialized) return false
            return avPlayer?.currentItem != null
        }

        /** Playing means rate > 0 with no current error. */
        override suspend fun isPlaying(): Boolean {
            if (!isInitialized) return false
            return (avPlayer?.rate() ?: 0f) > 0f && avPlayer?.error == null
        }

        /**
         * Fills [mediafile] with the video tracks of the current item and the audio and subtitle
         * tracks of its media selection groups. Then it selects the tracks whose language matches
         * the audio and subtitle preferences, unless the user already chose a track.
         */
        override suspend fun analyzeTracks(mediafile: MediaFile) {
            if (avPlayer == null || avMedia == null || !isInitialized) return

            viewmodel.media?.tracks?.clear()

            avPlayer?.currentItem?.tracks?.filterIsInstance<AVPlayerItemTrack>()
                ?.filter { it.assetTrack?.mediaType == AVMediaTypeVideo }
                ?.forEachIndexed { i, itemTrack ->
                    mediafile.tracks.add(AvVideoTrack(i, itemTrack.enabled))
                }

            // Audio and subtitle tracks come from the media selection groups.
            val asset = avPlayer?.currentItem?.asset ?: return
            val characteristics = asset.availableMediaCharacteristicsWithMediaSelectionOptions.map { it as AVMediaCharacteristic }
            characteristics.forEach {
                val group = asset.mediaSelectionGroupForMediaCharacteristic(it)
                group?.options?.map { op -> op as AVMediaSelectionOption }?.forEachIndexed { i, option ->

                    if (option.mediaType == AVMediaTypeText || option.mediaType == AVMediaTypeAudio) {
                        mediafile.tracks.add(
                            AvTrack(
                                sOption = option,
                                sGroup = group,
                                name = option.displayName,
                                index = i,
                                type = if (option.mediaType == AVMediaTypeAudio) TrackType.AUDIO else TrackType.SUBTITLE,
                                // Compare with the current selection, not the group's default
                                // option, or the check mark never moves off the first track.
                                selected = avPlayer?.currentItem?.currentMediaSelection
                                    ?.selectedMediaOptionInMediaSelectionGroup(group) == option
                            )
                        )
                    }
                }
            }
        }

        /**
         * Selects a video, audio or subtitle track. A video track is picked by enabling only its
         * player item track. Audio and subtitle tracks go through AVFoundation's media selection
         * API, where a null [track] turns the [type] off if its group allows an empty selection.
         */
        override suspend fun selectTrack(track: Track?, type: TrackType) {
            if (!isInitialized) return

            playerManager.currentTrackChoices.remember(type, track)
            if (type == TrackType.VIDEO) {
                avPlayer?.currentItem?.tracks?.filterIsInstance<AVPlayerItemTrack>()
                    ?.filter { it.assetTrack?.mediaType == AVMediaTypeVideo }
                    ?.forEachIndexed { i, itemTrack -> itemTrack.enabled = i == track?.index }
                return
            }
            val avtrack = track as? AvTrack

            if (avtrack != null) {
                avPlayer?.currentItem?.selectMediaOption(avtrack.sOption, avtrack.sGroup)
            } else {
                val asset = avPlayer?.currentItem?.asset ?: return
                val characteristics = asset.availableMediaCharacteristicsWithMediaSelectionOptions.map { it as AVMediaCharacteristic }
                var groupInQuestion: AVMediaSelectionGroup? = null
                characteristics.forEach { characteristic ->
                    val group = asset.mediaSelectionGroupForMediaCharacteristic(characteristic)

                    when (type) {
                        TrackType.VIDEO -> Unit
                        TrackType.AUDIO -> {
                            val isAudio = group?.options?.any { (it as? AVMediaSelectionOption)?.mediaType == AVMediaTypeAudio }
                            if (isAudio == true) {
                                groupInQuestion = group
                            }
                        }

                        TrackType.SUBTITLE -> {
                            val isSubtitle = group?.options?.any { (it as? AVMediaSelectionOption)?.mediaType == AVMediaTypeText }
                            if (isSubtitle == true) {
                                groupInQuestion = group
                            }
                        }
                    }
                }

                if (groupInQuestion?.allowsEmptySelection == true) {
                    avPlayer?.currentItem?.selectMediaOption(null, groupInQuestion!!)
                }
            }
        }

        /** Gives the remembered track choices back to the engine after a reload. */
        override suspend fun reapplyTrackChoices() {
            if (!isInitialized) return
            reapplyIndexedTrackChoices()
        }

        /**
         * AVPlayer cannot load external subtitles. The base class turns this failure into the
         * subtitle error notice.
         */
        override suspend fun loadExternalSubImpl(uri: PlatformFile, extension: String) {
            throw UnsupportedOperationException("AVPlayer does not support external subtitles")
        }

        override suspend fun injectVideoFileImpl(location: MediaFileLocation.Local) {
            // PlayerImpl holds the file's security scope for the whole playback.
            openItem(AVPlayerItem(AVAsset.assetWithURL(location.file.nsUrl)))
        }

        override suspend fun injectVideoURLImpl(location: MediaFileLocation.Remote) {
            val nsUrl = NSURL.URLWithString(location.url)
                ?: throw IllegalArgumentException("Not a URL AVPlayer can open: ${location.url}")
            openItem(AVPlayerItem(uRL = nsUrl))
        }

        /**
         * Puts [item] into the one player of this engine, paused at the start. A new player for
         * each file would leave the old one sounding and lose its volume (#258). Only a player that
         * failed is replaced, because AVPlayer never recovers from that.
         */
        private fun openItem(item: AVPlayerItem) {
            allowAnyRate(item)
            roomWantsPlaying = false
            seekTargetMs = null
            avPlayer?.pause()
            avMedia = item
            val current = avPlayer
            if (current == null || current.error != null) {
                // The old instance leaks its KVO registration if the reference changes first.
                detachTimeControlObserver()
                val fresh = AVPlayer().also(::keepSoundInBackground)
                current?.let { fresh.setVolume(it.volume) }
                avPlayer = fresh
            }
            avPlayer?.replaceCurrentItemWithPlayerItem(item)
            attachTimeControlObserver()
            attachEndOfItemObserver()
        }

        /**
         * Keeps playing the sound when the app leaves the screen, where iOS would pause a player
         * with a video layer. Only a room with background sound plays there; any other room holds.
         */
        private fun keepSoundInBackground(player: AVPlayer) {
            player.audiovisualBackgroundPlaybackPolicy = AVPlayerAudiovisualBackgroundPlaybackPolicyContinuesIfPossible
        }

        /** Disables the video tracks of the item while the room is away. The user's choice comes back on return. */
        override suspend fun applyVideoSuspended(suspended: Boolean) {
            withContext(Dispatchers.Main.immediate) {
                val chosen = playerManager.currentTrackChoices.video
                avPlayer?.currentItem?.tracks?.filterIsInstance<AVPlayerItemTrack>()
                    ?.filter { it.assetTrack?.mediaType == AVMediaTypeVideo }
                    ?.forEachIndexed { i, itemTrack ->
                        itemTrack.enabled = !suspended && when (chosen) {
                            TrackChoice.Off -> false
                            is TrackChoice.ByIndex -> i == chosen.index
                            else -> i == 0
                        }
                    }
            }
        }

        /**
         * Lets the item play at any rate. iOS picks a low-quality pitch algorithm by default, and
         * that one snaps the rate to a few fixed values, so the room's speed corrections (0.95,
         * and the half-percent nudge) would not take effect.
         */
        private fun allowAnyRate(item: AVPlayerItem) {
            item.audioTimePitchAlgorithm = AVAudioTimePitchAlgorithmTimeDomain
        }

        // [followOpening] reports the file itself, once the item is ready, so the base does not.
        override val announcesFileLoadViaEvent: Boolean = true

        /** Waits for the current item to open. The next file replaces it. */
        private var opening: Job? = null

        override suspend fun parseMedia(media: MediaFile) {
            hookPlayerAgain()
            super.parseMedia(media)
            avMedia?.let { followOpening(it, media) }
        }

        /**
         * Reports [item] when it opens or fails. It has no time limit, because a slow link can
         * still open, and it runs apart from the load, so another file or the way out of the room
         * never waits for a broken one (#278).
         */
        private fun followOpening(item: AVPlayerItem, media: MediaFile) {
            opening?.cancel()
            opening = playerScopeMain.launch {
                while (item.status == AVPlayerItemStatusUnknown) delay(OPENING_POLL)
                if (!isInitialized || isClosing || avMedia !== item) return@launch
                if (item.status == AVPlayerItemStatusFailed) {
                    playerManager.isNowPlaying.value = false
                    item.error?.let(::reportFailure) ?: onEngineLoadFailed(media)
                } else {
                    // A live stream has no duration, and still opens.
                    onEngineFileReady(item.asset.duration.toMillis().coerceAtLeast(0L), media)
                }
            }
        }

        /** Shows [failure] once. The room only hears that this member's file did not open. */
        private fun reportFailure(failure: NSError) {
            if (failure === reportedFailure) return
            reportedFailure = failure
            val reason = failure.localizedDescription
            viewmodel.dispatchOSD(OSDCategory.WARNING) { Localization.strings.roomPlaybackError(reason) }
            viewmodel.dispatcher.broadcastMessage(isChat = false, isError = true) {
                Localization.strings.roomPlaybackError(reason)
            }
            onEngineLoadFailed()
        }

        override suspend fun pause() {
            if (!isInitialized) return
            roomWantsPlaying = false
            avPlayer?.pause()
        }

        override suspend fun play() {
            if (!isInitialized) return
            roomWantsPlaying = true
            // A positive rate is how AVPlayer plays, so this also applies the desired speed.
            avPlayer?.rate = desiredRate
        }

        override suspend fun setSpeed(speed: Double) {
            if (!isInitialized) return
            desiredRate = speed.toFloat()
            // A non-zero rate means playing, so while paused the new speed waits for play().
            if ((avPlayer?.rate ?: 0f) > 0f) avPlayer?.rate = desiredRate
        }

        /** False when the current item has no seekable time ranges, as with a live stream. */
        override suspend fun isSeekable(): Boolean {
            if (!isInitialized) return false
            return avPlayer?.currentItem?.seekableTimeRanges?.isNotEmpty() == true
        }

        @OptIn(ExperimentalForeignApi::class)
        override fun seekTo(toPositionMs: Long) {
            if (!isInitialized) return

            super.seekTo(toPositionMs)
            // Zero tolerance: by default AVPlayer lands on a nearby keyframe, seconds away (#279).
            val target = CMTimeMake(toPositionMs, 1000)
            val exact = CMTimeMake(0, 1000)
            // AVPlayer refuses a completion handler for an item that has not opened yet.
            if (avMedia?.status != AVPlayerItemStatusReadyToPlay) {
                avPlayer?.seekToTime(target, toleranceBefore = exact, toleranceAfter = exact)
                return
            }
            seekTargetMs = toPositionMs.coerceAtLeast(0L)
            val serial = ++seekSerial
            avPlayer?.seekToTime(target, toleranceBefore = exact, toleranceAfter = exact) { _ ->
                dispatch_async(dispatch_get_main_queue()) { if (seekSerial == serial) seekTargetMs = null }
            }
        }

        /** Where the running seek goes, or null when none runs. AVPlayer reports the old time until then. */
        private var seekTargetMs: Long? = null

        /** Counts the seeks, so the end of an older one does not clear the target of a newer one. */
        private var seekSerial = 0

        @OptIn(ExperimentalForeignApi::class)
        override fun currentPositionMs(): Long {
            if (!isInitialized) return 0L

            return seekTargetMs ?: avPlayer?.currentTime()?.toMillis() ?: 0L
        }

        /** The end of the loaded time range that holds the playhead, or null when none does. */
        @OptIn(ExperimentalForeignApi::class)
        override fun bufferedPositionMs(): Long? {
            if (!isInitialized) return null
            val item = avPlayer?.currentItem ?: return null
            val now = CMTimeGetSeconds(item.currentTime())
            if (!now.isFinite()) return null
            var end: Double? = null
            for (value in item.loadedTimeRanges) {
                val range = (value as? NSValue)?.CMTimeRangeValue ?: continue
                val start = CMTimeGetSeconds(range.useContents { start.readValue() })
                val rangeEnd = CMTimeGetSeconds(CMTimeRangeGetEnd(range))
                // A seek lands a moment before its range starts loading, so allow half a second.
                if (start.isFinite() && rangeEnd.isFinite() && now >= start - 0.5 && now <= rangeEnd) {
                    end = maxOf(end ?: rangeEnd, rangeEnd)
                }
            }
            return end?.let { (it * 1000.0).roundToLong() }
        }

        /**
         * Cycles the video gravity through Resize (stretch), ResizeAspect (letterbox) and
         * ResizeAspectFill (crop). Returns the localized name of the new mode.
         */
        override suspend fun switchAspectRatio(): String {
            if (!isInitialized) return ""

            val scales = listOf(
                AVLayerVideoGravityResize,
                AVLayerVideoGravityResizeAspect,
                AVLayerVideoGravityResizeAspectFill
            )
            val current = avPlayerLayer?.videoGravity
            val currentIndex = if (current != null) scales.indexOf(current) else -1
            val nextIndex = (currentIndex + 1) % scales.size
            avPlayerLayer?.videoGravity = scales[nextIndex]
            return when (nextIndex) {
                0 -> Localization.strings.roomAspectStretch
                1 -> Localization.strings.roomAspectFit
                else -> Localization.strings.roomAspectFill
            }
        }

        /** Not implemented for AVPlayer. */
        override suspend fun changeSubtitleSize(newSize: Int) {
        }

        override val supportsVideoTrackSelection = true
        override val supportsChapters = false

        override suspend fun analyzeChapters(mediafile: MediaFile) = Unit

        /** 0 for an indefinite time, such as a live stream's duration, which has no seconds. */
        private fun CValue<CMTime>.toMillis(): Long {
            val seconds = CMTimeGetSeconds(this)
            return if (seconds.isFinite()) (seconds * 1000.0).roundToLong() else 0L
        }


        /** AVPlayer's volume runs from 0.0 to 1.0, so this engine has no gain above 100%. */
        override fun getEngineVolume(): Int = (avPlayer?.volume?.times(100))?.roundToInt() ?: 0
        override fun setEngineVolume(percent: Int) {
            avPlayer?.setVolume(percent.coerceIn(0, 100) / 100f)
        }
    }
}