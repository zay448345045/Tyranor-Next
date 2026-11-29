package com.tyranor.next.core.game.guide

import com.tyranor.next.core.net.optNonBlankString
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一段可能带多语言版本的文字：[value] 是 [lang] 语言的原文或译文，[machine] 为机器翻译。
 * 未萌 NextMoe 的作品、角色、攻略文字都按「原文 + localized 映射」给出，这里统一成同一种形状。
 */
data class GuideText(
    val value: String,
    val lang: String,
    val machine: Boolean = false,
)

/** 原文 + 各语言版本（键为 BCP-47，如 `zh-Hans`、`ja`、`en`）。 */
data class GuideLocalized(
    val original: GuideText,
    val translations: Map<String, GuideText> = emptyMap(),
) {
    /**
     * 按界面语言挑一份来印：先找 [preferred] 里的人工版本，再找机翻（[allowMachine] 时），都没有就用原文。
     * 原文本身就是首选语言时直接用原文。
     */
    fun pick(preferred: List<String>, allowMachine: Boolean = true): GuideText {
        if (original.lang.isNotEmpty() && preferred.any { sameLang(it, original.lang) }) return original
        for (lang in preferred) {
            translations.entries.firstOrNull { sameLang(it.key, lang) && !it.value.machine }?.let { return it.value }
        }
        if (allowMachine) {
            for (lang in preferred) {
                translations.entries.firstOrNull { sameLang(it.key, lang) }?.let { return it.value }
            }
        }
        return original
    }
}

/**
 * 作品的一个评分来源：VNDB / Bangumi / ErogameScape / NextMoe…（[rank] 只有部分来源给）。
 * [distribution] 是该来源自己量纲上的投票分布（升序、只有有票的档）；[average] / [stdev] 只有部分来源给。
 */
data class GuideRating(
    val source: String,
    val score: Double,
    val votes: Int,
    val rank: Int?,
    val distribution: List<GuideBucket> = emptyList(),
    val average: Double? = null,
    val stdev: Double? = null,
)

/** 评分分布的一档：[score] 分有 [count] 票。 */
data class GuideBucket(val score: Double, val count: Int)

/** 人气数据：Bangumi 的想玩 / 玩过 / 在玩 / 搁置 / 抛弃人数，NextMoe 的收藏人数…（不同来源的数不能相加）。 */
data class GuidePopularity(val source: String, val metric: String, val value: Long)

/** 外部页面：VNDB / Bangumi / 批评空间 / 官网…；[identity] 为 true 时是这部作品在该站的正式条目页。 */

/** 一个来源给出的通关时长（分钟）与投票人数。 */
data class GuidePlaytime(
    val source: String,
    val minutes: Int,
    val votes: Int,
)

/** 参与作品的公司：[role] 为 developer / publisher 等。 */
data class GuideCompany(
    val name: String,
    val role: String,
)

/** 一组制作人员：[roleKey] 是稳定的职务键（scenario / music…），[roleName] 是接口给的职务名（默认简体中文）。 */
data class GuideCredit(
    val roleKey: String,
    val roleName: String,
    val names: List<String>,
)

/** 标签：只留下没有剧透、不涉性的那些；[core] 为核心标签（区别于长尾标签）。 */
data class GuideTag(
    val name: String,
    val core: Boolean,
)

/** 图片：只留下评估为全年龄（safe）的图。 */
data class GuideImage(
    val url: String,
    val width: Int,
    val height: Int,
)

/** 登场人物：[main] 为主要角色；[voices] 为声优名。 */
data class GuideCharacter(
    val id: String,
    val name: GuideLocalized,
    val main: Boolean,
    val image: GuideImage?,
    val voices: List<String>,
)

/** 关联作品（前作 / 续作 / 同系列…）：[phrase] 是接口给的关系短语（默认简体中文）。 */
data class GuideRelation(
    val type: String,
    val phrase: String,
    val workId: String,
    val title: GuideLocalized,
    val releaseDate: String?,
    /** galgame / anime / manga / novel…；只有 galgame 能在目录里查到作品详情。 */
    val medium: String = "",
)

