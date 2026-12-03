package com.tyranor.next.ui.common.motion

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollMotionQuantizeTest {
    private val step = 1f / 64f

    @Test
    fun zeroAndSubStepResidualsSnapToRest() {
        assertEquals(0f, quantizeScrollJellyAmount(0f), 0f)
        assertEquals(0f, quantizeScrollJellyAmount(step * 0.49f), 0f)
        assertEquals(0f, quantizeScrollJellyAmount(-step * 0.49f), 0f)
        assertEquals(0f, quantizeScrollJellyAmount(0.001f), 0f)
    }

    @Test
    fun activeAmountsRoundToTheNearestStep() {
        assertEquals(step, quantizeScrollJellyAmount(step), 0f)
        assertEquals(0.5f, quantizeScrollJellyAmount(0.5f), 0f)
        assertEquals(1f, quantizeScrollJellyAmount(0.999f), 0f)
        assertEquals(-0.5f, quantizeScrollJellyAmount(-0.5f), 0f)
        // -0.6 × 64 = -38.4 → 最近档位 -38/64
        assertEquals(-38f / 64f, quantizeScrollJellyAmount(-0.6f), 0f)
    }

    @Test
    fun quantizingIsIdempotent() {
        val values = listOf(0f, step, 0.123f, 0.5f, 0.999f, 1f, -0.3f, -0.6f)
        for (value in values) {
            val once = quantizeScrollJellyAmount(value)
            assertEquals(once, quantizeScrollJellyAmount(once), 0f)
        }
    }

    @Test
    fun nonFiniteValuesAreTreatedAsRest() {
        assertEquals(0f, quantizeScrollJellyAmount(Float.NaN), 0f)
        assertEquals(0f, quantizeScrollJellyAmount(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, quantizeScrollJellyAmount(Float.NEGATIVE_INFINITY), 0f)
    }
}
