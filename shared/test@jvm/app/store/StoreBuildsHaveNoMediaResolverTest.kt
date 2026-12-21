package app.store

import app.store.IosSources.code
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Google Play app, the full APK, the iOS app and the web app have no media resolver. The
 * resolver lives in the resolver module, and only the desktop app and the exoOnly APK link it.
 * These checks read the files that the store builds are made from, so the resolver cannot come
 * back into them unnoticed. scripts/android_release.py checks the built files too.
 */
class StoreBuildsHaveNoMediaResolverTest {

    /** The markers of [IosHasNoMediaResolverTest], plus the name and the package of the extractor. */
    private val marker = Regex("""youtube|youtu\.be|googlevideo|newpipe|schabi""", RegexOption.IGNORE_CASE)

    /** Every `src` and `src@<platform>` folder of this module. */
    private val sourceFolders = File(".").listFiles().orEmpty()
        .filter { it.isDirectory && (it.name == "src" || it.name.startsWith("src@")) }
        .map { it.name }.sorted()

    @Test
    fun theCodeOfThisModuleNamesNoResolver() {
        assertTrue("src@android" in sourceFolders && "src@jvmShared" in sourceFolders, "$sourceFolders")
        val files = sourceFolders.flatMap { IosSources.filesOf(it, "kt") }
        assertEquals(emptyList(), IosSources.hits(marker, files) { it.code() })
    }

    /** This module finds the resolver by name and must not depend on it. The store apps must not link it. */
    @Test
    fun noStoreModuleLinksTheResolver() {
        val modules = listOf("module.yaml", "../androidApp/module.yaml", "../iosApp/module.yaml", "../webApp/module.yaml").map(::File)
        assertEquals(emptyList(), IosSources.hits(Regex("""newpipe|//resolver""", RegexOption.IGNORE_CASE), modules))
    }

    /** The resolver rules are in proguard-rules-resolver.pro, which only the exoOnly build adds. */
    @Test
    fun theR8RulesOfTheStoreBuildNameNoResolver() {
        val rules = File("../androidApp/proguard-rules.pro")
        assertEquals(emptyList(), IosSources.hits(Regex("""newpipe|schabi|mozilla""", RegexOption.IGNORE_CASE), listOf(rules)))
    }

    /** Every app carries the strings, so a site name in a string reaches the store apps. */
    @Test
    fun theStringsNameNoSite() {
        val strings = File("composeResources").listFiles().orEmpty()
            .filter { it.isDirectory && it.name.startsWith("values") }
            .map { File(it, "strings.xml") }.filter { it.isFile }
        assertTrue(strings.size > 1, "$strings")
        val site = Regex("""\bYT\b|youtube|youtu\.be|soundcloud|peertube|bandcamp|media\.ccc\.de""", RegexOption.IGNORE_CASE)
        assertEquals(emptyList(), IosSources.hits(site, strings))
    }

    /** mpv has a script of its own for page links. It loads by default, so the app must turn it off. */
    @Test
    fun mpvStartsWithoutItsLinkScript() {
        val mpv = File("src@android/app/player/mpv/MpvImpl.kt").readText()
        assertTrue(mpv.contains("""extra = mapOf("ytdl" to "no")"""), "MpvImpl.startOptions must pass ytdl=no")
    }

    /** The libraries of the resolver module are listed in that module, not in the file of this module. */
    @Test
    fun theLicenceFileNamesNoResolverLibrary() {
        val licences = File("composeResources/files/aboutlibraries.json")
        assertEquals(emptyList(), IosSources.hits(Regex("""newpipe|schabi|org\.mozilla:rhino""", RegexOption.IGNORE_CASE), listOf(licences)))
    }
}