/** 作品导读：NextMoe 作品详情里书页「导读」要印的那部分。 */
data class WorkGuide(
    val workId: String,
    val title: GuideLocalized,
    val releaseDate: String?,
    val releasePrecision: String?,
    val releaseStatus: String?,
    val contentRating: String?,
    val companies: List<GuideCompany>,
    val ratings: List<GuideRating>,
    val playtimes: List<GuidePlaytime>,
    val intros: List<GuideText>,
    val tags: List<GuideTag>,
    val characters: List<GuideCharacter>,
    val credits: List<GuideCredit>,
    val screenshots: List<GuideImage>,
    val relations: List<GuideRelation>,
    val fetchedAt: Long,
    /** 作品封面（全年龄或轻度擦边才印；露骨的不印）。 */
    val cover: GuideImage? = null,
    val popularity: List<GuidePopularity> = emptyList(),
) {
    /** 按界面语言挑简介：人工版本优先，其次机翻，最后原文（日文 / 英文）。 */
    fun intro(preferred: List<String>): GuideText? = pickIntro(intros, preferred)

    /** 某职务的人员（[roleKeys] 依次尝试，取第一组有人的）。 */
    fun credit(vararg roleKeys: String): GuideCredit? =
        roleKeys.firstNotNullOfOrNull { key -> credits.firstOrNull { it.roleKey == key && it.names.isNotEmpty() } }
}

/** 按界面语言挑一段简介：人工的首选语言 → 机翻的首选语言 → 日文原文 → 任意人工 → 任意一段。 */
internal fun pickIntro(intros: List<GuideText>, preferred: List<String>): GuideText? {
    for (machine in listOf(false, true)) {
        val candidates = intros.filter { it.machine == machine }
        for (lang in preferred) {
            candidates.firstOrNull { it.lang.equals(lang, ignoreCase = true) }?.let { return it }
        }
        for (lang in preferred) {
            candidates.firstOrNull { sameLang(it.lang, lang) }?.let { return it }
        }
    }
    return intros.firstOrNull { !it.machine && it.lang.startsWith("ja") }
        ?: intros.firstOrNull { !it.machine }
        ?: intros.firstOrNull()
}

/**
 * 目录文字里的论坛标记（VNDB / Bangumi 的 BBCode）：剧透段 `[spoiler]…[/spoiler]` 整段去掉，
 * `[url=…]文字[/url]` 留下文字，其余 `[b]` `[i]` 之类的标记去掉；连续空行收成一个。
 */
internal fun cleanCatalogText(text: String): String =
    text.replace(SPOILER_BLOCK, "")
        .replace(MARKUP_TAG, "")
        .replace(BLANK_LINES, "\n\n")
        .trim()

private val SPOILER_BLOCK = Regex("""\[spoiler\][\s\S]*?\[/spoiler\]""", RegexOption.IGNORE_CASE)
private val MARKUP_TAG = Regex("""\[/?(?:url|b|i|u|s|raw|quote|code)(?:=[^\]]*)?\]""", RegexOption.IGNORE_CASE)
private val BLANK_LINES = Regex("""\n\s*\n(?:\s*\n)+""")

/** 语言键比较：`zh` 与 `zh-Hans` 视为同一族，大小写不敏感。 */
internal fun sameLang(a: String, b: String): Boolean {
    if (a.isEmpty() || b.isEmpty()) return false
    if (a.equals(b, ignoreCase = true)) return true
    val baseA = a.substringBefore('-').lowercase()
    val baseB = b.substringBefore('-').lowercase()
    if (baseA != baseB) return false
    // zh-Hans 与 zh-Hant 不互相顶替；只有不带书写系统的 `zh` 能匹配任一
    return !a.contains('-') || !b.contains('-')
}

/** 纯解析（JVM 可测）：NextMoe `GET /v2/catalog/works/{id}` 的作品对象 → [WorkGuide]；缺 id 时返回 null。 */
internal object WorkGuideParser {
    private const val SAFE = "safe"
    private const val SPOILER_NONE = "none"
    private const val TIER_HIDDEN = "hidden"
    private const val TIER_CORE = "core"

