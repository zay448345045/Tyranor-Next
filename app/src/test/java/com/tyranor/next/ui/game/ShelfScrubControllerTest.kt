package com.tyranor.next.ui.game

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.mutableStateOf
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.ui.common.motion.pagerBouncySnap
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架底部进度轨道拖动状态机与松手 Q 弹吸附速度测试。
 *
 * 锁定两类关键行为：
 * 1. 同帧末次拖动 + 松手时，迟到的拖动目标绝不会覆盖或抢占松手吸附；
 * 2. 松手初速按停顿时间衰减、按书架到站上限限幅，且逆向远离目标时不跨过 0.5 引发翻错书闪回。
 */
class ShelfScrubControllerTest {

    @Test
    fun finishAfterMovePreservesFinalMoveOnceAndRejectsLateMoves() {
        val state = ShelfScrubState()
        state.reset()
        assertTrue(state.moveTo(2.38f))
        assertTrue(state.finish(page = 2, velocityPagesPerSec = -4.0f))

        // 同帧抬手：仍能消费最后一帧拖动位置，随后立刻进入松手吸附
        assertEquals(2.38f, state.consumePendingTarget(), 1e-6f)
        assertTrue(state.consumePendingTarget().isNaN())
        assertTrue(state.finished)
        assertEquals(2, state.settlePage)
        assertEquals(-1.5f, state.settleVelocityPages, 1e-6f)

        // 松手后的任何迟到拖动坐标一律丢弃，绝不把书架重新拉回两本书中间
        assertFalse(state.moveTo(2.49f))
        assertTrue(state.consumePendingTarget().isNaN())
        assertFalse(state.finish(page = 3, velocityPagesPerSec = 0f))
        assertEquals(2, state.settlePage)
    }

    @Test
    fun rapidMovesConflateToLatestFiniteTargetAndResetStartsFreshGesture() {
        val state = ShelfScrubState()
        state.reset(initialTarget = 1.2f)
        assertTrue(state.moveTo(1.6f))
        assertTrue(state.moveTo(3.42f))
        assertFalse(state.moveTo(Float.NaN))
        assertFalse(state.moveTo(Float.POSITIVE_INFINITY))
        assertEquals(3.42f, state.consumePendingTarget(), 1e-6f)
        assertTrue(state.consumePendingTarget().isNaN())

        assertTrue(state.finish(page = 3, velocityPagesPerSec = 2.0f))
        state.reset()
        assertFalse(state.finished)
        assertTrue(state.pendingTarget.isNaN())
        assertTrue(state.moveTo(4.1f))
        assertEquals(4.1f, state.consumePendingTarget(), 1e-6f)
    }

    @Test
    fun releaseVelocityUsesPointerEventGapAndDropsAfterPause() {
        val lastMoveUptimeMs = 1_000L
        // 即使延后处理抬指，实际两次事件之间只过了 10ms。
        assertEquals(3.2f, resolveScrubReleaseVelocity(3.2f, lastMoveUptimeMs, upUptimeMs = 1_010L), 1e-6f)
        assertEquals(-2.5f, resolveScrubReleaseVelocity(-2.5f, lastMoveUptimeMs, upUptimeMs = 1_065L), 1e-6f)
        assertEquals(0f, resolveScrubReleaseVelocity(3.2f, lastMoveUptimeMs, upUptimeMs = 1_066L), 1e-6f)
        assertEquals(3.2f, resolveScrubReleaseVelocity(3.2f, lastMoveUptimeMs, upUptimeMs = 999L), 1e-6f)
        assertEquals(0f, resolveScrubReleaseVelocity(Float.NaN, lastMoveUptimeMs, upUptimeMs = 1_000L), 1e-6f)
    }

    @Test
    fun effectiveSettleVelocityKeepsBouncyMomentumWithoutOvershootingMidpoint() {
        // 滑向目标（2.65 -> 3）：保留限幅后的顺向速度（1.5 本/秒），提供 Q 弹冲过与回弹
        assertEquals(1.5f, effectiveScrubSettleVelocity(distancePages = 0.35f, velocityPagesPerSec = 6.0f), 1e-6f)
        assertEquals(-0.8f, effectiveScrubSettleVelocity(distancePages = -0.35f, velocityPagesPerSec = -0.8f), 1e-6f)

        // 几乎正好停在目标页上（3.02 仍在向右滑）：死区内保留微 Q 弹冲过再收回
        assertEquals(1.5f, effectiveScrubSettleVelocity(distancePages = -0.02f, velocityPagesPerSec = 4.0f), 1e-6f)

        // 2.48 还没过半但手指仍在向右移，要吸附回 2：逆向初速归零，防止冲过 2.5 闪到第 3 本
        assertEquals(0f, effectiveScrubSettleVelocity(distancePages = -0.48f, velocityPagesPerSec = 4.0f), 1e-6f)
        assertEquals(0f, effectiveScrubSettleVelocity(distancePages = 0.48f, velocityPagesPerSec = -4.0f), 1e-6f)
    }

