package app.player.resolver.pages

import app.player.resolver.MediaResolver
import app.player.resolver.ResolvedMedia
import app.utils.loggy
import com.eygraber.uri.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.TimeUnit
import okhttp3.Request as OkRequest
import org.schabi.newpipe.extractor.downloader.Request as NpRequest
import org.schabi.newpipe.extractor.downloader.Response as NpResponse

/** The media resolver of the desktop app and the exoOnly APK. A media resolver turns a page URL
 *  (such as a YouTube link) into a direct stream URL. This one uses NewPipe Extractor, which is
 *  pure JVM, with no Python and no native binaries.
 *
 *  The shared module finds this object by its class name (`linkedMediaResolver`), so keep the
 *  name and the package.
 *
 *  It supports YouTube, SoundCloud, PeerTube, Bandcamp and MediaCCC. NewPipe's
 *  `StreamInfo.getInfo(url)` detects the service from the URL. If no service handles the URL (for
 *  example a Twitch URL), it throws and [resolve] returns null, so the caller can fall back to
 *  the original URL. */
internal object PageMediaResolver : MediaResolver {

    @Volatile private var initialized = false
    private val initLock = Any()

    override val defaultTrustedDomains: String = "youtube.com\nyoutu.be"

    /** The libraries that this module brings, written by scripts/licences.py. */
    override val sites: String get() = "YT, SoundCloud, PeerTube, Bandcamp, media.ccc.de"

    override val licences: String get() = RESOLVER_LICENCES

    /** PeerTube has no host of its own, so a PeerTube link is not recognised here. It still resolves. */
    override fun recognises(url: String): Boolean {
        if (extractYtId(url) != null) return true
        val host = url.substringAfter("://").substringBefore('/').lowercase()
        return RECOGNISED_HOSTS.any { host.endsWith(it) }
    }

    override fun streamLabel(streamUrl: String, pageUrl: String?): String? = youTubeStreamLabel(streamUrl, pageUrl)

    override suspend fun resolve(url: String): ResolvedMedia? = coroutineScope {
        val calls = LookupCalls()
        val lookup = async(Dispatchers.IO) { calls.onThisThread { lookUp(url) } }
        try {
            lookup.await()
        } catch (cancelled: CancellationException) {
            // The extractor blocks its thread, so only a closed socket ends it (#320).
            calls.cancel()
            throw cancelled
        }
    }

    private fun lookUp(url: String): ResolvedMedia? =
        runCatching {
            ensureInit()
            val info = StreamInfo.getInfo(url)
            val direct = pickDirectUrl(info) ?: return@runCatching null
            ResolvedMedia(
                directUrl = direct,
                title = info.name,
                durationSec = info.duration.takeIf { it > 0L }?.toDouble(),
            )
        }.onFailure {
            loggy("MediaResolver(NewPipe): no resolution for $url: ${it.message}")
        }.getOrNull()

    private fun ensureInit() {
        if (initialized) return
        synchronized(initLock) {
            if (initialized) return
            NewPipe.init(
                NewPipeOkHttpDownloader,
                Localization("en", "US"),
                ContentCountry("US"),
            )
            initialized = true
        }
    }

    private fun pickDirectUrl(info: StreamInfo): String? {
        // Live streams use the HLS manifest. Every engine on Android and desktop plays HLS.
        if (info.streamType == StreamType.LIVE_STREAM || info.streamType == StreamType.AUDIO_LIVE_STREAM) {
            info.hlsUrl?.takeIf { it.isNotBlank() }?.let { return it }
        }
        // Combined audio and video streams, so the engine gets one muxed source. Video-only
        // streams plus a separate audio stream are skipped on purpose, because they need muxing.
        info.videoStreams.orEmpty().bestPick()?.content?.let { return it }
        // SoundCloud and Bandcamp have no video streams, so fall back to the best audio stream.
        // Without this fallback their links resolve to nothing, and the raw page URL goes to the
        // player.
        return info.audioStreams.orEmpty().maxByOrNull { it.averageBitrate }?.content
    }

    private fun List<VideoStream>.bestPick(): VideoStream? {
        if (isEmpty()) return null
        val mp4 = filter { it.format?.suffix == "mp4" }
        return mp4.filter { it.heightPx() <= 720 }.maxByOrNull { it.heightPx() }
            ?: mp4.maxByOrNull { it.heightPx() }
            ?: maxByOrNull { it.heightPx() }
    }

