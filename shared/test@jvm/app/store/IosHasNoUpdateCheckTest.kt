package app.store

import androidx.compose.runtime.Composable
import app.design.DesignHarness
import app.home.components.PopupAPropos
import app.home.components.latestRelease
import app.store.IosSources.code
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The iOS app has no update check. The App Store brings the updates, and an app from the App
 * Store must not send people to a download from another place.
 */
class IosHasNoUpdateCheckTest {

    /** The address that the update check of the other platforms asks for the newest release. */
    private val marker = Regex("""api\.github\.com|releases/latest""")

    @Test
    fun theCodeOfTheIosAppAsksNoReleaseServer() {
        val kotlin = IosSources.kotlinFolders.flatMap { IosSources.filesOf(it, "kt") }
        assertEquals(emptyList(), IosSources.hits(marker, kotlin) { it.code() } + IosSources.hits(marker, IosSources.swiftFiles()))
    }

    @Composable
    private fun About(onCheckUpdate: (() -> Unit)?) = PopupAPropos.AboutBody(
        updateResult = null,
        updateChecking = false,
        onCheckUpdate = onCheckUpdate,
        onOpenUri = {},
        onLicences = {},
        onWatchAlone = {},
    )

    private fun DesignHarness.Result.texts() = textLayouts.map { it.layoutInput.text.text }

    /** iOS passes no action, because it has no source of releases. */
    @Test
    fun aboutShowsNoUpdateRowWithoutAnUpdateCheck() {
        val without = DesignHarness.render("about-without-update-check", 375, heightDp = 812) { About(onCheckUpdate = null) }.texts()
        assertFalse("Check for updates" in without, "$without")
        assertTrue("Watch alone" in without, "$without")
    }

    @Test
    fun aboutShowsTheUpdateRowWithAnUpdateCheck() {
        val with = DesignHarness.render("about-with-update-check", 375, heightDp = 812) { About(onCheckUpdate = {}) }.texts()
        assertTrue("Check for updates" in with, "$with")
    }

    @Test
    fun theDesktopAppHasAnUpdateCheck() {
        assertNotNull(latestRelease)
    }
}
