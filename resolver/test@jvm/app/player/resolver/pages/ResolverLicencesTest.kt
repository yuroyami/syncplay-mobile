package app.player.resolver.pages

import app.home.components.licenceRows
import app.utils.Platform
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The licences screen of the desktop app and the exoOnly APK lists the libraries of this module. */
class ResolverLicencesTest {

    private val json = File("../shared/composeResources/files/aboutlibraries.json").readText()

    private fun rows(platform: Platform, exoOnly: Boolean) = licenceRows(json, platform, exoOnly, PageMediaResolver.licences)

    @Test
    fun theDesktopAppAndTheExoOnlyApkListTheExtractor() {
        for ((platform, exoOnly) in listOf(Platform.Desktop to false, Platform.Android to true)) {
            val extractor = rows(platform, exoOnly).filter { it.name.contains("NewPipe", ignoreCase = true) }
            assertTrue(extractor.isNotEmpty(), "$platform lists no extractor")
            assertTrue(extractor.all { !it.text.isNullOrBlank() }, "$platform: an extractor row has no licence text")
        }
    }

    /** The licence texts come from the file of the shared module, so every row of this module must find its text there. */
    @Test
    fun everyRowOfThisModuleHasItsLicenceText() {
        val names = ownNames().toSet()
        assertTrue(names.isNotEmpty())
        val rows = rows(Platform.Desktop, false).filter { it.name in names && it.version != null }
        assertEquals(names.size, rows.size, "$names")
        rows.forEach { assertTrue(!it.text.isNullOrBlank(), "${it.name} (${it.licence}) has no licence text") }
    }

    @Test
    fun theSharedFileNamesNoLibraryOfThisModule() {
        val shared = licenceRows(json, Platform.Desktop, false).filter { it.version != null }.map { it.name }.toSet()
        assertEquals(emptyList(), ownNames().filter { it in shared })
    }

    /** The names of the generated rows of this module alone. The hand-written rows have no version. */
    private fun ownNames() = licenceRows("""{"libraries":[],"licenses":{}}""", Platform.Desktop, false, PageMediaResolver.licences)
        .filter { it.version != null }.map { it.name }
}
