package app.player.exo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The range requests of the video cache (contributed in #179). */
class ExoBufferAheadTest {
    @Test
    fun onlyAnExactPartialAnswerGivesTheFileLength() {
        assertEquals(100, rangeMediaLength(206, "bytes 0-0/100"))
        assertNull(rangeMediaLength(206, "bytes 10-10/100"))
        assertNull(rangeMediaLength(200, null))
        assertNull(rangeMediaLength(503, null))
    }

    @Test
    fun explicitRangesReplaceAnyOldRangeAndPreserveOtherHeaders() {
        assertEquals(
            mapOf("Authorization" to "Bearer token", "Range" to "bytes=4000000000-4000000007"),
            rangeRequestHeaders(mapOf("Authorization" to "Bearer token", "range" to "bytes=0-0"), 4_000_000_000, 8),
        )
        assertFailsWith<IllegalArgumentException> { rangeRequestHeaders(emptyMap(), 0, -1) }
        assertFailsWith<IllegalArgumentException> { rangeRequestHeaders(emptyMap(), Long.MAX_VALUE, 8) }
    }

    @Test
    fun chunksCoverTheBudgetWithoutOverlap() {
        assertEquals(listOf(CacheRange(0, 8), CacheRange(8, 8), CacheRange(16, 4)), cacheRanges(20, chunkSize = 8))
    }

    @Test
    fun anEmptyResourceHasNoChunks() {
        assertEquals(emptyList(), cacheRanges(0))
    }

    @Test
    fun probeNeedsAnExactSingleBytePartialResponse() {
        assertEquals(100, contentRangeTotal("bytes 0-0/100"))
        assertNull(contentRangeTotal("bytes 0-99/100"))
        assertNull(contentRangeTotal("bytes */100"))
        assertNull(contentRangeTotal("bytes 0-0/*"))
    }

    @Test
    fun everyChunkMustMatchTheRequestedRange() {
        assertTrue(matchesContentRange("bytes 8-15/100", 8, 8))
        assertFalse(matchesContentRange("bytes 0-7/100", 8, 8))
        assertFalse(matchesContentRange("bytes 8-14/100", 8, 8))
        assertFalse(matchesContentRange("bytes 8-15/15", 8, 8))
    }
}
