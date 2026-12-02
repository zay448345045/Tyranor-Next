package com.tyranor.next.ui.game

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架离屏缓存的冷热状态机。
 *
 * 拖动期书脊 / 倒影走离屏缓存（`AtlasTextOp` 322 → 6、未命名间隙 39.7% → 8.0%、平缓拖动帧
 * `flush layers` 0.73 ms），但起滑 / 停稳那一刻一次性翻转全部书位曾出现 22.5 / 11.2 ms 单帧建毁尖峰。
 * 这里钉住的就是「起滑立刻热、拖动期间不中断、停稳后驻留一段、期间再起滑零重建、静置够久回 `Auto`」。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ShelfLayerCooldownTest {
    private fun cooldown(millis: Long = SHELF_LAYER_COOLDOWN_MILLIS) = ShelfLayerCooldown(millis)

    @Test
    fun shelfStartsColdSoTheStaticFrameMatchesTheVectorPath() {
        val machine = cooldown()
        assertFalse(machine.warm)
        // 静置时收到的一次「没在滚动」不能把它弄热，也不能凭空要一个计时
        assertEquals(0L, machine.onScrolling(false))
        assertFalse(machine.warm)
    }

    @Test
    fun scrollStartsWarmImmediatelyWithoutAnyTimer() {
        val machine = cooldown()
        assertEquals(0L, machine.onScrolling(true))
        assertTrue(machine.warm)
    }

    @Test
    fun continuousDragNeverDropsTheLayers() {
        val machine = cooldown()
        machine.onScrolling(true)
        // 拖动期间的重复上报（换页、吸附）不得把状态翻回去
        assertEquals(0L, machine.onScrolling(true))
        assertEquals(0L, machine.onScrolling(true))
        assertTrue(machine.warm)
    }

    @Test
    fun stopKeepsTheLayersWarmForTheWholeCooldown() {
        val machine = cooldown(900L)
        machine.onScrolling(true)
        assertEquals(900L, machine.onScrolling(false))
        // 计时还没到：仍然温热，不能提前放掉
        assertTrue(machine.warm)
        machine.release()
        assertFalse(machine.warm)
    }

    @Test
    fun restartingInsideTheCooldownRebuildsNothing() {
        val machine = cooldown(900L)
        machine.onScrolling(true)
        machine.onScrolling(false)
        // 冷却期内再次起滑：不需要等待、状态也一直是热的 → 一张 FBO 都不用重建
        assertEquals(0L, machine.onScrolling(true))
        assertTrue(machine.warm)
        // 再停一次又是一个完整的冷却期
        assertEquals(900L, machine.onScrolling(false))
    }

    @Test
    fun releaseDuringADragDoesNotInterruptIt() {
        val machine = cooldown()
        machine.onScrolling(true)
        // 换批 / 排序 / 主题 / 离开书架这类离散动作可能在拖动中被观察到；
        // 此时放掉缓存会让整排书脊退回逐帧重排竖排宋体（Wave 2-C 的 AtlasTextOp 322 次）
        machine.release()
        assertTrue(machine.warm)
        // 抬起后照常走冷却
        assertEquals(SHELF_LAYER_COOLDOWN_MILLIS, machine.onScrolling(false))
    }

    @Test
    fun discreteActionAtRestReleasesImmediately() {
        val machine = cooldown()
        machine.onScrolling(true)
        machine.onScrolling(false)
        assertTrue(machine.warm)
        machine.release()
        assertFalse(machine.warm)
    }

    @Test
    fun animationsOffReleasesAsSoonAsTheFingerLifts() {
        val machine = cooldown()
        // 系统动画倍率为 0：拖动期间照样缓存（手指还在动，每帧都在重绘），
        // 但抬起就立刻归位，不必留一段给下一次起滑
        assertEquals(0L, machine.onScrolling(true, cooldown = false))
        assertTrue(machine.warm)
        assertEquals(0L, machine.onScrolling(false, cooldown = false))
        assertFalse(machine.warm)
    }

    @Test
    fun releaseIsIdempotent() {
        val machine = cooldown()
        machine.release()
        machine.release()
        assertFalse(machine.warm)
        machine.onScrolling(true)
        machine.release()
        machine.release()
        assertTrue(machine.warm)
    }

    @Test
    fun cooldownStaysShortEnoughToBeImperceptibleButLongEnoughForRepeatedSwipes() {
        // 停稳驻留太短会让「甩一下再甩一下」每次重建；太长则把显存与 1 px 的边缘差带进静态画面
        assertTrue(SHELF_LAYER_COOLDOWN_MILLIS in 800L..1000L)
    }

    @Test
    fun cooldownExpiryWaitsForHandoffAndResumingScrollRestartsTheFullTimer() = runTest {
        val warmth = ShelfLayerWarmth()
        val changes = MutableStateFlow(true to true)
        val handoff = mutableStateOf(true)
        backgroundScope.launch { warmth.trackCooldown(changes) { handoff.value } }
        runCurrent()
        changes.value = false to true
        runCurrent()
        advanceTimeBy(SHELF_LAYER_COOLDOWN_MILLIS)
        runCurrent()
        assertTrue(warmth.warm)

        changes.value = true to true
        runCurrent()
        handoff.value = false
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertTrue(warmth.warm)

        changes.value = false to true
        runCurrent()
        advanceTimeBy(SHELF_LAYER_COOLDOWN_MILLIS - 1)
        runCurrent()
        assertTrue(warmth.warm)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(warmth.warm)
    }

    @Test
    fun layersReleaseAsSoonAsAnOverlappingHandoffFinishes() = runTest {
        val warmth = ShelfLayerWarmth()
        val changes = MutableStateFlow(true to true)
        val handoff = mutableStateOf(true)
        backgroundScope.launch { warmth.trackCooldown(changes) { handoff.value } }
        runCurrent()
        changes.value = false to true
        runCurrent()
        advanceTimeBy(SHELF_LAYER_COOLDOWN_MILLIS)
        runCurrent()
        // 交接完成的显式释放与冷却释放共用同一判据。
        warmth.release(handoffActive = true)
        assertTrue(warmth.warm)

        handoff.value = false
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertFalse(warmth.warm)
    }

    @Test
    fun disablingAnimationsCancelsCooldownBeforeNineHundredMillis() = runTest {
        val warmth = ShelfLayerWarmth()
        val changes = MutableStateFlow(true to true)
        backgroundScope.launch { warmth.trackCooldown(changes) { false } }
        runCurrent()
        changes.value = false to true
        runCurrent()
        advanceTimeBy(200)
        assertTrue(warmth.warm)

        changes.value = false to false
        runCurrent()
        assertFalse(warmth.warm)
        assertTrue(warmth.admissionComplete)
    }

    @Test
    fun anUnplacedAttachedSlotReturnsItsLayerBeforeItDrawsOrDetachesAgain() {
        val held = ShelfAttachedLayer<Any>()
        val pool = ShelfRecyclePool<Any>(1)
        val layer = held.acquire(::Any)
        val recycle: (Any) -> Unit = { assertTrue(pool.recycle(it)) }
        var downgraded: Any? = null

        held.reconcile(placed = true, warm = false, downgrade = { downgraded = it }, recycle = recycle)
        assertEquals(layer, downgraded)
        assertEquals(layer, held.value)
        held.reconcile(placed = false, warm = true, downgrade = { error("unplaced") }, recycle = recycle)
        assertNull(held.value)
        assertEquals(1, pool.size)

        held.release { error("detach would return the same layer twice") }
        assertEquals(layer, pool.borrow())
        assertEquals(0, pool.size)
    }
}
