package com.tyranor.next.core.cover

import android.content.Context
import com.tyranor.next.core.auth.BangumiAuthService
import com.tyranor.next.core.auth.BangumiAuthStore
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.net.httpJsonResult
import com.tyranor.next.core.net.optNonBlankString
import com.tyranor.next.core.net.urlEncodePathSegment
import com.tyranor.next.core.settings.AppSettingsStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bangumi 封面/条目来源（api.bgm.tv）。
 *
 * 鉴权与受限（NSFW）条目策略：
 * - 已授权且未失效时优先走 v0 `POST /v0/search/subjects`（附带 `Authorization: Bearer` 与
 *   `filter.nsfw = true`）以召回受限条目；若令牌被拒 401，静默回退匿名检索（不置 `needsReauth`）。
 * - 无有效令牌（未授权、已失效或 401 回退）时，匿名搜索优先走旧版 `GET /search/subject/{kw}`
 *   （`type=4&responseGroup=large`，实测匿名可召回含受限条目在内的封面与基础信息，并将
 *   `http://` 封面地址归一化为 `https://`）；旧版接口返回 HTTP 404/410 或路径段非法时再兜底匿名 v0。
 *
 * 调用面收敛于 [CoverScraperService]（批量刮削与条目绑定搜索均经其 searchWithSource 路由，
 * 条目绑定搜索不强制封面、不受封面来源启用开关约束——开关校验在调用方），无外部直接调用方，
 * 故收敛为 internal。
 */
internal object BangumiCoverService {
    private const val V0_SEARCH_URL = "https://api.bgm.tv/v0/search/subjects"
    private const val V0_SUBJECT_URL = "https://api.bgm.tv/v0/subjects/"
    private const val LEGACY_SEARCH_URL = "https://api.bgm.tv/search/subject/"

    fun fetchBestCover(context: Context, game: ScanGame): ScanGame? {
        val boundId = game.bangumiId?.trim().orEmpty()
        if (isSafePathId(boundId)) {
            fetchSubjectCandidate(boundId, requireCover = true, context = context)?.let { candidate ->
                downloadCandidateCover(context, game, candidate)?.let { return it }
            }
        }
        val query = cleanTitle(game.title)
        if (query.isBlank()) return null
        val candidate = searchCandidates(query, 1, requireCover = true, context = context).firstOrNull()
            ?: return null
        return downloadCandidateCover(context, game, candidate)
    }

