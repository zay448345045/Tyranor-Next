package com.tyranor.next.ui.common

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateObserver
import com.tyranor.next.ui.common.motion.PageEnter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StagedComposeTest {
    @Test fun choosingFreshEntryDoesNotSubscribeThePageToItsAnimation() = runBlocking {
        val enter = PageEnter(initial = 0f)
        var invalidations = 0
        lateinit var staged: StagedCompose
        val observer = SnapshotStateObserver { it() }
        observer.start()
        try {
            observer.observeReads(Unit, { invalidations++ }) {
                staged = StagedCompose.forPage(3, enter = enter, foregroundThrough = 1)
            }
            // Read group state outside the page observation: only entry detection is under test.
            assertTrue(staged.isVisible(1))
            assertFalse(staged.isVisible(0))
            assertFalse(staged.isVisible(2))
            for (progress in listOf(0.2f, 0.6f, 1f)) {
                enter.progress.snapTo(progress)
                Snapshot.sendApplyNotifications()
            }
            assertEquals("Entry progress must not invalidate the page's composition", 0, invalidations)
        } finally {
            observer.stop()
        }
    }

    /**
     * 回归守卫（Wave 2-E 真机反馈）：屏外组绝不能再等侧推动画走完。
     * 入场进度一直停在 0.2（侧推始终没结束）时，只要帧在走，所有组都必须照常放行。
     */
    @Test fun revealNeverWaitsForThePushToSettle() = runTest {
        val enter = PageEnter(initial = 0f)
        val staged = StagedCompose.forPage(5, enter, foregroundThrough = 1)
        val clock = BroadcastFrameClock()
        val reveal = launch(clock) { staged.revealGroups() }
        runCurrent()
        // 首屏组随首帧组合
        assertTrue(staged.isVisible(1))
        for (order in listOf(0, 2, 3, 4, 5)) assertFalse("order=$order must still wait", staged.isVisible(order))
        // 侧推一直在走：进度停在 0.2，一帧都不许前进到 1.0
        for (frame in 0..5) {
            enter.progress.snapTo(0.2f)
            clock.sendFrame((frame + 1) * 16_000_000L)
            runCurrent()
        }
        assertEquals(0.2f, enter.progress.value, 0.0001f)
        reveal.join()
        // 进度没到 1.0 也必须全部放出来
        for (order in 1..5) assertTrue("order=$order must be released while the push is still running", staged.isVisible(order))
    }

    @Test fun freshEntryStillRevealsExactlyOneGroupPerFrame() = runTest {
        val staged = StagedCompose.forPage(3, PageEnter(initial = 0f), foregroundThrough = 1)
        val clock = BroadcastFrameClock()
        val reveal = launch(clock) { staged.revealGroups() }
        runCurrent()
        val eventual = listOf(2, 3)
        for (step in 0..2) {
            if (step > 0) {
                clock.sendFrame(step * 16_000_000L)
                runCurrent()
            }
            for (group in 0..3) {
                assertEquals(
                    "step=$step group=$group",
                    group == 1 || group in eventual.take(step),
                    staged.isVisible(group),
                )
            }
        }
        reveal.join()
    }

    @Test fun firstScreenGroupsAreComposedWithTheFirstFrame() {
        // 应用设置的实际取值：第 1–5 组是竖屏手机的首屏
        val staged = StagedCompose.forPage(9, PageEnter(initial = 0f), foregroundThrough = 5)
        for (order in 1..5) assertTrue("order=$order is on the first screen", staged.isVisible(order))
        for (order in listOf(0) + (6..9)) assertFalse("order=$order is below the fold", staged.isVisible(order))
        // 越界 order 一次组合完，不会因为新增卡片忘了同步 last 而停在空白上
        assertTrue(staged.isVisible(-1))
        assertTrue(staged.isVisible(42))
    }

    @Test fun aHostStartingSettledComposesAllGroups() {
        // AppScreenActivity 在恢复或重建、系统关闭转场动画时用 1f 初始化。
        val staged = StagedCompose.forPage(3, PageEnter(initial = 1f), foregroundThrough = 2)
        for (group in 0..3) assertTrue(staged.isVisible(group))
    }

    @Test fun aPageWithoutAHostComposesAllGroups() {
        val staged = StagedCompose.forPage(3, enter = null, foregroundThrough = 2)
        for (group in 0..3) assertTrue(staged.isVisible(group))
    }

    /**
     * 应用设置的实际取值（`foregroundThrough = 5`、`deferredForeground = 2`）：交接窗口里首屏末尾两组
     * 在首帧之后同一帧组合，屏外组仍从原第 1 帧起一帧一组。
     */
    @Test fun thePushHandoffBatchesTheDeferredFirstScreenGroupsOnTheNextFrame() = runTest {
        val staged = StagedCompose.forPage(
            last = 9,
            enter = PageEnter(initial = 0f),
            foregroundThrough = 5,
            deferredForeground = 2,
            handoffOpen = { true },
        )
        val clock = BroadcastFrameClock()
        val reveal = launch(clock) { staged.revealGroups() }
        runCurrent()
        // 首帧：只有首屏前 3 组；首屏末尾两组与屏外组都没来
        for (order in 1..3) assertTrue("order=$order is on the first frame", staged.isVisible(order))
        for (order in 4..9) assertFalse("order=$order must wait", staged.isVisible(order))
        // 交接窗口第 1 帧：首屏第 4、5 组与屏外第 6 组
        clock.sendFrame(16_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(4))
        assertTrue(staged.isVisible(5))
        assertTrue(staged.isVisible(6))
        assertFalse(staged.isVisible(7))
        // 之后仍逐帧补屏外组
        clock.sendFrame(32_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(5))
        assertTrue(staged.isVisible(7))
        assertFalse(staged.isVisible(8))
        // 首屏已齐：屏外组回到原来的一帧一组
        clock.sendFrame(48_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(8))
        assertFalse(staged.isVisible(9))
        clock.sendFrame(64_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(9))
        reveal.join()
    }

    /** 交接窗口在首帧之后、交接待补组还没排到之前就关了：仍缺的首屏组当帧一次放行，不留半截首屏。 */
    @Test fun closingTheHandoffEarlyReleasesTheMissingFirstScreenGroupsAtOnce() = runTest {
        var open = true
        val staged = StagedCompose.forPage(
            last = 9,
            enter = PageEnter(initial = 0f),
            foregroundThrough = 5,
            deferredForeground = 2,
            handoffOpen = { open },
        )
        val clock = BroadcastFrameClock()
        val reveal = launch(clock) { staged.revealGroups() }
        runCurrent()
        assertFalse(staged.isVisible(4))
        assertFalse(staged.isVisible(5))
        // 返回 / 首次布局超时 / 取消：窗口在帧回调之外关闭
        open = false
        assertTrue("the first screen must be ready before the frame callback", staged.isVisible(4))
        assertTrue(staged.isVisible(5))
        assertFalse(staged.isVisible(6))
        clock.sendFrame(16_000_000L)
        runCurrent()
        assertTrue("the whole first screen must land in this frame", staged.isVisible(4))
        assertTrue(staged.isVisible(5))
        // 屏外组不受影响，照旧从第 1 帧起一帧一组
        assertTrue(staged.isVisible(6))
        assertFalse(staged.isVisible(7))
        clock.sendFrame(32_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(7))
        assertFalse(staged.isVisible(8))
        clock.sendFrame(48_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(8))
        clock.sendFrame(64_000_000L)
        runCurrent()
        assertTrue(staged.isVisible(9))
        reveal.join()
    }

    /** 判据在创建时已经关（返回 / 首次布局超时 / 无动画 / 取消）：首屏照旧一次组合完，与不传完全一样。 */
    @Test fun aHandoffWindowClosedAtCreationKeepsTheFirstFrameWhole() {
        val staged = StagedCompose.forPage(
            last = 9,
            enter = PageEnter(initial = 0f),
            foregroundThrough = 5,
            deferredForeground = 2,
            handoffOpen = { false },
        )
        for (order in 1..5) assertTrue("order=$order is on the first screen", staged.isVisible(order))
        for (order in 6..9) assertFalse("order=$order is below the fold", staged.isVisible(order))
    }

    /** 没有交接窗口（独立 Activity 的窗口入场 / 应用内其它页面）：推迟参数不起作用。 */
    @Test fun withoutAHandoffWindowTheFirstScreenIsComposedInOneGo() {
        val staged = StagedCompose.forPage(
            last = 9,
            enter = PageEnter(initial = 0f),
            foregroundThrough = 5,
            deferredForeground = 2,
            handoffOpen = null,
        )
        for (order in 1..5) assertTrue("order=$order is on the first screen", staged.isVisible(order))
        for (order in 6..9) assertFalse("order=$order is below the fold", staged.isVisible(order))
    }

    /** 恢复 / 重建的页面没有侧推进场，即使宿主的交接判据还开着也一次组合完。 */
    @Test fun aRestoredPageIgnoresTheHandoffWindow() {
        val staged = StagedCompose.forPage(
            last = 9,
            enter = PageEnter(initial = 1f),
            foregroundThrough = 5,
            deferredForeground = 2,
            handoffOpen = { true },
        )
        for (group in 0..9) assertTrue("group=$group", staged.isVisible(group))
    }
}
