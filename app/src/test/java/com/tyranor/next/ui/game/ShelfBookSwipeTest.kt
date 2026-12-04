package com.tyranor.next.ui.game

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import com.tyranor.next.ui.common.AppDialogSpec
import com.tyranor.next.ui.game.ShelfBookSwipeAction.Close
import com.tyranor.next.ui.game.ShelfBookSwipeAction.SwitchTab
import com.tyranor.next.ui.game.ShelfBookSwipeAction.TurnBack
import com.tyranor.next.ui.game.ShelfBookSwipeRegion.Leaf
import com.tyranor.next.ui.game.ShelfBookSwipeRegion.Single
import com.tyranor.next.ui.game.ShelfBookSwipeRegion.SpreadLeft
import com.tyranor.next.ui.game.ShelfBookSwipeRegion.SpreadRight
import com.tyranor.next.ui.game.ShelfBookTab.About
import com.tyranor.next.ui.game.ShelfBookTab.Contents
import com.tyranor.next.ui.game.ShelfBookTab.Guide
import com.tyranor.next.ui.game.ShelfBookTab.Manage
import com.tyranor.next.ui.game.ShelfBookTab.Notes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.nextDown
import kotlin.math.nextUp

@OptIn(ExperimentalCoroutinesApi::class)
class ShelfBookSwipeTest {
    @Test
    fun singlePageContentsClosesRightAndAdvancesLeft() {
        assertEquals(Close, swipe(Single, Contents, rightward = true))
        assertEquals(SwitchTab(About), swipe(Single, Contents, rightward = false))
    }

    @Test
    fun singlePageMovesOneTabAtATimeAndStopsAtManage() {
        assertEquals(SwitchTab(Contents), swipe(Single, About, rightward = true))
        assertEquals(SwitchTab(Guide), swipe(Single, About, rightward = false))
        assertEquals(SwitchTab(About), swipe(Single, Guide, rightward = true))
        assertEquals(SwitchTab(Notes), swipe(Single, Guide, rightward = false))
        assertEquals(SwitchTab(Guide), swipe(Single, Notes, rightward = true))
        assertEquals(SwitchTab(Manage), swipe(Single, Notes, rightward = false))
        assertEquals(SwitchTab(Notes), swipe(Single, Manage, rightward = true))
        assertNull(swipe(Single, Manage, rightward = false))
    }

    @Test
    fun spreadLeftSwipesAmongFourTabsAndCanCloseFromPreface() {
        assertEquals(Close, swipe(SpreadLeft, About, rightward = true))
        assertEquals(SwitchTab(Guide), swipe(SpreadLeft, About, rightward = false))
        assertEquals(SwitchTab(About), swipe(SpreadLeft, Guide, rightward = true))
        assertEquals(SwitchTab(Notes), swipe(SpreadLeft, Guide, rightward = false))
        assertEquals(SwitchTab(Guide), swipe(SpreadLeft, Notes, rightward = true))
        assertEquals(SwitchTab(Manage), swipe(SpreadLeft, Notes, rightward = false))
        assertEquals(SwitchTab(Notes), swipe(SpreadLeft, Manage, rightward = true))
        assertNull(swipe(SpreadLeft, Manage, rightward = false))
        assertNull(swipe(SpreadLeft, Contents, rightward = true))
    }

    @Test
    fun spreadRightKeepsContentsAndClosesRegardlessOfLeftSelection() {
        for (selection in listOf(null, Manage)) {
            assertEquals(Close, swipe(SpreadRight, selection, rightward = true))
            assertNull(swipe(SpreadRight, selection, rightward = false))
        }
    }

    @Test
    fun regionsWithTabsRequireAnActiveTab() {
        for (region in listOf(Single, SpreadLeft)) {
            assertNull(swipe(region, null, rightward = true))
            assertNull(swipe(region, null, rightward = false))
        }
    }

