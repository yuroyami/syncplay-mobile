package app.room.sharedplaylist

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.preferences.Preferences
import app.preferences.datastore
import app.utils.durableBookmark
import app.utils.platformFileAt
import app.utils.platformFileFromBookmark
import app.utils.realPathOf
import app.utils.stillExists
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.preferences.prefKey
import app.preferences.update
import app.utils.ioDispatcher
import app.utils.LogRedactor
import app.utils.loggy
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.name
import io.github.vinceglb.filekit.path
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * A lasting, cross-platform registry of access to the local media of the shared playlist (the
 * file list that everyone in a room follows). A room is the group of people watching together.
 *
 * ## Why this exists
 * The shared playlist protocol sends only **file names**, never paths. The exception is a remote
 * `http(s)` or `ftp` URL, which is stored as it is. Each client must find a file *of that name* in
 * its own storage and load it. Platform sandboxing makes that mapping (from a file name to a file
 * handle that opens) hard, and this registry solves it once for both platforms:
 *
 *  - **iOS**: a file or folder that the user picks is a *security-scoped* `NSURL`. The grant ends
 *    as soon as the picker's scope is released, and a bare path string is useless after that. A
 *    **security-scoped bookmark** is the only way to get access back later, also after a process
 *    restart.
 *  - **Android**: SAF `content://` URIs from `ACTION_OPEN_DOCUMENT(_TREE)` can be revoked, and
 *    they do not survive a process restart unless the app calls `takePersistableUriPermission`.
 *
 * [durableBookmark] and [platformFileFromBookmark] cover both. On iOS they create and resolve a
 * security-scoped bookmark. On Android, `bookmarkData` takes the persistable permission and
 * returns the URI bytes. The registry saves those opaque bytes (Base64) in DataStore and resolves
 * them back to a [PlatformFile] that is ready to open at playback time. Never save a path string
 * captured at pick time instead: only the bookmark lasts.
 *
 * ## Two namespaces
 *  - **Directories** (`dirId` to bookmark): every media directory that the user added. The key is
 *    the directory's [PlatformFile.path], so it lines up with [Preferences.MEDIA_DIRECTORIES].
 *  - **Files** (`filename` to bookmark): every media file with a lasting handle, either picked by
 *    the user or found while indexing a remembered directory. This is the fast path for
 *    [resolvePlayableFile].
 */
object MediaAccessRegistry {

    private val DIR_BOOKMARKS = stringPreferencesKey("pref_media_dir_bookmarks_v1")
    private val FILE_BOOKMARKS = stringPreferencesKey("pref_media_file_bookmarks_v1")

    /** How long a folder search counts as fresh, and how long one may take. The values are PC's. */
    private val SEARCH_KEPT = 30.seconds
    private val SEARCH_LIMIT = 20.seconds

    private val json = Json { ignoreUnknownKeys = true }
    private val mapSerializer = MapSerializer(String.serializer(), String.serializer())

    /* ----------------------------- Remembering ----------------------------- */

    /**
     * Saves lasting access to [dir] and adds it to [Preferences.MEDIA_DIRECTORIES]. Safe to call
     * again with the same directory. A failure is logged, not thrown. A directory without a
     * bookmark cannot be resolved from a bookmark later, so the resolver falls back to its path.
     */
    suspend fun rememberDirectory(dir: PlatformFile) {
        val id = dir.path
        LogRedactor.register(LogRedactor.Kind.File, id)
        runCatching { dir.durableBookmark() }
            .onSuccess { putBookmark(DIR_BOOKMARKS, id, it) }
            .onFailure { loggy("MediaAccessRegistry: failed to bookmark directory $id — ${it.message}") }

        Preferences.MEDIA_DIRECTORIES.update { it + id }
    }

    /**
     * Saves lasting access to the picked [files], each under its file name, so the playlist
     * (which stores only names) can resolve it later. All bookmarks go into the store in one
     * update.
     */
    suspend fun rememberFiles(files: List<PlatformFile>) {
        val bookmarks = LinkedHashMap<String, ByteArray>()
        for (file in files) {
            val name = file.name
            if (name.isBlank()) continue
            LogRedactor.register(LogRedactor.Kind.File, name)
            runCatching { file.durableBookmark() }
                .onSuccess { bookmarks[name] = it }
                .onFailure { loggy("MediaAccessRegistry: failed to bookmark file $name — ${it.message}") }
        }
        rememberFileBookmarks(bookmarks)
    }

    /**
     * Saves many file bookmarks (file name to bookmark bytes) in one update, such as the result
     * of [indexMediaTree].
     */
    suspend fun rememberFileBookmarks(bookmarks: Map<String, ByteArray>) {
        if (bookmarks.isEmpty()) return
        mergeBookmarks(FILE_BOOKMARKS, bookmarks)
    }

    /* ------------------------------ Resolving ------------------------------ */

