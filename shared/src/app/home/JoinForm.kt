package app.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.preferences.Preferences
import app.preferences.value
import app.protocol.OFFICIAL_SERVER_ADDRESS
import app.protocol.OFFICIAL_SERVER_NAME
import app.utils.Platform
import app.utils.platform

/** Where the room runs: the official server, someone else's, or the one that this app hosts. */
internal enum class ServerMode { Official, Custom, Host }

/** False in a browser, where a tab cannot listen on a port. [ServerMode.Host] is last, so the picker leaves it out. */
internal val hostingSupported: Boolean get() = platform != Platform.Web

/**
 * What the join form holds. It lives in [HomeViewmodel], because the home screen leaves the
 * composition while another page covers it, and the typed text must still be there after (#289).
 */
class JoinForm {
    private var filledFrom: String? = null
    private var filled = false

    var username by mutableStateOf("")
    var room by mutableStateOf("")
    var address by mutableStateOf("")
    var port by mutableStateOf("")
    var password by mutableStateOf("")

    /** Null until the user picks a server, on an install that never joined. */
    internal var mode by mutableStateOf<ServerMode?>(null)

    /** Fills the form from the saved join details, on the first call and after a join saved new ones. */
    fun fillFromSaved() {
        val saved = Preferences.JOIN_CONFIG.value()
        if (filled && saved == filledFrom) return
        filled = true
        filledFrom = saved
        val config = JoinConfig.savedConfigNow()
        username = config.user
        room = config.room
        address = config.ip
        port = config.port.toString()
        password = config.pw
        mode = when {
            saved == null -> null
            officialServers.contains("${config.ip.replace(OFFICIAL_SERVER_ADDRESS, OFFICIAL_SERVER_NAME)}:${config.port}") -> ServerMode.Official
            hostingSupported && (config.ip == LOCAL_HOST || config.ip == "localhost") -> ServerMode.Host
            else -> ServerMode.Custom
        }
    }
}