    @Test
    fun openLeafOnlyAcceptsRightSwipeToTurnBack() {
        assertEquals(TurnBack, shelfBookSwipeAction(Leaf, null, rightward = true, leafOpen = true))
        assertNull(shelfBookSwipeAction(Leaf, null, rightward = false, leafOpen = true))
        assertNull(swipe(Leaf, null, rightward = true))
        for (region in listOf(Single, SpreadLeft, SpreadRight)) {
            assertNull(shelfBookSwipeAction(region, About, rightward = true, leafOpen = true))
            assertNull(shelfBookSwipeAction(region, About, rightward = false, leafOpen = true))
        }
    }

    @Test
    fun verticalDiagonalAndBelowSlopMovementCannotClaimSwipe() {
        assertFalse(shelfBookIsHorizontal(x = 7f, y = 0f, slop = 8f))
        assertFalse(shelfBookIsHorizontal(x = 9f, y = 45f, slop = 8f))
        assertFalse(shelfBookIsHorizontal(x = -12f, y = 10f, slop = 8f))
        assertTrue(shelfBookIsHorizontal(x = 16f, y = -8f, slop = 8f))
        assertTrue(shelfBookIsHorizontal(x = -16f, y = 8f, slop = 8f))
    }

    @Test
    fun horizontalSwipeIncludesBothThresholdsAndRequiresPositiveFiniteSlop() {
        assertTrue(shelfBookIsHorizontal(x = -8f, y = 0f, slop = 8f))
        assertFalse(shelfBookIsHorizontal(x = 8f.nextDown(), y = 0f, slop = 8f))
        assertTrue(shelfBookIsHorizontal(x = 12.5f, y = -10f, slop = 8f))
        assertFalse(shelfBookIsHorizontal(x = 12.5f.nextDown(), y = -10f, slop = 8f))
        for (slop in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse("slop=$slop", shelfBookIsHorizontal(x = 16f, y = 0f, slop = slop))
        }
    }

    @Test
    fun singlePointerMoveAndReleaseDoNotCancelSwipe() {
        val original = PointerId(1)
        for (pressed in listOf(true, false)) {
            assertFalse(shelfBookHasOtherPressedPointer(listOf(pointerChange(original, pressed)), original))
        }
    }

    @Test
    fun otherPressedPointerCancelsSwipeEvenWhenOriginalLifts() {
        val original = PointerId(1)
        val secondDown = pointerChange(PointerId(2), pressed = true, previousPressed = false)
        val secondHeld = pointerChange(PointerId(2), pressed = true)
        assertTrue(shelfBookHasOtherPressedPointer(listOf(pointerChange(original, pressed = true), secondDown), original))
        assertTrue(shelfBookHasOtherPressedPointer(listOf(pointerChange(original, pressed = false), secondHeld), original))
    }

    @Test
    fun releasedOtherPointerDoesNotBlockOriginalPointer() {
        val original = PointerId(1)
        val secondUp = pointerChange(PointerId(2), pressed = false)
        for (pressed in listOf(true, false)) {
            assertFalse(shelfBookHasOtherPressedPointer(listOf(pointerChange(original, pressed), secondUp), original))
        }
    }

    @Test
    fun bookWidePointerTrackingKeepsGestureCancelledUntilNextTouchSequence() {
        val pointers = ShelfBookSwipePointers()
        val original = PointerId(1)
        val second = PointerId(2)
        pointers.update(listOf(pointerChange(original, pressed = true, previousPressed = false)))
        assertFalse(pointers.cancelled)

        pointers.update(listOf(pointerChange(original, pressed = true), pointerChange(second, pressed = true, previousPressed = false)))
        assertTrue(pointers.cancelled)
        pointers.update(listOf(pointerChange(original, pressed = true), pointerChange(second, pressed = false)))
        pointers.update(listOf(pointerChange(original, pressed = true)))
        assertTrue(pointers.cancelled)
        pointers.update(listOf(pointerChange(original, pressed = false)))
        assertTrue(pointers.cancelled)

        pointers.update(listOf(pointerChange(original, pressed = true, previousPressed = false)))
        assertFalse(pointers.cancelled)
    }

