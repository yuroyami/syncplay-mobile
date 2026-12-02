package app.store

import java.io.File
import kotlin.test.assertTrue

/**
 * The sources that the iOS app is built from, for checks that a feature stays out of it. The
 * tests run with the `shared` module as their working folder.
 */
internal object IosSources {

    /** The Kotlin folders that are compiled into the iOS app: the iOS code and the two shared sets. */
    val kotlinFolders = listOf("src@ios", "src", "src@nonWeb")

    fun filesOf(folder: String, vararg extensions: String): List<File> {
        val files = File(folder).walkTopDown().filter { it.isFile && it.extension in extensions }.toList()
        assertTrue(files.isNotEmpty(), "$folder holds no source to check")
        return files
    }

    /** The Swift code and the property lists of the app target. */
    fun swiftFiles(): List<File> = filesOf("../iosApp/src", "swift", "plist", "xcprivacy")

    /** The Xcode project and the lock file of its Swift packages. */
    fun xcodeFiles(): List<File> {
        val project = "../iosApp/module.xcodeproj"
        return listOf(File("$project/project.pbxproj"), File("$project/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"))
    }

    /** The places, as `file:line`, where [marker] matches in the text that [text] gives for a file. */
    fun hits(marker: Regex, files: List<File>, text: (File) -> String = File::readText): List<String> = files.flatMap { file ->
        text(file).lines().mapIndexedNotNull { index, line ->
            if (marker.containsMatchIn(line)) "${file.path}:${index + 1}" else null
        }
    }

    /** The text without its comments, which do not reach the app. A block comment keeps its line breaks, so line numbers hold. */
    fun File.code(): String = readText()
        .replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL)) { "\n".repeat(it.value.count { c -> c == '\n' }) }
        .replace(Regex("""(?m)(^|\s)//.*$"""), "")
}
