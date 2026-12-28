package app.room.sharedplaylist

import app.i18n.AppStrings
import app.utils.Platform
import app.utils.platform

/** False in a browser, which cannot open a media folder. The app then hides everything about them. */
val mediaFoldersSupported: Boolean get() = platform != Platform.Web

/** What the room says when the picked playlist entry [name] is not on this device. */
internal fun missingFileText(s: AppStrings, name: String, noFolders: Boolean): String = when {
    !mediaFoldersSupported -> s.roomSharedPlaylistPickFile(name)
    noFolders -> s.roomSharedPlaylistNoDirectories
    else -> s.roomSharedPlaylistNotFound(name)
}
