package app.player.resolver.pages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The label of a resolved YouTube stream. It stays the same for the same video and format, so the
 * visualizer finds the study that it already made of a song.
 */
class YouTubeStreamLabelTest {

    @Test
    fun aYouTubeFileStreamIsLabelledByVideoAndFormat() {
        val stream = "https://rr2---sn-abc.googlevideo.com/videoplayback?expire=1&itag=18&source=youtube"
        assertEquals("youtube:dQw4w9WgXcQ/18", youTubeStreamLabel(stream, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("youtube:dQw4w9WgXcQ/140", youTubeStreamLabel("https://rr2---sn-abc.googlevideo.com/videoplayback?itag=140", "https://youtu.be/dQw4w9WgXcQ"))
    }

    @Test
    fun anythingElseKeepsItsOwnAddress() {
        val watch = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        // A live stream's manifest, another host, no page link, no format, a page that is not YouTube.
        assertNull(youTubeStreamLabel("https://manifest.googlevideo.com/api/manifest/hls_variant/id/1", watch))
        assertNull(youTubeStreamLabel("https://example.com/videoplayback?itag=18", watch))
        assertNull(youTubeStreamLabel("https://rr2---sn-abc.googlevideo.com/videoplayback?itag=18", null))
        assertNull(youTubeStreamLabel("https://rr2---sn-abc.googlevideo.com/videoplayback?expire=1", watch))
        assertNull(youTubeStreamLabel("https://rr2---sn-abc.googlevideo.com/videoplayback?itag=18", "https://soundcloud.com/a/b"))
    }
}
