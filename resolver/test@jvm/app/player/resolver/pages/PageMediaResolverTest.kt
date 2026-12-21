package app.player.resolver.pages

import app.player.resolver.hasMediaResolver
import app.player.resolver.mediaResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** What the media resolver of the desktop app and the exoOnly APK says about a link, before any network request. */
class PageMediaResolverTest {

    @Test
    fun itRecognisesTheLinkFormsOfYouTube() {
        val links = listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://m.youtube.com/watch?list=PL1&v=dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
            "https://youtu.be/dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ",
            "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
        )
        for (link in links) assertTrue(PageMediaResolver.recognises(link), link)
    }

    @Test
    fun itRecognisesTheOtherSitesByTheirHost() {
        val links = listOf(
            "https://soundcloud.com/artist/track",
            "https://artist.bandcamp.com/track/song",
            "https://media.ccc.de/v/talk",
        )
        for (link in links) assertTrue(PageMediaResolver.recognises(link), link)
    }

    @Test
    fun itDoesNotRecogniseAnotherSite() {
        val links = listOf(
            "https://example.com/watch?v=dQw4w9WgXcQ",
            // A page of the site that is not a video.
            "https://www.youtube.com/feed/library",
            "",
        )
        for (link in links) assertFalse(PageMediaResolver.recognises(link), link)
    }

    @Test
    fun theVideoIdComesOutOfTheLink() {
        assertEquals("dQw4w9WgXcQ", extractYtId("https://youtu.be/dQw4w9WgXcQ?t=42"))
        assertEquals(null, extractYtId("https://soundcloud.com/artist/track"))
    }

    @Test
    fun itNamesItsSitesForTheSettingsPage() {
        assertEquals("YT, SoundCloud, PeerTube, Bandcamp, media.ccc.de", PageMediaResolver.sites)
    }

    @Test
    fun theTrustedDomainsStartWithItsVideoSite() {
        assertEquals("youtube.com\nyoutu.be", PageMediaResolver.defaultTrustedDomains)
    }

    /** The shared module finds the resolver by its class name. This fails when the two names differ. */
    @Test
    fun theSharedModuleFindsIt() {
        assertSame(PageMediaResolver, mediaResolver)
        assertTrue(hasMediaResolver)
    }
}
