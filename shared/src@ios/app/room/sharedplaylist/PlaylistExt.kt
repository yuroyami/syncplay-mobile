package app.room.sharedplaylist

import app.utils.isPlayableMediaFilename
import app.utils.loggy
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.bookmarkData
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSDirectoryEnumerationSkipsHiddenFiles
import platform.Foundation.NSFileManager
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsDirectoryKey
import platform.Foundation.NSURLNameKey

/**
 * Walks a picked directory on iOS and returns a security-scoped bookmark for each media file,
 * keyed by file name. The directory's [NSURL] is security-scoped, and that scope stays open for
 * the whole walk so every file inside is reachable. While it is open, FileKit's [bookmarkData]
 * creates a separate bookmark for each media file. Each bookmark resolves on its own later,
 * without the directory scope, so the player can keep a file open for a whole playback.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual suspend fun PlatformFile.indexMediaTree(keepGoing: () -> Boolean): Map<String, ByteArray>? {
    val out = LinkedHashMap<String, ByteArray>()
    val dirUrl = this.nsUrl

    val started = dirUrl.startAccessingSecurityScopedResource()
    try {
        // A folder inside the app's own container needs no scope, so a failed start alone
        // proves nothing. A folder that cannot be read means it is gone or access is lost.
        val path = dirUrl.path ?: return null
        if (!NSFileManager.defaultManager.isReadableFileAtPath(path)) return null
        val enumerator = NSFileManager.defaultManager.enumeratorAtURL(
            url = dirUrl,
            includingPropertiesForKeys = listOf(NSURLNameKey, NSURLIsDirectoryKey),
            options = NSDirectoryEnumerationSkipsHiddenFiles,
        ) { erroringUrl, error ->
            loggy("indexMediaTree: skipping ${erroringUrl?.path} — ${error?.localizedDescription}")
            true // keep enumerating past unreadable entries
        } ?: return null

        var obj = enumerator.nextObject() as? NSURL
        while (obj != null && keepGoing()) {
            val current = obj
            if (!current.isDirectoryResource()) {
                val childName = current.lastPathComponent
                if (childName != null && isPlayableMediaFilename(childName) && !out.containsKey(childName)) {
                    // The file is reachable only while dirUrl's scope is open. A bookmark made
                    // now carries its own security scope, which resolves later on its own.
                    runCatching { PlatformFile(current).bookmarkData().bytes }
                        .onSuccess { out[childName] = it }
                        .onFailure { loggy("indexMediaTree: bookmark failed for $childName — ${it.message}") }
                }
            }
            obj = enumerator.nextObject() as? NSURL
        }
    } finally {
        if (started) dirUrl.stopAccessingSecurityScopedResource()
    }

    return out
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun NSURL.isDirectoryResource(): Boolean = memScoped {
    val valuePtr = alloc<ObjCObjectVar<Any?>>()
    val ok = getResourceValue(valuePtr.ptr, forKey = NSURLIsDirectoryKey, error = null)
    if (!ok) return@memScoped false
    when (val v = valuePtr.value) {
        is NSNumber -> v.boolValue
        is Boolean -> v
        else -> false
    }
}
