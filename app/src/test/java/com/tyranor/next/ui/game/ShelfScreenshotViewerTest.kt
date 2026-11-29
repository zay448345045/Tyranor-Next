package com.tyranor.next.ui.game

import com.tyranor.next.core.game.guide.GuideImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShelfScreenshotViewerTest {
    @Test
    fun opensAtTheSelectedScreenshotAndPublishesTheSettledPageOnClose() {
        val screenshots = List(7) { GuideImage("shot-$it", 1920, 1080) }
        var selected: Int? = null
        val session = ShelfScreenshotSession(screenshots, 2, null) { selected = it }

        assertEquals(2, session.initialPage)
        assertNull(selected)
        session.syncPage(5)
        assertEquals(5, selected)
        session.syncPage(0)
        assertEquals(5, selected)
    }

    @Test
    fun clampsPageAndPreservesPortraitAspectForTheFullImage() {
        val portrait = GuideImage("portrait", 800, 1600)
        var selected = -1
        val session = ShelfScreenshotSession(listOf(portrait), 6, null) { selected = it }

        assertEquals(0, session.initialPage)
        session.syncPage(2)
        assertEquals(0, selected)
        assertEquals(0.5f, screenshotViewerAspect(portrait), 0f)
    }

    @Test
    fun screenshotTierFitsTheWholeSourceAndNeverUpscales() {
        assertEquals(2048 to 1152, screenshotDecodeSize(3840, 2160))
        assertEquals(1152 to 2048, screenshotDecodeSize(2160, 3840))
        assertEquals(800 to 600, screenshotDecodeSize(800, 600))
    }

    @Test
    fun refreshKeepsTheVisibleImageByUrlOrUsesTheNearestValidIndex() {
        val first = GuideImage("first", 1600, 900)
        val selected = GuideImage("selected", 1600, 900)
        val last = GuideImage("last", 1600, 900)
        assertEquals(2, retainedScreenshotIndex(listOf(last, first, selected), selected.url, 1))
        assertEquals(1, retainedScreenshotIndex(listOf(first, last), selected.url, 2))
    }
}
