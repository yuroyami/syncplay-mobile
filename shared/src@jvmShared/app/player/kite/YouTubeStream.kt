package app.player.kite

import app.player.resolver.extractYtId
import com.eygraber.uri.Uri
import io.github.yuroyami.kiteplayer.MediaIoFactory
import io.github.yuroyami.kiteplayer.network.KtorMediaIo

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

/**
 * The KitePlayer item for a YouTube file stream: KitePlayer's own network reader behind
 * [ReadThroughMediaIo], under the label from [youTubeStreamLabel]. Null when that has no label, and
 * the caller then passes the address as it is.
 */
internal fun youTubeMediaPath(streamUrl: String, pageUrl: String?): KiteMediaPath? {
    val label = youTubeStreamLabel(streamUrl, pageUrl) ?: return null
    // A factory, so every open (the player's, each scan range's, a track switch's) gets its own reader.
    return KiteMediaPath(uri = label, io = MediaIoFactory { ReadThroughMediaIo(KtorMediaIo.open(streamUrl)) })
}
