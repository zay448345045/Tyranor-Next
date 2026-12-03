package com.tyranor.next.ui.game

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 屏外封面预热半径（[shelfCoverWarmSpanBooks]）：门槛内必须覆盖 [shelfSlot] 会放置（会被画出来）的每一个书位，
 * 门槛外至少留出 [SHELF_COVER_WARM_BUFFER_BOOKS] 本的缓冲，且退化输入不会产生除零 / NaN。
 */
class ShelfCoverWarmSpanTest {

    /** 生产书架的三组代表性画像（横屏手机 / 竖屏手机 / 平板），与 ShelfReflectionProfile 的取值一致。 */
    private class Profile(val name: String, val viewport: Float, val coverWidth: Float, val density: Float) {
        val coverHeight: Float = coverWidth / SHELF_COVER_ASPECT_RATIO
        val spineDepth: Float = (coverWidth * 0.15f).coerceIn(22f * density, 36f * density)
        val geometry: ShelfGeometry = ShelfGeometry(
            coverWidth = coverWidth,
            coverHeight = coverHeight,
            spineDepth = spineDepth,
            gap = 3f * density,
            restGap = 12f * density,
        )
        val rail = ShelfRail(viewport, coverHeight)
        val span: Float = shelfCoverWarmSpanBooks(geometry, viewport, rowShift = 0f, rail = rail)
    }

    private val profiles = listOf(
        Profile("landscape-phone", viewport = 2800f, coverWidth = 900f, density = 3f),
        Profile("portrait-phone", viewport = 1080f, coverWidth = 620f, density = 3f),
        Profile("tablet", viewport = 1760f, coverWidth = 760f, density = 2f),
        Profile("compact", viewport = 544f, coverWidth = 300f, density = 2f),
    )

    /**
     * [Modifier.shelfSlot] 的放置门槛：`abs(screenX) > viewport * 0.5 + coverWidth * 0.85` 才不放置。
     * 斜轨放平时 `screenX == centerX(offset) + rowShift`，停稳居中时 `rowShift == 0`，所以最远的被放置书位
     * 就是满足 `centerX(offset) <= 门槛` 的最大偏移。
     */
    private fun furthestPlacedBooks(profile: Profile): Float {
        val threshold = profile.viewport * 0.5f + profile.coverWidth * 0.85f
        var offset = 0f
        while (profile.geometry.centerX(offset + 0.01f) <= threshold && offset < 40f) {
            offset += 0.01f
        }
        return offset
    }

    @Test
    fun warmSpanCoversEveryPlacedBookPlusBuffer() {
        for (profile in profiles) {
            val placed = furthestPlacedBooks(profile)
            // 门槛外还留两本缓冲：可见窗口内（被放置的书位）一定已经在解码
            assertTrue(
                "${profile.name}: warm ${profile.span} must cover placed ${placed} + buffer",
                profile.span - placed >= SHELF_COVER_WARM_BUFFER_BOOKS - 1e-3f,
            )
        }
    }

    @Test
    fun warmSpanScalesWithViewportAndShelfPitch() {
        val geometry = profiles.first().geometry
        val wide = shelfCoverWarmSpanBooks(geometry, 2800f, 0f, ShelfRail(2800f, geometry.coverHeight))
        val narrow = shelfCoverWarmSpanBooks(geometry, 1080f, 0f, ShelfRail(1080f, geometry.coverHeight))
        assertTrue(wide > narrow)

        val sparse = ShelfGeometry(
            geometry.coverWidth, geometry.coverHeight, geometry.spineDepth, gap = 75f, restGap = 36f,
        )
        val rail = ShelfRail(2800f, geometry.coverHeight)
        assertTrue(wide > shelfCoverWarmSpanBooks(sparse, 2800f, 0f, rail))
    }

    @Test
    fun warmSpanCoversBothShiftedEndsOnAVeryWideShortShelf() {
        val profile = Profile("ultrawide-short", viewport = 2800f, coverWidth = 320f, density = 2f)
        val count = 70
        val viewport = profile.viewport
        val geometry = profile.geometry
        val rail = profile.rail
        val endPad = 40f

        for (position in listOf(0f, (count - 1).toFloat())) {
            val shift = geometry.rowShift(position, count, viewport, endPad)
            assertTrue("fixture needs a real edge shift", abs(shift) > viewport / 4f)
            val visible = (0 until count).map { it - position }.filter { offset ->
                shelfSlotOnScreen(rail.screenX(geometry.centerX(offset) + shift), viewport, geometry.coverWidth)
            }
            val furthest = visible.maxOf { abs(it) }
            val warmSpan = shelfCoverWarmSpanBooks(geometry, viewport, shift, rail)
            assertTrue("the unshifted span misses a placed book", profile.span < furthest)
            assertTrue("$position farthest placed=$furthest warm=$warmSpan", warmSpan >= furthest + 2f)
        }
    }

    @Test
    fun warmSpanIsFiniteForAZeroPitch() {
        val geometry = ShelfGeometry(0f, 0f, 0f, 0f, 0f)
        val span = shelfCoverWarmSpanBooks(geometry, 1080f, 0f, ShelfRail(1080f, 0f))
        assertTrue(span.isFinite() && span > SHELF_COVER_WARM_BUFFER_BOOKS)
    }

    @Test
    fun warmSpanKeepsBufferBeyondPlacementThreshold() {
        val profile = profiles.first()
        val limit = profile.viewport * 0.5f + profile.geometry.coverWidth * SHELF_SLOT_CULL_MARGIN
        assertEquals(
            profile.geometry.offsetReach(limit) + SHELF_COVER_WARM_BUFFER_BOOKS,
            profile.span,
            1e-4f,
        )
    }
}
