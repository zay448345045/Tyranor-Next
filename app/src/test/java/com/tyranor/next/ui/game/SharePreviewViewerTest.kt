package com.tyranor.next.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.tyranor.next.ui.common.ImageViewerGeometry
import com.tyranor.next.ui.common.ViewerGesture
import com.tyranor.next.ui.common.imageViewerPageIndex
import com.tyranor.next.ui.common.imageViewerShouldDismiss
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharePreviewViewerTest {
    @Test
    fun ordinaryImageFitsAndCentersInViewport() {
        val geometry = ImageViewerGeometry(Size(400f, 600f), Size(800f, 1000f))

        assertEquals(0.5f, geometry.fitScale, 0f)
        assertEquals(Rect(0f, 50f, 400f, 550f), geometry.bounds(geometry.initial))
    }

    @Test
    fun tallImageFitsWidthAndOpensAtTop() {
        val geometry = ImageViewerGeometry(Size(400f, 600f), Size(800f, 2400f))

        assertEquals(0.5f, geometry.fitScale, 0f)
        assertEquals(Rect(0f, 0f, 400f, 1200f), geometry.bounds(geometry.initial))
        assertEquals(ViewerGesture.Dismiss, geometry.gesture(geometry.initial, Offset(0f, 20f), pinching = false, hasMultiplePages = true))
        assertEquals(ViewerGesture.Image, geometry.gesture(geometry.initial, Offset(0f, -20f), pinching = false, hasMultiplePages = true))
        val scrolled = geometry.clamp(geometry.transform(geometry.initial, Offset.Zero, Offset(0f, -800f), 1f))
        assertEquals(Rect(0f, -600f, 400f, 600f), geometry.bounds(scrolled))
        assertEquals(ViewerGesture.Image, geometry.gesture(scrolled, Offset(0f, 20f), pinching = false, hasMultiplePages = true))
        assertNull(geometry.gesture(scrolled, Offset(40f, 10f), pinching = false, hasMultiplePages = true))
    }

    @Test
    fun doubleTapKeepsImagePointUnderFingerAndReturnsToFit() {
        val geometry = ImageViewerGeometry(Size(400f, 600f), Size(800f, 1200f))
        val tap = Offset(100f, 200f)
        val before = geometry.bounds(geometry.initial)
        val zoomed = geometry.doubleTap(geometry.initial, tap)
        val after = geometry.bounds(zoomed)

        assertEquals(2.5f, zoomed.zoom, 0f)
        assertEquals((tap.x - before.left) / before.width, (tap.x - after.left) / after.width, 0.001f)
        assertEquals((tap.y - before.top) / before.height, (tap.y - after.top) / after.height, 0.001f)
        assertEquals(geometry.initial, geometry.doubleTap(zoomed, tap))
    }

    @Test
    fun imagePanningAndZoomStayWithinBoundsWhenSettled() {
        val geometry = ImageViewerGeometry(Size(400f, 600f), Size(800f, 600f))
        val zoomed = geometry.transform(geometry.initial, Offset(200f, 300f), Offset(10_000f, -10_000f), 8f)
        val clamped = geometry.clamp(zoomed)

        assertEquals(4f, clamped.zoom, 0f)
        assertEquals(Offset(600f, -300f), clamped.offset)
        assertEquals(ViewerGesture.Image, geometry.gesture(clamped, Offset(40f, 10f), pinching = false, hasMultiplePages = true))
        assertEquals(ViewerGesture.Image, geometry.gesture(geometry.initial, Offset.Zero, pinching = true, hasMultiplePages = true))
        val back = geometry.transform(clamped, Offset.Zero, Offset.Zero, 0.01f)
        assertEquals(geometry.initial, geometry.clamp(back))
    }

    @Test
    fun slidingOnSingleFittedPageWithoutPanningDoesNotActAsATap() {
        val geometry = ImageViewerGeometry(Size(400f, 600f), Size(800f, 800f))

        assertEquals(ViewerGesture.Ignore, geometry.gesture(geometry.initial, Offset(40f, 0f), pinching = false, hasMultiplePages = false))
        assertEquals(ViewerGesture.Ignore, geometry.gesture(geometry.initial, Offset(0f, -40f), pinching = false, hasMultiplePages = false))
    }

    @Test
    fun dragDismissNeedsFullThreshold() {
        assertFalse(imageViewerShouldDismiss(119.9f, 120f))
        assertTrue(imageViewerShouldDismiss(120f, 120f))
        assertTrue(imageViewerShouldDismiss(180f, 120f))
    }

    @Test
    fun openingAndClosingUseValidPreviewPages() {
        val startPage = imageViewerPageIndex(1, pageCount = 3)
        val finalSettledPage = imageViewerPageIndex(2, pageCount = 3)

        assertEquals(1, startPage)
        assertEquals(2, finalSettledPage)
        assertEquals(0, imageViewerPageIndex(-1, pageCount = 3))
        assertEquals(2, imageViewerPageIndex(5, pageCount = 3))
        assertEquals(0, imageViewerPageIndex(2, pageCount = 1))
    }
}
