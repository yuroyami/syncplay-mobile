package app.player.web

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import app.player.models.MediaFile
import app.player.models.MediaFileLocation
import app.player.models.Track
import app.preferences.Preferences.SUBTITLE_SIZE
import app.preferences.Preferences.VIDEO_BACKGROUND_COLOR
import app.preferences.settings.SettingCategory
import app.preferences.value
import app.preferences.watchPref
import app.room.OSDCategory
import app.room.RoomViewmodel
import app.utils.loggy
import app.utils.vidExs
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.WebFile
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.readBytes
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLTrackElement
import org.w3c.dom.HTMLVideoElement
import org.w3c.dom.events.Event
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * The browser's `<video>` element as an engine.
 *
 * The element sits in the page under the Compose canvas, and [VideoPlayer] erases the canvas over
 * it. Compose's own `HtmlElementView` puts an element over the canvas, where it covers the room's
 * controls and takes their clicks.
 *
 * The browser decides which formats play. A file that it refuses gets a notice that names the
 * format, see [onRefused].
 */
internal class WebVideoImpl(
    viewmodel: RoomViewmodel,
    engine: PlayerEngine,
) : PlayerImpl(viewmodel, engine) {

    /** An HTML video has no chapters. */
    override val supportsChapters: Boolean = false

    /** The browser's picture-in-picture shows the bare video and needs its own key, which the room has not. */
    override val supportsPictureInPicture: Boolean = false

    override val trackerJobInterval: Duration = 250.milliseconds

    /** [onOpened] reports the file from the element's own event. */
    override val announcesFileLoadViaEvent: Boolean = true

    private var video: HTMLVideoElement? = null

    /** The file in the element. The browser drops the pending events of a file that was replaced. */
    private var loaded: MediaFile? = null

    /** The blob addresses made for the current file and its subtitles. Each holds memory until it is revoked. */
    private val blobUrls = ArrayList<String>()

    /** What the room last asked for: true after [play], false after [pause]. */
    private var roomWantsPlaying = false

    /** True once [checkSound] looked at the current file. */
    private var soundChecked = false

    /** The room's speed. A new file resets the element's own speed. */
    private var speed = 1.0

    /** Takes the first click after the browser refused to play without one. */
    private var gestureListener: ((Event) -> Unit)? = null

    override fun initialize() {
        val element = document.createElement("video") as HTMLVideoElement
        element.setAttribute("playsinline", "")
        element.preload = "auto"
        element.style.apply {
            position = "fixed"
            display = "none"
            setProperty("object-fit", "contain")
            // The canvas above takes every click. This only keeps the element out of the way of the page.
            setProperty("pointer-events", "none")
        }
        element.className = VIDEO_CLASS
        element.addEventListener("loadedmetadata", { onOpened() })
        element.addEventListener("durationchange", { loaded?.let { onEngineDurationChanged(durationMs(), it) } })
        element.addEventListener("playing", { onPlaying() })
        element.addEventListener("pause", { onPaused() })
        element.addEventListener("waiting", { playerManager.isBuffering.value = true })
        element.addEventListener("canplay", { playerManager.isBuffering.value = false })
        element.addEventListener("timeupdate", { checkSound() })
        element.addEventListener("ended", {
            playerManager.isNowPlaying.value = false
            onPlaybackEnded()
        })
        element.addEventListener("error", { onRefused() })
        // First in the page, so the canvas that follows is drawn over it.
        document.body?.insertBefore(element, document.body?.firstChild)
        video = element
        isInitialized = true
        startTrackingProgress()
    }

    override suspend fun destroy() {
        if (!isInitialized) return
        // The destroy contract, in the order that the checkDestroyContract build gate enforces.
        isInitialized = false
        playerSupervisorJob.cancel()
        stopWaitingForGesture()
        video?.let { element ->
            element.pause()
            // An empty source ends the download, which removing the element alone does not.
            element.removeAttribute("src")
            element.load()
            element.remove()
        }
        video = null
        loaded = null
        revokeBlobs()
    }

    private fun revokeBlobs() {
        blobUrls.forEach(::jsRevokeUrl)
        blobUrls.clear()
    }

    /** No engine settings: the browser exposes no decoder options. */
    override suspend fun configurableSettings(): SettingCategory? = null

    override suspend fun hasMedia(): Boolean = loaded != null

    override suspend fun isPlaying(): Boolean = video?.let { !it.paused && !it.ended } ?: false

    /* ---- events of the element ---------------------------------------------------------- */

    private fun onOpened() {
        val element = video ?: return
        val media = loaded ?: return
        val width = element.videoWidth
        val height = element.videoHeight
        playerManager.videoAspect.value = if (width > 0 && height > 0) width.toFloat() / height else null
        onEngineFileReady(durationMs(), media)
        // The browser plays the sound of a file whose picture it cannot decode, and says nothing.
        if (width == 0 && extensionOf(media) in vidExs) warn { Localization.strings.roomWebNoPicture(media.fileName) }
    }

    /**
     * The browser plays the picture of a file whose sound it cannot decode (AC-3 and DTS in most
     * browsers), and says nothing. After a few played seconds, a sound that never gave a byte is
     * missing or refused.
     */
    private fun checkSound() {
        val element = video ?: return
        val media = loaded ?: return
        if (soundChecked || element.paused || element.videoWidth == 0 || playedSeconds(element) < SOUND_CHECK_SECONDS) return
        soundChecked = true
        if (jsDecodedSoundBytes(element) == 0.0) warn { Localization.strings.roomWebNoSound(media.fileName) }
    }

    /** How much of the file was played, without the parts that a seek skipped. */
    private fun playedSeconds(element: HTMLVideoElement): Double {
        val played = element.played
        return (0 until played.length).sumOf { played.end(it) - played.start(it) }
    }

    private fun onPlaying() {
        playerManager.isBuffering.value = false
        // A media key of the keyboard reaches the element directly. System controls never change the room.
        if (!roomWantsPlaying) video?.pause() else playerManager.isNowPlaying.value = true
    }

    private fun onPaused() {
        val element = video ?: return
        if (element.ended || element.error != null) return
        if (roomWantsPlaying) start() else playerManager.isNowPlaying.value = false
    }

    private fun onRefused() {
        val media = loaded ?: return
        loggy("The browser refused ${media.fileName}: ${video?.error?.let { "code ${it.code}" }}")
        viewmodel.protocol.noteExpectedPlaybackState(paused = true)
        playerManager.isNowPlaying.value = false
        if (video?.error?.code == MEDIA_ERR_NETWORK) {
            warn { Localization.strings.roomMsgProblemLoadingFile }
        } else {
            val format = extensionOf(media).uppercase().ifBlank { "?" }
            warn { Localization.strings.roomWebFormatRefused(media.fileName, format) }
        }
        onEngineLoadFailed(media)
    }

    private fun warn(text: () -> String) {
        viewmodel.dispatchOSD(OSDCategory.WARNING) { text() }
        viewmodel.dispatcher.broadcastMessage(isChat = false, isError = true) { text() }
    }

    /** The extension that names the format. A link keeps it in the path, before any query. */
    private fun extensionOf(media: MediaFile): String {
        val name = (media.location as? MediaFileLocation.Remote)?.url?.substringBefore('#')?.substringBefore('?') ?: media.fileName
        return name.substringAfterLast('/').substringAfterLast('.', "").lowercase()
    }

    /** Null for a live stream, whose duration is endless. */
    private fun durationMs(): Long? = video?.duration?.takeIf { it.isFinite() }?.let { (it * 1000).roundToLong() }

    /* ---- loading ------------------------------------------------------------------------ */

    override suspend fun injectVideoURLImpl(location: MediaFileLocation.Remote) {
        revokeBlobs()
        open(location.url)
    }

    override suspend fun injectVideoFileImpl(location: MediaFileLocation.Local) {
        val file = (location.file.webFile as? WebFile.FileWrapper)?.file ?: error("Not a file of this page")
        revokeBlobs()
        // The browser reads the parts it needs from the disk, so a large film is never copied into memory.
        open(blobUrl(jsFileUrl(file)))
    }

    private fun blobUrl(url: String): String = url.also { blobUrls += it }

    private fun open(url: String) {
        val element = video ?: error("The video element is gone")
        stopWaitingForGesture()
        roomWantsPlaying = false
        while (element.firstChild != null) element.removeChild(element.firstChild!!)
        loaded = viewmodel.media
        soundChecked = false
        element.src = url
        element.load()
        element.defaultPlaybackRate = speed
        element.playbackRate = speed
    }

    override suspend fun loadExternalSubImpl(uri: PlatformFile, extension: String) {
        val element = video ?: return
        val vtt = webVttOf(uri.readBytes().decodeToString(), extension)
            ?: throw UnsupportedOperationException("No subtitles that a browser can show in ${uri.name}")
        val track = document.createElement("track") as HTMLTrackElement
        track.kind = "subtitles"
        track.label = uri.name
        track.src = blobUrl(jsTextUrl(vtt))
        element.appendChild(track)
        viewmodel.media?.let { analyzeTracks(it) }
        viewmodel.media?.tracks?.lastOrNull { it.type == TrackType.SUBTITLE }?.let { selectTrack(it, TrackType.SUBTITLE) }
    }

    /* ---- tracks ------------------------------------------------------------------------- */

    private class WebTrack(
        override val name: String,
        override val type: TrackType,
        override val index: Int,
        override val selected: Boolean,
        override val language: String?,
    ) : Track()

    /** Every browser lists text tracks. Only Safari lists the sound tracks of a file. */
    override suspend fun analyzeTracks(mediafile: MediaFile) {
        val element = video ?: return
        mediafile.tracks.clear()
        for ((kind, type) in listOf(AUDIO_LIST to TrackType.AUDIO, TEXT_LIST to TrackType.SUBTITLE)) {
            for (i in 0 until jsTrackCount(element, kind)) {
                val language = jsTrackLanguage(element, kind, i).ifBlank { null }
                mediafile.tracks += WebTrack(
                    name = jsTrackLabel(element, kind, i).ifBlank { language ?: "${i + 1}" },
                    type = type,
                    index = i,
                    selected = jsTrackOn(element, kind, i),
                    language = language,
                )
            }
        }
    }

    override suspend fun selectTrack(track: Track?, type: TrackType) {
        val element = video ?: return
        playerManager.currentTrackChoices.remember(type, track)
        when (type) {
            TrackType.AUDIO -> jsSelectTrack(element, AUDIO_LIST, track?.index ?: -1)
            TrackType.SUBTITLE -> jsSelectTrack(element, TEXT_LIST, track?.index ?: -1)
            TrackType.VIDEO -> Unit
        }
    }

    override suspend fun reapplyTrackChoices() = reapplyIndexedTrackChoices()

    override suspend fun analyzeChapters(mediafile: MediaFile) = Unit

    /* ---- playback ----------------------------------------------------------------------- */

    override suspend fun play() {
        if (!isInitialized) return
        roomWantsPlaying = true
        start()
    }

    override suspend fun pause() {
        if (!isInitialized) return
        roomWantsPlaying = false
        stopWaitingForGesture()
        video?.pause()
    }

    private fun start() {
        val element = video ?: return
        jsPlay(element) { reason ->
            // A pause or a new file right after the play ends its promise too. Only a refusal matters.
            if (isInitialized && roomWantsPlaying && reason == "NotAllowedError") onPlayRefused()
        }
    }

    /**
     * A browser plays sound only after the person clicked in the page. The room must not hear this
     * as a pause, and the first click starts the playback.
     */
    private fun onPlayRefused() {
        loggy("The browser wants a click before it plays")
        viewmodel.protocol.noteExpectedPlaybackState(paused = true)
        playerManager.isNowPlaying.value = false
        if (gestureListener != null) return
        warn { Localization.strings.roomWebClickToPlay }
        val listener: (Event) -> Unit = {
            stopWaitingForGesture()
            if (roomWantsPlaying) {
                viewmodel.protocol.noteExpectedPlaybackState(paused = false)
                start()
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

    override suspend fun setSpeed(speed: Double) {
        this.speed = speed
        video?.playbackRate = speed
    }

    override suspend fun isSeekable(): Boolean = video?.let { it.seekable.length > 0 } ?: false

    override fun seekTo(toPositionMs: Long) {
        val element = video ?: return
        super.seekTo(toPositionMs)
        element.currentTime = toPositionMs.coerceAtLeast(0L) / 1000.0
    }

    /** The element answers with the target as soon as a seek starts. */
    override fun currentPositionMs(): Long = video?.let { (it.currentTime * 1000).roundToLong() } ?: 0L

    /** The end of the buffered part that holds the playhead, or null when none does. */
    override fun bufferedPositionMs(): Long? {
        val element = video ?: return null
        val buffered = element.buffered
        val now = element.currentTime
        for (i in 0 until buffered.length) {
            if (now >= buffered.start(i) - 0.5 && now <= buffered.end(i)) return (buffered.end(i) * 1000).roundToLong()
        }
        return null
    }

    override fun getEngineVolume(): Int = video?.let { (it.volume * 100).roundToInt() } ?: 0

    override fun setEngineVolume(percent: Int) {
        video?.volume = percent.coerceIn(0, 100) / 100.0
    }

    /* ---- the picture --------------------------------------------------------------------- */

    override suspend fun switchAspectRatio(): String {
        val style = video?.style ?: return ""
        val next = when (style.getPropertyValue("object-fit")) {
            "contain" -> "cover"
            "cover" -> "fill"
            else -> "contain"
        }
        style.setProperty("object-fit", next)
        return when (next) {
            "contain" -> Localization.strings.roomAspectFit
            "cover" -> Localization.strings.roomAspectFill
            else -> Localization.strings.roomAspectStretch
        }
    }

    /** The size of the browser's own subtitles is a style rule of the page. */
    override suspend fun changeSubtitleSize(newSize: Int) = jsCueSize(VIDEO_CLASS, newSize)

    @Composable
    override fun VideoPlayer(modifier: Modifier, onPlayerReady: () -> Unit) {
        val media by playerManager.media.collectAsState()
        val letterbox by VIDEO_BACKGROUND_COLOR.watchPref()
        LaunchedEffect(Unit) {
            if (video == null) initialize()
            changeSubtitleSize(SUBTITLE_SIZE.value())
            onPlayerReady()
        }
        LaunchedEffect(media, letterbox) {
            video?.style?.apply {
                display = if (media != null) "block" else "none"
                // The hole erases the room's own letterbox color, so the element paints it.
                backgroundColor = cssColor(letterbox)
            }
        }
        DisposableEffect(Unit) { onDispose { (video as HTMLElement?)?.style?.display = "none" } }
        Box(
            modifier
                .fillMaxSize()
                .onGloballyPositioned { video?.placeUnder(it.boundsInWindow()) }
                // The page behind the canvas shows through here.
                .drawBehind { if (media != null) drawRect(Color.Transparent, blendMode = BlendMode.Clear) },
        )
    }

    private companion object {
        const val VIDEO_CLASS = "synkplay-video"
        const val AUDIO_LIST = "audioTracks"
        const val TEXT_LIST = "textTracks"
        const val SOUND_CHECK_SECONDS = 3.0
        const val MEDIA_ERR_NETWORK: Short = 2
        val GESTURES = listOf("pointerup", "keydown")
    }
}

/** Puts the element in the page where the Compose canvas shows [bounds]. */
internal fun HTMLElement.placeUnder(bounds: Rect) {
    // Compose counts in device pixels, and the page in its own.
    val scale = window.devicePixelRatio
    style.left = "${bounds.left / scale}px"
    style.top = "${bounds.top / scale}px"
    style.width = "${bounds.width / scale}px"
    style.height = "${bounds.height / scale}px"
}

internal fun cssColor(argb: Int): String = "#" + (argb and 0xFFFFFF).toString(16).padStart(6, '0')

internal fun jsFileUrl(file: JsAny): String = js("URL.createObjectURL(file)")

private fun jsTextUrl(text: String): String = js("URL.createObjectURL(new Blob([text], {type: 'text/vtt'}))")

internal fun jsRevokeUrl(url: String): Unit = js("URL.revokeObjectURL(url)")

private fun jsPlay(video: HTMLVideoElement, refused: (String) -> Unit): Unit =
    js("{ const p = video.play(); if (p) p.catch(e => refused(String(e && e.name))); }")

/** Chrome, Edge and Safari count the decoded sound. Firefox only says whether there is any. -1 is unknown. */
private fun jsDecodedSoundBytes(video: HTMLVideoElement): Double =
    js("(video.webkitAudioDecodedByteCount ?? (video.mozHasAudio === false ? 0 : -1))")

private fun jsTrackCount(video: HTMLVideoElement, list: String): Int = js("(video[list] ? video[list].length : 0)")

private fun jsTrackLabel(video: HTMLVideoElement, list: String, i: Int): String = js("(video[list][i].label || '')")

private fun jsTrackLanguage(video: HTMLVideoElement, list: String, i: Int): String = js("(video[list][i].language || '')")

/** A sound track has `enabled`, and a text track has `mode`. */
private fun jsTrackOn(video: HTMLVideoElement, list: String, i: Int): Boolean =
    js("(list === 'audioTracks' ? video[list][i].enabled : video[list][i].mode === 'showing')")

private fun jsSelectTrack(video: HTMLVideoElement, list: String, index: Int): Unit =
    js("""{
        const tracks = video[list] || [];
        for (let i = 0; i < tracks.length; i++) {
            if (list === 'audioTracks') tracks[i].enabled = i === index;
            else tracks[i].mode = i === index ? 'showing' : 'disabled';
        }
    }""")

private fun jsCueSize(videoClass: String, size: Int): Unit =
    js("""{
        const id = videoClass + '-cues';
        let rule = document.getElementById(id);
        if (!rule) { rule = document.createElement('style'); rule.id = id; document.head.appendChild(rule); }
        rule.textContent = '.' + videoClass + '::cue { font-size: ' + size + 'px; }';
    }""")
