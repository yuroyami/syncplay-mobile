package app.player.resolver

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** The resolver of an app that has none (the store apps and the web app): every link stays as it is. */
class NoMediaResolverTest {

    private val pageLink = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"

    @Test
    fun itRecognisesNoLink() {
        assertFalse(NoMediaResolver.recognises(pageLink))
        assertFalse(NoMediaResolver.recognises("https://soundcloud.com/artist/track"))
    }

    @Test
    fun itResolvesNothing() = runTest {
        assertNull(NoMediaResolver.resolve(pageLink))
    }

    @Test
    fun itTrustsNoSiteFromTheStart() {
        assertEquals("", NoMediaResolver.defaultTrustedDomains)
    }
}
