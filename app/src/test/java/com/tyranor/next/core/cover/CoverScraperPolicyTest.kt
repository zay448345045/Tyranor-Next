package com.tyranor.next.core.cover

import com.tyranor.next.core.auth.HikarinagiAccessTokenResult
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.net.HttpJsonResult
import com.tyranor.next.core.net.testHttpRoundTrip
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.testing.AuthAndCoverTestStubsRule
import com.tyranor.next.testing.InMemoryPreferencesContext
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CoverScraperPolicyTest {

    @get:Rule
    val stubsRule = AuthAndCoverTestStubsRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun onlyMissingKeepsExistingLocalCoverOnly() {
        assertTrue(keepsLocalCover(onlyMissing = true, localCoverUri = "file:///covers/a.jpg"))
        assertFalse(keepsLocalCover(onlyMissing = true, localCoverUri = null))
        assertFalse(keepsLocalCover(onlyMissing = true, localCoverUri = " "))
        assertFalse(keepsLocalCover(onlyMissing = false, localCoverUri = "file:///covers/a.jpg"))
    }

    @Test
    fun xs4IconFallbackOnlyWhenNoCoverAndXs4() {
        assertTrue(Xs4IconCover.needsFallback(EngineType.XSYS4, null))
        assertTrue(Xs4IconCover.needsFallback(EngineType.XSYS4, ""))
        assertFalse(Xs4IconCover.needsFallback(EngineType.XSYS4, "file:///covers/a.jpg"))
        assertFalse(Xs4IconCover.needsFallback(EngineType.XSYS35, null))
    }

    /** 只补缺失时 XSYS4 无封面的游戏必须先走在线来源：此时 keepsLocalCover 为 false，图标兜底只在其后调用。 */
    @Test
    fun xs4WithoutCoverStillSearchesOnlineFirst() {
        assertFalse(keepsLocalCover(onlyMissing = true, localCoverUri = null))
        assertTrue(Xs4IconCover.needsFallback(EngineType.XSYS4, null))

        val tempDir = tempFolder.newFolder("xs4-policy-test")
        val context = InMemoryPreferencesContext(filesDirProvider = { tempDir })
        AppSettingsStore.setCoverScraperOnlyMissing(context, true)
        AppSettingsStore.DEFAULT_COVER_SCRAPER_SOURCES.forEach { source ->
            AppSettingsStore.setCoverScraperSourceEnabled(context, source, source == AppSettingsStore.COVER_SOURCE_BANGUMI)
        }
        AppSettingsStore.setCoverScraperSourceOrder(context, listOf(AppSettingsStore.COVER_SOURCE_BANGUMI))
        var bangumiRequested = false
        testHttpRoundTrip = { url, _, _, _ ->
            if (url.contains("api.bgm.tv")) bangumiRequested = true
            HttpJsonResult(
                200,
                JSONObject().put(
                    "data",
                    JSONArray().put(
                        JSONObject()
                            .put("id", 4154)
                            .put("type", 4)
                            .put("name", "Rance")
                            .put("images", JSONObject().put("large", "https://bgm.example/4154.jpg")),
                    ),
                ),
            )
        }
        CoverImageCache.testDownloadResult = { "file:///cached/xs4_online.jpg" }
        val game = ScanGame(
            title = "Rance",
            uri = "content://games/xs4_online",
            engine = EngineType.XSYS4,
            launchTarget = "System40.exe",
        )
        val result = runBlocking { CoverScraperService.scrapeLibraryCovers(context, listOf(game)) }
        assertTrue(bangumiRequested)
        assertEquals(1, result.updatedCount)
        assertEquals("file:///cached/xs4_online.jpg", result.games.single().coverUri)
        assertEquals(AppSettingsStore.COVER_SOURCE_BANGUMI, result.games.single().coverSource)
    }

    @Test
    fun batchCancellationReportsPreviouslyCaughtSourceFailuresOnce() = runBlocking {
        val context = batchContext()
        val cancellation = CancellationException("cancelled by caller")
        val records = mutableListOf<Pair<CoverErrorCode, Int>>()
        var requests = 0
        testHttpRoundTrip = { _, _, _, _ ->
            if (++requests == 3) throw cancellation
            HttpJsonResult(503, null)
        }

        val thrown = runCatching {
            CoverScraperService.scrapeGames(context, batchGames(), onCoverUpdated = { _, _ -> }) { code, count -> records += code to count }
        }.exceptionOrNull()

        assertSame(cancellation, thrown)
        assertEquals(3, requests)
        assertEquals(listOf(CoverErrorCode.BANGUMI_NETWORK to 2), records)
    }

    @Test
    fun cancellingBatchJobRetainsEarlierFailures() = runBlocking {
        val context = batchContext()
        val records = mutableListOf<Pair<CoverErrorCode, Int>>()
        var requests = 0
        testHttpRoundTrip = { _, _, _, _ ->
            if (++requests == 1) HttpJsonResult(503, null) else bangumiCoverResponse()
        }
        lateinit var operation: kotlinx.coroutines.Deferred<CoverScrapeResult>
        operation = async(start = CoroutineStart.LAZY) {
            CoverScraperService.scrapeGames(context, batchGames(), onCoverUpdated = { _, _ -> operation.cancel() }) {
                code, count -> records += code to count
            }
        }
        operation.start()
        operation.join()

        assertTrue(operation.isCancelled)
        assertEquals(2, requests)
        assertEquals(listOf(CoverErrorCode.BANGUMI_NETWORK to 1), records)
    }

    @Test
    fun batchCancellationAloneDoesNotReportSourceFailure() = runBlocking {
        val context = batchContext()
        val cancellation = CancellationException("cancelled before a source result")
        val records = mutableListOf<Pair<CoverErrorCode, Int>>()
        testHttpRoundTrip = { _, _, _, _ -> throw cancellation }

        val thrown = runCatching {
            CoverScraperService.scrapeGames(context, batchGames(), onCoverUpdated = { _, _ -> }) { code, count -> records += code to count }
        }.exceptionOrNull()

        assertSame(cancellation, thrown)
        assertTrue(records.isEmpty())
    }

    @Test
    fun coverUpdatedCallbackFailureStillReportsEarlierSourceFailure() = runBlocking {
        val context = batchContext()
        val failure = IOException("cover persistence failed")
        val records = mutableListOf<Pair<CoverErrorCode, Int>>()
        var requests = 0
        testHttpRoundTrip = { _, _, _, _ ->
            if (++requests == 1) HttpJsonResult(503, null) else bangumiCoverResponse()
        }

        val thrown = runCatching {
            CoverScraperService.scrapeGames(
                context, batchGames(), onCoverUpdated = { _, _ -> throw failure },
            ) { code, count -> records += code to count }
        }.exceptionOrNull()

        assertSame(failure, thrown)
        assertEquals(2, requests)
        assertEquals(listOf(CoverErrorCode.BANGUMI_NETWORK to 1), records)
    }

    @Test
    fun completedBatchReportsEachSourceFailureGroupOnce() = runBlocking {
        val context = batchContext()
        val records = mutableListOf<Pair<CoverErrorCode, Int>>()
        var requests = 0
        testHttpRoundTrip = { _, _, _, _ ->
            if (++requests <= 2) HttpJsonResult(503, null) else bangumiCoverResponse()
        }

        val result = CoverScraperService.scrapeGames(context, batchGames(), onCoverUpdated = { _, _ -> }) { code, count -> records += code to count }

        assertEquals(2, result.failedCount)
        assertEquals(1, result.updatedCount)
        assertEquals(listOf(CoverErrorCode.BANGUMI_NETWORK to 2), records)
        records.clear()
        val success = CoverScraperService.scrapeGames(context, batchGames(), onCoverUpdated = { _, _ -> }) { code, count -> records += code to count }
        assertEquals(3, success.updatedCount)
        assertTrue(records.isEmpty())
    }

    private fun batchContext(): InMemoryPreferencesContext {
        val directory = tempFolder.newFolder("batch-diagnostics")
        val context = InMemoryPreferencesContext(filesDirProvider = { directory })
        AppSettingsStore.setCoverScraperOnlyMissing(context, false)
        AppSettingsStore.DEFAULT_COVER_SCRAPER_SOURCES.forEach { source ->
            AppSettingsStore.setCoverScraperSourceEnabled(context, source, source == AppSettingsStore.COVER_SOURCE_BANGUMI)
        }
        CoverImageCache.testDownloadResult = { "file:///cached/batch.jpg" }
        return context
    }

    private fun batchGames(): List<ScanGame> = listOf("First", "Second", "Third").map { title ->
        ScanGame(title = title, uri = "content://games/$title", engine = EngineType.ONS, launchTarget = "0.txt")
    }

    private fun bangumiCoverResponse(): HttpJsonResult = HttpJsonResult(
        200,
        JSONObject().put("data", JSONArray().put(
            JSONObject().put("id", 4154).put("type", 4).put("name", "CLANNAD")
                .put("images", JSONObject().put("large", "https://bgm.example/4154.jpg")),
        )),
    )

    @Test
    fun hikarinagiTokenFailureMapsNetworkSeparatelyFromAuthExpired() {
        assertEquals(
            CoverErrorCode.HIKARINAGI_NETWORK,
            CoverScraperService.hikarinagiTokenFailureToCoverError(
                HikarinagiAccessTokenResult.RefreshFailed,
                needsReauth = false,
            ),
        )
        assertEquals(
            CoverErrorCode.HIKARINAGI_AUTH_EXPIRED,
            CoverScraperService.hikarinagiTokenFailureToCoverError(
                HikarinagiAccessTokenResult.RefreshFailed,
                needsReauth = true,
            ),
        )
        assertEquals(
            CoverErrorCode.HIKARINAGI_AUTH_EXPIRED,
            CoverScraperService.hikarinagiTokenFailureToCoverError(
                HikarinagiAccessTokenResult.ConfigMissing,
                needsReauth = false,
            ),
        )
    }
}
