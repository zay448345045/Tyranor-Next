package com.tyranor.next.core.cover

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class CoverDownloadTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun concurrentWaitersForSameUrlShareOneDownloadAcrossTargets() = runTest {
        val downloads = InFlightCoverDownloads<String>(backgroundScope, parallelism = 4)
        val release = CompletableDeferred<Unit>()
        val staging = folder.newFile().apply { writeText("image bytes") }
        val preview = File(folder.root, "preview.jpg")
        val cover = File(folder.root, "cover.jpg")
        var fetches = 0

        suspend fun load(target: File) = downloads.load(
            key = "https://example.test/image",
            cached = { null },
            fetch = {
                fetches++
                release.await()
                staging
            },
            consume = { it.copyTo(target) },
        )

        val first = async { load(preview) }
        val second = async { load(cover) }
        runCurrent()
        assertEquals(1, fetches)
        release.complete(Unit)

        assertEquals(preview, first.await())
        assertEquals(cover, second.await())
        assertEquals("image bytes", preview.readText())
        assertEquals(preview.readText(), cover.readText())
        assertFalse(staging.exists())
    }

    @Test
    fun cancellingFirstWaiterKeepsDownloadForAnotherWaiter() = runTest {
        val downloads = InFlightCoverDownloads<String>(backgroundScope, parallelism = 4)
        val release = CompletableDeferred<Unit>()
        val staging = folder.newFile()
        val target = File(folder.root, "cover.jpg")
        var fetches = 0
        var consumers = 0

        suspend fun load() = downloads.load(
            key = "https://example.test/image",
            cached = { null },
            fetch = {
                fetches++
                release.await()
                staging
            },
            consume = {
                consumers++
                it.copyTo(target)
            },
        )

        val first = async { load() }
        runCurrent()
        val second = async { load() }
        runCurrent()
        first.cancelAndJoin()
        assertTrue(first.isCancelled)
        assertFalse(second.isCompleted)
        release.complete(Unit)

        assertEquals(target, second.await())
        assertEquals(1, fetches)
        assertEquals(1, consumers)
        assertFalse(staging.exists())
    }

    @Test
    fun concurrentFailureIsSharedAndLaterRequestCanRetry() = runTest {
        val downloads = InFlightCoverDownloads<String>(backgroundScope, parallelism = 4)
        val release = CompletableDeferred<Unit>()
        var fetches = 0

        suspend fun load() = downloads.load(
            key = "https://example.test/image",
            cached = { null },
            fetch = {
                fetches++
                release.await()
                null
            },
            consume = { error("There is no file to consume") },
        )

        val first = async { load() }
        val second = async { load() }
        runCurrent()
        release.complete(Unit)

        assertNull(first.await())
        assertNull(second.await())
        assertEquals(1, fetches)
        assertNull(load())
        assertEquals(2, fetches)
    }

    @Test
    fun distinctUrlsAreLimitedToFourConcurrentDownloads() = runTest {
        val downloads = InFlightCoverDownloads<String>(backgroundScope, parallelism = 4)
        val release = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        var fetches = 0
        val tasks = (1..9).map { index ->
            async {
                downloads.load(
                    key = "https://example.test/image-$index",
                    cached = { null },
                    fetch = {
                        fetches++
                        active++
                        peak = maxOf(peak, active)
                        release.await()
                        active--
                        null
                    },
                    consume = { error("There is no file to consume") },
                )
            }
        }
        runCurrent()
        assertEquals(4, active)
        assertEquals(4, fetches)
        release.complete(Unit)
        tasks.awaitAll()

        assertEquals(4, peak)
        assertEquals(9, fetches)
        assertEquals(0, active)
    }

    @Test
    fun retryDoublesUntilFifteenSecondsThenStaysCapped() {
        val delays = generateSequence(CoverDownloadRetry.INITIAL_DELAY_MILLIS, CoverDownloadRetry::nextDelayMillis)
            .take(8).toList()
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L, 15_000L, 15_000L, 15_000L), delays)
    }

    @Test
    fun existingNonemptyTargetIsSuccessEvenIfTempSourceDisappeared() {
        val target = folder.newFile().apply { writeText("already published") }
        val source = File(folder.root, "missing.tmp")

        CoverImageCache.moveTempCover(source, target)

        assertEquals("already published", target.readText())
    }

    @Test
    fun emptyTargetIsReplacedByTempFile() {
        val target = folder.newFile()
        val source = folder.newFile().apply { writeText("complete download") }

        CoverImageCache.moveTempCover(source, target)

        assertEquals("complete download", target.readText())
        assertFalse(source.exists())
    }
}
