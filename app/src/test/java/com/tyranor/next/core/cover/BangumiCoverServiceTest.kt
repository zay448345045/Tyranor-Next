package com.tyranor.next.core.cover

import com.tyranor.next.core.auth.BangumiAuthError
import com.tyranor.next.core.auth.BangumiAuthStore
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.net.HttpJsonResult
import com.tyranor.next.core.net.testHttpRoundTrip
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.testing.AuthAndCoverTestStubsRule
import com.tyranor.next.testing.InMemoryPreferencesContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Bangumi 封面与条目绑定搜索回归：
 * 1. 已授权且有效时走 v0 `POST /v0/search/subjects` 并附带 `Authorization: Bearer` 与 `filter.nsfw = true`；
 * 2. 无有效令牌（未授权或 needsReauth）时走旧版匿名 `GET /search/subject/{kw}` 并归一化 `http://` 封面地址；
 * 3. 已授权但 v0 返回 401 时静默回退匿名旧版接口，且不置位 `needsReauth`；
 * 4. 旧版无结果（HTTP 200 + `code=404`）返回空列表，旧版 HTTP 404/410 兜底匿名 v0（5xx 直接单次失败）；
 * 5. `fetchBestCover` 在已有 `bangumiId` 时优先直查 `GET /v0/subjects/{id}`，未命中时回退搜索。
 */
class BangumiCoverServiceTest {

    @get:Rule
    val stubsRule = AuthAndCoverTestStubsRule(installInMemoryCipher = true)

    private lateinit var context: InMemoryPreferencesContext

    @Before
    fun setUp() {
        context = InMemoryPreferencesContext()
    }

    @Test
    fun authorizedSearchUsesV0WithBearerTokenAndNsfwFilter() {
        assertTrue(BangumiAuthStore.saveTokens(context, "bgm_valid_tok", "", 0L))
        val seenRequests = mutableListOf<Triple<String, String, Map<String, String>>>()
        var capturedBody: JSONObject? = null
        testHttpRoundTrip = { url, method, body, headers ->
            seenRequests.add(Triple(url, method, headers))
            capturedBody = body?.let(::JSONObject)
            HttpJsonResult(
                200,
                JSONObject().put(
                    "data",
                    JSONArray().put(
                        JSONObject()
                            .put("id", 347780)
                            .put("type", 4)
                            .put("name", "ヘンタイ・プリズン")
                            .put("name_cn", "变态监狱")
                            .put("date", "2022-01-28")
                            .put(
                                "images",
                                JSONObject().put("large", "https://lain.bgm.tv/pic/cover/l/c2/4d/347780_70gvI.jpg"),
                            ),
                    ),
                ),
            )
        }

        val candidates = BangumiCoverService.searchCandidates("henpri", limit = 5, context = context)
        assertEquals(1, candidates.size)
        val first = candidates.single()
        assertEquals("347780", first.id)
        assertEquals("347780", first.bangumiId)
        assertEquals("变态监狱", first.title)
        assertEquals("https://lain.bgm.tv/pic/cover/l/c2/4d/347780_70gvI.jpg", first.coverUrl)

        assertEquals(1, seenRequests.size)
        val (url, method, headers) = seenRequests.single()
        assertTrue(url.startsWith("https://api.bgm.tv/v0/search/subjects?limit=5&offset=0"))
        assertEquals("POST", method)
        assertEquals("Bearer bgm_valid_tok", headers["Authorization"])
        val filter = capturedBody?.optJSONObject("filter")
        assertNotNull(filter)
        assertTrue(filter!!.optBoolean("nsfw"))
        assertEquals(4, filter.optJSONArray("type")?.optInt(0))
    }

