package app.player.resolver

/**
 * Resolves the page link of a media site into a direct stream URL.
 *
 * The Syncplay PC client gets this from mpv's `ytdl_hook.lua`, which runs a locally installed
 * `yt-dlp` binary. This app has no such binary, so a platform brings its own native extractor,
 * with no Python:
 *  - Android and desktop: NewPipe Extractor (com.github.TeamNewPipe:NewPipeExtractor), on the JVM.
 *  - iOS and the web app: none, see [NoMediaResolver].
 *
 * Each client resolves the URL itself, at load time. The shared playlist keeps the original page
 * URL. Direct stream URLs are usually tied to one IP address and expire, so they would not work
 * for the other clients.
 */
interface MediaResolver {
    /**
     * The hosts that the trusted domains setting starts with, one per line. A link from a trusted
     * host loads without a question when another person in the room plays it.
     */
    val defaultTrustedDomains: String

    /**
     * Whether [url] is a page link of a site that this resolver handles. The add-media card uses
     * it to tell the person what a pasted link is, before any network request.
     */
    fun recognises(url: String): Boolean

    /**
     * Returns the direct URL for the given page URL, or null when this resolver cannot handle the
     * URL (unknown service, parse failure, network error and so on). On null, the caller uses the
     * original URL.
     */
    suspend fun resolve(url: String): ResolvedMedia?
}

/**
 * The resolver of a platform that has none. It recognises no link and resolves nothing, so every
 * link reaches the player as it is.
 *
 *  - iOS: the App Store does not accept an app that extracts streams from media sites.
 *  - Web: NewPipe is a JVM library, and the origin policy of the browser blocks the requests that
 *    an extractor makes.
 */
object NoMediaResolver : MediaResolver {
    override val defaultTrustedDomains: String = ""
    override fun recognises(url: String): Boolean = false
    override suspend fun resolve(url: String): ResolvedMedia? = null
}

/** The platform's [MediaResolver]: NewPipe Extractor on Android and desktop, [NoMediaResolver] elsewhere. */
expect val mediaResolver: MediaResolver

/**
 * False on a platform without a media resolver. The app then hides the resolver setting and
 * skips the lookup.
 */
val hasMediaResolver: Boolean get() = mediaResolver !== NoMediaResolver

/**
 * The result of [MediaResolver.resolve]: a direct stream URL, plus metadata when available.
 *
 * @property directUrl A URL that the engine can pass to its native loader (HLS, MP4, DASH and
 *   so on).
 * @property title A readable title. It replaces the file name taken from the URL.
 * @property durationSec The duration in seconds, or null for a live stream or an unknown length.
 */
data class ResolvedMedia(
    val directUrl: String,
    val title: String? = null,
    val durationSec: Double? = null,
)

/**
 * A quick check for a URL that is clearly a direct media file already. Returns true when the URL
 * path ends with a known container extension. Such a URL goes straight to the player and skips
 * the resolver. Any other URL (a page URL, a query-only URL, an unknown extension) goes to the
 * resolver.
 *
 * The check is strict on purpose. A missed direct URL only costs an unneeded resolver call: the
 * resolver returns null, and the caller uses the original URL.
 */
fun urlLooksLikeDirectMedia(url: String): Boolean {
    val pathPart = url.substringBefore('?').substringBefore('#').lowercase()
    return DIRECT_MEDIA_EXTENSIONS.any { pathPart.endsWith(it) }
}

private val DIRECT_MEDIA_EXTENSIONS = listOf(
    ".mp4", ".m4v", ".mkv", ".webm", ".mov", ".avi", ".flv", ".wmv",
    ".3gp", ".ts", ".mts", ".m2ts", ".mpg", ".mpeg", ".vob",
    ".m3u8", ".mpd", // HLS / DASH manifests
    ".mp3", ".m4a", ".ogg", ".oga", ".opus", ".flac", ".wav", ".aac",
)
