package app.room

import app.home.JoinConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The open cards and panels of a room. The settings panel also keeps its category and the keys of
 * its nested pages, so it reopens at the same depth.
 */
@Serializable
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
)

/** The last room that the user joined: its server, its name and how the user left its panels. */
@Serializable
data class RememberedRoom(val server: String, val port: Int, val room: String, val panels: RoomPanels = RoomPanels())

/**
 * How a room starts. [panels] is null for a fresh start, which slides in the user info card.
 * [remember] is what the app stores as the last room now, or null to store nothing.
 */
data class RoomStart(val panels: RoomPanels?, val remember: RememberedRoom?)

/** The app remembers one room, the last one, and reopens it the way the user left it. */
object RoomMemory {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(room: RememberedRoom): String = json.encodeToString(room)

    /** The stored room, or null when there is none or the value cannot be read. */
    fun decode(stored: String?): RememberedRoom? =
        stored?.let { runCatching { json.decodeFromString<RememberedRoom>(it) }.getOrNull() }

    /**
     * Decides how the room of [join] starts, from the [stored] last room. A solo room ([join] is
     * null) always starts fresh and stores nothing, and so does any room while [remember] (the
     * Remember joining info setting) is off. The same server and room name restore the stored
     * panels. Any other room starts fresh and becomes the last room.
     */
    fun start(stored: String?, join: JoinConfig?, remember: Boolean = true): RoomStart {
        if (join == null || !remember) return RoomStart(panels = null, remember = null)
        val last = decode(stored)
        if (last != null && last.isRoomOf(join)) return RoomStart(panels = last.panels, remember = null)
        return RoomStart(panels = null, remember = RememberedRoom(join.ip.trim(), join.port, join.room))
    }

    /** The stored form of [panels] for the room of [join]. */
    fun remembered(join: JoinConfig, panels: RoomPanels): String =
        encode(RememberedRoom(join.ip.trim(), join.port, join.room, panels))

    /** Host names ignore case. Room names do not. */
    private fun RememberedRoom.isRoomOf(join: JoinConfig): Boolean =
        server.equals(join.ip.trim(), ignoreCase = true) && port == join.port && room == join.room
}
