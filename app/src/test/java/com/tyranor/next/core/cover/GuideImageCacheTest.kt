package com.tyranor.next.core.cover

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuideImageCacheTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun exceedingTheLimitEvictsTheLeastRecentlyAccessedImage() {
        val imageDir = temp.newFolder("book_guide_images")
        val coverDir = temp.newFolder("covers_remote")
        val cache = GuideImageCache(imageDir, maxBytes = 8)
        val reopened = image(imageDir, "guide_reopened.jpg", modified = 1000)
        val oldest = image(imageDir, "guide_oldest.jpg", modified = 2000)
        val recent = image(imageDir, "guide_recent.jpg", modified = 4000)
        val cover = image(coverDir, "cover.jpg", modified = 1000)
        val downloading = image(imageDir, "cover_download_staged.tmp", modified = 1000)

        cache.touch(reopened, now = 3000)
        cache.prune(recent)

        assertEquals(3000L, reopened.lastModified())
        assertFalse(oldest.exists())
        assertTrue(recent.isFile)
        assertTrue(cover.isFile)
        assertTrue(downloading.isFile)
        assertEquals(8L, imageDir.listFiles()!!.filter { it.extension == "jpg" }.sumOf { it.length() })
    }

    private fun image(dir: File, name: String, modified: Long): File = File(dir, name).apply {
        writeBytes(ByteArray(4))
        assertTrue(setLastModified(modified))
    }
}