    @Test
    fun tabSwipeCommitsOnDistanceOrForwardFlickButNotOnReversal() {
        assertFalse(shelfBookTabSwipeCommits(distance = 16f, velocity = 0f, span = 300f, slop = 8f))
        assertTrue(shelfBookTabSwipeCommits(distance = 32f, velocity = 0f, span = 300f, slop = 8f))
        assertTrue(shelfBookTabSwipeCommits(distance = 16f, velocity = 900f, span = 300f, slop = 8f))
        assertFalse(shelfBookTabSwipeCommits(distance = -16f, velocity = 900f, span = 300f, slop = 8f))
    }

    @Test
    fun tabSwipeDistanceAndVelocityThresholdsDistinguishEquality() {
        val slop = 8f
        val span = 300f
        val speed = span * 1.4f
        assertTrue(shelfBookTabSwipeCommits(3f * slop, 0f, span, slop))
        assertFalse(shelfBookTabSwipeCommits((3f * slop).nextDown(), 0f, span, slop))

        assertFalse(shelfBookTabSwipeCommits(slop, speed.nextUp(), span, slop))
        assertFalse(shelfBookTabSwipeCommits(slop.nextUp(), speed.nextDown(), span, slop))
        assertFalse(shelfBookTabSwipeCommits(slop.nextUp(), speed, span, slop))
        assertTrue(shelfBookTabSwipeCommits(slop.nextUp(), speed.nextUp(), span, slop))

        assertTrue(shelfBookTabSwipeCommits(32f, -speed, span, slop))
        assertFalse(shelfBookTabSwipeCommits(32f, (-speed).nextDown(), span, slop))
    }

    @Test
    fun tabSwipeRejectsInvalidSpanAndSlopEvenWhenTheDistanceQualifies() {
        for (invalid in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse("span=$invalid", shelfBookTabSwipeCommits(32f, 900f, invalid, 8f))
            assertFalse("slop=$invalid", shelfBookTabSwipeCommits(32f, 900f, 300f, invalid))
        }
        assertFalse(shelfBookTabSwipeCommits(Float.NaN, 900f, 300f, 8f))
        assertFalse(shelfBookTabSwipeCommits(32f, Float.NaN, 300f, 8f))
    }

    @Test
    fun coverAndPageCommitRequireProgressAndRejectFastReversalAndInvalidInputs() {
        assertTrue(shelfBookDragCommits(remaining = 0.5f, velocity = 0f))
        assertFalse(shelfBookDragCommits(remaining = 0.5f, velocity = 1.5f))
        assertTrue(shelfBookDragCommits(remaining = 1f.nextDown(), velocity = -1.5f))
        assertFalse(shelfBookDragCommits(remaining = 1f, velocity = -1.5f))
        assertFalse(shelfBookDragCommits(remaining = 1.2f, velocity = -1.5f))
        assertFalse(shelfBookDragCommits(remaining = Float.NaN, velocity = -1.5f))
        assertFalse(shelfBookDragCommits(remaining = 0.5f, velocity = Float.NaN))
    }

    @Test
    fun mainPageOwnsSwipeOnlyWhileItsRegionAndStateStillMatch() {
        assertTrue(ownsSwipe(Single))
        assertTrue(ownsSwipe(SpreadLeft))
        assertTrue(ownsSwipe(SpreadRight, leftInteractive = false))

        assertFalse(ownsSwipe(Single, leaving = true))
        assertFalse(ownsSwipe(Single, resumed = false))
        assertFalse(ownsSwipe(Single, leafOpen = true))
        assertFalse(ownsSwipe(Single, sameLeaf = false))
        assertFalse(ownsSwipe(Single, hasGhost = true))
        assertFalse(ownsSwipe(Single, isMorphing = true))
        assertFalse(ownsSwipe(Single, sameTab = false))
        assertFalse(ownsSwipe(Single, coverVisible = false))
        assertFalse(ownsSwipe(SpreadLeft, leftInteractive = false))
        assertFalse(ownsSwipe(Single, spread = true))
        assertFalse(ownsSwipe(SpreadLeft, spread = false))
        assertFalse(ownsSwipe(SpreadRight, spread = false))
    }

    @Test
    fun leafOwnsSwipeOnlyWhileItIsStillTheActiveLeaf() {
        assertTrue(ownsSwipe(Leaf))
        assertFalse(ownsSwipe(Leaf, leafOpen = false))
        assertFalse(ownsSwipe(Leaf, leafLeaving = true))
        assertFalse(ownsSwipe(Leaf, sameLeaf = false))
        assertFalse(ownsSwipe(Leaf, leaving = true))
        assertFalse(ownsSwipe(Leaf, resumed = false))
    }

