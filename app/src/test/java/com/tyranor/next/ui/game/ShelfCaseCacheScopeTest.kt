package com.tyranor.next.ui.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 柜体停稳缓存的边界，以及书脊 / 倒影离屏层只给真正画在视口里的书位建立。
 *
 * 背景：Wave 2-B 给柜体（`shelfCase` 的 Spacer）加了停稳缓存，书架拖动极快，但离屏图层按节点
 * 自身边界裁切，把溢出柜格的整页环境光切掉了——静态跨 APK 对比整页背景偏暗 4–8 级。
 * Wave 2-C 只移除柜体这一处缓存，整页背景 / 顶栏 / 搜索 / 底栏的差异立刻回到 0.000%。
 */
class ShelfCaseCacheScopeTest {
    /**
     * 柜体背光必须溢出柜格：竖直半径约 0.47 倍舞台宽，远大于柜格半高。
     * 只要它还溢出，柜体就不能套 `CompositingStrategy.Offscreen`（缓存会把它切出一条硬边）。
     */
    @Test
    fun caseWallGlowOverflowsTheCaseBoxSoTheCaseMustNotBeCached() {
        // MuMu 1 px 门禁的窗口：宽 2800 px，书架舞台高约 550 px
        assertTrue(shelfWallGlowSpillsOutsideCase(widthPx = 2800f, caseHeightPx = 550f))
        assertEquals(2800f * 0.75f * 0.62f, shelfWallGlowVerticalRadius(2800f), 0.01f)
        // 手机竖屏同样溢出（宽约 1080 px、舞台高约 700 px）
        assertTrue(shelfWallGlowSpillsOutsideCase(widthPx = 1080f, caseHeightPx = 700f))
        // 平板横屏（很矮的舞台）溢出得更明显
        assertTrue(shelfWallGlowSpillsOutsideCase(widthPx = 2800f, caseHeightPx = 420f))
    }

    /** 反例：只有柜格高到离谱时才不溢出——用于说明这条判据不是恒真。 */
    @Test
    fun onlyAnAbsurdlyTallCaseWouldContainTheGlow() {
        val width = 1080f
        val justContains = shelfWallGlowVerticalRadius(width) * 2f
        assertFalse(shelfWallGlowSpillsOutsideCase(widthPx = width, caseHeightPx = justContains + 1f))
    }

    /**
     * 书位是否落在视口里：`shelfSlot` 用它决定要不要 place，书脊 / 倒影的离屏层用同一个判据。
     * 没有被 place 的子项一笔都不画，也就不该占一张离屏 FBO。
     */
    @Test
    fun slotStaysOnScreenUpToTheSharedCullMargin() {
        val viewport = 1080f
        val cover = 240f
        val edge = viewport * 0.5f + cover * SHELF_SLOT_CULL_MARGIN
        assertTrue(shelfSlotOnScreen(0f, viewport, cover))
        assertTrue(shelfSlotOnScreen(edge, viewport, cover))
        assertTrue(shelfSlotOnScreen(-edge, viewport, cover))
        assertFalse(shelfSlotOnScreen(edge + 0.5f, viewport, cover))
        assertFalse(shelfSlotOnScreen(-edge - 0.5f, viewport, cover))
    }

    /** 未测量出宽度（viewport = 0）时不裁任何书位，保持首帧与无投影路径一致。 */
    @Test
    fun unknownViewportNeverCulls() {
        assertTrue(shelfSlotOnScreen(1_000_000f, viewport = 0f, coverWidth = 240f))
        assertTrue(shelfSlotOnScreen(-1_000_000f, viewport = 0f, coverWidth = 240f))
    }

    /** 余量必须够两盒同时半转时贴边的书不被剪掉，又不能大到把屏幕外的书也留进来。 */
    @Test
    fun cullMarginStaysBetweenTheHalfTurnedBoxAndTheNextBook() {
        assertTrue(SHELF_SLOT_CULL_MARGIN > 0.5f)
        assertTrue(SHELF_SLOT_CULL_MARGIN < 1f)
    }
}
