package com.tyranor.next.core.game.guide

import android.content.Context
import android.util.Log
import com.tyranor.next.core.cover.NextMoeCoverService
import com.tyranor.next.core.game.storage.GameLibraryFacade
import com.tyranor.next.core.net.HttpJsonResult
import com.tyranor.next.core.net.optNonBlankString
import com.tyranor.next.core.net.urlEncode
import com.tyranor.next.core.net.urlEncodePathSegment
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

/** 书页「导读」「攻略」取数失败的原因（文案由 UI 映射）。 */
enum class GuideErrorCode { NETWORK, RATE_LIMITED, NOT_FOUND }

/** 取数结果：成功带值，失败带错误码。 */
sealed interface GuideResult<out T> {
    data class Success<T>(val value: T) : GuideResult<T>
    data class Failure(val error: GuideErrorCode) : GuideResult<Nothing>
}

/**
 * 「翻开的书」里的作品导读与攻略：未萌 NextMoe 目录接口（匿名可读；已授权时带用户令牌、与封面搜索共用节流），
 * 结果按条目缓存在 `filesDir/book_guide/v2/`，打开已有缓存的页面时直接读盘。
 * 全部是阻塞 IO，须在 Dispatchers.IO 调用。
 */
object WorkGuideService {
    private const val TAG = "WorkGuide"
    private const val API = "https://api.nextmoe.dev/v2/catalog"
    private const val WORK_INCLUDE =
        "intros,companies,tags,ratings,playtimes,credits,characters,screenshots,relations,popularity"
    private const val CHARACTER_INCLUDE = "image,traits,aliases,intros"
    /** 作品导读的缓存；没有缓存时为 null。 */
    fun cachedWork(context: Context, workId: String): WorkGuide? {
        val id = safeId(workId) ?: return null
        return cached(context, "work_$id", WorkGuideParser::parse)
    }

    fun fetchWork(context: Context, workId: String): GuideResult<WorkGuide> {
        val id = safeId(workId) ?: return GuideResult.Failure(GuideErrorCode.NOT_FOUND)
        val url = "$API/works/${id.urlEncodePathSegment()}?nsfw=true&include=$WORK_INCLUDE"
        return fetch(context, url, "work_$id") { body, at -> WorkGuideParser.parse(body, at) }
    }

    /** 已绑定 VNDB 的游戏反查 NextMoe 作品 id（精确的外部引用，不做模糊匹配）；查不到时成功返回 null。 */
    fun resolveVndb(context: Context, vndbId: String): GuideResult<String?> {
        val ref = vndbId.trim().let { if (it.startsWith("v")) it else "v$it" }
        if (ref.length < 2 || !ref.drop(1).all(Char::isDigit)) return GuideResult.Success(null)
        val key = "vndb_$ref"
        readCache(context, key)?.let { (body, _) ->
            body.optNonBlankString("id")?.let(::safeId)?.let { id ->
                return GuideResult.Success(id)
            }
        }
        val result = request(context, "$API/works?refs=${"vndb:$ref".urlEncode()}&nsfw=true&limit=1")
        val error = errorOf(result)
        if (error != null) return if (error == GuideErrorCode.NOT_FOUND) GuideResult.Success(null) else GuideResult.Failure(error)
        val id = result.json?.optJSONArray("items").objects().firstOrNull()?.optNonBlankString("id")?.let(::safeId)
            ?: return GuideResult.Success(null)
        writeCache(context, key, JSONObject().put("id", id), System.currentTimeMillis())
        return GuideResult.Success(id)
    }

    /** 这部作品收录的攻略列表的缓存。 */
    fun cachedWalkthroughs(context: Context, workId: String): CachedList? {
        val id = safeId(workId) ?: return null
        return cached(context, "walkthroughs_$id") { body, at ->
            if (body.hasMorePages()) null else parseList(body, at)
        }
    }