    /**
     * Resolves [filename] to a [PlatformFile] that the player can open (security scope restored
     * on iOS, saved permission on Android). Returns null when no remembered location has it.
     *
     * Resolution order:
     *  1. **Direct file bookmark**: instant. It covers files that the user picked and files that
     *     an earlier index of a media directory found.
     *  2. **Folder search** ([searchFolders]): when the name is not known yet, walk the remembered
     *     directories again and retry the direct lookup. This finds a file that a peer added and
     *     that arrived in a media directory after the last search.
     */
    suspend fun resolvePlayableFile(filename: String): PlatformFile? {
        directFile(filename)?.let { return it }
        searchFolders(maxAge = Duration.ZERO)
        return directFile(filename)
    }

    /**
     * The entries of [names] that this device cannot find, for the marks on the playlist rows.
     * Links are never missing. It searches the media folders only when a name is not known yet,
     * and at most once in [SEARCH_KEPT].
     */
    suspend fun missingFiles(names: Collection<String>): Set<String> {
        val missing = unresolved(names.filterNot { it.contains("://") }.toSet())
        if (missing.isEmpty()) return missing
        searchFolders(maxAge = SEARCH_KEPT)
        return unresolved(missing)
    }

    /* The search belongs to the app and not to its caller. A panel that closes or a list that
     * changes stops waiting for it, and the next caller joins the same search (#285). */
    private val searchScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val searchLock = Mutex()
    private var running: Pair<Set<String>, Deferred<Unit>>? = null
    private var finished: Pair<Set<String>, TimeMark>? = null

    /**
     * Walks every remembered folder and saves a handle for each media file found. A search that
     * already runs over the same folders is joined, and one that ended less than [maxAge] ago is
     * enough. A search stops after [SEARCH_LIMIT] and keeps what it found.
     */
    private suspend fun searchFolders(maxAge: Duration) {
        val search = searchLock.withLock {
            // The hot snapshot can still miss a folder that was added a moment ago.
            val folders = datastore.data.first()[Preferences.MEDIA_DIRECTORIES.prefKey()].orEmpty()
            if (folders.isEmpty()) return
            finished?.let { (of, at) -> if (of == folders && at.elapsedNow() < maxAge) return }
            running?.let { (of, job) -> if (of == folders && job.isActive) return@withLock job }
            searchScope.async {
                val start = TimeSource.Monotonic.markNow()
                for (dirId in folders) {
                    if (start.elapsedNow() >= SEARCH_LIMIT) break
                    indexFolder(dirId) { start.elapsedNow() < SEARCH_LIMIT }
                }
                searchLock.withLock { finished = folders to TimeSource.Monotonic.markNow() }
            }.also { running = folders to it }
        }
        search.await()
    }

    /** The entries of [names] with no saved handle to a file that still exists. One read of the store. */
    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun unresolved(names: Set<String>): Set<String> {
        if (names.isEmpty()) return names
        val saved = decode(datastore.data.first()[FILE_BOOKMARKS])
        return names.filterTo(LinkedHashSet()) { name ->
            val bytes = saved[name]?.let { runCatching { Base64.decode(it) }.getOrNull() }
            bytes == null || openExisting(bytes) == null
        }
    }

    /** What the media folders list shows for one remembered folder. */
    sealed interface FolderState {
        data object Checking : FolderState

        /** The folder is gone, or the app lost access to it. */
        data object Lost : FolderState

        data class Open(val mediaFiles: Int) : FolderState
    }

    /** Opens the remembered folder [dirId] and counts its media files. The walk also saves their handles. */
    suspend fun folderState(dirId: String): FolderState {
        // The row that asks can leave the screen, and its walk ends with it.
        val caller = currentCoroutineContext()
        val index = indexFolder(dirId) { caller.isActive }
        caller.ensureActive()
        return index?.let { FolderState.Open(it.size) } ?: FolderState.Lost
    }

    /** Walks [dirId] and saves a handle for each media file. Null when the folder cannot be opened. */
    private suspend fun indexFolder(dirId: String, keepGoing: () -> Boolean): Map<String, ByteArray>? {
        val dir = resolveDirectory(dirId)
        val index = dir?.let { runCatching { it.indexMediaTree(keepGoing) }.onFailure { e -> loggy("MediaAccessRegistry: indexing $dirId failed: ${e.message}") }.getOrNull() }
        if (index == null) {
            loggy("MediaAccessRegistry: cannot open the media folder $dirId")
            return null
        }
        // A folder that was removed during the walk must not get its files back.
        if (index.isNotEmpty()) mergeBookmarks(FILE_BOOKMARKS, index) { dirId in it[Preferences.MEDIA_DIRECTORIES.prefKey()].orEmpty() }
        return index
    }

    /** Resolves the stored bookmark for [filename] and confirms the target still exists. */
    private suspend fun directFile(filename: String): PlatformFile? =
        readBookmark(FILE_BOOKMARKS, filename)?.let { openExisting(it) }

