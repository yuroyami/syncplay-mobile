package app.protocol.models

import app.player.models.MediaFile

/** One user in the current room, as modelled from the server's `List`/`Set` payloads. */
data class User(
    var index: Int = 0, // roster order, assigned locally; 0 for the current user
    var name: String = "",
    var readiness: Boolean, // whether the user is ready (set by the user or by a controller)
    var file: MediaFile?, // file the user is playing, null if none
    var isController: Boolean, // whether the user controls the managed room
    /** Where this user's playhead was in the last `List` response, in seconds; null when unknown. */
    var position: Double? = null,
    /** The features of the user from the last `List` reply or the join event. Null when unknown. */
    var features: RoomFeatures? = null,
)

/**
 * The rule of the GIF key: it is blocked only when the room has other members and none of them
 * can show GIFs ([canShowGifs]). Alone in the room, and in a mixed room, GIFs stay on.
 */
fun gifsBlocked(members: List<User>, ownName: String): Boolean {
    val others = members.filter { it.name != ownName }
    return others.isNotEmpty() && others.none { canShowGifs(it.features) }
}
