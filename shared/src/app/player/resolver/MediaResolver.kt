package app.player.resolver

/**
 * Resolves the page link of a media site into a direct stream URL.
 *
 * The Syncplay PC client gets this from mpv's `ytdl_hook.lua`, which runs a locally installed
 * `yt-dlp` binary. This app has no such binary. The resolver module brings an extractor that runs
 * on the JVM, with no Python:
 *  - The desktop app and the exoOnly APK link the resolver module, see [mediaResolver].
 *  - The Google Play app, the full APK, the iOS app and the web app have none, see [NoMediaResolver].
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

    /**
     * A label for a resolved stream that stays the same for the same media and format, or null.
     * [pageUrl] is the page link that [streamUrl] came from. The visualizer keys its study of a
     * song by this label, because a resolver can hand out a new stream address on every resolve.
     */
    fun streamLabel(streamUrl: String, pageUrl: String?): String? = null

    /**
     * The names of the sites that this resolver handles, as the settings page lists them, or
     * null. The strings of the app name no site, because every app carries the strings.
     */
    val sites: String? get() = null

    /**
     * The licence list of the libraries that this resolver brings, in the format of
     * `aboutlibraries.json`, or null. The licences screen adds these rows to its own list.
     */
    val licences: String? get() = null
}

/**
 * The resolver of a platform that has none. It recognises no link and resolves nothing, so every
 * link reaches the player as it is.
 *
 *  - The Google Play app and the full APK: they do not link the resolver module.
 *  - iOS: the App Store does not accept an app that extracts streams from media sites.
 *  - Web: the resolver module runs on the JVM only, and the origin policy of the browser blocks
 *    the requests that an extractor makes.
 */
object NoMediaResolver : MediaResolver {
    override val defaultTrustedDomains: String = ""
    override fun recognises(url: String): Boolean = false
    override suspend fun resolve(url: String): ResolvedMedia? = null
}

/**
 * The [MediaResolver] of the running app: the resolver module where the app links it (the desktop
 * app and the exoOnly APK), [NoMediaResolver] elsewhere.
 */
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
