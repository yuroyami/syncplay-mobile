package app.player.resolver

import app.i18n.EnAppStrings
import app.player.kite.labelledStreamPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * The tests of this module run without the resolver module, as the Google Play app and the full
 * APK do. The lookup then finds nothing, and the app has no resolver.
 */
class NoLinkedResolverTest {

    @Test
    fun withoutTheResolverModuleTheAppHasNoResolver() {
        assertNull(linkedMediaResolver())
        assertSame(NoMediaResolver, mediaResolver)
        assertFalse(hasMediaResolver)
    }

    @Test
    fun withoutAResolverAStreamKeepsItsOwnAddress() {
        assertNull(labelledStreamPath("https://example.com/videoplayback?itag=18", "https://example.com/watch"))
        assertNull(mediaResolver.licences)
    }

    /** The settings text gets its list of sites from the resolver, so the strings name none. */
    @Test
    fun theSettingsTextTakesItsSitesFromTheResolver() {
        assertNull(mediaResolver.sites)
        assertEquals("A, B. Resolved on the device, nothing else installed.", EnAppStrings.settingMediaResolverDetail("A, B"))
    }
}