    fun fetchWalkthroughs(context: Context, workId: String, allowCachedPartial: Boolean = false): GuideResult<CachedList> {
        val id = safeId(workId) ?: return GuideResult.Failure(GuideErrorCode.NOT_FOUND)
        val url = "$API/walkthroughs?work_id=${id.urlEncode()}&nsfw=true&limit=20"
        val key = "walkthroughs_$id"
        return when (val result = fetchPages(url) { request(context, it).toGuideResult() }) {
            is GuideResult.Success -> commit(context, key, result.value, ::parseList)
            is GuideResult.Failure -> {
                val fallback = if (allowCachedPartial) cached(context, key, ::parseList) else null
                if (fallback == null) result else GuideResult.Success(fallback)
            }
        }
    }

    fun cachedWalkthrough(context: Context, walkthroughId: String): Walkthrough? {
        val id = safeId(walkthroughId) ?: return null
        return cached(context, "walkthrough_$id", WalkthroughParser::parse)
    }

    fun fetchWalkthrough(context: Context, walkthroughId: String): GuideResult<Walkthrough> {
        val id = safeId(walkthroughId) ?: return GuideResult.Failure(GuideErrorCode.NOT_FOUND)
        val url = "$API/walkthroughs/${id.urlEncodePathSegment()}?nsfw=true"
        return fetch(context, url, "walkthrough_$id") { body, at -> WalkthroughParser.parse(body, at) }
    }

    fun cachedCharacter(context: Context, characterId: String): CharacterGuide? {
        val id = safeId(characterId) ?: return null
        return cached(context, "character_$id") { body, at ->
            // Older builds could persist a profile alone after the appearances request failed.
            val appearances = body.optJSONObject("appearances")
            if (appearances == null || appearances.hasMorePages()) null else CharacterGuideParser.parse(body, at)
        }
    }

    /** 角色详情 + 出场作品（出场取不到时照样给出角色本身）。 */
    fun fetchCharacter(context: Context, characterId: String): GuideResult<CharacterGuide> {
        val id = safeId(characterId) ?: return GuideResult.Failure(GuideErrorCode.NOT_FOUND)
        val path = id.urlEncodePathSegment()
        val main = request(context, "$API/characters/$path?nsfw=true&view=full&include=$CHARACTER_INCLUDE")
        errorOf(main)?.let { error ->
            // 旧版本可能只缓存了主体，离线时继续展示主体，下次打开仍可回源补全。
            val profile = cached(context, "character_$id", CharacterGuideParser::parse)
            return if (profile != null) GuideResult.Success(profile.copy(appearanceError = error)) else GuideResult.Failure(error)
        }
        val body = main.json ?: return GuideResult.Failure(GuideErrorCode.NETWORK)
        val combined = JSONObject().put("character", body)
        return when (val appearances = fetchPages("$API/characters/$path/appearances?nsfw=true&limit=30") {
            request(context, it).toGuideResult()
        }) {
            is GuideResult.Success -> commit(
                context, "character_$id", combined.put("appearances", appearances.value), CharacterGuideParser::parse,
            )
            is GuideResult.Failure -> {
                val oldAppearances = readCache(context, "character_$id")?.first?.optJSONObject("appearances")
                val profile = CharacterGuideParser.parse(combined.put("appearances", oldAppearances), System.currentTimeMillis())
                    ?: return GuideResult.Failure(GuideErrorCode.NOT_FOUND)
                GuideResult.Success(profile.copy(appearanceError = appearances.error))
            }
        }
    }

    /** 攻略列表及其页脚显示的更新时间。 */
    data class CachedList(val items: List<WalkthroughSummary>, val fetchedAt: Long)

    private fun parseList(body: JSONObject, fetchedAt: Long): CachedList =
        CachedList(body.optJSONArray("items").objects().mapNotNull(WalkthroughParser::parseSummary), fetchedAt)

    private fun <T : Any> cached(context: Context, key: String, parse: (JSONObject, Long) -> T?): T? {
        val (body, at) = readCache(context, key) ?: return null
        return runCatching { parse(body, at) }.getOrNull()
    }

