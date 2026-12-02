package com.tyranor.next.ui.game

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlin.math.abs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 离屏缓存的分帧放行（[ShelfLayerWarmth]）。
 *
 * 背景：冷起滑的第一帧把视口内全部书位（约 30 本 → 65 张图层）一次性翻成 `Offscreen`，
 * 同一帧建 65 张 FBO，实测 21.28 ms 尖峰。这里钉住的是：
 * - 起滑第一帧只放行正中那一本，之后每帧再放行几本（离中心由近到远）；
 * - 3~4 帧内**全部**可视书位都收敛到温热缓存（侧翼书绝不停在冷态 —— Wave 2-C 的
 *   `AtlasTextOp` 322 次就是那样回来的）；
 * - 冷却期内再次起滑零重建；冷却到期 / 关闭系统动画后干净归位 `Auto`。
 */
class ShelfLayerAdmissionTest {

    private fun warmth() = ShelfLayerWarmth()

    /** 生产书架的三组代表性画像（横屏手机 / 竖屏手机 / 平板），与 ShelfCoverWarmSpanTest 同一套。 */
    private class Profile(val name: String, val viewport: Float, val coverWidth: Float, val density: Float) {
        val geometry: ShelfGeometry = ShelfGeometry(
            coverWidth = coverWidth,
            coverHeight = coverWidth / SHELF_COVER_ASPECT_RATIO,
            spineDepth = (coverWidth * 0.15f).coerceIn(22f * density, 36f * density),
            gap = 3f * density,
            restGap = 12f * density,
        )
        val limit: Float = viewport * 0.5f + coverWidth * SHELF_SLOT_CULL_MARGIN
        val rail = ShelfRail(viewport, geometry.coverHeight)
        val admissionTarget: Float = shelfLayerAdmissionTargetBooks(geometry, viewport, rowShift = 0f, rail = rail)
    }

    private val profiles = listOf(
        Profile("landscape-phone", viewport = 2800f, coverWidth = 900f, density = 3f),
        Profile("portrait-phone", viewport = 1080f, coverWidth = 620f, density = 3f),
        Profile("tablet", viewport = 1760f, coverWidth = 760f, density = 2f),
        Profile("compact", viewport = 544f, coverWidth = 300f, density = 2f),
    )

    @Test
    fun coldShelfAdmitsNoLayerAtAll() {
        val warmth = warmth()
        warmth.setAdmissionTarget(12f)
        assertFalse(warmth.admits(0f))
        assertFalse(warmth.admits(8f))
        // 冷态没有「还要放行」的概念：静态画面一律走原生矢量绘制
        assertTrue(warmth.admissionComplete)
    }

    @Test
    fun theFirstDraggedFrameOnlyWarmsTheCentreBook() {
        val warmth = warmth()
        warmth.setAdmissionTarget(12f)
        assertEquals(0L, warmth.onScrolling(true))
        assertTrue("正中那一本先热", warmth.admits(0f))
        assertTrue(warmth.admits(0.4f))
        assertFalse("第一帧不许把侧翼一起建出来", warmth.admits(1.2f))
        assertFalse(warmth.admits(-9f))
        assertTrue(warmth.needsAdmission)
    }

    @Test
    fun everyVisibleSlotConvergesToTheWarmCacheWithinAFewFrames() {
        for (profile in profiles) {
            val warmth = warmth()
            warmth.setAdmissionTarget(profile.admissionTarget)
            warmth.onScrolling(true)
            var frames = 0
            while (warmth.needsAdmission) {
                warmth.admitNextFrame()
                frames++
                check(frames <= 20) { "${profile.name} admission did not converge" }
            }
            assertTrue("frames=$frames", frames in 2..6)
            // 视口里的每一本（含两侧）都必须温热：侧翼退回逐帧重排书脊文字比多花几帧建层贵得多
            var offset = 0f
            while (profile.geometry.centerX(offset) <= profile.limit) {
                assertTrue("${profile.name} @$offset still cold", warmth.admits(offset))
                assertTrue(warmth.admits(-offset))
                offset += 0.25f
            }
            // 收敛之后，甩动中新进入视口的书位也不必再等一帧
            assertTrue(warmth.admits(profile.admissionTarget + 20f))
        }
    }

    @Test
    fun eachFrameAdmitsOnlyABudgetOfBooks() {
        val warmth = warmth()
        warmth.setAdmissionTarget(12f)
        warmth.onScrolling(true)
        var previous = admittedCount(warmth)
        var widestStep = 0
        while (warmth.needsAdmission) {
            warmth.admitNextFrame()
            val count = admittedCount(warmth)
            widestStep = maxOf(widestStep, count - previous)
            previous = count
        }
        // 每帧新放行 3 本 / 侧 → 6 本（首帧只有正中那一本）
        assertTrue("widest step = $widestStep", widestStep in 1..8)
        assertEquals("全部 -12..12 本", 25, previous)
    }

    private fun admittedCount(warmth: ShelfLayerWarmth, target: Int = 12): Int {
        var count = 0
        for (offset in -target..target) if (warmth.admits(offset.toFloat())) count++
        return count
    }

