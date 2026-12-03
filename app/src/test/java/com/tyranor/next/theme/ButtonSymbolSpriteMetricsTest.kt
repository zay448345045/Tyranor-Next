package com.tyranor.next.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/**
 * 按键瀑布精灵的几何契约：位图必须完整包住符号（含圆头端帽与方框 miter 尖角），
 * 边长取偶数让缩回原尺寸时中心不产生半像素偏移；缓存键只由形状几何决定。
 */
class ButtonSymbolSpriteMetricsTest {
    @Test
    fun symbolsCycleInOriginalOrder() {
        assertEquals(listOf(0, 1, 2, 3, 0), (0..4).map(::buttonSymbolIndex))
        assertEquals(3, buttonSymbolIndex(-1))
        assertEquals(2, buttonSymbolIndex(-2))
    }

    @Test
    fun bitmapCoversTheCircleAndSquareFootprints() {
        val radius = 10f
        val stroke = 2f
        for (symbol in 1..2) {
            val size = buttonSymbolSpriteSizePx(radius, stroke, symbol)
            assertTrue("size must be even for symbol $symbol: $size", size % 2 == 0)
            val bitmapHalf = size / 2f
            val circleExtent = radius + stroke / 2f
            val required = if (symbol == 2) circleExtent * sqrt(2f) else circleExtent
            // 位图按 2× 超采样渲染，半边长需覆盖符号在超采样空间的真实外接范围。
            assertTrue(
                "sprite clips symbol $symbol: half=$bitmapHalf required=${required * 2f}",
                bitmapHalf >= required * 2f,
            )
        }
    }

    @Test
    fun tinyAndDegenerateInputsStayValid() {
        for (symbol in 1..2) {
            val size = buttonSymbolSpriteSizePx(0f, 0f, symbol)
            assertTrue(size >= 2)
            assertTrue(size % 2 == 0)
        }
    }

    @Test
    fun spriteKeyDependsOnlyOnShapeGeometry() {
        val circle = buttonSymbolSpriteKey(1, 10f, 2f)
        assertEquals(ButtonSymbolSpriteKey(1, 10f, 2f), circle)
        assertEquals(circle, buttonSymbolSpriteKey(5, 10f, 2f))
        assertNotEquals(circle, buttonSymbolSpriteKey(2, 10f, 2f))
        assertNotEquals(circle, buttonSymbolSpriteKey(1, 11f, 2f))
        assertNotEquals(circle, buttonSymbolSpriteKey(1, 10f, 3f))
    }

    @Test
    fun geometriesAtDifferentPixelDensitiesDoNotShareBitmaps() {
        for (index in 1..2) {
            assertNotEquals(
                buttonSymbolSpriteKey(index, radiusPx = 8f, strokePx = 1.5f),
                buttonSymbolSpriteKey(index, radiusPx = 16f, strokePx = 3f),
            )
        }
    }

    @Test
    fun overlappingStrokesAlwaysUseTheVectorPath() {
        for (index in listOf(0, 3, 4, 7)) {
            assertNull(buttonSymbolSpriteKey(index, 10f, 2f))
            assertNull(buttonSymbolSpriteKey(index, 20f, 4f))
        }
    }
}
