package com.tyranor.next.core.game.shortcut

import org.junit.Assert.assertEquals
import org.junit.Test

/** 短边按向下取整判断是否仍够屏长边，像素预算按向上取整，只在 2 的幂中减半。 */
class BackgroundRegionSampleTest {
    @Test
    fun halvesBothOrientations() {
        assertEquals(4, backgroundRegionSample(4096, 8192, screenLongEdge = 1000, maxPixels = Long.MAX_VALUE))
        assertEquals(4, backgroundRegionSample(8192, 4096, screenLongEdge = 1000, maxPixels = Long.MAX_VALUE))
    }

    @Test
    fun keepsFullResolutionWhenShortEdgeIsInsufficient() {
        assertEquals(1, backgroundRegionSample(1080, 1920, screenLongEdge = 2560, maxPixels = Long.MAX_VALUE))
        assertEquals(1, backgroundRegionSample(1999, 4000, screenLongEdge = 1000, maxPixels = Long.MAX_VALUE))
    }

    @Test
    fun countsOddPixelBudgetWithCeiling() {
        assertEquals(4, backgroundRegionSample(1001, 1000, screenLongEdge = 320, maxPixels = 250_200))
        assertEquals(2, backgroundRegionSample(1001, 1000, screenLongEdge = 320, maxPixels = 250_500))
    }

    @Test
    fun handlesHugeDimensions() {
        assertEquals(128, backgroundRegionSample(100_000, 100_000, screenLongEdge = 1920, maxPixels = 1_000_000))
    }
}