    fun parse(o: JSONObject, fetchedAt: Long): WorkGuide? {
        val id = o.optNonBlankString("id") ?: return null
        val displayName = o.optNonBlankString("display_name") ?: o.optNonBlankString("latin") ?: return null
        val olang = o.optNonBlankString("olang").orEmpty()
        return WorkGuide(
            workId = id,
            title = GuideLocalized(
                original = GuideText(displayName, olang),
                translations = parseLocalized(o.optJSONObject("localized")),
            ),
            releaseDate = o.optNonBlankString("release_date"),
            releasePrecision = o.optNonBlankString("release_date_precision"),
            releaseStatus = o.optNonBlankString("release_status"),
            contentRating = o.optNonBlankString("content_rating"),
            companies = o.optJSONArray("companies").objects().mapNotNull { c ->
                val name = c.optNonBlankString("display_name") ?: return@mapNotNull null
                GuideCompany(name, c.optNonBlankString("attribution_role") ?: c.optNonBlankString("company_kind").orEmpty())
            },
            ratings = o.optJSONArray("ratings").objects().mapNotNull { r ->
                val source = r.optNonBlankString("source") ?: return@mapNotNull null
                val score = r.optDouble("score", Double.NaN).takeIf { !it.isNaN() && it > 0.0 } ?: return@mapNotNull null
                val stats = r.optJSONObject("stats")
                GuideRating(
                    source = source,
                    score = score,
                    votes = r.optInt("vote_count", 0),
                    rank = r.optPositiveInt("rank"),
                    distribution = r.optJSONArray("distribution").objects().mapNotNull { b ->
                        val bucket = b.optDouble("score", Double.NaN).takeIf { !it.isNaN() } ?: return@mapNotNull null
                        GuideBucket(bucket, b.optInt("count", 0).coerceAtLeast(0))
                    }.sortedBy { it.score },
                    average = stats?.optFinite("average"),
                    stdev = stats?.optFinite("stdev"),
                )
            },
            playtimes = o.optJSONArray("playtimes").objects().mapNotNull { p ->
                val source = p.optNonBlankString("source") ?: return@mapNotNull null
                val minutes = p.optInt("minutes", 0).takeIf { it > 0 } ?: return@mapNotNull null
                GuidePlaytime(source, minutes, p.optInt("vote_count", 0))
            },
            intros = parseIntros(o),
            tags = parseTags(o.optJSONArray("tags")),
            characters = o.optJSONArray("characters").objects().mapNotNull { parseCharacter(it, olang) },
            credits = o.optJSONArray("credits").objects().mapNotNull { g ->
                val key = g.optNonBlankString("role_key") ?: return@mapNotNull null
                val names = g.optJSONArray("credits").objects()
                    .mapNotNull { it.optNonBlankString("display_name") }
                    .distinct()
                if (names.isEmpty()) return@mapNotNull null
                GuideCredit(key, g.optNonBlankString("role_name") ?: key, names)
            },
            screenshots = o.optJSONArray("screenshots").objects().mapNotNull(::parseSafeImage),
            relations = o.optJSONArray("relations").objects().mapNotNull { r ->
                val work = r.optJSONObject("work") ?: return@mapNotNull null
                val workId = work.optNonBlankString("id") ?: return@mapNotNull null
                val name = work.optNonBlankString("display_name") ?: return@mapNotNull null
                GuideRelation(
                    type = r.optNonBlankString("relation_type").orEmpty(),
                    phrase = r.optNonBlankString("phrase").orEmpty(),
                    workId = workId,
                    title = GuideLocalized(
                        GuideText(name, work.optNonBlankString("olang").orEmpty()),
                        parseLocalized(work.optJSONObject("localized")),
                    ),
                    releaseDate = work.optNonBlankString("release_date"),
                    medium = work.optNonBlankString("medium").orEmpty(),
                )
            },
            fetchedAt = fetchedAt,
            cover = o.optJSONObject("cover")?.let(::parseCoverImage),
            popularity = o.optJSONArray("popularity").objects().mapNotNull { m ->
                val source = m.optNonBlankString("source") ?: return@mapNotNull null
                val metric = m.optNonBlankString("metric") ?: return@mapNotNull null
                if (m.isNull("value")) return@mapNotNull null
                GuidePopularity(source, metric, m.optLong("value", 0L))
            },
        )
    }