    @Test
    fun disabledAnimatorsKeepCoverStillUntilACommittedRelease() = runTest {
        val motion = ShelfBookMotion(this, true, ShelfBookStage(), "book", false) { false }
        var dismissals = 0
        motion.dismissAction = { dismissals++ }

        motion.dragBy(delta = 55f, span = 100f)
        assertEquals(1f, motion.cover.value, 0f)
        motion.dragEnd(velocity = 0f, span = 100f, distance = 15f)
        assertFalse(motion.closing)
        motion.dragEnd(velocity = 0f, span = 100f, distance = 55f)
        assertEquals(1, dismissals)
    }

    @Test
    fun shortFlickClosesCoverWithOrWithoutAnimators() = runTest {
        for (animated in listOf(false, true)) {
            val motion = ShelfBookMotion(withBookFrameClock(), true, ShelfBookStage(), "book", false) { animated }
            var dismissals = 0
            motion.dismissAction = { dismissals++ }
            motion.dragBy(delta = 15f, span = 100f)
            assertEquals(if (animated) 0.85f else 1f, motion.cover.value, 0.0001f)

            motion.dragEnd(velocity = 600f, span = 100f, distance = 15f)

            assertTrue(motion.closing)
            assertEquals(if (animated) 0 else 1, dismissals)
            advanceUntilIdle()
            assertEquals(1, dismissals)
            if (animated) assertEquals(0f, motion.cover.value, 0f)
        }
    }

    @Test
    fun shortFlickTurnsBackOnlyTheTopLeafWithOrWithoutAnimators() = runTest {
        for (animated in listOf(false, true)) {
            val pages = ShelfBookPages(withBookFrameClock(), enhanced = true) { animated }
            val first = ShelfBookLeaf(null)
            val top = ShelfBookLeaf(null)
            pages.push(first)
            pages.push(top)
            advanceUntilIdle()
            pages.dragStart()
            pages.dragBy(delta = 15f, span = 100f)
            assertEquals(if (animated) 0.85f else 1f, first.turn.value, 0.0001f)

            pages.dragEnd(velocity = 600f, span = 100f, distance = 15f)

            if (animated) assertTrue(top.leaving) else assertEquals(listOf(first), pages.leaves)
            advanceUntilIdle()
            assertEquals(listOf(first), pages.leaves)
            assertEquals(0f, first.turn.value, 0f)
            assertEquals(1f, pages.toc.value, 0f)
        }
    }

    @Test
    fun slowDragTakenOverDuringReboundClosesCoverAndTurnsBackTopLeaf() = runTest {
        val scope = withBookFrameClock()
        val motion = ShelfBookMotion(scope, true, ShelfBookStage(), "book", false) { true }
        var dismissals = 0
        motion.dismissAction = { dismissals++ }
        val pages = ShelfBookPages(scope, enhanced = true) { true }
        val first = ShelfBookLeaf(null)
        val top = ShelfBookLeaf(null)
        pages.push(first)
        pages.push(top)
        advanceUntilIdle()

        motion.dragBy(delta = 30f, span = 100f)
        pages.dragStart()
        pages.dragBy(delta = 30f, span = 100f)
        motion.dragEnd(velocity = 0f, span = 100f, distance = 30f)
        pages.dragEnd(velocity = 0f, span = 100f, distance = 30f)
        assertFalse(motion.closing)
        assertFalse(top.leaving)
        assertEquals(0.70f, motion.cover.value, 0.0001f)
        assertEquals(0.70f, first.turn.value, 0.0001f)

        motion.dragBy(delta = 15f, span = 100f)
        pages.dragStart()
        pages.dragBy(delta = 15f, span = 100f)
        runCurrent()
        assertEquals(0.55f, motion.cover.value, 0.0001f)
        assertEquals(0.55f, first.turn.value, 0.0001f)

        motion.dragEnd(velocity = 0f, span = 100f, distance = 15f)
        pages.dragEnd(velocity = 0f, span = 100f, distance = 15f)
        assertTrue(motion.closing)
        assertTrue(top.leaving)
        advanceUntilIdle()
        assertEquals(1, dismissals)
        assertEquals(listOf(first), pages.leaves)
    }

