package com.tyranor.next.core.game.shortcut

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameShortcutCropTest {
    /** Verifies the default crop centers common aspect ratios. */
    @Test
    fun initialCrop_centersLandscapePortraitAndSquareImages() {
        assertEquals(
            CropSourceRect(left = 350, top = 0, width = 900),
            initialRect(width = 1600f, height = 900f),
        )
        assertEquals(
            CropSourceRect(left = 0, top = 350, width = 900),
            initialRect(width = 900f, height = 1600f),
        )
        assertEquals(
            CropSourceRect(left = 0, top = 0, width = 1000),
            initialRect(viewport = 1000f, width = 1000f, height = 1000f),
        )
    }

    /** Verifies panning and zooming are clamped to the decoded image bounds. */
    @Test
    fun zoomAndPan_stayInsideSourceBounds() {
        val metrics = CropImageMetrics(viewportWidth = 900f, imageWidth = 1600f, imageHeight = 900f)
        val zoomed = constrainCropTransform(
            CropTransform(scale = 2f, offsetX = Float.MAX_VALUE, offsetY = -Float.MAX_VALUE),
            metrics,
        )
        val rect = requireNotNull(cropSourceRect(zoomed, metrics))

        assertEquals(450, rect.width)
        assertTrue(rect.left >= 0)
        assertTrue(rect.top >= 0)
        assertTrue(rect.left + rect.width <= 1600)
        assertTrue(rect.top + rect.width <= 900)
    }

    /** Verifies the rendered image always covers the square crop viewport. */
    @Test
    fun renderRect_alwaysCoversTheCropViewport() {
        val metrics = CropImageMetrics(viewportWidth = 900f, imageWidth = 1600f, imageHeight = 900f)
        val rect = requireNotNull(cropRenderRect(CropTransform(), metrics))

        assertTrue(rect.width >= metrics.viewportWidth)
        assertTrue(rect.height >= metrics.viewportWidth)
        assertEquals(0f, rect.top, 0.001f)
    }

    /** Verifies malformed gesture values are sanitized before export. */
    @Test
    fun invalidGestureValues_areSanitized() {
        val metrics = CropImageMetrics(viewportWidth = 512f, imageWidth = 8192f, imageHeight = 1f)
        val result = applyCropGesture(
            transform = CropTransform(scale = Float.NaN, offsetX = Float.POSITIVE_INFINITY),
            metrics = metrics,
            centroidX = Float.NaN,
            centroidY = Float.NEGATIVE_INFINITY,
            panX = Float.NaN,
            panY = Float.POSITIVE_INFINITY,
            zoom = -1f,
        )
        val rect = requireNotNull(cropSourceRect(result, metrics))

        assertTrue(result.scale.isFinite())
        assertEquals(1, rect.width)
        assertTrue(rect.left + rect.width <= 8192)
        assertTrue(rect.top + rect.width <= 1)
    }

    @Test
    fun rectangularCrop_usesIndependentBoundsAndPreservesPan() {
        val metrics = CropImageMetrics(viewportWidth = 300f, viewportHeight = 600f, imageWidth = 1800f, imageHeight = 1200f)
        val centered = initialCropTransform(metrics)
        assertEquals(CropSourceRect(600, 0, 600, 1200), cropSourceRect(centered, metrics))

        val zoomed = applyCropGesture(centered, metrics, 150f, 300f, 10000f, -10000f, 2f)
        assertEquals(CropSourceRect(0, 600, 300, 600), cropSourceRect(zoomed, metrics))
        val preview = requireNotNull(cropRenderRect(zoomed, metrics))
        assertEquals(0f, preview.left, 0.001f)
        assertEquals(-600f, preview.top, 0.001f)
    }

    /** Computes an exported crop rectangle for a test image size. */
    private fun initialRect(
        viewport: Float = 900f,
        width: Float,
        height: Float,
    ): CropSourceRect? {
        val metrics = CropImageMetrics(viewportWidth = viewport, imageWidth = width, imageHeight = height)
        return cropSourceRect(initialCropTransform(metrics), metrics)
    }
}
