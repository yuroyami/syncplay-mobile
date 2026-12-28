package app.player.kite

import app.player.PlayerEngine
import app.player.PlayerImpl
import app.room.RoomViewmodel
import org.jetbrains.compose.resources.DrawableResource
import syncplaymobile.shared.generated.resources.Res
import syncplaymobile.shared.generated.resources.kiteplayer

/**
 * KitePlayer in the browser. It decodes with FFmpeg in a web worker, so it plays files that the
 * browser itself refuses.
 *
 * Its files are in the `player` folder of the page (`scripts/deploy_web.py player` puts them
 * there). The browser downloads them only when somebody enters a room with this engine.
 */
internal object KiteWebEngine : PlayerEngine {

    override val name: String = "KitePlayer"

    override val isDefault: Boolean = false

    override val isExperimental: Boolean = true

    override val isAvailable: Boolean = true

    override val img: DrawableResource = Res.drawable.kiteplayer

    override fun createImpl(viewmodel: RoomViewmodel): PlayerImpl = KiteWebImpl(viewmodel, this)
}
