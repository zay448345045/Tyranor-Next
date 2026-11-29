package com.tyranor.next.ui.game

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class ShelfBookTurnTest {
    @Test
    fun bothSpineCornersStayFixedThroughoutTheTurn() {
        val width = 400f
        val height = 600f
        val camera = shelfBookLeafCameraDistancePx(width, density = 1f)
        for (hinge in listOf(-10f, 0f, 10f)) {
            for (step in 0..100) {
                val angle = shelfBookRigidTurnDegrees(step / 100f, hinge)
                for (corner in listOf(Offset.Zero, Offset(0f, height))) {
                    assertEquals(corner, project(corner, width, height, angle, camera))
                }
            }
        }
    }

    @Test
    fun flatPagesMatchTheOriginalFrontAndBack() {
        val width = 400f
        val height = 600f
        val camera = shelfBookLeafCameraDistancePx(width, density = 1f)
        for (t in listOf(-0.02f, 0f, 1f, 1.02f)) {
            val angle = shelfBookRigidTurnDegrees(t, hinge = 0f)
            val expectedX = if (t <= 0f) width else -width
            assertEquals(Offset(expectedX, 0f), project(Offset(width, 0f), width, height, angle, camera))
            assertEquals(Offset(expectedX, height), project(Offset(width, height), width, height, angle, camera))
            assertEquals(0f, shelfBookLeafShadeAlpha(t, fadingBack = false), 0f)
            assertEquals(0f, shelfBookLeafShadeAlpha(t, fadingBack = true), 0f)
            assertEquals(0f, shelfBookCastShadow(t).strength, 0f)
        }
        assertEquals(18f, shelfBookEffectiveClippedWidthPx(18f, width, -180f, camera), 0f)
    }

    @Test
    fun perspectiveAtNinetyDegreesAddsLessThanSixPercentToOuterEdgeHeight() {
        for (density in listOf(1f, 2f, 3.5f)) {
            for (widthDp in listOf(80f, 360f, 550f)) {
                val width = widthDp * density
                val height = width * 1.5f
                val camera = shelfBookLeafCameraDistancePx(width, density)
                val angle = shelfBookRigidTurnDegrees(0.5f, hinge = 0f)
                val top = project(Offset(width, 0f), width, height, angle, camera)
                val bottom = project(Offset(width, height), width, height, angle, camera)
                assertEquals(0f, top.x, 0.001f)
                assertEquals(0f, bottom.x, 0.001f)
                assertTrue((bottom.y - top.y) / height in 1f..1.06f)
            }
        }
    }

    @Test
    fun narrowBackFitsItsStripSoonAfterCrossingTheSpine() {
        val width = 360f
        val height = 540f
        val peekWidth = 18f
        val camera = shelfBookLeafCameraDistancePx(width, density = 1f)
        for (step in 50..100) {
            val angle = shelfBookRigidTurnDegrees(step / 100f, hinge = 0f)
            val clipWidth = shelfBookEffectiveClippedWidthPx(peekWidth, width, angle, camera)
            val edge = project(Offset(clipWidth, height / 2f), width, height, angle, camera)
            assertTrue(edge.x in (-peekWidth - 0.001f)..0.001f)
            if (step >= 52) assertEquals(-peekWidth, edge.x, 0.001f)
        }
    }

    @Test
    fun movingLightIsSubtleAndTheNarrowBackFadesEarlier() {
        for (step in 0..100) {
            val t = step / 100f
            val full = shelfBookLeafShadeAlpha(t, fadingBack = false)
            val narrow = shelfBookLeafShadeAlpha(t, fadingBack = true)
            assertTrue(full in 0f..0.10f)
            assertTrue(narrow in 0f..full)
            if (t <= 0.5f) assertEquals(full, narrow, 0f)
        }
        assertEquals(0f, shelfBookLeafShadeAlpha(0.68f, fadingBack = true), 0f)
        assertTrue(shelfBookLeafShadeAlpha(0.68f, fadingBack = false) > 0.05f)
    }

    @Test
    fun castShadowFollowsTheEdgeAndStaysBelowTenPercent() {
        var previousEdge = 1f
        for (step in 0..100) {
            val shadow = shelfBookCastShadow(step / 100f)
            assertTrue(shadow.edge in 0f..previousEdge)
            assertTrue(shadow.strength in 0f..0.10f)
            assertTrue(shadow.penumbra in 0.03f..0.15f)
            if (step >= 50) assertEquals(0f, shadow.edge, 0f)
            previousEdge = shadow.edge
        }
    }

    @Test
    fun releaseSpringsSettleQuicklyAndFastDragsCannotCrossEitherEndpoint() {
        for ((target, spec) in listOf(1f to BOOK_PAGE_TURN, 0f to BOOK_PAGE_TURN_BACK)) {
            assertEquals(1f, spec.dampingRatio, 0f)
            assertEquals(-2f, shelfBookTurnVelocity(0.5f, -2f, spec), 0f)
            val spring = spec.vectorize(Float.VectorConverter)
            val end = AnimationVector1D(target)
            val fullTurn = spring.getDurationNanos(AnimationVector1D(1f - target), end, AnimationVector1D(0f))
            assertTrue(fullTurn / 1_000_000 in 300..620)
            for (initial in listOf(0f, 0.05f, 0.5f, 0.95f, 1f)) {
                val start = AnimationVector1D(initial)
                for (release in listOf(-200f, 200f)) {
                    val velocity = AnimationVector1D(shelfBookTurnVelocity(initial, release, spec))
                    for (millis in 0L..700L step 4) {
                        val progress = spring.getValueFromNanos(millis * 1_000_000L, start, end, velocity).value
                        assertTrue(progress in -1e-6f..1.000001f)
                    }
                }
            }
        }
    }

    @Test
    fun removedLeavingLeafKeepsZeroCoverAndDirectDismissKeepsPreviousCover() = runTest {
        val pages = ShelfBookPages(backgroundScope, enhanced = false, animatorsEnabled = { false })

        val closedLeaf = ShelfBookLeaf(spec = null)
        pages.push(closedLeaf)
        assertEquals(1f, pages.coverOf(closedLeaf), 0f)
        pages.closeTop { pages.remove(closedLeaf) }
        assertEquals(0f, pages.coverOf(closedLeaf), 0f)

        val directLeaf = ShelfBookLeaf(spec = null)
        pages.push(directLeaf)
        assertEquals(1f, pages.coverOf(directLeaf), 0f)
        pages.remove(directLeaf)
        assertEquals(1f, pages.coverOf(directLeaf), 0f)
    }

    @Test
    fun sheetZIndexReversesAcrossSpineAndLeftBackRevealTracksUpperLeaf() = runTest {
        // 右侧（未翻过中缝）：页码越小越靠上（0 > 1 > 2）
        assertTrue(shelfBookSheetZIndex(0f, flipped = false) > shelfBookSheetZIndex(1f, flipped = false))
        assertTrue(shelfBookSheetZIndex(1f, flipped = false) > shelfBookSheetZIndex(2f, flipped = false))
        assertTrue(shelfBookSheetZIndex(1.5f, flipped = false) > shelfBookSheetZIndex(2f, flipped = false))
        // 左侧（已翻过中缝）：页码越大越靠上（2 > 1 > 0），新翻过去的页始终盖在旧左页上方
        assertTrue(shelfBookSheetZIndex(1f, flipped = true) > shelfBookSheetZIndex(0f, flipped = true))
        assertTrue(shelfBookSheetZIndex(2f, flipped = true) > shelfBookSheetZIndex(1f, flipped = true))
        assertTrue(shelfBookSheetZIndex(1.5f, flipped = true) > shelfBookSheetZIndex(1f, flipped = true))

        val pages = ShelfBookPages(backgroundScope, enhanced = false, animatorsEnabled = { false })
        val first = ShelfBookLeaf(spec = null)
        val second = ShelfBookLeaf(spec = null)
        pages.push(first)
        // 仅 1 层子页时：主书页背面处于左侧最顶层，完全可见
        assertEquals(1f, pages.backRevealOf(null), 0f)
        pages.push(second)
        // 2 层子页且第 1 层已翻到左侧：第 1 层背面盖住主书页背面，主书页背面淡出为 0，第 1 层背面完全可见
        assertEquals(0f, pages.backRevealOf(null), 0f)
        assertEquals(1f, pages.backRevealOf(first), 0f)
        pages.closeTop { pages.remove(second) }
        // 翻回第 1 层后：主书页背面重新成为左侧最顶层，恢复可见
        assertEquals(1f, pages.backRevealOf(null), 0f)
    }

    /** 围绕实际图层枢轴投影一点。JVM 无法读取硬件 RenderNode 的矩阵。 */
    private fun project(point: Offset, width: Float, height: Float, degrees: Float, camera: Float): Offset {
        val pivotX = width * ShelfBookLeafOrigin.pivotFractionX
        val pivotY = height * ShelfBookLeafOrigin.pivotFractionY
        val rayX = point.x - pivotX
        val radians = Math.toRadians(degrees.toDouble())
        val scale = camera / (camera + rayX * sin(radians))
        return Offset(
            (pivotX + rayX * cos(radians) * scale).toFloat(),
            (pivotY + (point.y - pivotY) * scale).toFloat(),
        )
    }
}
