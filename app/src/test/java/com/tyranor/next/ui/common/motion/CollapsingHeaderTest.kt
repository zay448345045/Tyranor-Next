package com.tyranor.next.ui.common.motion

import org.junit.Assert.assertEquals
import org.junit.Test

class CollapsingHeaderTest {
    @Test
    fun upwardDragCollapsesHeaderBeforeScrollingList() {
        val firstDrag = -60f
        val firstConsumed = collapsingHeaderPreScroll(0f, 100f, firstDrag)
        assertEquals(0f, firstDrag - firstConsumed, 0f)

        val secondDrag = -70f
        val secondConsumed = collapsingHeaderPreScroll(-firstConsumed, 100f, secondDrag)
        assertEquals(-40f, secondConsumed, 0f)
        assertEquals(-30f, secondDrag - secondConsumed, 0f)
    }

    @Test
    fun downwardDragExpandsHeaderOnlyAfterListExhaustsItsScroll() {
        val drag = 70f
        assertEquals(0f, collapsingHeaderPreScroll(100f, 100f, drag), 0f)
        assertEquals(0f, collapsingHeaderPostScroll(100f, availableY = drag - 70f), 0f)
        assertEquals(40f, collapsingHeaderPostScroll(100f, availableY = drag - 30f), 0f)
    }

    @Test
    fun lowVelocitySettlesAtNearestEndAndMidpointFavorsCollapse() {
        assertEquals(0f, collapsingHeaderSnapTarget(0.4f, 100f, 40f), 0f)
        assertEquals(1f, collapsingHeaderSnapTarget(0.6f, 100f, -40f), 0f)
        assertEquals(1f, collapsingHeaderSnapTarget(0.5f, 100f, 0f), 0f)
    }

    @Test
    fun fasterReleaseFavorsTheDirectionOfTravel() {
        assertEquals(1f, collapsingHeaderSnapTarget(0.3f, 100f, -300f), 0f)
        assertEquals(0f, collapsingHeaderSnapTarget(0.7f, 100f, 300f), 0f)
    }

    @Test
    fun scrollConsumptionStopsAtBothLimitsAndIgnoresTheWrongDirection() {
        assertEquals(-25f, collapsingHeaderPreScroll(75f, 100f, -500f), 0f)
        assertEquals(25f, collapsingHeaderPostScroll(25f, 500f), 0f)
        assertEquals(0f, collapsingHeaderPreScroll(100f, 100f, -500f), 0f)
        assertEquals(0f, collapsingHeaderPostScroll(0f, 500f), 0f)
        assertEquals(0f, collapsingHeaderPostScroll(50f, -500f), 0f)
        assertEquals(0f, collapsingHeaderPreScroll(0f, 0f, -500f), 0f)
        assertEquals(0f, collapsingHeaderSnapTarget(0.7f, 0f, -300f), 0f)
    }
}