    @Test
    fun restartingInsideTheCooldownRebuildsNothing() {
        val warmth = warmth()
        warmth.setAdmissionTarget(12f)
        warmth.onScrolling(true)
        while (warmth.needsAdmission) warmth.admitNextFrame()
        assertEquals(SHELF_LAYER_COOLDOWN_MILLIS, warmth.onScrolling(false))
        // 停稳冷却期内仍然全部温热
        assertTrue(warmth.admits(11f))
        // 再次起滑：不需要等待、也不需要重新分批（一张 FBO 都不重建）
        assertEquals(0L, warmth.onScrolling(true))
        assertTrue(warmth.admits(11f))
        assertFalse(warmth.needsAdmission)
    }

    @Test
    fun discreteActionAndCooldownExpiryReturnToTheVectorPath() {
        val warmth = warmth()
        warmth.setAdmissionTarget(12f)
        warmth.onScrolling(true)
        while (warmth.needsAdmission) warmth.admitNextFrame()
        warmth.onScrolling(false)
        warmth.release()
        assertFalse(warmth.warm)
        assertFalse(warmth.admits(0f))
        assertTrue(warmth.admissionComplete)
        // 下一次起滑重新从正中那一本开始分帧：不会再把几十张 FBO 一次建出来
        warmth.onScrolling(true)
        assertTrue(warmth.admits(0f))
        assertFalse(warmth.admits(6f))
        assertTrue(warmth.needsAdmission)
    }

    @Test
    fun animationsOffDropsTheLayersAsSoonAsTheFingerLifts() {
        val warmth = warmth()
        warmth.setAdmissionTarget(12f)
        assertEquals(0L, warmth.onScrolling(true, residency = false))
        assertTrue(warmth.admits(0f))
        assertEquals(0L, warmth.onScrolling(false, residency = false))
        assertFalse(warmth.warm)
        assertFalse(warmth.admits(0f))
    }

    /**
     * 放行终点必须真的包住 `shelfSlot` 会放置的每一本（判据与 [shelfSlotOnScreen] 同一个门槛），
     * 又不能大到把视口外很远的书也拉进来。
     */
    @Test
    fun admissionTargetCoversEverySlotTheShelfWouldPlace() {
        for (profile in profiles) {
            val target = profile.admissionTarget
            assertEquals(profile.geometry.offsetReach(profile.limit) + 1f, target, 0.001f)
            var offset = 0f
            while (offset <= target + 16f) {
                if (profile.geometry.centerX(offset) > profile.limit) break
                assertTrue("${profile.name}: offset $offset beyond target $target", offset <= target)
                offset += 0.25f
            }
            assertTrue("${profile.name}: target $target", target in 2f..40f)
        }
    }

    @Test
    fun pinnedEndsAdmitShiftedVisibleSlotsWithinTheSamePerFrameBudget() {
        val profile = profiles.first()
        val geometry = profile.geometry
        val count = 80
        for (position in listOf(0, count - 1)) {
            val shift = geometry.rowShift(position.toFloat(), count, profile.viewport, endPad = 120f)
            val visibleOffsets = (0 until count).map { (it - position).toFloat() }.filter { offset ->
                val screenX = profile.rail.screenX(geometry.centerX(offset) + shift)
                shelfSlotOnScreen(screenX, profile.viewport, geometry.coverWidth)
            }
            val farthest = visibleOffsets.maxOf { abs(it) }
            assertTrue("fixture must place slots past the unshifted limit", farthest > profile.admissionTarget)

            val target = shelfLayerAdmissionTargetBooks(geometry, profile.viewport, shift, profile.rail)
            assertTrue("endpoint $position: farthest visible slot $farthest exceeds target $target", farthest <= target)

            val warmth = warmth()
            warmth.setAdmissionTarget(target)
            warmth.onScrolling(true)
            var admitted = visibleOffsets.count(warmth::admits)
            assertEquals(visibleOffsets.count { abs(it) <= SHELF_LAYER_ADMIT_INITIAL_BOOKS }, admitted)
            while (warmth.needsAdmission) {
                warmth.admitNextFrame()
                val next = visibleOffsets.count(warmth::admits)
                assertTrue(
                    "endpoint $position admitted ${next - admitted} slots in one frame",
                    next - admitted <= SHELF_LAYER_ADMIT_STEP_BOOKS,
                )
                admitted = next
            }
            assertEquals(visibleOffsets.size, admitted)
        }
    }

    /** 每帧步长必须小到能让建层成本摊开（≪ 视口里全部图层），又不能小到要十几帧才收敛。 */
    @Test
    fun thePerFrameBudgetStaysBetweenTheSpikeAndTheConvergence() {
        assertTrue(SHELF_LAYER_ADMIT_STEP_BOOKS >= 2f)
        assertTrue(SHELF_LAYER_ADMIT_STEP_BOOKS <= 4f)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun growingViewportWakesTheStoppedAdmissionObserverWhileWarm() = runTest {
        val warmth = warmth()
        warmth.setAdmissionTarget(4f)
        warmth.onScrolling(true)
        while (warmth.needsAdmission) warmth.admitNextFrame()

        val pending = mutableListOf<Boolean>()
        backgroundScope.launch { snapshotFlow { warmth.needsAdmission }.collect { pending += it } }
        runCurrent()
        assertEquals(listOf(false), pending)

        warmth.setAdmissionTarget(10f)
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(false, true), pending)
        assertFalse(warmth.admits(8f))

        while (warmth.needsAdmission) warmth.admitNextFrame()
        Snapshot.sendApplyNotifications()
        runCurrent()
        assertEquals(listOf(false, true, false), pending)
        assertTrue(warmth.admits(9f))
    }
}
