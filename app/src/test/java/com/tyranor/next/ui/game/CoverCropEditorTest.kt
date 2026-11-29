package com.tyranor.next.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.tyranor.next.core.game.notes.CoverFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverCropEditorTest {
    @Test
    fun defaultShowsTheEntireSourceAtFitAndMatchesTheDefaultCrop() {
        val geometry = CoverCropGeometry(1000, 1400, 1f)
        val aperture = geometry.aperture(Size(600f, 700f))
        val image = geometry.imageBounds(aperture, geometry.defaultFrame)

        assertArrayEquals(floatArrayOf(50f, 0f, 550f, 700f), image.edges(), 0.001f)
        assertArrayEquals(cropBox(1000, 1400, 1f, null), sourceCrop(geometry, aperture, image), 0.001f)
    }

    @Test
    fun panningAndPinchingKeepTheFocalPixelUnderTheFingerAndRoundTripToTheRenderer() {
        for (aspect in listOf(1f, 3.4f, 0.75f)) {
            val geometry = CoverCropGeometry(1600, 900, aspect)
            val aperture = geometry.aperture(Size(780f, 580f))
            val start = CoverFrame(1.5f, 0.48f, 0.52f)
            val pivot = aperture.center + Offset(21f, -17f)
            val pan = Offset(17f, 24f)
            val moved = geometry.clamp(geometry.transform(start, aperture, pivot, pan, zoomBy = 1.35f))
            val before = geometry.imageBounds(aperture, start)
            val after = geometry.imageBounds(aperture, moved)

            assertEquals(2.025f, moved.zoom, 0.001f)
            assertArrayEquals(sourcePoint(geometry, before, pivot), sourcePoint(geometry, after, pivot + pan), 0.001f)
            assertArrayEquals(cropBox(1600, 900, aspect, moved), sourceCrop(geometry, aperture, after), 0.001f)
        }
    }

    @Test
    fun dragAndZoomLimitsKeepTheFrameCoveredDuringStretchAndAtRest() {
        val geometry = CoverCropGeometry(1000, 1400, 1f)
        val aperture = geometry.aperture(Size(600f, 700f))
        val start = geometry.defaultFrame
        val dragged = geometry.transform(start, aperture, aperture.center, Offset(-800f, 900f), zoomBy = 0.1f)
        val settled = geometry.clamp(dragged)
        val stretched = geometry.elastic(dragged, settled)

        assertEquals(1f, settled.zoom, 0f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1000f, 1000f), cropBox(1000, 1400, 1f, settled), 0.001f)
        assertTrue(stretched.zoom > settled.zoom)
        val stretchedBox = sourceCrop(geometry, aperture, geometry.imageBounds(aperture, stretched))
        assertTrue(stretchedBox[0] >= -0.001f && stretchedBox[2] <= 1000.001f)
        assertTrue(stretchedBox[1] >= -0.001f && stretchedBox[3] <= 1400.001f)

        val max = geometry.transform(start, aperture, aperture.center, Offset(1600f, -1800f), zoomBy = 100f)
        val maxSettled = geometry.clamp(max)
        assertEquals(CoverFrame.MAX_ZOOM, maxSettled.zoom, 0f)
        assertEquals(maxSettled, geometry.elastic(max, maxSettled))
        assertArrayEquals(floatArrayOf(0f, 1150f, 250f, 1400f), cropBox(1000, 1400, 1f, maxSettled), 0.001f)
    }

    @Test
    fun doubleTapTogglesBetweenOneAndTwoTimesAroundTheTappedPixel() {
        val geometry = CoverCropGeometry(1000, 1400, 1f)
        val aperture = geometry.aperture(Size(600f, 700f))
        val start = geometry.defaultFrame
        val tap = aperture.center + Offset(20f, 30f)
        val zoomed = geometry.doubleTap(start, aperture, tap)
        val reset = geometry.doubleTap(zoomed, aperture, tap)

        assertEquals(2f, zoomed.zoom, 0f)
        assertArrayEquals(
            sourcePoint(geometry, geometry.imageBounds(aperture, start), tap),
            sourcePoint(geometry, geometry.imageBounds(aperture, zoomed), tap),
            0.001f,
        )
        assertEquals(1f, reset.zoom, 0f)
        assertEquals(start.cx, reset.cx, 0.001f)
        assertEquals(start.cy, reset.cy, 0.001f)
    }

    @Test
    fun accessibleStepsZoomAroundTheCenterAndPanWithinTheCropLimits() {
        val geometry = CoverCropGeometry(1000, 1000, 1f)
        val start = geometry.defaultFrame
        assertEquals(start, geometry.adjust(start, Offset(0.12f, 0f), zoomBy = 1f))

        val zoomed = geometry.adjust(start, Offset.Zero, zoomBy = 2f)
        assertEquals(CoverFrame(2f, 0.5f, 0.5f), zoomed)

        val moved = geometry.adjust(zoomed, Offset(-0.12f, 0.12f), zoomBy = 1f)
        assertEquals(0.56f, moved.cx, 0.001f)
        assertEquals(0.44f, moved.cy, 0.001f)
        assertEquals(start, geometry.adjust(moved, Offset.Zero, zoomBy = 0.1f))
    }

    @Test
    fun onlyVisibleCoverPixelsHitTheCropAction() {
        assertFalse(containsCoverPoint(-1f, 2f, 80f, 60f, CardCoverShape.Rectangle))
        assertTrue(containsCoverPoint(0f, 0f, 80f, 60f, CardCoverShape.Rectangle))
        assertFalse(containsCoverPoint(2f, 2f, 60f, 60f, CardCoverShape.Circle))
        assertTrue(containsCoverPoint(30f, 4f, 60f, 60f, CardCoverShape.Circle))

        val rounded = CardCoverShape.Rounded(topRadius = 12f, bottomRadius = 0f)
        assertFalse(containsCoverPoint(2f, 2f, 80f, 60f, rounded))
        assertTrue(containsCoverPoint(12f, 2f, 80f, 60f, rounded))
        assertTrue(containsCoverPoint(2f, 58f, 80f, 60f, rounded))
    }

    private fun Rect.edges() = floatArrayOf(left, top, right, bottom)

    private fun sourcePoint(geometry: CoverCropGeometry, image: Rect, point: Offset) = floatArrayOf(
        (point.x - image.left) / image.width * geometry.imageWidth,
        (point.y - image.top) / image.height * geometry.imageHeight,
    )

    private fun sourceCrop(geometry: CoverCropGeometry, aperture: Rect, image: Rect): FloatArray {
        val topLeft = sourcePoint(geometry, image, aperture.topLeft)
        val bottomRight = sourcePoint(geometry, image, aperture.bottomRight)
        return topLeft + bottomRight
    }
}
