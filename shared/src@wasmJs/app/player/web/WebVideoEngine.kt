package app.player.web

import app.player.PlayerEngine
import app.player.PlayerImpl
import app.room.RoomViewmodel
import org.jetbrains.compose.resources.DrawableResource
import syncplaymobile.shared.generated.resources.Res
import syncplaymobile.shared.generated.resources.webplayer

/**
 * The browser's own `<video>` element, and the default engine (video player) of the web app.
 *
 * The other engines all decode natively: ExoPlayer and mpv on Android, AVPlayer and VLCKit on iOS,
 * and KitePlayer through FFmpeg. This engine decodes nothing itself. It hands a URL to the browser,
 * and the browser plays whatever it was built to play. The other engine of the web app,
 * [app.player.kite.KiteWebEngine], decodes the file itself.
 *
 * This trade decides what a web client is good for. The browser gives hardware decoding,
 * subtitles, audio tracks, picture-in-picture, fullscreen, and position events accurate enough
 * for the sync algorithm. The cost is any format the browser refuses. MP4 and WebM play
 * everywhere, MKV plays only in Chromium, and HEVC depends on the machine. This engine cannot widen
 * that list.
 */
internal object WebVideoEngine : PlayerEngine {

    override val name: String = "Browser"

    /** It needs no download and plays links that a page may not read, so it is the default one. */
    override val isDefault: Boolean = true

    /** It is the browser's own player, in the same way that AVPlayer is iOS's own. */
    override val isSystem: Boolean = true

    override val isExperimental: Boolean = true

    override val isAvailable: Boolean = true

    override val img: DrawableResource = Res.drawable.webplayer

    override fun createImpl(viewmodel: RoomViewmodel): PlayerImpl = WebVideoImpl(viewmodel, this)
}

internal val webVideoEngine: PlayerEngine = WebVideoEngine