    @Suppress("DEPRECATION") // The VideoStream.resolution field is deprecated for getResolution(),
    // but Kotlin's property syntax binds to the field. The suppression keeps the call readable.
    private fun VideoStream.heightPx(): Int =
        resolution?.substringBefore('p')?.toIntOrNull() ?: 0
}

/**
 * The network calls of one lookup, so a lookup that nobody waits for any more can end. NewPipe
 * calls the downloader on the thread that asked, which is how a call finds its lookup.
 */
internal class LookupCalls {
    private val running = mutableSetOf<Call>()
    private var cancelled = false

    fun <T> onThisThread(block: () -> T): T {
        current.set(this)
        return try {
            block()
        } finally {
            current.remove()
        }
    }

    fun cancel() = synchronized(running) {
        cancelled = true
        running.forEach(Call::cancel)
    }

    private fun add(call: Call) = synchronized(running) {
        running += call
        if (cancelled) call.cancel()
    }

    private fun remove(call: Call) = synchronized(running) { running -= call }

    companion object {
        private val current = ThreadLocal<LookupCalls>()

        /** Runs [use] on [call], which the current lookup can cancel meanwhile. */
        fun <T> tracked(call: Call, use: (Call) -> T): T {
            val lookup = current.get()
            lookup?.add(call)
            return try {
                use(call)
            } finally {
                lookup?.remove(call)
            }
        }
    }
}

/** Bridges NewPipe's [Downloader] to OkHttp. OkHttp comes with the OkHttp engine of Ktor. */
private object NewPipeOkHttpDownloader : Downloader() {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun execute(request: NpRequest): NpResponse {
        val builder = OkRequest.Builder().url(request.url())
        request.headers().forEach { (key, values) ->
            values.forEach { v -> builder.addHeader(key, v) }
        }
        val body = request.dataToSend()?.toRequestBody(null)
        builder.method(request.httpMethod(), body)

        return LookupCalls.tracked(client.newCall(builder.build())) { read(it.execute(), request) }
    }

    private fun read(response: Response, request: NpRequest): NpResponse {
        if (response.code == 429) {
            response.close()
            throw ReCaptchaException("reCaptcha required", request.url())
        }
        return NpResponse(
            response.code,
            response.message,
            response.headers.toMultimap(),
            response.body.string(),
            response.request.url.toString(),
        )
    }
}

/** The sites, other than YouTube, whose links [PageMediaResolver.recognises] knows by their host. */
private val RECOGNISED_HOSTS = listOf("soundcloud.com", "bandcamp.com", "media.ccc.de")

/**
 * Pulls the 11-character video ID out of any common YouTube URL form:
 *  - youtube.com/watch?v=ID
 *  - youtu.be/ID
 *  - youtube.com/embed/ID, /v/ID, /shorts/ID and /live/ID
 *  - youtube-nocookie.com, and subdomains such as m.youtube.com and music.youtube.com
 *
 * Returns null when the URL is not a recognizable YouTube link.
 */
internal fun extractYtId(url: String): String? = YT_ID_REGEX.find(url)?.groupValues?.getOrNull(1)

private val YT_ID_REGEX = Regex(
    pattern = """(?:youtube(?:-nocookie)?\.com/(?:watch\?(?:.*&)?v=|embed/|v/|shorts/|live/)|youtu\.be/)([\w-]{11})""",
    option = RegexOption.IGNORE_CASE,
)

/**
 * A label for a YouTube file stream that stays the same for the same video and format, or null for
 * anything else: a live stream's manifest, another host, or a stream with no known page.
 *
 * The visualizer keys the study of a song by the item's URI. YouTube hands out a new stream
 * address on every resolve, so under its address a song was studied again on every play.
 */
internal fun youTubeStreamLabel(streamUrl: String, pageUrl: String?): String? {
    val videoId = pageUrl?.let(::extractYtId) ?: return null
    val stream = Uri.parseOrNull(streamUrl) ?: return null
    val host = stream.host ?: return null
    if (!host.endsWith(".googlevideo.com") || stream.path != "/videoplayback") return null
    val itag = stream.getQueryParameter("itag")?.takeIf { it.isNotBlank() } ?: return null
    return "youtube:$videoId/$itag"
}
