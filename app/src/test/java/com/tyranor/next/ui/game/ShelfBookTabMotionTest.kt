package com.tyranor.next.ui.game

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShelfBookTabMotionTest {
    @Test
    fun evenTheEarliestExitAndLatestGlyphOverlapWithBoundedFrameDeltas() {
        for (millis in 0..BOOK_TAB_SWAP_MILLIS) {
            val p = progress(millis)
            val exit = shelfBookTabExitingContainerAlpha(p, enhanced = true, isTransitioning = true)
            val enter = shelfBookTabEnteringContainerAlpha(p, enhanced = true)
            val oldInk = exit * shelfBookTabExitingRowAlpha(p, order = 0, isTransitioning = true)
            val newInk = enter * shelfBookTabCharPhase(p, Int.MAX_VALUE, 11, 12, subDelay = 0.16f)
            assertTrue("Ink coverage at ${millis}ms is ${oldInk + newInk}", oldInk + newInk >= 0.33f)

            val next = progress(millis + 8)
            val nextExit = shelfBookTabExitingContainerAlpha(next, enhanced = true, isTransitioning = true)
            val nextEnter = shelfBookTabEnteringContainerAlpha(next, enhanced = true)
            assertTrue("Old page jump at ${millis}ms", abs(exit - nextExit) <= 0.23f)
            assertTrue("New page jump at ${millis}ms", abs(enter - nextEnter) <= 0.23f)
            assertTrue(abs(shelfBookTabPlainInkAlpha(p) - shelfBookTabPlainInkAlpha(next)) <= 0.25f)
            for (order in 0..6) {
                val row = exit * shelfBookTabExitingRowAlpha(p, order, isTransitioning = true)
                val nextRow = nextExit * shelfBookTabExitingRowAlpha(next, order, isTransitioning = true)
                assertTrue("Old ink jump at ${millis}ms, row $order", abs(row - nextRow) <= 0.25f)
                val block = enter * shelfBookTabRevealPhase(p, order)
                val nextBlock = nextEnter * shelfBookTabRevealPhase(next, order)
                assertTrue("Block jump at ${millis}ms, row $order", abs(block - nextBlock) <= 0.23f)
                for (index in 0..11) {
                    val glyph = enter * shelfBookTabCharPhase(p, order, index, 12) * shelfBookTabSegmentInkAlpha(p)
                    val nextGlyph = nextEnter * shelfBookTabCharPhase(next, order, index, 12) * shelfBookTabSegmentInkAlpha(next)
                    assertTrue("Glyph jump at ${millis}ms, row $order", abs(glyph - nextGlyph) <= 0.25f)
                }
            }
        }
    }

    @Test
    fun longPagesUseTheLastStaggerTierAndConvergeOnTime() {
        val last = Int.MAX_VALUE
        for (millis in 0..BOOK_TAB_SWAP_MILLIS step 4) {
            val p = progress(millis)
            assertEquals(shelfBookTabRowExitPhase(p, 6), shelfBookTabRowExitPhase(p, last), 0f)
            assertEquals(shelfBookTabRevealPhase(p, 6), shelfBookTabRevealPhase(p, last), 0f)
            assertEquals(shelfBookTabLeaderPhase(p, 6), shelfBookTabLeaderPhase(p, last), 0f)
            assertEquals(
                shelfBookTabCharPhase(p, 6, 11, 12, 0.16f),
                shelfBookTabCharPhase(p, last, last - 1, last, 5f),
                0.0001f,
            )
        }

        assertEquals(0f, shelfBookTabEnteringContainerAlpha(progress(64), enhanced = true), 0.0001f)
        assertTrue(shelfBookTabRevealPhase(progress(80), 0) > 0f)
        assertEquals(1f, shelfBookTabRowExitPhase(progress(166), last), 0.0001f)
        assertEquals(0f, shelfBookTabExitingRowAlpha(progress(174), last, true), 0.0001f)
        assertEquals(0f, shelfBookTabExitingContainerAlpha(progress(174), true, true), 0.0001f)
        assertEquals(1f, shelfBookTabLeaderPhase(progress(244), last), 0.0001f)
        assertEquals(1f, shelfBookTabCharPhase(progress(256), last, 11, 12, 0.16f), 0.0001f)
        assertEquals(1f, shelfBookTabRevealPhase(progress(260), last, 0.16f), 0.0001f)
        assertTrue(shelfBookTabPlainInkAlpha(progress(266)) >= 0.90f)
        assertEquals(1f, shelfBookTabPlainInkAlpha(progress(272)), 0.0001f)
        assertEquals(0f, shelfBookTabSegmentInkAlpha(progress(292)), 0.0001f)
    }

    @Test
    fun directionUsesOrdinalAndDriftIsFourDpInOppositeDirections() {
        for (from in ShelfBookTab.entries) {
            for (to in ShelfBookTab.entries - from) {
                val direction = if (to.ordinal > from.ordinal) 1f else -1f
                assertEquals(direction, shelfBookTabDirection(from, to), 0f)
                assertEquals(4.dp * direction, shelfBookTabDrift(direction, ShelfBookTabRole.Entering))
                assertEquals(-4.dp * direction, shelfBookTabDrift(direction, ShelfBookTabRole.Exiting))
            }
        }
    }

    @Test
    fun ordinaryModeAlsoOverlapsAndTheIndicatorSettlesWithinItsTimeline() {
        for (millis in 0..BOOK_TAB_ORDINARY_MILLIS) {
            val p = millis.toFloat() / BOOK_TAB_ORDINARY_MILLIS
            val exit = shelfBookTabExitingContainerAlpha(p, enhanced = false, isTransitioning = true)
            val enter = shelfBookTabEnteringContainerAlpha(p, enhanced = false)
            assertTrue("Ordinary coverage at ${millis}ms", exit + enter > 0.45f)
        }
        val spring = BOOK_TAB_INDICATOR_SPRING.vectorize(Float.VectorConverter)
        val duration = spring.getDurationNanos(AnimationVector1D(0f), AnimationVector1D(4f), AnimationVector1D(0f))
        assertTrue("Indicator duration was ${duration / 1_000_000}ms", duration <= BOOK_TAB_ORDINARY_MILLIS * 1_000_000L)
    }

    @Test
    fun rapidRetargetAndReversalRetainDrawnLayersWhileWaitingForLayout() = runTest {
        val scope = CoroutineScope(coroutineContext + object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(16)
                return onFrame(testScheduler.currentTime * 1_000_000L)
            }
        })
        val motion = ShelfBookTabMotion(scope, enhanced = true, initial = ShelfBookTab.About)
        val about = motion.layers.single()
        about.laidOut.complete(Unit)
        motion.switchTo(ShelfBookTab.Guide, animate = true)
        val guide = motion.layers.last()
        advanceTimeBy(100)
        assertEquals(0f, motion.progress.value, 0f)
        assertEquals(1f, about.opacity, 0f)
        assertEquals(0f, guide.opacity, 0f)
        assertEquals(ShelfBookTab.About.ordinal.toFloat(), motion.indicator.value, 0f)
        guide.laidOut.complete(Unit)
        runCurrent()
        advanceTimeBy(17)
        assertEquals(0f, motion.progress.value, 0f)
        advanceTimeBy(120)
        assertTrue(guide.opacity > 0f)
        assertTrue(about.offset < 0.dp)

        val originalFrames = motion.layers.map { Triple(it.opacity, it.progress, it.offset) }
        motion.switchTo(ShelfBookTab.Notes, animate = true)
        val notes = motion.layers.last()
        advanceTimeBy(80)
        assertEquals(originalFrames, motion.layers.take(2).map { Triple(it.opacity, it.progress, it.offset) })
        assertEquals(0f, notes.opacity, 0f)

        motion.switchTo(ShelfBookTab.About, animate = true)
        assertSame(about, motion.layers.first())
        assertEquals(originalFrames.first(), Triple(about.opacity, about.progress, about.offset))
        advanceUntilIdle()
        assertSame(about, motion.layers.single())
        assertEquals(1f, about.opacity, 0f)
        assertEquals(0.dp, about.offset)
        assertEquals(ShelfBookTabRole.Entering, about.role)
        assertFalse(motion.isTransitioning)
        assertEquals(ShelfBookTab.About.ordinal.toFloat(), motion.indicator.value, 0f)

        motion.switchTo(ShelfBookTab.Manage, animate = false)
        assertEquals(ShelfBookTab.Manage, motion.layers.single().tab)
        assertFalse(motion.isTransitioning)
        assertEquals(ShelfBookTab.Manage.ordinal.toFloat(), motion.indicator.value, 0f)
    }

    private fun progress(millis: Int): Float = millis.toFloat() / BOOK_TAB_SWAP_MILLIS
}
