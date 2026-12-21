package app.player.kite

import app.player.resolver.mediaResolver
import io.github.yuroyami.kiteplayer.MediaIoFactory
import io.github.yuroyami.kiteplayer.network.KtorMediaIo

/**
 * The KitePlayer item for a resolved stream: KitePlayer's own network reader behind
 * [ReadThroughMediaIo], under the label of [app.player.resolver.MediaResolver.streamLabel]. Null
 * when the resolver gives no label, and the caller then passes the address as it is.
 */
internal fun labelledStreamPath(streamUrl: String, pageUrl: String?): KiteMediaPath? {
    val label = mediaResolver.streamLabel(streamUrl, pageUrl) ?: return null
    // A factory, so every open (the player's, each scan range's, a track switch's) gets its own reader.
    return KiteMediaPath(uri = label, io = MediaIoFactory { ReadThroughMediaIo(KtorMediaIo.open(streamUrl)) })
}
