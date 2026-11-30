package com.tyranor.next.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundImageSelectionTest {
    @Test
    fun pairedCropsFollowOrientation() {
        val selection = BackgroundImageSelection("portrait", "landscape")

        assertEquals("portrait", selection.preferredUri(landscape = false))
        assertEquals("landscape", selection.preferredUri(landscape = true))
    }

    @Test
    fun remainingCropServesBothOrientations() {
        val selection = BackgroundImageSelection("portrait", "landscape")

        assertEquals("landscape", selection.without("portrait").preferredUri(landscape = false))
        assertEquals("portrait", selection.without("landscape").preferredUri(landscape = true))
        assertTrue(BackgroundImageSelection("legacy").without("legacy").isEmpty)
    }
}
