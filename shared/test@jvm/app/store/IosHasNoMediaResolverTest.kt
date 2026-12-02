package app.store

import app.store.IosSources.code
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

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

    @Test
    fun theIosSourcesNameNoResolver() {
        val files = IosSources.filesOf("src@ios", "kt") + IosSources.swiftFiles() + IosSources.xcodeFiles()
        assertEquals(emptyList(), IosSources.hits(marker, files))
    }

    /** `src` and `src@nonWeb` are compiled into the iOS app too. */
    @Test
    fun theSharedCodeOfTheIosAppNamesNoResolver() {
        val files = IosSources.filesOf("src", "kt") + IosSources.filesOf("src@nonWeb", "kt")
        assertEquals(emptyList(), IosSources.hits(marker, files) { it.code() })
    }

    @Test
    fun theLicenceFileHoldsNoResolverPackage() {
        assertEquals(emptyList(), IosSources.hits(marker, listOf(File("composeResources/files/aboutlibraries.json"))))
    }
}