    private fun <T : Any> fetch(
        context: Context,
        url: String,
        key: String,
        parse: (JSONObject, Long) -> T?,
    ): GuideResult<T> {
        val result = request(context, url)
        errorOf(result)?.let { return GuideResult.Failure(it) }
        val body = result.json ?: return GuideResult.Failure(GuideErrorCode.NETWORK)
        return commit(context, key, body, parse)
    }

    /** 解析成功才落盘；解析不出来按「没有」处理。 */
    private fun <T : Any> commit(
        context: Context,
        key: String,
        body: JSONObject,
        parse: (JSONObject, Long) -> T?,
    ): GuideResult<T> {
        val now = System.currentTimeMillis()
        val value = runCatching { parse(body, now) }.getOrNull() ?: return GuideResult.Failure(GuideErrorCode.NOT_FOUND)
        writeCache(context, key, body, now)
        return GuideResult.Success(value)
    }

    private fun request(context: Context, url: String): HttpJsonResult = try {
        NextMoeCoverService.catalogGet(url, context.applicationContext)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "catalog request failed", e)
        HttpJsonResult(0, null)
    }

    private fun errorOf(result: HttpJsonResult): GuideErrorCode? = when {
        NextMoeCoverService.isRateLimited(result) -> GuideErrorCode.RATE_LIMITED
        // 结构化的 404（作品不存在 / 已合并 / 不可见）才算「没有」；HTML 错误页之类按网络失败
        result.status == 404 && result.json != null -> GuideErrorCode.NOT_FOUND
        result.status !in 200..299 || result.json == null -> GuideErrorCode.NETWORK
        else -> null
    }

    private fun HttpJsonResult.toGuideResult(): GuideResult<JSONObject> =
        errorOf(this)?.let { GuideResult.Failure(it) } ?: GuideResult.Success(checkNotNull(json))

    // ---- 磁盘缓存：{ "fetched_at": 毫秒, "body": 原始响应 } ----

    private fun diskCache(context: Context): GuideDiskCache =
        GuideDiskCache(context.applicationContext.filesDir, context.applicationContext.cacheDir)

    private fun readCache(context: Context, key: String): Pair<JSONObject, Long>? = runCatching {
        val data = diskCache(context).read(key) ?: return null
        val root = JSONObject(data)
        val body = root.optJSONObject("body") ?: return null
        body to root.optLong("fetched_at", 0L)
    }.getOrNull()

    private fun writeCache(context: Context, key: String, body: JSONObject, fetchedAt: Long) {
        val data = JSONObject().put("fetched_at", fetchedAt).put("body", body).toString()
        val disk = diskCache(context)
        if (!disk.write(key, data)) {
            Log.w(TAG, "cache write failed: $key")
            return
        }
        if (disk.hasPendingCleanup()) GameLibraryFacade.retryBookCatalogCleanup(context.applicationContext)
    }

    /** 目录 id 都是十进制字符串；其它形状一律拒绝（同时挡住路径穿越）。 */
    private fun safeId(raw: String): String? = raw.trim().takeIf { it.isNotEmpty() && it.length <= 20 && it.all(Char::isDigit) }
}

internal fun JSONObject.hasMorePages(): Boolean = optNonBlankString("next_cursor") != null

/** Return a complete list only after the terminal page. Keep the old cache on any partial failure. */
internal fun fetchPages(url: String, fetch: (String) -> GuideResult<JSONObject>): GuideResult<JSONObject> {
    val items = JSONArray()
    val visited = HashSet<String>()
    var nextUrl = url
    while (true) {
        val page = when (val result = fetch(nextUrl)) {
            is GuideResult.Success -> result.value
            is GuideResult.Failure -> return result
        }
        val batch = page.optJSONArray("items") ?: return GuideResult.Failure(GuideErrorCode.NETWORK)
        for (i in 0 until batch.length()) items.put(batch.get(i))
        val cursor = page.optNonBlankString("next_cursor")
            ?: return GuideResult.Success(JSONObject().put("items", items))
        if (!visited.add(cursor)) return GuideResult.Failure(GuideErrorCode.NETWORK)
        nextUrl = "$url&cursor=${cursor.urlEncode()}"
    }
}