    /** 没有剧透、不涉性、非隐藏的标签；同名去重，核心标签在前（接口原序内稳定）。 */
    private fun parseTags(array: JSONArray?): List<GuideTag> {
        val seen = HashSet<String>()
        return array.objects()
            .filter { it.optNonBlankString("spoiler").orEmpty().ifEmpty { SPOILER_NONE } == SPOILER_NONE }
            .filter { !it.optBoolean("is_sexual", false) }
            .filter { it.optNonBlankString("tier") != TIER_HIDDEN }
            // 接口里没有 tier / kind 的是用户自由标签（人名、年份、杂谈），不印
            .filter { it.optNonBlankString("tier") != null }
            .mapNotNull { t ->
                val name = t.optNonBlankString("display_name")?.trim() ?: return@mapNotNull null
                if (!seen.add(name.lowercase())) return@mapNotNull null
                GuideTag(name, t.optNonBlankString("tier") == TIER_CORE)
            }
            .sortedByDescending { it.core }
    }

    private fun parseCharacter(c: JSONObject, olang: String): GuideCharacter? {
        if ((c.optNonBlankString("spoiler") ?: SPOILER_NONE) != SPOILER_NONE) return null
        val id = c.optNonBlankString("id") ?: return null
        val name = c.optNonBlankString("display_name") ?: return null
        return GuideCharacter(
            id = id,
            // 角色原名的语言接口没给，按作品原文语言处理；注意 localized 的 ja 键里放的是罗马字转写，不是日文原名
            name = GuideLocalized(GuideText(name, olang), parseLocalized(c.optJSONObject("localized"))),
            main = c.optNonBlankString("roster_role") == "main",
            image = c.optJSONObject("image")?.let(::parseSafeImage),
            voices = c.optJSONArray("voices").objects().mapNotNull { it.optNonBlankString("display_name") }.distinct(),
        )
    }

    /** 封面：全年龄或轻度擦边（suggestive）的才印；露骨的与未评估的都不印。 */
    fun parseCoverImage(o: JSONObject): GuideImage? {
        val sexual = o.optNonBlankString("sexual")
        if (sexual != SAFE && sexual != "suggestive") return null
        val url = o.optNonBlankString("url")?.takeIf { it.startsWith("https://") } ?: return null
        return GuideImage(url, o.optInt("width", 0), o.optInt("height", 0))
    }

    internal fun parseSafeImage(o: JSONObject): GuideImage? {
        val url = o.optNonBlankString("url") ?: return null
        if (!url.startsWith("https://")) return null
        if (o.optNonBlankString("sexual") != SAFE) return null
        return GuideImage(url, o.optInt("width", 0), o.optInt("height", 0))
    }
}

/** `localized` 映射 → 各语言版本（空值丢弃）。 */
internal fun parseLocalized(o: JSONObject?): Map<String, GuideText> {
    if (o == null) return emptyMap()
    val out = LinkedHashMap<String, GuideText>()
    for (key in o.keys()) {
        val entry = o.optJSONObject(key) ?: continue
        val value = entry.optNonBlankString("value")?.trim() ?: continue
        out[key] = GuideText(value, key, entry.optBoolean("is_machine", false))
    }
    return out
}

internal fun JSONArray?.objects(): List<JSONObject> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optJSONObject(it) }
}

private fun JSONObject.optPositiveInt(key: String): Int? =
    if (isNull(key)) null else optInt(key, 0).takeIf { it > 0 }

/** 简介段落（作品 / 角色共用）：去掉论坛标记，空的丢弃。 */
internal fun parseIntros(o: JSONObject): List<GuideText> = o.optJSONArray("intros").objects().mapNotNull { i ->
    val value = i.optNonBlankString("value")?.let(::cleanCatalogText)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
    GuideText(value, i.optNonBlankString("lang").orEmpty(), i.optBoolean("is_machine", false))
}

private fun JSONObject.optFinite(key: String): Double? =
    if (isNull(key)) null else optDouble(key, Double.NaN).takeIf { it.isFinite() }