    @Test
    fun shortSlowDragAndFastReversalRestoreCoverAndLeaf() = runTest {
        for (animated in listOf(false, true)) {
            val scope = withBookFrameClock()
            val motion = ShelfBookMotion(scope, true, ShelfBookStage(), "book", false) { animated }
            var dismissals = 0
            motion.dismissAction = { dismissals++ }
            val pages = ShelfBookPages(scope, enhanced = true) { animated }
            val leaf = ShelfBookLeaf(null)
            pages.push(leaf)
            advanceUntilIdle()

            for ((distance, velocity) in listOf(15f to 0f, 55f to -3_000f)) {
                motion.dragBy(distance, 100f)
                pages.dragStart()
                pages.dragBy(distance, 100f)
                motion.dragEnd(velocity, span = 100f, distance)
                pages.dragEnd(velocity, span = 100f, distance)
                advanceUntilIdle()

                assertFalse(motion.closing)
                assertEquals(0, dismissals)
                assertEquals(1f, motion.cover.value, 0f)
                assertEquals(listOf(leaf), pages.leaves)
                assertFalse(leaf.leaving)
                assertEquals(1f, pages.toc.value, 0f)
            }
        }
    }

    @Test
    fun dragBackToOrPastStartCannotCommitEvenWhenTheVisualTurnClampedAtAnEndpoint() = runTest {
        for (animated in listOf(false, true)) {
            val scope = withBookFrameClock()
            val motion = ShelfBookMotion(scope, true, ShelfBookStage(), "book", false) { animated }
            val pages = ShelfBookPages(scope, enhanced = true) { animated }
            val leaf = ShelfBookLeaf(null)
            pages.push(leaf)
            advanceUntilIdle()
            for (distance in listOf(-20f, 0f)) {
                pages.dragStart()
                for (delta in listOf(-150f, distance + 150f)) {
                    motion.dragBy(delta, span = 100f)
                    pages.dragBy(delta, span = 100f)
                }
                if (animated) {
                    assertEquals(0f, motion.cover.value, 0f)
                    assertEquals(0f, pages.toc.value, 0f)
                }

                motion.dragEnd(velocity = 900f, span = 100f, distance)
                pages.dragEnd(velocity = 900f, span = 100f, distance)
                advanceUntilIdle()

                assertFalse(motion.closing)
                assertEquals(1f, motion.cover.value, 0f)
                assertEquals(listOf(leaf), pages.leaves)
                assertEquals(1f, pages.toc.value, 0f)
            }
        }
    }

    @Test
    fun invalidReleaseInputRestoresCoverAndLeafWithoutDismissing() = runTest {
        val invalidFloats = listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        val releases = (listOf(0f, -100f) + invalidFloats).map { Triple(900f, it, 55f) } +
            invalidFloats.map { Triple(it, 100f, 55f) } +
            invalidFloats.map { Triple(900f, 100f, it) } +
            Triple(Float.MAX_VALUE, Float.MIN_VALUE, 55f)
        for (animated in listOf(false, true)) {
            val scope = withBookFrameClock()
            val motion = ShelfBookMotion(scope, true, ShelfBookStage(), "book", false) { animated }
            val pages = ShelfBookPages(scope, enhanced = true) { animated }
            val leaf = ShelfBookLeaf(null)
            pages.push(leaf)
            advanceUntilIdle()

            for ((velocity, span, distance) in releases) {
                motion.dragBy(delta = 55f, span = 100f)
                pages.dragStart()
                pages.dragBy(delta = 55f, span = 100f)
                motion.dragEnd(velocity, span, distance)
                pages.dragEnd(velocity, span, distance)
                advanceUntilIdle()

                assertFalse("velocity=$velocity, span=$span, distance=$distance", motion.closing)
                assertEquals(1f, motion.cover.value, 0f)
                assertEquals(listOf(leaf), pages.leaves)
                assertFalse(leaf.leaving)
                assertEquals(1f, pages.toc.value, 0f)
            }
        }
    }

