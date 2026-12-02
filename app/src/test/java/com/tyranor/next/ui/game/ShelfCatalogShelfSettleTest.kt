package com.tyranor.next.ui.game

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 藏书阁与书架之间的交接计数（[ShelfCatalogStage.handoff]）与「书架此刻能不能复用停稳缓存」。
 *
 * 背景（Wave 2-F）：
 * - 原来按 `lentUris.isNotEmpty()` 判定书架「正在动」：飞入的第一帧 `lentUris` 一写进来，书脊 / 倒影的离屏层
 *   立刻被放掉（60 多张 FBO 同步销毁约 11 ms），正好撞在起飞弹簧上；而整个藏书阁会话期间书架又永远回不到
 *   停稳缓存，背景粒子每出一帧都要把被盖住的六十多本书与倒影重录一遍。
 * - 现在飞入编队落位、交接淡出走完才算停稳；关阁 / 点选退场一开始就回到「正在动」，当帧退出缓存。
 */
class ShelfCatalogShelfSettleTest {
    @Test
    fun stageStartsSettledSoTheShelfKeepsItsCacheBeforeTheCatalogOpens() {
        val stage = ShelfCatalogStage()
        assertTrue("没开阁时书架照常复用停稳缓存", stage.lentSettled)
        assertFalse(shelfCatalogShelfBusy(stage.lentSettled, stage.recedeProgress))
    }

    @Test
    fun entryHandoffKeepsTheShelfMovingUntilTheFormationLands() {
        val stage = ShelfCatalogStage()
        val entryGeneration = stage.handoff.begin()
        stage.lentUris = setOf("a", "b")
        stage.recedeProgress = 0.4f
        assertFalse("飞入编队还在飞，书架不能复用停稳缓存", stage.lentSettled)
        assertTrue(shelfCatalogShelfBusy(stage.lentSettled, stage.recedeProgress))
        // 编队落位、交接淡出走完：舞台也退到位了
        stage.recedeProgress = 1f
        stage.handoff.end(entryGeneration)
        assertTrue(stage.lentSettled)
        assertFalse("藏书阁停稳后书架恢复停稳缓存（一次 blit 代替六十多本书 + 倒影）", shelfCatalogShelfBusy(stage.lentSettled, stage.recedeProgress))
    }

    @Test
    fun revertingAnExitKeepsTheCountFromDroppingToZeroEarly() {
        val stage = ShelfCatalogStage()
        // 关阁（1）途中被手指打断，打断自己先登记一次（2），随后退场那一段在 finally 里 end（1）
        val exitGeneration = stage.handoff.begin()
        val interruptGeneration = stage.handoff.begin()
        stage.handoff.end(exitGeneration)
        assertFalse("退场弹簧还在走，不能提前判定停稳", stage.lentSettled)
        stage.handoff.end(interruptGeneration)
        assertTrue(stage.lentSettled)
    }

    @Test
    fun releaseSettlesAndIgnoresLateEnds() {
        val stage = ShelfCatalogStage()
        val oldGeneration = stage.handoff.begin()
        stage.lentUris = setOf("a")
        stage.lentAlpha = 0f
        stage.recedeProgress = 1f
        stage.release() // 覆盖层交还给宿主：书架那一排书已经放回原位
        assertTrue(stage.lentSettled)
        assertTrue(stage.lentUris.isEmpty())
        stage.handoff.end(oldGeneration)
        assertTrue("迟到的 end 不会把书架重新判成正在动", stage.lentSettled)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun delayedEntryCleanupAfterRecoveryKeepsTheNewExitMoving() = runTest {
        var entryFrameCancelled = false
        val scope = CoroutineScope(coroutineContext + object : MonotonicFrameClock {
            override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
                try {
                    delay(16)
                } catch (cancelled: CancellationException) {
                    entryFrameCancelled = true
                    throw cancelled
                }
                return onFrame(testScheduler.currentTime * 1_000_000L)
            }
        })
        val stage = ShelfCatalogStage()
        val motion = ShelfCatalogMotion(
            scope,
            enhanced = true,
            stage = stage,
            initialAnchorUri = null,
            animatorsEnabled = { true },
        )

        motion.enter()
        runCurrent()
        assertFalse(stage.lentSettled)

        motion.settleEntryForScroll()
        assertTrue(stage.lentSettled)
        motion.close(anchorGame = null)
        assertFalse(stage.lentSettled)
        assertFalse(entryFrameCancelled)

        runCurrent()
        assertTrue(entryFrameCancelled)
        assertFalse("旧入场任务收尾时，新的关阁退场仍在进行", stage.lentSettled)

        advanceUntilIdle()
        assertTrue(stage.lentSettled)
    }

    @Test
    fun completedExitReleasesFaceCacheWhileWaitingForTheShelfTouchToEnd() = runTest {
        val stage = ShelfCatalogStage()
        val motion = ShelfCatalogMotion(this, enhanced = false, stage = stage, initialAnchorUri = null)
        var dismissals = 0
        motion.dismissAction = { dismissals++ }
        stage.onShelfTouch(true)

        motion.close(anchorGame = null)

        assertTrue(motion.closing)
        assertTrue(stage.lentSettled)
        assertEquals(0, dismissals)
        assertFalse(motion.faceCache())

        stage.onShelfTouch(false)

        assertEquals(1, dismissals)
        assertFalse(motion.faceCache())
    }

    @Test
    fun shelfBusyAlsoCoversAStageThatIsStillReceding() {
        // 舞台正在退 / 正在回（0 < recede < 0.999）：整排书与倒影被逐帧缩放、压暗，也要退出缓存
        assertTrue(shelfCatalogShelfBusy(lentSettled = true, recedeProgress = 0.5f))
        assertTrue(shelfCatalogShelfBusy(lentSettled = true, recedeProgress = 1e-4f))
        // 完全退到位 / 完全回位：都可以复用
        assertFalse(shelfCatalogShelfBusy(lentSettled = true, recedeProgress = SHELF_CATALOG_REST_RECEDE))
        assertFalse(shelfCatalogShelfBusy(lentSettled = true, recedeProgress = 1f))
        assertFalse(shelfCatalogShelfBusy(lentSettled = true, recedeProgress = 0f))
        // 交接还在走时，退到哪儿都不行
        assertTrue(shelfCatalogShelfBusy(lentSettled = false, recedeProgress = 1f))
        assertTrue(shelfCatalogShelfBusy(lentSettled = false, recedeProgress = 0f))
    }
}
