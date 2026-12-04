package com.tyranor.next.core.game.guide

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuideDiskCacheTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun cachedEntrySkipsFetchRegardlessOfItsAge() {
        val files = temp.newFolder()
        val cache = temp.newFolder()
        val original = """{"fetched_at":1,"body":{"items":[]}}"""
        assertTrue(GuideDiskCache(files, cache).write("walkthroughs_1", original))
        val reopened = GuideDiskCache(files, cache)

        val result = loadGuideEntry(false, { reopened.read("walkthroughs_1") }) {
            error("A cached entry must not fetch")
        }

        assertEquals(GuideResult.Success(original), result)
    }

    @Test
    fun missingEntryFetchesOnce() {
        val cache = GuideDiskCache(temp.newFolder(), temp.newFolder())
        var calls = 0
        val result = loadGuideEntry(false, { cache.read("work_1") }) {
            calls++
            GuideResult.Success("first response")
        }

        assertEquals(GuideResult.Success("first response"), result)
        assertEquals(1, calls)
    }

    @Test
    fun refreshFetchesOnceAndFailureKeepsThePreviousEntry() {
        val files = temp.newFolder()
        val legacy = temp.newFolder()
        val cache = GuideDiskCache(files, legacy)
        assertTrue(cache.write("work_1", "old response"))
        var calls = 0
        val result = loadGuideEntry(true, { cache.read("work_1") }) {
            calls++
            GuideResult.Failure(GuideErrorCode.NETWORK)
        }

        assertEquals(GuideResult.Failure(GuideErrorCode.NETWORK), result)
        assertEquals(1, calls)
        assertEquals("old response", GuideDiskCache(files, legacy).read("work_1"))
    }

    @Test
    fun legacyFileMigratesOnFirstReadAndPersistentFileWins() {
        val files = temp.newFolder()
        val legacy = temp.newFolder()
        val cache = GuideDiskCache(files, legacy)
        val oldDir = File(legacy, "book_guide/v2")
        assertTrue(oldDir.mkdirs())
        val oldFile = File(oldDir, "character_3.json")
        oldFile.writeText("""{"fetched_at":42,"body":{"character":{}}}""")
        val original = oldFile.readText()

        assertEquals(original, cache.read("character_3"))
        assertEquals(original, File(files, "book_guide/v2/character_3.json").readText())
        assertFalse(oldFile.exists())

        oldFile.writeText("different legacy response")
        assertEquals(original, GuideDiskCache(files, legacy).read("character_3"))
    }

    @Test
    fun refreshingOneEntryDoesNotReplaceAnother() {
        val cache = GuideDiskCache(temp.newFolder(), temp.newFolder())
        assertTrue(cache.write("work_1", "old first response"))
        assertTrue(cache.write("work_2", "second response"))

        val result = loadGuideEntry(true, { cache.read("work_1") }) {
            assertTrue(cache.write("work_1", "updated first response"))
            GuideResult.Success("updated first response")
        }

        assertEquals(GuideResult.Success("updated first response"), result)
        assertEquals("updated first response", cache.read("work_1"))
        assertEquals("second response", cache.read("work_2"))
    }
}