    @Test
    fun blendVelocitySmoothsFiniteSamplesAndIgnoresInvalidValues() {
        val v1 = blendScrubVelocity(0f, 5f)
        assertEquals(2f, v1, 1e-6f)
        assertEquals(v1, blendScrubVelocity(v1, Float.NaN), 1e-6f)
        assertEquals(v1, blendScrubVelocity(v1, Float.NEGATIVE_INFINITY), 1e-6f)
    }

    @Test
    fun changedListRejectsBothPendingMovesAndAlreadyQueuedSettles() {
        val before = Any()
        val after = Any()
        val dragging = ShelfScrubState(before)
        val settling = ShelfScrubState(before)
        assertTrue(dragging.moveTo(6.4f))
        assertTrue(settling.finish(page = 6, velocityPagesPerSec = 1f))

        assertTrue(dragging.canWrite(before))
        assertFalse(dragging.canWrite(after))
        assertFalse(settling.canWrite(after))
        dragging.invalidate()
        assertFalse(dragging.finish(page = 6, velocityPagesPerSec = 1f))
        assertFalse(dragging.moveTo(4.2f))
        assertTrue(ShelfScrubState(after).canWrite(after))
    }

    @Test
    fun consecutiveRefreshesRecenterAnInterruptedTrackDragWhenInteractionResumes() = runTest {
        fun game(index: Int) = ScanGame(
            title = "Game $index",
            uri = "content://games/$index",
            engine = EngineType.KIRIKIRI,
            launchTarget = "data.xp3",
        )
        val original = List(6, ::game)
        var games = original
        var listVersion = Any()
        val pendingRecenter = mutableStateOf(false)
        val controller = ShelfScrubController(this, pendingRecenter) { listVersion }
        // 初始偏移表示旧拖动已写入的位置。
        val pager = PagerState(currentPage = 4, currentPageOffsetFraction = 0.25f) { games.size }
        val measuredUri = games[pager.currentPage].uri
        fun guardForCurrentList() = ShelfPageAdjustmentGuard(
            games, pager.currentPage, measuredUri, pager.currentPageOffsetFraction, pendingRecenter,
        ) { pager.currentPageOffsetFraction }

        val session = checkNotNull(controller.begin(pager, listVersion))
        assertTrue(controller.active)

        games = original.dropLast(1) + game(6)
        listVersion = Any()
        val firstGuard = guardForCurrentList()
        controller.invalidatePreviousList()
        assertFalse(controller.active)
        assertFalse(session.moveTo(4.4f))
        assertNull(firstGuard.consumeIfReady(interactive = false, hasPendingFocus = false))

        games = original.dropLast(1) + game(7)
        listVersion = Any()
        val secondGuard = guardForCurrentList()
        controller.invalidatePreviousList()
        assertTrue(pendingRecenter.value)
        assertNull(shelfPageAdjustment(games, pager.currentPage, measuredUri))
        assertNull(secondGuard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertEquals(0.25f, pager.currentPageOffsetFraction, 0f)

        val (page, offset) = checkNotNull(secondGuard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(pendingRecenter.value)
        pager.requestScrollToPage(page, offset)
        assertEquals(4, pager.currentPage)
        assertEquals(measuredUri, games[pager.currentPage].uri)
        assertEquals(0f, pager.currentPageOffsetFraction, 0f)
    }

    @Test
    fun removingTheTrackSettlesTheActualPositionWithoutApplyingAQueuedDrag() {
        val session = ShelfScrubState()
        assertTrue(session.moveTo(6.6f))
        assertTrue(session.finishAtNearest(2.62f))

        assertTrue(session.consumePendingTarget().isNaN())
        assertEquals(3, session.settlePage)
        assertEquals(0f, session.settleVelocityPages, 0f)
        assertFalse(session.finish(page = 7, velocityPagesPerSec = 1f))
    }

    @Test
    fun onlySystemAnimationsSelectBetweenPublicBouncySpringAndImmediateSnap() {
        val expected = pagerBouncySnap(0.5f)
        val actual = checkNotNull(shelfScrubSnapSpec(animationsEnabled = true))
        assertEquals(expected.dampingRatio, actual.dampingRatio, 0f)
        assertEquals(expected.stiffness, actual.stiffness, 0f)
        assertEquals(expected.visibilityThreshold, actual.visibilityThreshold)
        assertNull(shelfScrubSnapSpec(animationsEnabled = false))
    }
}