    private suspend fun openExisting(bytes: ByteArray): PlatformFile? {
        val file = runCatching { platformFileFromBookmark(bytes) }.getOrNull() ?: return null
        // stillExists() can throw on a stale or revoked handle. When the check itself fails,
        // still try the file. A definite `false` means not found.
        val present = runCatching { file.stillExists() }.getOrElse { true }
        return if (present) file else null
    }

    /** Resolves a media-directory handle from its bookmark, falling back to the raw id. */
    private suspend fun resolveDirectory(dirId: String): PlatformFile? {
        readBookmark(DIR_BOOKMARKS, dirId)?.let { bytes ->
            runCatching { platformFileFromBookmark(bytes) }.getOrNull()?.let { return it }
        }
        // Best effort for an entry without a bookmark (saved by an older version, or a failed
        // bookmark) and for an Android URI from this session. On iOS such a path is not
        // accessible, and indexMediaTree returns nothing.
        return runCatching { platformFileAt(dirId) }.getOrNull()
    }

    /* ----------------------------- Maintenance ----------------------------- */

    /**
     * Takes [dirId] off [Preferences.MEDIA_DIRECTORIES] and drops the saved access to it and to
     * the files in it. A file that another remembered folder also holds is found again there.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun forgetDirectory(dirId: String) {
        // One folder can have several paths: through a link (/var is /private/var on macOS), or a
        // new name that its bookmark follows. The walk names the files after the opened folder.
        val folders = listOfNotNull(dirId, resolveDirectory(dirId)?.path).flatMapTo(LinkedHashSet()) { pathsOf(it) }
        datastore.edit { prefs ->
            val listed = Preferences.MEDIA_DIRECTORIES.prefKey()
            prefs[listed] = prefs[listed].orEmpty() - dirId
            prefs[DIR_BOOKMARKS] = json.encodeToString(mapSerializer, decode(prefs[DIR_BOOKMARKS]) - dirId)
            val kept = decode(prefs[FILE_BOOKMARKS]).filterValues { b64 ->
                val path = runCatching { platformFileFromBookmark(Base64.decode(b64)).path }.getOrNull()
                path == null || pathsOf(path).none { name -> folders.any { isInside(name, it) } }
            }
            prefs[FILE_BOOKMARKS] = json.encodeToString(mapSerializer, kept)
        }
        searchLock.withLock { finished = null }
    }

    /** [path] itself, and the path without links when that one differs. */
    private fun pathsOf(path: String): Set<String> = setOf(path, runCatching { realPathOf(path) }.getOrDefault(path))

    /** A file in a SAF tree has a URI that starts with the URI of the tree, so one rule fits both. */
    internal fun isInside(path: String, dirId: String): Boolean {
        val folder = dirId.trimEnd('/', '\\')
        return path.startsWith(folder) && path.getOrNull(folder.length).let { it == '/' || it == '\\' }
    }

    /** Clears every saved handle, for the "clear all media directories" action. */
    suspend fun clear() {
        datastore.edit { prefs -> clear(prefs) }
    }

    /** Clears every saved handle as part of a larger change to [prefs]. */
    fun clear(prefs: MutablePreferences) {
        prefs.remove(DIR_BOOKMARKS)
        prefs.remove(FILE_BOOKMARKS)
    }

    /* ------------------------------ Storage -------------------------------- */

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun readBookmark(key: androidx.datastore.preferences.core.Preferences.Key<String>, id: String): ByteArray? {
        // The hot snapshot lags behind its own writes by one collection, so a file remembered a
        // moment ago would read back as missing. Read the store itself: a bookmark lookup is not
        // a hot path.
        val raw = datastore.data.first()[key] ?: return null
        val map = decode(raw)
        val b64 = map[id] ?: return null
        return runCatching { Base64.decode(b64) }.getOrNull()
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun putBookmark(key: androidx.datastore.preferences.core.Preferences.Key<String>, id: String, bytes: ByteArray) {
        datastore.edit { prefs ->
            val map = decode(prefs[key]).toMutableMap()
            map[id] = Base64.encode(bytes)
            prefs[key] = json.encodeToString(mapSerializer, map)
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    private suspend fun mergeBookmarks(
        key: androidx.datastore.preferences.core.Preferences.Key<String>,
        bookmarks: Map<String, ByteArray>,
        still: (MutablePreferences) -> Boolean = { true },
    ) {
        datastore.edit { prefs ->
            if (!still(prefs)) return@edit
            val map = decode(prefs[key]).toMutableMap()
            for ((id, bytes) in bookmarks) map[id] = Base64.encode(bytes)
            prefs[key] = json.encodeToString(mapSerializer, map)
        }
    }


    private fun decode(raw: String?): Map<String, String> =
        if (raw.isNullOrBlank()) emptyMap()
        else runCatching { json.decodeFromString(mapSerializer, raw) }.getOrDefault(emptyMap())
}
