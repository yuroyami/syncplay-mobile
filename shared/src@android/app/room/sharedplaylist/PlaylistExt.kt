package app.room.sharedplaylist

import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import android.provider.DocumentsContract
import app.utils.contextObtainer
import app.utils.isPlayableMediaFilename
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.path
import java.io.File

private val CHILD_COLUMNS = arrayOf(
    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
    DocumentsContract.Document.COLUMN_MIME_TYPE,
)

/**
 * The Android walk of a media directory. Picked directories arrive as SAF tree URIs
 * (`content://…/tree/…`) and are walked with [DocumentFile]. A raw filesystem path (legacy, not
 * SAF) is walked with [java.io.File]. Each media file is stored as the bytes of its content URI
 * or path. Reads work through the persistable permission that FileKit took on the tree when the
 * directory was remembered, so this code takes no per-file permissions (it cannot for tree
 * children). One query lists a whole SAF folder, because DocumentFile asks the provider again
 * for the name and the type of each file.
 */
actual suspend fun PlatformFile.indexMediaTree(keepGoing: () -> Boolean): Map<String, ByteArray>? {
    val out = LinkedHashMap<String, ByteArray>()
    val identifier = this.path

    if (identifier.startsWith("content://", ignoreCase = true)) {
        val context = contextObtainer.invoke()
        val root = DocumentFile.fromTreeUri(context, identifier.toUri()) ?: return null
        // canRead is false once the tree permission is revoked, and isDirectory once the folder is gone.
        if (!root.canRead() || !root.isDirectory) return null

        val tree = root.uri
        fun walk(folderId: String) {
            val subfolders = mutableListOf<String>()
            // A provider can fail on one folder, and the rest of the tree is still worth having.
            val cursor = runCatching {
                context.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId), CHILD_COLUMNS, null, null, null)
            }.getOrNull() ?: return
            cursor.use {
                while (it.moveToNext()) {
                    if (!keepGoing()) return
                    val childId = it.getString(0) ?: continue
                    val childName = it.getString(1) ?: continue
                    if (it.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        subfolders += childId
                    } else if (isPlayableMediaFilename(childName) && !out.containsKey(childName)) {
                        out[childName] = DocumentsContract.buildDocumentUriUsingTree(tree, childId).toString().encodeToByteArray()
                    }
                }
            }
            subfolders.forEach { walk(it) }
        }
        walk(DocumentsContract.getDocumentId(tree))
    } else {
        val root = File(identifier)
        if (!root.isDirectory || !root.canRead()) return null

        fun walk(dir: File) {
            val files = dir.listFiles() ?: return
            for (child in files) {
                if (!keepGoing()) return
                if (child.isDirectory) {
                    walk(child)
                } else {
                    val childName = child.name
                    if (isPlayableMediaFilename(childName) && !out.containsKey(childName)) {
                        out[childName] = child.absolutePath.encodeToByteArray()
                    }
                }
            }
        }
        walk(root)
    }

    return out
}