    @Test
    fun nonDismissibleLeafRestoresTurnWithoutInvokingDismissOrBack() = runTest {
        for (animated in listOf(false, true)) {
            val pages = ShelfBookPages(withBookFrameClock(), enhanced = true) { animated }
            var dismissals = 0
            var backCalls = 0
            val leaf = dialogLeaf(dismissEnabled = false) { dismissals++ }
            leaf.onBack = { backCalls++ }
            pages.push(leaf)
            advanceUntilIdle()
            pages.dragStart()
            pages.dragBy(delta = 55f, span = 100f)

            pages.dragEnd(velocity = 900f, span = 100f, distance = 55f)
            advanceUntilIdle()

            assertEquals(0, dismissals)
            assertEquals(0, backCalls)
            assertFalse(leaf.leaving)
            assertEquals(listOf(leaf), pages.leaves)
            assertEquals(1f, pages.toc.value, 0f)
        }
    }

    @Test
    fun interceptedBackRestoresTurnAndRunsHandlerOnceWithoutDismissing() = runTest {
        for (animated in listOf(false, true)) {
            val pages = ShelfBookPages(withBookFrameClock(), enhanced = true) { animated }
            var dismissals = 0
            var backCalls = 0
            val leaf = dialogLeaf(dismissEnabled = true) { dismissals++ }
            leaf.onBack = { backCalls++ }
            pages.push(leaf)
            advanceUntilIdle()
            pages.dragStart()
            pages.dragBy(delta = 15f, span = 100f)

            pages.dragEnd(velocity = 900f, span = 100f, distance = 15f)
            pages.dragEnd(velocity = 900f, span = 100f, distance = 15f)
            advanceUntilIdle()

            assertEquals(0, dismissals)
            assertEquals(1, backCalls)
            assertFalse(leaf.leaving)
            assertEquals(listOf(leaf), pages.leaves)
            assertEquals(1f, pages.toc.value, 0f)
        }
    }

    private fun swipe(region: ShelfBookSwipeRegion, tab: ShelfBookTab?, rightward: Boolean): ShelfBookSwipeAction? =
        shelfBookSwipeAction(region, tab, rightward, leafOpen = false)

    private fun pointerChange(id: PointerId, pressed: Boolean, previousPressed: Boolean = true) = PointerInputChange(
        id = id,
        uptimeMillis = 16L,
        position = Offset(20f, 0f),
        pressed = pressed,
        pressure = 1f,
        previousUptimeMillis = 0L,
        previousPosition = Offset.Zero,
        previousPressed = previousPressed,
        isInitiallyConsumed = false,
    )

    private fun ownsSwipe(
        region: ShelfBookSwipeRegion,
        leaving: Boolean = false,
        resumed: Boolean = true,
        leafOpen: Boolean = region == Leaf,
        leafLeaving: Boolean = false,
        sameLeaf: Boolean = true,
        spread: Boolean = region == SpreadLeft || region == SpreadRight,
        hasGhost: Boolean = false,
        isMorphing: Boolean = false,
        sameTab: Boolean = true,
        coverVisible: Boolean = true,
        leftInteractive: Boolean = true,
    ): Boolean = shelfBookSwipeOwnsPage(
        region, leaving, resumed, leafOpen, leafLeaving, sameLeaf, spread, hasGhost, isMorphing, sameTab,
        coverVisible, leftInteractive,
    )

    private fun dialogLeaf(dismissEnabled: Boolean, onDismiss: () -> Unit) = ShelfBookLeaf(
        AppDialogSpec(
            onDismissRequest = onDismiss,
            title = {},
            text = {},
            confirmButton = {},
            dismissButton = null,
            buttonArrangement = Arrangement.End,
            textScrollEnabled = false,
            dismissEnabled = dismissEnabled,
            showButtonRow = false,
        ),
    )

    private fun TestScope.withBookFrameClock(): CoroutineScope = CoroutineScope(
        coroutineContext + object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(16)
                return onFrame(testScheduler.currentTime * 1_000_000L).also { Snapshot.sendApplyNotifications() }
            }
        },
    )
}
