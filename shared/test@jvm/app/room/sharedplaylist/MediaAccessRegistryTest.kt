package app.room.sharedplaylist

import app.design.DesignHarness
import app.preferences.Preferences
import app.preferences.set
import app.room.sharedplaylist.MediaAccessRegistry.FolderState
import app.utils.realPathOf
import io.github.vinceglb.filekit.PlatformFile
import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** The media folders list and the playlist marks both ask the registry what this device can open. */
class MediaAccessRegistryTest {

    private val root = createTempDirectory("synkplay-media").toFile()

    private fun reset() = runBlocking {
        DesignHarness.initDatastore()
        MediaAccessRegistry.clear()
        Preferences.MEDIA_DIRECTORIES.set(emptySet())
    }

    @BeforeTest
    fun start() = reset()

    @AfterTest
    fun clean() {
        reset()
        root.deleteRecursively()
    }

    private fun folder(name: String, vararg files: String): File {
        val dir = File(root, name)
        for (file in files) File(dir, file).apply { parentFile.mkdirs() }.writeText("x")
        return dir
    }

    private fun File.createSymbolicLinkTo(target: File) {
        Files.createSymbolicLink(toPath(), target.toPath())
    }

    @Test
    fun aFolderCountsItsMediaFilesAndSaysWhenItIsGone() = runBlocking {
        val shows = folder("Shows", "Episode 01.mkv", "Season 2/Episode 02.mp4", "notes.txt")
        MediaAccessRegistry.rememberDirectory(PlatformFile(shows.path))
        assertEquals(FolderState.Open(2), MediaAccessRegistry.folderState(shows.path))

        // A macOS bookmark follows a renamed folder, so only a deleted one is lost on every platform.
        shows.deleteRecursively()
        assertEquals(FolderState.Lost, MediaAccessRegistry.folderState(shows.path))
    }

    @Test
    fun onlyAnEntryWithNoFileOnThisDeviceIsMissing() = runBlocking {
        val movies = folder("Movies", "Movie.mkv")
        MediaAccessRegistry.rememberDirectory(PlatformFile(movies.path))
        val missing = MediaAccessRegistry.missingFiles(listOf("Movie.mkv", "Other.mkv", "https://example.com/stream.m3u8"))
        assertEquals(setOf("Other.mkv"), missing)
    }

    @Test
    fun removingAFolderDropsTheFilesInIt() = runBlocking<Unit> {
        val movies = folder("Movies", "Sub/Movie.mkv")
        val near = folder("Movies 2", "Kept.mkv")
        val picked = File(root, "Picked.mkv").apply { writeText("x") }
        MediaAccessRegistry.rememberDirectory(PlatformFile(movies.path))
        MediaAccessRegistry.rememberDirectory(PlatformFile(near.path))
        MediaAccessRegistry.rememberFiles(listOf(PlatformFile(picked.path)))
        assertEquals(emptySet(), MediaAccessRegistry.missingFiles(listOf("Movie.mkv", "Kept.mkv", "Picked.mkv")))

        MediaAccessRegistry.forgetDirectory(movies.path)
        assertNull(MediaAccessRegistry.resolvePlayableFile("Movie.mkv"))
        assertNotNull(MediaAccessRegistry.resolvePlayableFile("Kept.mkv"))
        assertNotNull(MediaAccessRegistry.resolvePlayableFile("Picked.mkv"))
    }

    @Test
    fun removingALinkedFolderDropsTheFilesPickedByTheirRealPath() = runBlocking<Unit> {
        val movies = folder("Movies", "Movie.mkv")
        val near = folder("Movies 2", "Kept.mkv")
        val link = File(root, "Link").apply { createSymbolicLinkTo(movies) }
        MediaAccessRegistry.rememberDirectory(PlatformFile(link.path))
        MediaAccessRegistry.rememberFiles(listOf(PlatformFile(File(movies, "Movie.mkv").path), PlatformFile(File(near, "Kept.mkv").path)))

        MediaAccessRegistry.forgetDirectory(link.path)
        assertNull(MediaAccessRegistry.resolvePlayableFile("Movie.mkv"))
        assertNotNull(MediaAccessRegistry.resolvePlayableFile("Kept.mkv"))
    }

    @Test
    fun removingAFolderBelowALinkDropsTheFilesInIt() = runBlocking<Unit> {
        folder("Real/Movies", "Sub/Movie.mkv")
        val link = File(root, "Link").apply { createSymbolicLinkTo(File(root, "Real")) }
        val movies = File(link, "Movies")
        MediaAccessRegistry.rememberDirectory(PlatformFile(movies.path))
        assertEquals(emptySet(), MediaAccessRegistry.missingFiles(listOf("Movie.mkv")))

        MediaAccessRegistry.forgetDirectory(movies.path)
        assertNull(MediaAccessRegistry.resolvePlayableFile("Movie.mkv"))
    }

    /** On macOS the saved access follows the folder to its new name, and the list keeps the old name. */
    @Test
    fun removingARenamedFolderDropsTheFilesInIt() = runBlocking<Unit> {
        val movies = folder("Movies", "Movie.mkv")
        MediaAccessRegistry.rememberDirectory(PlatformFile(movies.path))
        assertTrue(movies.renameTo(File(root, "Films")))
        MediaAccessRegistry.missingFiles(listOf("Movie.mkv"))

        MediaAccessRegistry.forgetDirectory(movies.path)
        assertNull(MediaAccessRegistry.resolvePlayableFile("Movie.mkv"))
    }

    @Test
    fun theMarksReuseARecentSearchAndASelectionSearchesAgain() = runBlocking<Unit> {
        val shows = folder("Shows", "One.mkv")
        MediaAccessRegistry.rememberDirectory(PlatformFile(shows.path))
        assertEquals(setOf("Two.mkv"), MediaAccessRegistry.missingFiles(listOf("Two.mkv")))

        folder("Shows", "Two.mkv")
        assertEquals(setOf("Two.mkv"), MediaAccessRegistry.missingFiles(listOf("Two.mkv")), "the last search is still fresh")
        assertNotNull(MediaAccessRegistry.resolvePlayableFile("Two.mkv"), "a selected entry looks again")
        assertEquals(emptySet(), MediaAccessRegistry.missingFiles(listOf("Two.mkv")))
    }

    @Test
    fun aRealPathKeepsWhatIsMissingAndLeavesATreeUriAlone() {
        val movies = folder("Movies")
        movies.mkdirs()
        val link = File(root, "Link").apply { createSymbolicLinkTo(movies) }
        assertEquals(File(movies.canonicalFile, "Gone/A.mkv").path, realPathOf(File(link, "Gone/A.mkv").path))
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
        assertEquals(tree, realPathOf(tree))
    }

    @Test
    fun aTreeUriHoldsItsDocumentsAndNoOthers() {
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
        assertTrue(MediaAccessRegistry.isInside("$tree/document/primary%3AMovies%2FA.mkv", tree))
        assertFalse(MediaAccessRegistry.isInside("${tree}2/document/primary%3AMovies2%2FA.mkv", tree))
        assertFalse(MediaAccessRegistry.isInside("content://com.android.externalstorage.documents/document/primary%3AMovies%2FA.mkv", tree))
    }
}
