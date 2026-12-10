package app.player.exo

import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.text.SubtitleParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The window of the video cache (contributed in #179) and its limits. */
class ExoRollingCacheTest {
    @Test
    fun windowShiftsAtTheStartAndEndInsteadOfWastingHalfItsDuration() {
        assertEquals(CacheTimeWindow(0, 300_000), cacheTimeWindow(0, 1_200_000))
        assertEquals(CacheTimeWindow(450_000, 750_000), cacheTimeWindow(600_000, 1_200_000))
        assertEquals(CacheTimeWindow(900_000, 1_200_000), cacheTimeWindow(1_199_000, 1_200_000))
        assertEquals(CacheTimeWindow(0, 60_000), cacheTimeWindow(30_000, 60_000))
    }

    private fun seekMap(durationMs: Long = 1_200_000, bytesAt: (Long) -> Long): SeekMap = object : SeekMap {
        override fun isSeekable() = true
        override fun getDurationUs() = durationMs * 1000
        override fun getSeekPoints(timeUs: Long) = SeekMap.SeekPoints(SeekPoint(timeUs, bytesAt(timeUs / 1000)))
    }

    @Test
    fun theSameTimeWindowUsesMoreBytesInHighBitrateScenes() {
        val index = assertNotNull(
            RollingCacheIndex.from(seekMap { if (it <= 600_000) it * 100 else 60_000_000 + (it - 600_000) * 400 }),
        )
        val low = assertNotNull(index.range(300_000, 300_000_000, Long.MAX_VALUE))
        val high = assertNotNull(index.range(900_000, 300_000_000, Long.MAX_VALUE))
        assertEquals(15_000_000, low.start)
        assertEquals(120_000_000, high.start)
        assertTrue(high.length > low.length * 3)
    }

    @Test
    fun aHighBitrateWindowShrinksToTheSafetyBudgetAroundThePlayhead() {
        val index = assertNotNull(RollingCacheIndex.from(seekMap { it * 10_000 }))
        val range = assertNotNull(index.range(600_000, 12_000_000_000, 100_000_000))
        assertEquals(100_000_000, range.length)
        assertTrue(index.position(600_000) in range.start until range.start + range.length)
    }

    @Test
    fun movingTheWindowEvictsOldMediaButPreservesContainerMetadata() {
        val window = CacheRange(100_000_000, 30_000_000)
        assertFalse(keepCacheSpan(50_000_000, 1_000_000, window, 500_000_000))
        assertTrue(keepCacheSpan(110_000_000, 1_000_000, window, 500_000_000))
        assertTrue(keepCacheSpan(0, 1_000_000, window, 500_000_000))
        assertTrue(keepCacheSpan(499_000_000, 1_000_000, window, 500_000_000))
    }

    @Test
    fun overlappingMetadataAndMediaRequestsAreMergedBeforeDownloading() {
        val ranges = rollingCacheRanges(CacheRange(0, 20_000_000), 10_000_000, 21_000_000).sortedBy { it.start }
        assertEquals(0, ranges.first().start)
        assertEquals(21_000_000, ranges.sumOf { it.length })
        assertTrue(ranges.zipWithNext().all { (left, right) -> left.start + left.length == right.start })
    }

    @Test
    fun theRangeAtThePlayheadComesFirst() {
        val ranges = rollingCacheRanges(CacheRange(100_000_000, 40_000_000), 120_000_000, 500_000_000)
        assertTrue(120_000_000 in ranges.first().start until ranges.first().start + ranges.first().length)
    }

    @Test
    fun anUnseekableStreamDoesNotGetAnInventedByteWindow() {
        assertNull(RollingCacheIndex.from(SeekMap.Unseekable(1_200_000_000)))
    }

    @Test
    fun theCacheSizeFollowsTheQuotaAndTheFreeSpace() {
        val mib = 1024L * 1024L
        assertEquals(2048 * mib, cacheCapBytes(null, 100_000 * mib))
        assertEquals(500 * mib, cacheCapBytes(500 * mib, 100_000 * mib))
        assertEquals(300 * mib, cacheCapBytes(null, 1_200 * mib))
        // Below 256 MiB the cache is off.
        assertNull(cacheCapBytes(200 * mib, 100_000 * mib))
        assertNull(cacheCapBytes(null, 1_000 * mib))
    }

    @Test
    fun aFailingFillWaitsLongerEachTimeThenStops() {
        assertEquals(listOf(10_000L, 30_000L, 60_000L, null), (1..4).map(::fillRetryDelayMs))
    }

    @Test
    fun theSeekMapWrapperPassesEverySettingOn() {
        val calls = mutableListOf<String>()
        val inner = object : Extractor {
            override fun sniff(input: ExtractorInput) = false
            override fun init(output: ExtractorOutput) = Unit
            override fun read(input: ExtractorInput, seekPosition: PositionHolder) = Extractor.RESULT_END_OF_INPUT
            override fun seek(position: Long, timeUs: Long) = Unit
            override fun release() = Unit
        }
        val delegate = object : ExtractorsFactory {
            @Suppress("OVERRIDE_DEPRECATION")
            override fun experimentalSetTextTrackTranscodingEnabled(enabled: Boolean) = apply { calls += "transcode $enabled" }
            override fun setSubtitleParserFactory(factory: SubtitleParser.Factory) = apply { calls += "parser" }
            override fun setParseHagcMetadata(parse: Boolean) = apply { calls += "hagc $parse" }
            override fun createExtractors() = arrayOf<Extractor>(inner)
        }
        val wrapper = SeekMapReportingExtractors(delegate) {}
        assertSame(wrapper, wrapper.experimentalSetTextTrackTranscodingEnabled(true))
        wrapper.setSubtitleParserFactory(SubtitleParser.Factory.UNSUPPORTED)
        wrapper.setParseHagcMetadata(true)
        assertEquals(listOf("transcode true", "parser", "hagc true"), calls)
        // The player checks the real extractor type, for example to treat MP3 streams apart.
        assertSame(inner, wrapper.createExtractors().single().underlyingImplementation)
    }
}