    @Test
    fun anonymousSearchUsesLegacyEndpointNormalizesHttpCoverAndSanitizesSlash() {
        val seenUrls = mutableListOf<String>()
        val seenAuthHeaders = mutableListOf<String?>()
        testHttpRoundTrip = { url, method, _, headers ->
            assertEquals("GET", method)
            seenUrls.add(url)
            seenAuthHeaders.add(headers["Authorization"])
            HttpJsonResult(
                200,
                JSONObject()
                    .put("results", 1)
                    .put(
                        "list",
                        JSONArray().put(
                            JSONObject()
                                .put("id", 347780)
                                .put("type", 4)
                                .put("name", "ヘンタイ・プリズン")
                                .put("name_cn", "变态监狱")
                                .put("air_date", "2022-01-28")
                                .put(
                                    "images",
                                    JSONObject().put("large", "http://lain.bgm.tv/pic/cover/l/c2/4d/347780_70gvI.jpg"),
                                ),
                        ),
                    ),
            )
        }

        val candidates = BangumiCoverService.searchCandidates("Fate/stay night", limit = 5, context = context)
        assertEquals(1, candidates.size)
        val first = candidates.single()
        assertEquals("347780", first.id)
        assertEquals("https://lain.bgm.tv/pic/cover/l/c2/4d/347780_70gvI.jpg", first.coverUrl)
        assertTrue(first.detail.contains("2022-01-28"))
        assertEquals(listOf<String?>(null), seenAuthHeaders)
        assertTrue(seenUrls.single().contains("/search/subject/Fate%20stay%20night?"))
        assertTrue(seenUrls.single().contains("type=4&responseGroup=large&max_results=5"))
    }

    @Test
    fun needsReauthSkipsV0AndUsesAnonymousLegacyEndpoint() {
        assertTrue(BangumiAuthStore.saveTokens(context, "expired_tok", "", 0L))
        BangumiAuthStore.markNeedsReauth(context, BangumiAuthError.EXPIRED.name)

        val seenUrls = mutableListOf<String>()
        testHttpRoundTrip = { url, _, _, headers ->
            seenUrls.add(url)
            assertNull(headers["Authorization"])
            HttpJsonResult(200, JSONObject().put("list", JSONArray()))
        }

        val candidates = BangumiCoverService.searchCandidates("henpri", limit = 5, context = context)
        assertTrue(candidates.isEmpty())
        assertEquals(1, seenUrls.size)
        assertTrue(seenUrls.single().contains("/search/subject/henpri?"))
    }

    @Test
    fun authorized401FallsBackToAnonymousLegacyWithoutMarkingNeedsReauth() {
        assertTrue(BangumiAuthStore.saveTokens(context, "stale_bgm_tok", "", 0L))
        val calls = mutableListOf<Pair<String, String?>>()
        testHttpRoundTrip = { url, _, _, headers ->
            val auth = headers["Authorization"]
            calls.add(url to auth)
            if (auth != null) {
                HttpJsonResult(401, JSONObject().put("title", "Unauthorized"))
            } else {
                HttpJsonResult(
                    200,
                    JSONObject().put(
                        "list",
                        JSONArray().put(
                            JSONObject()
                                .put("id", 347780)
                                .put("type", 4)
                                .put("name", "ヘンタイ・プリズン")
                                .put("name_cn", "变态监狱")
                                .put(
                                    "images",
                                    JSONObject().put("common", "http://lain.bgm.tv/pic/cover/c/c2/4d/347780_70gvI.jpg"),
                                ),
                        ),
                    ),
                )
            }
        }

        val candidates = BangumiCoverService.searchCandidates("henpri", limit = 5, context = context)
        assertEquals(1, candidates.size)
        assertEquals("https://lain.bgm.tv/pic/cover/c/c2/4d/347780_70gvI.jpg", candidates.single().coverUrl)
        assertEquals(2, calls.size)
        assertTrue(calls[0].first.contains("/v0/search/subjects"))
        assertEquals("Bearer stale_bgm_tok", calls[0].second)
        assertTrue(calls[1].first.contains("/search/subject/henpri?"))
        assertNull(calls[1].second)
        assertFalse(BangumiAuthStore.getStatus(context).needsReauth)
    }

