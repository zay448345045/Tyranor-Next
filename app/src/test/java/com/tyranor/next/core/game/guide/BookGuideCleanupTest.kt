package com.tyranor.next.core.game.guide

import com.tyranor.next.core.cover.guideImageDir
import com.tyranor.next.core.cover.guideImageFileName
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.testing.InMemoryPreferencesContext
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BookGuideCleanupTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun deletesExclusiveEntriesAndImagesButKeepsSharedAndUnattributedImages() = runBlocking {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val kept = game("kept", "2")
        val exclusiveCover = storage.image("cover-only")
        val shared = storage.image("shared")
        val related = storage.image("related")
        val portrait = storage.image("portrait")
        val unknown = storage.image("unattributed")
        val legacyPortrait = storage.image("portrait", legacy = true)
        val cover = File(storage.files, "covers_remote/${portrait.name}").apply {
            parentFile!!.mkdirs()
            writeText("game cover")
        }
        storage.entry("work_1", """
            {"id":"1","display_name":"First","cover":${imageJson("cover-only")},
             "screenshots":[${imageJson("shared")}],
             "characters":[{"id":"5","display_name":"Exclusive"},{"id":"6","display_name":"Shared"}],
             "relations":[{"work":{"id":"3","display_name":"Related"}}]}
        """)
        storage.entry("work_2", """
            {"id":"2","display_name":"Kept","cover":${imageJson("shared")},
             "characters":[{"id":"6","display_name":"Shared"}]}
        """)
        val oldRelated = storage.legacyEntry(
            "work_3", """{"id":"3","display_name":"Related","cover":${imageJson("related")}}""",
        )
        storage.entry("character_5", """{"character":{"id":"5","display_name":"Exclusive","image":${imageJson("portrait")}},"appearances":{"items":[]}}""")
        storage.entry("character_6", """{"character":{"id":"6","display_name":"Shared"},"appearances":{"items":[]}}""")
        storage.entry("walkthroughs_1", """{"items":[{"id":"91","work_id":"1"}]}""")
        storage.entry("walkthrough_91", """{"id":"91","work_id":"1","chart":{}}""")
        storage.entry("walkthrough_92", """{"id":"92","work_id":"1","chart":{}}""")

        cleanupRemovedBooks(storage.context, listOf(deleted), ::unexpectedFailure) { listOf(kept) }

        listOf("work_1", "work_3", "character_5", "walkthroughs_1", "walkthrough_91", "walkthrough_92").forEach {
            assertNull(it, storage.disk.read(it))
        }
        assertFalse(oldRelated.exists())
        assertTrue(storage.disk.read("work_2") != null)
        assertTrue(storage.disk.read("character_6") != null)
        listOf(exclusiveCover, related, portrait, legacyPortrait).forEach { assertFalse(it.path, it.exists()) }
        listOf(shared, unknown, cover).forEach { assertTrue(it.path, it.isFile) }
    }

    @Test
    fun vndbAliasToTheSameWorkKeepsCatalogAndOnlyDeletesRemovedGamesTxt() = runBlocking {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val kept = game("kept", vndb = "v20")
        val cover = storage.image("shared-work")
        storage.entry("work_1", """{"id":"1","display_name":"Shared","cover":${imageJson("shared-work")}}""")
        storage.entry("vndb_v20", """{"id":"1"}""")
        val sharedNote = storage.localFile(deleted.uri, "json", "saved note", "game_notes")
        val deletedText = storage.localFile(deleted.uri, "txt", "deleted guide")
        val deletedMeta = storage.localFile(deleted.uri, "json", "metadata")
        val keptText = storage.localFile(kept.uri, "txt", "kept guide")

        cleanupRemovedBooks(storage.context, listOf(deleted), ::unexpectedFailure) { listOf(kept) }

        assertTrue(storage.disk.read("work_1") != null)
        assertTrue(storage.disk.read("vndb_v20") != null)
        assertTrue(cover.isFile)
        assertFalse(deletedText.exists())
        assertFalse(deletedMeta.exists())
        assertEquals("kept guide", keptText.readText())
        assertEquals("saved note", sharedNote.readText())
    }

    @Test
    fun unresolvedRemainingBindingPreservesSharedCandidates() = runBlocking {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val unresolved = game("kept", vndb = "20")
        storage.entry("work_1", """{"id":"1","display_name":"Possibly shared"}""")
        val local = storage.localFile(deleted.uri, "txt", "deleted guide")

        cleanupRemovedBooks(storage.context, listOf(deleted), ::unexpectedFailure) { listOf(unresolved) }

        assertTrue(storage.disk.read("work_1") != null)
        assertFalse(local.exists())
    }

    @Test
    fun cleanupSkipsAnEntryStillInTheCommittedLibrary() = runBlocking {
        val storage = Storage(temp.newFolder())
        val game = game("kept", "1")
        storage.entry("work_1", """{"id":"1","display_name":"Still in the library"}""")
        val local = storage.localFile(game.uri, "txt", "kept guide")

        cleanupRemovedBooks(storage.context, listOf(game), ::unexpectedFailure) { listOf(game) }

        assertTrue(storage.disk.read("work_1") != null)
        assertTrue(local.exists())
    }

    @Test
    fun reRegistrationAfterReadingDiskProtectsLocalGuideAndCatalog() = runBlocking {
        val storage = Storage(temp.newFolder())
        val returned = game("returned", "1")
        val local = storage.localFile(returned.uri, "txt", "kept guide")
        storage.entry("work_1", """{"id":"1","display_name":"Still in the library"}""")
        var pending = emptyList<ScanGame>()
        cleanupRemovedBooks(
            storage.context, listOf(returned), ::unexpectedFailure,
            withPendingReferences = { it(pending) },
        ) {
            pending = listOf(returned)
            emptyList()
        }
        assertTrue(local.exists())
        assertTrue(storage.disk.read("work_1") != null)
    }

    @Test
    fun localCleanupFailureIsReportedAndCatalogCleanupContinues() = runBlocking {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        storage.entry("work_1", """{"id":"1","display_name":"Deleted"}""")
        val invalidPath = localGuideFile(storage.files, deleted.uri, "txt")
        assertTrue(invalidPath.mkdirs())
        File(invalidPath, "block-delete").writeText("test")
        val failures = mutableListOf<Exception>()

        cleanupRemovedBooks(storage.context, listOf(deleted), { failures += it }) { emptyList() }

        assertEquals(1, failures.size)
        assertNull(storage.disk.read("work_1"))
    }

    @Test
    fun cancellationPropagates() = runBlocking {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val cancelled = CancellationException("test cancellation")
        val result = runCatching {
            cleanupRemovedBooks(storage.context, listOf(deleted), ::unexpectedFailure) { throw cancelled }
        }

        assertSame(cancelled, result.exceptionOrNull()?.let { it.cause ?: it })
    }

    @Test
    fun damagedUnrelatedEntryDefersImagesButDoesNotBlockExclusiveCatalogCleanup() {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val exclusive = storage.image("exclusive")
        val broken = storage.legacyEntry("work_9", "{}").apply { writeText("{") }
        storage.entry("work_1", """{"id":"1","display_name":"Deleted","cover":${imageJson("exclusive")}}""")

        removeUnusedCatalogEntries(storage.files, storage.cache, listOf(deleted), emptyList())
        assertNull(storage.disk.read("work_1"))
        assertTrue(broken.isFile)
        assertTrue(exclusive.isFile)

        storage.entry("work_9", """{"id":"9","display_name":"Repaired"}""")
        retryCatalogImageCleanup(storage.files, storage.cache, emptyList())
        assertFalse(exclusive.exists())
    }

    @Test
    fun interruptedImageCleanupRechecksReferencesBeforeRetrying() {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val shared = storage.image("shared-later")
        val exclusive = storage.image("exclusive")
        val work = storage.legacyEntry(
            "work_1",
            """{"id":"1","display_name":"Deleted","screenshots":[${imageJson("shared-later")},${imageJson("exclusive")}]}""",
        )
        val cancelled = CancellationException("interrupted after catalog deletion")

        val failure = runCatching {
            removeUnusedCatalogEntries(storage.files, storage.cache, listOf(deleted), emptyList()) {
                if (!work.exists()) throw cancelled
            }
        }
        assertSame(cancelled, failure.exceptionOrNull())
        assertTrue(exclusive.exists())

        storage.entry("work_2", """{"id":"2","display_name":"Retained","cover":${imageJson("shared-later")}}""")
        retryCatalogImageCleanup(storage.files, storage.cache, listOf(game("retained", "2")))
        assertFalse(exclusive.exists())
        assertTrue(shared.exists())
    }

    @Test
    fun retryDeletesAnInterruptedEntryAfterTheRemovedWorkIsGone() {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "1")
        val related = storage.legacyEntry("work_3", """{"id":"3","display_name":"Related"}""")
        val other = storage.legacyEntry("work_4", """{"id":"4","display_name":"Other"}""")
        storage.entry("work_1", """{"id":"1","display_name":"Deleted","relations":[
            {"work":{"id":"3","display_name":"Related"}},{"work":{"id":"4","display_name":"Other"}}]}""")
        val cancelled = CancellationException("interrupted before next entry")
        val failure = runCatching {
            removeUnusedCatalogEntries(storage.files, storage.cache, listOf(deleted), emptyList()) {
                if (!other.exists()) throw cancelled
            }
        }
        assertSame(cancelled, failure.exceptionOrNull())
        assertTrue(related.isFile)
        assertTrue(File(storage.files, "book_guide/v2/work_1.json").delete())

        retryCatalogImageCleanup(storage.files, storage.cache, emptyList())

        assertFalse(related.exists())
    }

    @Test
    fun incompleteCharacterIsKeptUntilItsLinksToUncachedRetainedWorkCanBeChecked() {
        val storage = Storage(temp.newFolder())
        val deleted = game("deleted", "7")
        val retained = listOf(game("retained", "42"))
        storage.entry("work_7", """{"id":"7","display_name":"Deleted","characters":[{"id":"17","display_name":"Shared"}]}""")
        storage.entry("character_17", """{"character":{"id":"17","display_name":"Shared"}}""")

        removeUnusedCatalogEntries(storage.files, storage.cache, listOf(deleted), retained)
        assertNull(storage.disk.read("work_7"))
        assertTrue(storage.disk.read("character_17") != null)

        storage.entry("character_17", """{"character":{"id":"17","display_name":"Shared"},"appearances":{
            "items":[{"work":{"id":"42","display_name":"Retained"}}]}}""")
        retryCatalogImageCleanup(storage.files, storage.cache, retained)

        assertTrue(storage.disk.read("character_17") != null)
        assertFalse(storage.disk.hasPendingCleanup())
    }

    private fun unexpectedFailure(failure: Exception) {
        throw AssertionError("Unexpected cleanup failure", failure)
    }

    private fun game(name: String, work: String? = null, vndb: String? = null) =
        ScanGame(name, "file:///games/$name", EngineType.KIRIKIRI, "", nextmoeId = work, vndbId = vndb)

    private fun imageJson(name: String) = """{"url":"https://example.test/$name.jpg","sexual":"safe"}"""

    private class Storage(root: File) {
        val files = File(root, "files").apply { mkdirs() }
        val cache = File(root, "cache").apply { mkdirs() }
        val context = InMemoryPreferencesContext(filesDirProvider = { files }, cacheDirProvider = { cache })
        val disk = GuideDiskCache(files, cache)

        fun entry(key: String, body: String) {
            assertTrue(disk.write(key, """{"fetched_at":1,"body":$body}"""))
        }

        fun legacyEntry(key: String, body: String): File = File(cache, "book_guide/v2/$key.json").apply {
            parentFile!!.mkdirs()
            writeText("""{"fetched_at":1,"body":$body}""")
        }

        fun image(name: String, legacy: Boolean = false): File {
            val folder = if (legacy) File(cache, "covers_preview") else guideImageDir(files)
            folder.mkdirs()
            return File(folder, guideImageFileName("https://example.test/$name.jpg")).apply { writeText(name) }
        }

        fun localFile(uri: String, extension: String, contents: String, dir: String = "game_guides"): File {
            val original = localGuideFile(files, uri, extension)
            return File(File(files, dir), original.name).apply {
                parentFile!!.mkdirs()
                writeText(contents)
            }
        }
    }
}
