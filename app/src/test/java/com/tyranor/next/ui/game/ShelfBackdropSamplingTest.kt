package com.tyranor.next.ui.game

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random
import kotlin.math.roundToInt

/**
 * 书架背景色晕的像素路径回归测试：
 * 预计算的 X 采样必须与原先逐行浮点计算逐位一致，打包混合必须与逐通道标量公式逐位一致
 * （含全部 0..256 权重、端点、源图 alpha 与各通道边界）。
 */
class ShelfBackdropSamplingTest {

    private fun legacyColumns(srcW: Int, srcH: Int, dstW: Float, dstH: Float, w: Int): IntArray {
        val safeSrcW = srcW.coerceAtLeast(1)
        val safeSrcH = srcH.coerceAtLeast(1)
        val scale = maxOf(dstW / safeSrcW, dstH / safeSrcH).coerceAtLeast(1e-4f)
        val dx = (dstW - safeSrcW * scale) * 0.5f
        val maxX = (safeSrcW - 1).coerceAtLeast(0)
        val out = IntArray(w * 4)
        for (x in 0 until w) {
            val pxCoord = ((x + 0.5f) / w) * dstW
            val sx = ((pxCoord - dx) / scale - 0.5f).coerceIn(0f, maxX.toFloat())
            val x0 = sx.toInt()
            val x1 = (x0 + 1).coerceAtMost(maxX)
            val fx = ((sx - x0) * 256f).roundToInt().coerceIn(0, 256)
            val o = x * 4
            out[o] = x0
            out[o + 1] = x1
            out[o + 2] = fx
            out[o + 3] = 256 - fx
        }
        return out
    }

    private fun legacyBlend(c0: Int, c1: Int, weight: Int): Int {
        val inv = 256 - weight
        val r = ((((c0 ushr 16) and 0xFF) * inv) + (((c1 ushr 16) and 0xFF) * weight)) shr 8
        val g = ((((c0 ushr 8) and 0xFF) * inv) + (((c1 ushr 8) and 0xFF) * weight)) shr 8
        val b = (((c0 and 0xFF) * inv) + ((c1 and 0xFF) * weight)) shr 8
        return (r shl 16) or (g shl 8) or b
    }

    @Test
    fun precomputedColumnsMatchLegacyFormulaForFixedLayouts() {
        val layouts = listOf(
            // srcW, srcH, columns
            intArrayOf(18, 24, 18),
            intArrayOf(1, 1, 18),
            intArrayOf(3, 5, 18),
            intArrayOf(18, 24, 1),
            intArrayOf(18, 24, 7),
            intArrayOf(18, 24, 42),
            intArrayOf(40, 80, 18),
            intArrayOf(7, 3, 18),
        )
        val sizes = listOf(
            floatArrayOf(18f, 96f),
            floatArrayOf(1080f, 2400f),
            floatArrayOf(2560f, 1600f),
            floatArrayOf(17.5f, 96.5f),
            floatArrayOf(2f, 1f),
            floatArrayOf(0.01f, 0.01f),
            floatArrayOf(1f, 1f),
        )
        for (layout in layouts) {
            for (size in sizes) {
                val expected = legacyColumns(layout[0], layout[1], size[0], size[1], layout[2])
                val actual = shelfBackdropSampleColumns(layout[0], layout[1], size[0], size[1], layout[2])
                assertArrayEquals(
                    "src=${layout[0]}x${layout[1]} dst=${size[0]}x${size[1]} w=${layout[2]}",
                    expected,
                    actual,
                )
            }
        }
    }

    @Test
    fun precomputedColumnsMatchLegacyFormulaForSeededRandomLayouts() {
        val random = Random(20261130L)
        repeat(400) {
            val srcW = 1 + random.nextInt(200)
            val srcH = 1 + random.nextInt(200)
            val w = 1 + random.nextInt(48)
            val dstW = 0.5f + random.nextFloat() * 4096f
            val dstH = 0.5f + random.nextFloat() * 4096f
            assertArrayEquals(
                "src=${srcW}x${srcH} dst=${dstW}x${dstH} w=$w",
                legacyColumns(srcW, srcH, dstW, dstH, w),
                shelfBackdropSampleColumns(srcW, srcH, dstW, dstH, w),
            )
        }
    }

    @Test
    fun packedBlendMatchesScalarChannelsForEveryWeightAndBoundaryPattern() {
        val patterns = intArrayOf(
            0x000000, 0xFFFFFF, 0xFF0000, 0x00FF00, 0x0000FF,
            0x010101, 0x7F7F7F, 0x808080, 0xFEFEFE, 0x123456,
            0xABCDEF, 0x102030, 0xF0E0D0, 0x800000, 0x008000, 0x000080,
            0xFF123456.toInt(), 0x00123456, 0x80ABCDEF.toInt(), 0xFFFFFFFF.toInt(),
        )
        for (c0 in patterns) {
            for (c1 in patterns) {
                for (weight in 0..256) {
                    val actual = blendShelfBackdropRgb(c0, c1, 256 - weight, weight)
                    assertEquals("c0=$c0 c1=$c1 weight=$weight", legacyBlend(c0, c1, weight), actual)
                    assertEquals(
                        "alpha must stay zero: c0=$c0 c1=$c1 weight=$weight",
                        0,
                        actual and 0xFF000000.toInt(),
                    )
                }
            }
        }
    }

    @Test
    fun packedBlendMatchesScalarChannelsForSeededRandomColors() {
        val random = Random(20261130L)
        repeat(2000) {
            val c0 = random.nextInt()
            val c1 = random.nextInt()
            for (weight in 0..256) {
                val actual = blendShelfBackdropRgb(c0, c1, 256 - weight, weight)
                assertEquals("c0=$c0 c1=$c1 weight=$weight", legacyBlend(c0, c1, weight), actual)
                assertEquals(0, actual and 0xFF000000.toInt())
            }
        }
    }

    @Test
    fun packedBlendEndpointsReturnSelectedWashRgbWithoutSourceAlpha() {
        val a = 0xFF123456.toInt()
        val b = 0x78ABCDEF
        assertEquals(0x123456, blendShelfBackdropRgb(a, b, 256, 0))
        assertEquals(0xABCDEF, blendShelfBackdropRgb(a, b, 0, 256))
    }
}