    @Test
    fun legacy404JsonReturnsEmptyAndLegacyHttpErrorFallsBackToAnonymousV0() {
        testHttpRoundTrip = { _, _, _, _ ->
            HttpJsonResult(200, JSONObject().put("code", 404).put("error", "Not Found"))
        }
        assertTrue(BangumiCoverService.searchCandidates("nonexistent", limit = 5, context = context).isEmpty())

        val seenUrls = mutableListOf<String>()
        testHttpRoundTrip = { url, method, _, headers ->
            seenUrls.add("$method $url")
            assertNull(headers["Authorization"])
            if (url.contains("/search/subject/")) {
                HttpJsonResult(410, null)
            } else {
                HttpJsonResult(
                    200,
                    JSONObject().put(
                        "data",
                        JSONArray().put(
                            JSONObject()
                                .put("id", 4154)
                                .put("type", 4)
                                .put("name", "CLANNAD")
                                .put("images", JSONObject().put("large", "https://lain.bgm.tv/4154.jpg")),
                        ),
                    ),
                )
            }
        }
        val fallback = BangumiCoverService.searchCandidates("CLANNAD", limit = 5, context = context)
        assertEquals(listOf("4154"), fallback.map { it.id })
        assertEquals(2, seenUrls.size)
        assertTrue(seenUrls[0].startsWith("GET https://api.bgm.tv/search/subject/"))
        assertTrue(seenUrls[1].startsWith("POST https://api.bgm.tv/v0/search/subjects"))

        var calls503 = 0
        testHttpRoundTrip = { _, _, _, _ ->
            calls503++
            HttpJsonResult(503, null)
        }
        try {
            BangumiCoverService.searchCandidates("CLANNAD", limit = 5, context = context)
            fail("expected BANGUMI_NETWORK on 503 without extra fallback call")
        } catch (e: CoverSearchException) {
            assertEquals(CoverErrorCode.BANGUMI_NETWORK, e.error)
        }
        assertEquals(1, calls503)
    }

    @Test
    fun fetchBestCoverQueriesBoundSubjectFirstAndFallsBackToAnonymousLegacySearch() {
        assertTrue(BangumiAuthStore.saveTokens(context, "bgm_valid_tok", "", 0L))
        val urls = mutableListOf<String>()
        testHttpRoundTrip = { url, method, _, headers ->
            urls.add("$method $url")
            if (url == "https://api.bgm.tv/v0/subjects/347780") {
                assertEquals("Bearer bgm_valid_tok", headers["Authorization"])
                HttpJsonResult(
                    200,
                    JSONObject()
                        .put("id", 347780)
                        .put("type", 4)
                        .put("name", "ヘンタイ・プリズン")
                        .put("name_cn", "变态监狱")
                        .put("images", JSONObject().put("large", "https://lain.bgm.tv/347780.jpg")),
                )
            } else {
                fail("unexpected fallback call: $url")
                HttpJsonResult(500, null)
            }
        }
        CoverImageCache.testDownloadResult = { "file:///cached/bgm_347780.jpg" }

        val boundGame = ScanGame(
            title = "Henpri",
            uri = "content://games/henpri",
            engine = EngineType.ARTEMIS,
            launchTarget = "henpri.exe",
            bangumiId = "347780",
            metadataTitle = "手工标题",
        )
        val updated = BangumiCoverService.fetchBestCover(context, boundGame)
        assertNotNull(updated)
        assertEquals("file:///cached/bgm_347780.jpg", updated!!.coverUri)
        assertEquals("347780", updated.bangumiId)
        assertEquals("手工标题", updated.metadataTitle)
        assertEquals(listOf("GET https://api.bgm.tv/v0/subjects/347780"), urls)

        // 未授权场景：直查受限条目 404，应自动回退旧版匿名搜索命中封面
        BangumiAuthStore.clear(context)
        urls.clear()
        testHttpRoundTrip = { url, method, _, headers ->
            urls.add("$method $url")
            assertNull(headers["Authorization"])
            if (url == "https://api.bgm.tv/v0/subjects/347780") {
                HttpJsonResult(404, JSONObject().put("title", "Not Found"))
            } else {
                HttpJsonResult(
                    200,
                    JSONObject().put(
                        "list",
                        JSONArray().put(
                            JSONObject()
                                .put("id", 347780)
                                .put("type", 4)
                                .put("name", "ヘンタイ・プリズン")
                                .put("name_cn", "变态监狱")
                                .put("images", JSONObject().put("large", "http://lain.bgm.tv/347780.jpg")),
                        ),
                    ),
                )
            }
        }
        val anonymousUpdated = BangumiCoverService.fetchBestCover(context, boundGame)
        assertNotNull(anonymousUpdated)
        assertEquals("file:///cached/bgm_347780.jpg", anonymousUpdated!!.coverUri)
        assertEquals(2, urls.size)
        assertEquals("GET https://api.bgm.tv/v0/subjects/347780", urls[0])
        assertTrue(urls[1].startsWith("GET https://api.bgm.tv/search/subject/Henpri?"))
    }
}
