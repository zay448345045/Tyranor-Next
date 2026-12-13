package com.tyranor.next.ui.game

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wave 3-B：翻开的书打开 / 合书 / 书内翻页的深度优化。
 *
 * 这里钉住四件事，它们都是「只改绘制成本、不改观感」的前提：
 * 1. 3D 翻转只在运动中贴离屏纹理，静止两端必须回 `Auto`（否则静态多一层缓冲、显存与像素都可能变）；
 * 2. 背面只在快要露出来时才组合（提前量必须早于 -90° 可见临界点，否则翻到背面会闪白）；
 * 3. 快速连点切页期间复用已组合的栏层并在收尾收敛到 1 层，关动画时绝不堆积；
 * 4. 起飞投影按 1/4dp 量化、0.05dp 归零，不能把可见投影量化没。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShelfBookWave3bTest {
    // --- 任务 1：翻转 / 开合期才开离屏缓存 ------------------------------------------------

    @Test
    fun leafTurnOnlyCachesWhileItIsActuallyTurning() {
        // 两端静止（平躺 / 已翻到左边）必须回 Auto：静态像素与额外显存都为零
        assertFalse(shelfBookLeafTurnInMotion(0f, hinge = 0f))
        assertFalse(shelfBookLeafTurnInMotion(1f, hinge = 0f))
        assertTrue(shelfBookLeafTurnInMotion(0.5f, hinge = 0f))
        // 起步的第一帧（0.001 以上）就已经要缓存：透视矩阵从这一帧起就开始让字形重光栅化
        assertTrue(shelfBookLeafTurnInMotion(0.002f, hinge = 0f))
        assertTrue(shelfBookLeafTurnInMotion(0.998f, hinge = 0f))
    }

    @Test
    fun leafTurnCachesThroughTheWholeSingleDoublePageMorph() {
        // 单双页形变会把整页重新折起（hinge != 0），此时两端也是 3D 状态
        for (hinge in listOf(-16f, -8f, 8f, 16f)) {
            assertTrue(shelfBookLeafTurnInMotion(0f, hinge))
            assertTrue(shelfBookLeafTurnInMotion(1f, hinge))
        }
        assertFalse(shelfBookLeafTurnInMotion(0f, hinge = 0.005f))
    }

    @Test
    fun coverAndWholeBookCacheOnlyDuringFlightTurnAndMorph() {
        assertFalse(shelfBookCoverInMotion(flight = 0f, cover = 0f, yawDeg = 0f, hinge = 0f))
        assertFalse(shelfBookCoverInMotion(flight = 1f, cover = 1f, yawDeg = 0f, hinge = 0f))
        assertTrue(shelfBookCoverInMotion(flight = 1f, cover = 0.4f, yawDeg = 0f, hinge = 0f))
        assertTrue(shelfBookCoverInMotion(flight = 0.03f, cover = 0f, yawDeg = 30f, hinge = 0f))
        assertTrue(shelfBookCoverInMotion(flight = 1f, cover = 0f, yawDeg = 0f, hinge = 12f))

        assertFalse(shelfBookWholeBookInMotion(flight = 1f, cover = 1f, yawDeg = 0f, hinge = 0f))
        assertTrue(shelfBookWholeBookInMotion(flight = 0.03f, cover = 0f, yawDeg = 0f, hinge = 0f))
        assertTrue(shelfBookWholeBookInMotion(flight = 1f, cover = 1f, yawDeg = 20f, hinge = 0f))
        assertTrue(shelfBookWholeBookInMotion(flight = 1f, cover = 1f, yawDeg = 0f, hinge = -16f))
    }

    @Test
    fun closedBookAtTheShelfUsesAutoDespiteTheRestingCaseYaw() {
        assertTrue(HERO_YAW_DEGREES != 0f)
        assertFalse(shelfBookCoverInMotion(flight = 0f, cover = 0f, yawDeg = HERO_YAW_DEGREES, hinge = 0f))
        assertFalse(shelfBookWholeBookInMotion(flight = 0f, cover = 0f, yawDeg = HERO_YAW_DEGREES, hinge = 0f))
        assertTrue(shelfBookCoverInMotion(flight = 0f, cover = 0.1f, yawDeg = HERO_YAW_DEGREES, hinge = 0f))
        assertTrue(shelfBookWholeBookInMotion(flight = 0f, cover = 0.1f, yawDeg = HERO_YAW_DEGREES, hinge = 0f))
    }

    @Test
    fun reopeningKeepsTheHandoffActiveUntilFlightAndCoverBothFinish() = runTest {
        val stage = ShelfBookStage()
        val motion = ShelfBookMotion(frameScope(backgroundScope, testScheduler), true, stage, "book", false) { true }
        motion.close()
        advanceTimeBy(208)
        runCurrent()
        assertTrue(motion.flight.value in 0.01f..0.99f)
        assertTrue(motion.cover.value < 0.99f)

        assertTrue(stage.reopenClosing("book"))
        advanceTimeBy(48)
        runCurrent()
        assertTrue(motion.flight.isRunning)
        assertTrue(motion.cover.isRunning)
        val deadline = testScheduler.currentTime + 2_000
        while ((motion.flight.isRunning || motion.cover.isRunning) && testScheduler.currentTime < deadline) {
            assertFalse(stage.lentSettled)
            advanceTimeBy(16)
            runCurrent()
        }

        assertFalse(motion.flight.isRunning)
        assertFalse(motion.cover.isRunning)
        assertEquals(1f, motion.flight.value, 0f)
        assertEquals(1f, motion.cover.value, 0f)
        assertTrue(stage.lentSettled)
    }

    @Test
    fun reopeningInACancelledScopeReleasesTheHandoff() = runTest {
        val stage = ShelfBookStage()
        val animationJob = Job(coroutineContext[Job])
        val scope = frameScope(CoroutineScope(coroutineContext + animationJob), testScheduler)
        val motion = ShelfBookMotion(scope, true, stage, "book", false) { true }
        motion.close()
        assertFalse(stage.lentSettled)

        animationJob.cancel()
        assertTrue(stage.reopenClosing("book"))
        runCurrent()

        assertTrue(stage.lentSettled)
    }

    @Test
    fun releasingAReopeningBookKeepsTheNextHandoffActiveAfterCancellationFinishes() = runTest {
        val stage = ShelfBookStage()
        val scope = frameScope(backgroundScope, testScheduler)
        val motion = ShelfBookMotion(scope, true, stage, "first", false) { true }
        motion.close()
        advanceTimeBy(208)
        runCurrent()
        assertTrue(stage.reopenClosing("first"))
        runCurrent()
        val reopening = scope.coroutineContext[Job]!!.children.single()

        motion.release()
        assertFalse(reopening.isCompleted)
        assertTrue(stage.lentSettled)
        val next = stage.handoff.begin()
        runCurrent()

        assertTrue(reopening.isCompleted)
        assertFalse(stage.lentSettled)
        stage.handoff.end(next)
        assertTrue(stage.lentSettled)
    }

    @Test
    fun interruptingCloseInACancelledScopeDeliversAndReleasesTheHandoff() = runTest {
        val stage = ShelfBookStage()
        val animationJob = Job(coroutineContext[Job])
        val scope = frameScope(CoroutineScope(coroutineContext + animationJob), testScheduler)
        val motion = ShelfBookMotion(scope, true, stage, "book", false) { true }
        var dismissals = 0
        motion.dismissAction = { dismissals++ }
        motion.close()
        assertFalse(stage.lentSettled)

        animationJob.cancel()
        stage.interruptClosing()
        runCurrent()

        assertTrue(stage.lentSettled)
        assertEquals(1, dismissals)
    }

    // --- 任务 2：背面惰性组合 ------------------------------------------------------------

    @Test
    fun untouchedSheetNeverComposesItsBack() {
        // 没翻动的页（开书那一刻全部 turn = 0）：背面完全不可见，不组合纸张、纸纹与双页衬页
        assertFalse(shelfBookBackNeedsComposition(turn = 0f, backReveal = 1f))
        // 刚起翻：背面还要转一百多度才露出来，先不组合
        assertFalse(shelfBookBackNeedsComposition(turn = 0.2f, backReveal = 1f))
        // 被上面那一页盖平：alpha 本来就是 0，也不组合
        assertFalse(shelfBookBackNeedsComposition(turn = 0.6f, backReveal = 0f))
        assertFalse(shelfBookBackNeedsComposition(turn = 1f, backReveal = 0f))
    }

    @Test
    fun backPrecomposesWellBeforeItBecomesVisible() {
        // -90° 临界点在 turn ≈ 0.5；门控必须在它之前就把内容量好，否则跨过中缝会闪一帧白纸
        val precomposeAngle = shelfBookRigidTurnDegrees(BOOK_BACK_COMPOSE_TURN, hinge = 0f)
        assertTrue("precompose at ${precomposeAngle}deg", precomposeAngle > -90f)
        assertTrue("precompose must stay ahead of the spine", BOOK_BACK_COMPOSE_TURN < 0.5f)
        assertTrue(shelfBookBackNeedsComposition(turn = 0.5f, backReveal = 1f))
        assertTrue(shelfBookBackNeedsComposition(turn = 1f, backReveal = 1f))

        val firstComposed = generateSequence(0) { it + 1 }.take(1000)
            .map { it / 1000f }
            .first { shelfBookBackNeedsComposition(it, backReveal = 1f) }
        val firstVisible = generateSequence(0) { it + 1 }.take(1000)
            .map { it / 1000f }
            .first { shelfBookRigidTurnDegrees(it, hinge = 0f) < -90f }
        // 至少提前 15% 的行程（约 6 帧以上）开始组合
        assertTrue("composed at $firstComposed, visible at $firstVisible", firstComposed <= firstVisible - 0.15f)
    }

    // --- 任务 3：连翻复用已组合栏层并在收尾归位 -------------------------------------------

    @Test
    fun fiveRapidTabSwitchesReuseComposedLayersAndSettleToTarget() = runTest {
        val scope = frameScope(backgroundScope, testScheduler)
        val motion = ShelfBookTabMotion(scope, enhanced = true, initial = ShelfBookTab.Contents)
        val initialContents = motion.layers.single()
        initialContents.laidOut.complete(Unit)
        val order = listOf(
            ShelfBookTab.About,
            ShelfBookTab.Guide,
            ShelfBookTab.Notes,
            ShelfBookTab.Manage,
            ShelfBookTab.Contents,
        )
        for (tab in order) {
            motion.switchTo(tab, animate = true)
            motion.layers.forEach { it.laidOut.complete(Unit) }
            advanceTimeBy(16)
        }
        // 连点折回目录时复用原已组合的目录层（避免爆发连翻反复销毁重组合）
        assertTrue(motion.layers.any { it === initialContents })
        // 连点结束后只剩目标层，推演到下一次稳态
        motion.layers.forEach { it.laidOut.complete(Unit) }
        advanceTimeBy((BOOK_TAB_SWAP_MILLIS + 80).toLong())
        assertEquals(1, motion.layers.size)
        assertEquals(ShelfBookTab.Contents, motion.layers.single().tab)
    }

    @Test
    fun rapidSwitchKeepsTheVisibleExitingLayers() = runTest {
        val scope = frameScope(backgroundScope, testScheduler)
        val motion = ShelfBookTabMotion(scope, enhanced = true, initial = ShelfBookTab.Contents)
        val contents = motion.layers.single()
        contents.laidOut.complete(Unit)
        motion.switchTo(ShelfBookTab.About, animate = true)
        val about = motion.layers.last()
        about.laidOut.complete(Unit)
        advanceTimeBy(100)
        motion.switchTo(ShelfBookTab.Guide, animate = true)
        assertTrue("a still-visible layer was dropped", motion.layers.any { it === contents })
        assertTrue("a still-visible layer was dropped", motion.layers.any { it === about })
    }

    @Test
    fun rapidSwitchClearsBlurWhenThePreviousEnteringTabBecomesInvisible() = runTest {
        val motion = ShelfBookTabMotion(frameScope(backgroundScope, testScheduler), enhanced = true)
        motion.layers.single().laidOut.complete(Unit)
        motion.switchTo(ShelfBookTab.About, animate = true)
        val about = motion.layers.last()
        assertFalse(about.shouldBlur(contentAlpha = 1f))
        about.laidOut.complete(Unit)
        advanceTimeBy(112)
        runCurrent()
        val p = about.progress
        val charPhase = shelfBookTabCharPhase(p, order = 0, charIndex = 0, charCount = 1)
        assertTrue(charPhase > 0f && charPhase < 1f)
        val segmentAlpha = charPhase * shelfBookTabSegmentInkAlpha(p)
        assertTrue(about.shouldBlur(segmentAlpha))

        motion.switchTo(ShelfBookTab.Guide, animate = true)
        motion.layers.last().laidOut.complete(Unit)
        advanceTimeBy(208)
        runCurrent()

        assertTrue(motion.layers.any { it === about })
        assertEquals(0f, about.opacity, 0f)
        assertEquals(p, about.progress, 0f)
        assertFalse(about.shouldBlur(segmentAlpha))

        motion.switchTo(ShelfBookTab.About, animate = true)
        advanceTimeBy(96)
        runCurrent()
        assertTrue(motion.layers.any { it === about })
        assertTrue(about.opacity > 0f)
    }

    @Test
    fun switchingBackToThePreviousTabReusesItsDrawnLayer() = runTest {
        val scope = frameScope(backgroundScope, testScheduler)
        val motion = ShelfBookTabMotion(scope, enhanced = true, initial = ShelfBookTab.Contents)
        motion.layers.single().laidOut.complete(Unit)
        motion.switchTo(ShelfBookTab.About, animate = true)
        val about = motion.layers.last()
        about.laidOut.complete(Unit)
        advanceTimeBy(120)
        motion.switchTo(ShelfBookTab.Contents, animate = true)
        val contents = motion.layers.first { it.tab == ShelfBookTab.Contents }
        assertTrue(motion.layers.any { it === about })
        assertTrue(motion.layers.any { it === contents })
    }

    @Test
    fun snappingWithAnimationsOffNeverAccumulatesLayers() = runTest {
        val scope = frameScope(backgroundScope, testScheduler)
        val motion = ShelfBookTabMotion(scope, enhanced = false, initial = ShelfBookTab.Contents)
        for (tab in ShelfBookTab.entries) {
            motion.switchTo(tab, animate = false)
            assertEquals("layers=${motion.layers.map { it.tab }}", 1, motion.layers.size)
            assertEquals(tab, motion.layers.single().tab)
        }
        assertEquals(ShelfBookTab.Manage, motion.selected)
        assertFalse(motion.isTransitioning)
    }

    // --- 任务 4：投影量化与路径复用 ------------------------------------------------------

    @Test
    fun shadowElevationQuantizesToQuarterDpWithoutMovingTheVisibleShadow() {
        assertEquals(0f, quantizeBookShadowElevation(0f), 0f)
        // 起飞前一帧的一点点高度直接归零：那一圈模糊反正看不见，却会让阴影每帧重算
        assertEquals(0f, quantizeBookShadowElevation(0.04f), 0f)
        assertEquals(0f, quantizeBookShadowElevation(BOOK_SHADOW_ELEVATION_ZERO_DP), 0f)
        assertEquals(0f, quantizeBookShadowElevation(0.12f), 0f)
        assertEquals(0.25f, quantizeBookShadowElevation(0.13f), 0f)
        assertEquals(0.25f, quantizeBookShadowElevation(0.24f), 0f)
        assertEquals(0.5f, quantizeBookShadowElevation(0.38f), 0f)
        // 满高度的投影观感不变：误差不超过半档（0.125dp）
        for (step in 0..100) {
            val raw = 22f * step / 100f
            val quantized = quantizeBookShadowElevation(raw)
            assertTrue("raw=$raw q=$quantized", quantized - raw <= BOOK_SHADOW_ELEVATION_STEP_DP / 2f + 1e-4f)
            assertTrue("raw=$raw q=$quantized", raw - quantized <= BOOK_SHADOW_ELEVATION_STEP_DP / 2f + 1e-4f)
        }
        assertEquals(22f, quantizeBookShadowElevation(22f), 0f)
        assertEquals(0f, quantizeBookShadowElevation(Float.NaN), 0f)
    }

    @Test
    fun clipPathGeometryIsOnlyRebuiltWhenItActuallyChanges() {
        val key = ShelfBookPathKey()
        assertTrue("first frame must build the path", key.changed(width = 320f, height = 480f, visible = 320f, cutPx = 8f))
        assertFalse(key.changed(width = 320f, height = 480f, visible = 320f, cutPx = 8f))
        // 翻页途中可见宽度连续变化：该重建
        assertTrue(key.changed(width = 320f, height = 480f, visible = 180f, cutPx = 8f))
        assertTrue(key.changed(width = 320f, height = 480f, visible = 320f, cutPx = 8f))
        assertTrue(key.changed(width = 320f, height = 481f, visible = 320f, cutPx = 8f))
        // 尺寸与可见宽度都一样，倒角变化也必须重建
        assertTrue(key.changed(width = 320f, height = 481f, visible = 320f, cutPx = 9f))
        assertFalse(key.changed(width = 320f, height = 481f, visible = 320f, cutPx = 9f))
    }

    @Test
    fun eachCaptureGetsANewSequenceEvenWhenReopeningTheSameBook() {
        val stage = ShelfBookStage()
        assertEquals(0, stage.openSequence)
        listOf("alpha", "alpha", "beta").forEachIndexed { index, uri ->
            stage.capture(uri, 0, 1, Color.Unspecified, 0f, 0f)
            assertEquals(index + 1, stage.openSequence)
            assertTrue(stage.takePending(uri))
            assertFalse(stage.takePending(uri))
        }
    }

    private fun frameScope(
        scope: CoroutineScope,
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
    ): CoroutineScope =
        CoroutineScope(scope.coroutineContext + object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                delay(16)
                return onFrame(scheduler.currentTime * 1_000_000L).also { Snapshot.sendApplyNotifications() }
            }
        })
}
