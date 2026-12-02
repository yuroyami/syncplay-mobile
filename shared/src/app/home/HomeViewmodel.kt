package app.home

import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.Screen
import app.home.components.UpdateCheckController
import app.home.components.latestRelease
import app.protocol.resolveServerEndpoint
import app.uicomponents.DroppedMedia
import app.uicomponents.frames.NoticeQueue
import app.uicomponents.frames.NoticeSeverity
import app.utils.LocalNetworkAccess
import app.utils.ioDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The home screen's view model: joining, and the notices the screen shows at its bottom edge. */
class HomeViewmodel(val backStack: SnapshotStateList<Screen>) : ViewModel() {

    /** Null on a platform without an update check, see [latestRelease]. */
    val updateCheck: UpdateCheckController? = latestRelease?.let { UpdateCheckController(viewModelScope, it) }

    /**
     * Opens the room, then saves [joinConfig] when the remember setting is on. A null [joinConfig]
     * opens solo mode (offline playback). [startMedia] opens in the room once its engine is ready.
     * The room goes on the back stack first, so the home screen already knows it is leaving when
     * the saved join reaches its recent rooms.
     */
    suspend fun joinRoom(joinConfig: JoinConfig?, startMedia: DroppedMedia? = null) {
        // Asked here, before the room covers the screen. A refusal does not stop the join: the
        // room says why its connection fails.
        joinConfig?.let { LocalNetworkAccess.ensure(LocalNetworkAccess.Purpose.Join, resolveServerEndpoint(it.ip).dialHost) }
        withContext(Dispatchers.Main) { backStack.add(Screen.Room(joinConfig, startMedia)) }
        withContext(ioDispatcher) { joinConfig?.save() }
    }

    val notices = NoticeQueue()

    fun snackItAsync(string: String, abruptly: Boolean = true) {
        viewModelScope.launch(Dispatchers.Main) { snackIt(string, abruptly) }
    }

    suspend fun snackIt(string: String, abruptly: Boolean = true) {
        withContext(Dispatchers.Main) {
            if (abruptly) notices.clear()
            notices.post(string, NoticeSeverity.Info, holdMs = 3000L)
        }
    }
}