    private fun downloadCandidateCover(
        context: Context,
        game: ScanGame,
        candidate: CoverSearchCandidate,
    ): ScanGame? {
        val cover = CoverImageCache.download(
            context,
            candidate.coverUrl,
            "bangumi_${stableKey(game.uri)}",
            source = AppSettingsStore.COVER_SOURCE_BANGUMI,
        ) ?: return null
        return game.copy(
            coverUri = cover,
            coverSource = AppSettingsStore.COVER_SOURCE_BANGUMI,
            // 已有绑定优先：搜索首条命中可能与手工绑定不是同一条目，覆盖会让状态写入打到错误条目
            bangumiId = game.bangumiId?.takeIf { it.isNotBlank() } ?: candidate.bangumiId?.takeIf { it.isNotBlank() },
            metadataTitle = game.metadataTitle?.takeIf { it.isNotBlank() }
                ?: candidate.metadataTitle?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * 搜索 Bangumi 条目。[requireCover] = false 时不丢弃无封面图的条目（条目绑定搜索用）：
     * 绑定只消费条目 id 与标题，封面缺失不应缩小候选集；默认 true 保持封面搜索既有行为
     * （无封面条目对封面刮削无价值）。传入 [context] 时，若本地已有有效 Bangumi 令牌将
     * 自动附带 `Authorization: Bearer` 走 v0 搜索；无有效令牌或 401 时回退匿名旧版接口。
     */
    fun searchCandidates(
        keyword: String,
        limit: Int,
        requireCover: Boolean = true,
        context: Context? = null,
    ): List<CoverSearchCandidate> {
        val query = cleanTitle(keyword)
        if (query.isBlank()) return emptyList()
        val clampedLimit = limit.coerceIn(1, 10)
        val authToken = resolveOptionalAccessToken(context)
        if (authToken != null) {
            val result = requestV0Search(query, clampedLimit, authToken)
            when {
                result.status in 200..299 -> {
                    val json = result.json ?: throw CoverSearchException(CoverErrorCode.BANGUMI_NETWORK)
                    return parseSearchJson(json, requireCover)
                }
                result.status == 401 -> {
                    // 令牌被拒时静默回退匿名搜索，不在封面/搜索面置 needsReauth，避免锁死自动续期
                }
                else -> throw CoverSearchException(CoverErrorCode.BANGUMI_NETWORK)
            }
        }
        return searchAnonymously(query, clampedLimit, requireCover)
    }

    private fun fetchSubjectCandidate(
        subjectId: String,
        requireCover: Boolean,
        context: Context?,
    ): CoverSearchCandidate? {
        val url = "$V0_SUBJECT_URL${subjectId.urlEncodePathSegment()}"
        val authToken = resolveOptionalAccessToken(context)
        val headers = authToken?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap()
        val logUrl = "${V0_SUBJECT_URL}{id}"
        var result = httpJsonResult(url, method = "GET", headers = headers, logUrl = logUrl)
        if (authToken != null && result.status == 401) {
            result = httpJsonResult(url, method = "GET", logUrl = logUrl)
        }
        if (result.status !in 200..299) return null
        val json = result.json ?: return null
        return parseSubjectCandidate(json, requireCover)
    }

    private fun searchAnonymously(
        query: String,
        limit: Int,
        requireCover: Boolean,
    ): List<CoverSearchCandidate> {
        // 旧版路径参数不支持包含斜杠（%2F 会触发服务端 404），先替换为空格
        val legacyPathKeyword = query.replace('/', ' ').replace(Regex("\\s+"), " ").trim()
        if (isSafePathId(legacyPathKeyword)) {
            val legacyUrl =
                "$LEGACY_SEARCH_URL${legacyPathKeyword.urlEncodePathSegment()}?type=4&responseGroup=large&max_results=$limit"
            val legacyResult = httpJsonResult(legacyUrl, method = "GET", logUrl = "${LEGACY_SEARCH_URL}{keyword}")
            if (legacyResult.status in 200..299) {
                val json = legacyResult.json ?: throw CoverSearchException(CoverErrorCode.BANGUMI_NETWORK)
                // 旧版接口无结果时返回 HTTP 200 + {"code": 404, "error": "Not Found"}
                if (json.optInt("code", 0) == 404) return emptyList()
                return parseSearchJson(json, requireCover)
            }
            if (legacyResult.status != 404 && legacyResult.status != 410) {
                throw CoverSearchException(CoverErrorCode.BANGUMI_NETWORK)
            }
        }
        // 旧版接口下线（HTTP 404/410）或路径段非法时，兜底匿名 v0 搜索公开条目
        val v0Result = requestV0Search(query, limit, authToken = null)
        if (v0Result.status in 200..299 && v0Result.json != null) {
            return parseSearchJson(v0Result.json, requireCover)
        }
        throw CoverSearchException(CoverErrorCode.BANGUMI_NETWORK)
    }

    private fun requestV0Search(query: String, limit: Int, authToken: String?) =
        httpJsonResult(
            url = "$V0_SEARCH_URL?limit=$limit&offset=0",
            method = "POST",
            body = JSONObject()
                .put("keyword", query)
                .put("sort", "rank")
                .put(
                    "filter",
                    JSONObject()
                        .put("type", JSONArray().put(4))
                        .put("nsfw", true),
                )
                .toString(),
            headers = authToken?.let { mapOf("Authorization" to "Bearer $it") } ?: emptyMap(),
        )

    private fun resolveOptionalAccessToken(context: Context?): String? = context?.let { ctx ->
        val status = BangumiAuthStore.getStatus(ctx)
        if (status.authorized && !status.needsReauth) {
            BangumiAuthService.getValidAccessToken(ctx)?.takeIf { it.isNotBlank() }
        } else {
            null
        }
    }

    private fun parseSearchJson(json: JSONObject, requireCover: Boolean): List<CoverSearchCandidate> {
        val items = json.optJSONArray("list") ?: json.optJSONArray("data") ?: return emptyList()
        return (0 until items.length()).asSequence()
            .mapNotNull { items.optJSONObject(it) }
            .mapNotNull { parseSubjectCandidate(it, requireCover) }
            .toList()
    }

    private fun parseSubjectCandidate(item: JSONObject, requireCover: Boolean): CoverSearchCandidate? {
        if (item.optInt("type") != 4) return null
        val images = item.optJSONObject("images")
        val rawCoverUrl = images?.let {
            firstNonEmpty(
                it.optNonBlankString("large"),
                firstNonEmpty(it.optNonBlankString("common"), it.optNonBlankString("medium")),
            )
        }.orEmpty()
        val coverUrl = normalizeBangumiImageUrl(rawCoverUrl)
        if (requireCover && coverUrl.isBlank()) return null
        val id = item.optNonBlankString("id") ?: return null
        val name = item.optNonBlankString("name").orEmpty()
        val nameCn = item.optNonBlankString("name_cn").orEmpty()
        val title = firstNonEmpty(nameCn, name)
        val date = firstNonEmpty(
            item.optNonBlankString("date"),
            item.optNonBlankString("air_date"),
        ).ifBlank { null }
        return CoverSearchCandidate(
            source = AppSettingsStore.COVER_SOURCE_BANGUMI,
            id = id,
            title = title,
            subtitle = name,
            detail = detailText("Bangumi", id, date),
            coverUrl = coverUrl,
            // 条目 id 随候选携带，绑定后写入游戏库供游玩状态同步使用
            bangumiId = id,
            metadataTitle = title.trim().ifBlank { null },
        )
    }

    private fun isSafePathId(value: String): Boolean =
        value.isNotEmpty() && value != "." && value != ".."

    private fun normalizeBangumiImageUrl(url: String): String =
        if (url.startsWith("http://", ignoreCase = true)) {
            "https://" + url.substring("http://".length)
        } else {
            url
        }
}
