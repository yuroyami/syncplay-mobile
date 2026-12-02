package app.store

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The iOS app has no media resolver. A media resolver turns a page link of a media site into a
 * stream, and the App Store does not accept that. These checks read every source that the iOS app
 * is built from, so the resolver cannot come back unnoticed.
 */
class IosHasNoMediaResolverTest {

    /**
     * Names that only resolver code uses: the site, its short links, the host of its streams. The
     * site name also matches the Swift package. A shorter pattern would match `LayoutUnknown`.
     */
    private val marker = Regex("""youtube|youtu\.be|googlevideo""", RegexOption.IGNORE_CASE)

    private fun filesOf(folder: String, vararg extensions: String): List<File> {
        val files = File(folder).walkTopDown().filter { it.isFile && it.extension in extensions }.toList()
        assertTrue(files.isNotEmpty(), "$folder holds no source to check")
        return files
    }

    private fun hits(files: List<File>, text: (File) -> String = File::readText): List<String> = files.flatMap { file ->
        text(file).lines().mapIndexedNotNull { index, line ->
            if (marker.containsMatchIn(line)) "${file.path}:${index + 1}" else null
        }
    }

    /** The text without its comments. A block comment keeps its line breaks, so line numbers hold. */
    private fun File.code(): String = readText()
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)) { "\n".repeat(it.value.count { c -> c == '\n' }) }
        .replace(Regex("""(?m)(^|\s)//.*$"""), "")

    @Test
    fun theIosSourcesNameNoResolver() {
        val project = "../iosApp/module.xcodeproj"
        val files = filesOf("src@ios", "kt") +
            filesOf("../iosApp/src", "swift", "plist", "xcprivacy") +
            File("$project/project.pbxproj") +
            File("$project/project.xcworkspace/xcshareddata/swiftpm/Package.resolved")
        assertEquals(emptyList(), hits(files))
    }

    /** `src` and `src@nonWeb` are compiled into the iOS app too. Comments do not reach the app. */
    @Test
    fun theSharedCodeOfTheIosAppNamesNoResolver() {
        val files = filesOf("src", "kt") + filesOf("src@nonWeb", "kt")
        assertEquals(emptyList(), hits(files) { it.code() })
    }

    @Test
    fun theLicenceFileHoldsNoResolverPackage() {
        assertEquals(emptyList(), hits(listOf(File("composeResources/files/aboutlibraries.json"))))
    }
}
