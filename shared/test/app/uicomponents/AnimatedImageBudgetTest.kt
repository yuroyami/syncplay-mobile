package app.uicomponents

import app.uicomponents.AnimatedImageBudget.MAX_DECODED_BYTES
import app.uicomponents.AnimatedImageBudget.MAX_FULL_DECODE_BYTES
import app.uicomponents.AnimatedImageBudget.MIN_EDGE_PX
import app.uicomponents.AnimatedImageBudget.Plan
import app.uicomponents.AnimatedImageBudget.plan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimatedImageBudgetTest {
    @Test
    fun aSmallAnimationKeepsItsSizeAndEveryFrame() {
        assertEquals(Plan(200, 150, 30), plan(200, 150, frameCount = 30))
    }

    @Test
    fun aLargeImageShrinksToTheTileEdgeOnItsShortSide() {
        assertEquals(Plan(384, 256, 1), plan(1200, 800, frameCount = 1))
    }

    @Test
    fun aLongAnimationShrinksUntilItsFramesFitTheBudget() {
        val plan = plan(480, 480, frameCount = 50)!!
        assertEquals(50, plan.frames)
        // Rounding to whole pixels may pass the budget by a hair.
        assertTrue(plan.frames.toLong() * plan.width * plan.height * 4 <= MAX_DECODED_BYTES * 101 / 100)
        assertTrue(plan.width < 256)
    }

    /** A long GIF of the small size of the GIF service keeps the smallest edge and drops its last frames. */
    @Test
    fun aVeryLongAnimationKeepsTheSmallestEdgeAndDecodesFewerFrames() {
        val plan = plan(220, 165, frameCount = 400)!!
        assertEquals(MIN_EDGE_PX, plan.height)
        assertTrue(plan.frames in 150 until 400, "frames: ${plan.frames}")
        assertTrue(plan.frames.toLong() * plan.width * plan.height * 4 <= MAX_DECODED_BYTES)
    }

    /** ImageKodec holds every frame at full size before it scales them, so the frame count bounds that. */
    @Test
    fun theFullSizeFramesOfOneDecodeStayUnderTheirBudget() {
        val plan = plan(1500, 1500, frameCount = 100)!!
        assertTrue(plan.frames.toLong() * 1500 * 1500 * 4 <= MAX_FULL_DECODE_BYTES, "frames: ${plan.frames}")
        assertTrue(plan.frames >= 1)
    }

    @Test
    fun overTheLimitsIsRefused() {
        assertNull(plan(4000, 4000, frameCount = 1), "too many pixels in one frame")
        assertNull(plan(0, 100, frameCount = 1), "no size")
        assertNull(plan(100, 100, frameCount = 0), "no frame")
    }

    @Test
    fun theMemoryCacheScalesWithThePhoneUpToItsCap() {
        val mib = 1024L * 1024
        // A phone with a memory class of 256 MiB gets an eighth of it.
        assertEquals(32 * mib, AnimatedImageBudget.memoryCacheBytes(256 * mib / 8))
        assertEquals(AnimatedImageBudget.MEMORY_CACHE_BYTES, AnimatedImageBudget.memoryCacheBytes(4096 * mib / 8), "a big phone stops at the cap")
        assertEquals(AnimatedImageBudget.MIN_MEMORY_CACHE_BYTES, AnimatedImageBudget.memoryCacheBytes(0), "a platform that reports nothing still keeps a few images")
    }

    @Test
    fun aGifWithoutALoopBlockLoopsLikeInChatApps() {
        assertEquals(0L, chatLoopCount(io.github.yuroyami.imagekodec.ImageFormat.GIF, 1L))
        assertEquals(3L, chatLoopCount(io.github.yuroyami.imagekodec.ImageFormat.GIF, 3L), "an explicit count stays")
        assertEquals(1L, chatLoopCount(io.github.yuroyami.imagekodec.ImageFormat.WEBP, 1L), "other formats keep their count")
    }

    @Test
    fun aPhoneWithLittleMemoryDecodesFewerFullSizeFrames() {
        val mib = 1024L * 1024
        assertEquals(16 * mib, AnimatedImageBudget.fullDecodeBytes(8 * mib), "a small share still decodes")
        assertEquals(32 * mib, AnimatedImageBudget.fullDecodeBytes(32 * mib))
        assertEquals(MAX_FULL_DECODE_BYTES, AnimatedImageBudget.fullDecodeBytes(512 * mib))
        // A 640 by 360 frame is 900 KiB at full size: 48 MiB holds 54 of them, 16 MiB holds 18.
        assertEquals(54, plan(640, 360, frameCount = 300)!!.frames)
        assertEquals(18, plan(640, 360, frameCount = 300, fullDecodeBytes = AnimatedImageBudget.fullDecodeBytes(8 * mib))!!.frames)
    }
}
