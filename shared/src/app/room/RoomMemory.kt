package app.room

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import app.home.JoinConfig
import app.player.PlayerImpl.TrackType

/**
 * The open cards and panels of a room. The settings panel also keeps its category and the keys of
 * its nested pages, so it reopens at the same depth.
 */
data class RoomPanels(
    val userInfo: Boolean = false,
    val sharedPlaylist: Boolean = false,
    val roomPreferences: Boolean = false,
    val tracks: Boolean = false,
    val gestures: Boolean = false,
    val seekTo: Boolean = false,
    val addMedia: Boolean = false,
    val gifPanel: Boolean = false,
    val controlPanel: Boolean = false,
    val settingsCategory: String? = null,
    val settingsPages: List<String> = emptyList(),
    val tracksTab: TrackType = TrackType.AUDIO,
) {
    /** True when a side card is open. Without one, the room starts fresh. */
    val hasCard: Boolean get() = userInfo || sharedPlaylist || roomPreferences || tracks || gestures || seekTo || addMedia
}

/**
 * The app remembers the last room while its process runs: the open card and how far each card was
 * scrolled. Nothing goes to disk, so a closed app starts the next room fresh.
 *
 * A rejoin of the same room with a card open restores that card. Any other start is fresh: the user
 * info card slides in and the old scroll depths are dropped. A solo room never reads or writes it.
 */
object RoomMemory {
    private data class Room(val server: String, val port: Int, val room: String)

    private var room: Room? = null
    private var panels = RoomPanels()
    private var recording = false
    private val scrolls = mutableMapOf<String, Int>()
    private val lists = mutableMapOf<String, Pair<Int, Int>>()

    /** Starts the room of [join] and returns the panels to restore, or null for a fresh start. */
    fun start(join: JoinConfig?): RoomPanels? {
        if (join == null) {
            recording = false
            return null
        }
        recording = true
        val joined = Room(join.ip.trim().lowercase(), join.port, join.room)
        if (joined == room && panels.hasCard) return panels
        room = joined
        panels = RoomPanels()
        scrolls.clear()
        lists.clear()
        return null
    }

    /** Stores the open panels of the current room. */
    fun note(open: RoomPanels) {
        if (recording) panels = open
    }

    /** Forgets everything, as a closed app does. */
    fun forget() {
        room = null
        panels = RoomPanels()
        recording = false
        scrolls.clear()
        lists.clear()
    }

    internal fun scroll(key: String): Int = scrolls[key] ?: 0

    internal fun noteScroll(key: String, value: Int) {
        if (recording) scrolls[key] = value
    }

    internal fun list(key: String): Pair<Int, Int> = lists[key] ?: (0 to 0)

    internal fun noteList(key: String, index: Int, offset: Int) {
        if (recording) lists[key] = index to offset
    }
}

/** A scroll state that starts at the depth [RoomMemory] holds for [key] and stores each change. */
@Composable
fun rememberRoomScroll(key: String): ScrollState {
    val state = remember(key) { ScrollState(RoomMemory.scroll(key)) }
    LaunchedEffect(state) {
        // A body that is still loading clamps the value to its small height. Such a value is not
        // stored, or it would replace the depth that the full body restores.
        snapshotFlow { state.value to state.maxValue }.collect { (value, max) ->
            if (max in 1 until Int.MAX_VALUE) RoomMemory.noteScroll(key, value)
        }
    }
    return state
}

/** A list state that starts at the item [RoomMemory] holds for [key] and stores each change. */
@Composable
fun rememberRoomList(key: String): LazyListState {
    val state = remember(key) { RoomMemory.list(key).let { (index, offset) -> LazyListState(index, offset) } }
    LaunchedEffect(state) {
        snapshotFlow { Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, state.layoutInfo.totalItemsCount) }
            .collect { (index, offset, count) -> if (count > 0) RoomMemory.noteList(key, index, offset) }
    }
    return state
}
