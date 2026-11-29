package com.tyranor.next.core.game.guide

import com.tyranor.next.core.net.optNonBlankString
import org.json.JSONObject

/**
 * 一篇攻略的概要（NextMoe `GET /v2/catalog/walkthroughs?work_id=`）：来自哪个攻略站、作者、更新日期，
 * 有几个结局、几个存档点。[routeHints] 为 true 时游戏自己会提示路线（页面上先说明一句）。
 */
data class WalkthroughSummary(
    val id: String,
    val workId: String,
    val source: String,
    val sourceUrl: String?,
    val sourceAuthor: String?,
    val sourceUpdatedOn: String?,
    val lang: String,
    val endingCount: Int,
    val saveCount: Int,
    val segmentCount: Int,
    val routeHints: Boolean,
    val releaseTitle: String?,
)

/** 选项图上的一个节点：`entry` / `save` / `ending` 带 [key]；`collect`（回收 CG / 场景后停下）与 `open`（就此停下）不带。 */
data class WalkthroughNode(val type: String, val key: String?) {
    companion object {
        const val ENTRY = "entry"
        const val SAVE = "save"
        const val ENDING = "ending"
        const val COLLECT = "collect"
        const val OPEN = "open"
    }
}

/** 一步：选项（choice）、其它操作（action）、存档（save）、小标题（heading，如日期 / 章节）或说明（note）。 */
data class WalkthroughStep(
    val type: String,
    val text: GuideLocalized?,
    val alternatives: List<GuideLocalized>,
    val remark: GuideLocalized?,
    val achievement: Boolean,
    val saveKey: String?,
) {
    val isNumbered: Boolean
        get() = (type == CHOICE || type == ACTION) &&
            (text != null || alternatives.isNotEmpty() || remark != null || achievement)

    companion object {
        const val CHOICE = "choice"
        const val ACTION = "action"
        const val SAVE = "save"
        const val HEADING = "heading"
        const val NOTE = "note"
    }
}

/** 一段路线：从 [from] 出发、按顺序做 [steps]、到达 [to]；[condition] 是攻略写的前提，[requiresEndings] 是必须先看过的结局。 */
data class WalkthroughSegment(
    val key: String,
    val sectionKey: String?,
    val from: WalkthroughNode,
    val to: WalkthroughNode,
    val condition: GuideLocalized?,
    val requiresEndings: List<String>,
    val steps: List<WalkthroughStep>,
)

/**
 * 结局：[type] 是接口折叠好的单一标签（heroine / harem / true / normal / bad / after / other），
 * [otherLabel] 是编辑给「其他」结局起的短名（如「隐藏结局」）。
 */
data class WalkthroughEnding(
    val key: String,
    val name: GuideLocalized,
    val type: String,
    val otherLabel: String?,
    val characterKeys: List<String>,
)

/** 攻略里提到的角色：[characterId] 是钉到目录里的角色（可点开角色页），钉丢了时为 null。 */
data class WalkthroughCharacter(
    val key: String,
    val name: GuideLocalized,
    val characterId: String? = null,
)

/** 攻略站页面的小标题（通常一条路线一个），[characterKeys] 为这条路线关于谁。 */
data class WalkthroughSection(
    val key: String,
    val title: GuideLocalized,
    val characterKeys: List<String>,
)

/** 一篇完整攻略：选项图（只有选项与结局，不含攻略站原文）。 */
data class Walkthrough(
    val summary: WalkthroughSummary,
    val characters: List<WalkthroughCharacter>,
    val legend: List<GuideLocalized>,
    val sections: List<WalkthroughSection>,
    val entries: Map<String, GuideLocalized>,
    val saves: Map<String, GuideLocalized>,
    val endings: List<WalkthroughEnding>,
    val segments: List<WalkthroughSegment>,
    val fetchedAt: Long,
) {
    fun ending(key: String?): WalkthroughEnding? = key?.let { k -> endings.firstOrNull { it.key == k } }

    /**
     * 每个存档点是在哪一段、第几步存下的（步号只数选项与操作，与页面上印的序号一致）：
     * 「从【存档 2】开始」的路线卡据此注明「见第 1 段第 7 步」。
     */
    val saveOrigins: Map<String, WalkthroughSaveOrigin> by lazy {
        val out = LinkedHashMap<String, WalkthroughSaveOrigin>()
        segments.forEachIndexed { segmentIndex, segment ->
            var number = 0
            for (step in segment.steps) {
                if (step.isNumbered) number++
                val key = step.saveKey
                if (step.type == WalkthroughStep.SAVE && key != null && key !in out) {
                    out[key] = WalkthroughSaveOrigin(segmentIndex, number)
                }
            }
        }
        out
    }

    /** 路线按攻略站的小标题分组（原序）；没有小标题的段落归到 key 为 null 的一组。 */
    fun routeGroups(): List<WalkthroughRouteGroup> {
        val bySection = LinkedHashMap<String?, MutableList<Int>>()
        segments.forEachIndexed { index, segment ->
            val key = segment.sectionKey?.takeIf { k -> sections.any { it.key == k } }
            bySection.getOrPut(key) { ArrayList() }.add(index)
        }
        return bySection.map { (key, indices) ->
            WalkthroughRouteGroup(sections.firstOrNull { it.key == key }, indices)
        }
    }
}

/** 存档点出处：第 [segmentIndex] 段（从 0 数）、第 [stepNumber] 步之后（0 = 一开始就存）。 */
data class WalkthroughSaveOrigin(val segmentIndex: Int, val stepNumber: Int)

/** 一组路线：[section] 为攻略站的小标题（可能为空），[segmentIndices] 为 [Walkthrough.segments] 的下标。 */
data class WalkthroughRouteGroup(val section: WalkthroughSection?, val segmentIndices: List<Int>)

/** 纯解析（JVM 可测）：NextMoe 攻略的列表项与完整选项图。 */
internal object WalkthroughParser {
    fun parseSummary(o: JSONObject): WalkthroughSummary? {
        val id = o.optNonBlankString("id") ?: return null
        val release = o.optJSONObject("release")
        return WalkthroughSummary(
            id = id,
            workId = o.optNonBlankString("work_id").orEmpty(),
            source = o.optNonBlankString("source").orEmpty(),
            sourceUrl = o.optNonBlankString("source_url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
            sourceAuthor = o.optNonBlankString("source_author"),
            sourceUpdatedOn = o.optNonBlankString("source_updated_on"),
            lang = o.optNonBlankString("lang").orEmpty(),
            endingCount = o.optInt("ending_count", 0),
            saveCount = o.optInt("save_count", 0),
            segmentCount = o.optInt("segment_count", 0),
            routeHints = o.optBoolean("work_route_hints", false),
            releaseTitle = release?.optNonBlankString("title"),
        )
    }

    fun parse(o: JSONObject, fetchedAt: Long): Walkthrough? {
        val summary = parseSummary(o) ?: return null
        val chart = o.optJSONObject("chart") ?: return null
        val lang = summary.lang
        fun text(owner: JSONObject, field: String, localizedField: String = "localized"): GuideLocalized? {
            val value = owner.optNonBlankString(field)?.trim() ?: return null
            return GuideLocalized(GuideText(value, lang), parseLocalized(owner.optJSONObject(localizedField)))
        }
        return Walkthrough(
            summary = summary,
            characters = o.optJSONArray("characters").objects().mapNotNull { c ->
                val key = c.optNonBlankString("key") ?: return@mapNotNull null
                val name = c.optNonBlankString("display_name") ?: c.optNonBlankString("name") ?: return@mapNotNull null
                WalkthroughCharacter(
                    key = key,
                    name = GuideLocalized(GuideText(name, lang), parseLocalized(c.optJSONObject("localized"))),
                    characterId = c.optNonBlankString("character_id"),
                )
            },
            legend = chart.optJSONArray("legend").objects().mapNotNull { text(it, "text") },
            sections = chart.optJSONArray("sections").objects().mapNotNull { s ->
                val key = s.optNonBlankString("key") ?: return@mapNotNull null
                val title = text(s, "title") ?: return@mapNotNull null
                WalkthroughSection(key, title, s.optJSONArray("character_keys").strings())
            },
            entries = chart.optJSONArray("entries").objects().mapNotNull { e ->
                val key = e.optNonBlankString("key") ?: return@mapNotNull null
                text(e, "label")?.let { key to it }
            }.toMap(),
            saves = chart.optJSONArray("saves").objects().mapNotNull { s ->
                val key = s.optNonBlankString("key") ?: return@mapNotNull null
                text(s, "label")?.let { key to it }
            }.toMap(),
            endings = chart.optJSONArray("endings").objects().mapNotNull { e ->
                val key = e.optNonBlankString("key") ?: return@mapNotNull null
                val name = text(e, "name") ?: return@mapNotNull null
                WalkthroughEnding(
                    key = key,
                    name = name,
                    type = e.optNonBlankString("ending_type").orEmpty(),
                    otherLabel = e.optNonBlankString("other_label"),
                    characterKeys = e.optJSONArray("character_keys").strings(),
                )
            },
            segments = chart.optJSONArray("segments").objects().mapNotNull { s ->
                val key = s.optNonBlankString("key") ?: return@mapNotNull null
                WalkthroughSegment(
                    key = key,
                    sectionKey = s.optNonBlankString("section_key"),
                    from = parseNode(s.optJSONObject("from_node")),
                    to = parseNode(s.optJSONObject("to_node")),
                    condition = text(s, "condition", "condition_localized"),
                    requiresEndings = s.optJSONArray("requires_ending_keys").strings(),
                    steps = s.optJSONArray("steps").objects().mapNotNull { step ->
                        val type = step.optNonBlankString("step_type") ?: return@mapNotNull null
                        WalkthroughStep(
                            type = type,
                            text = text(step, "text"),
                            alternatives = step.optJSONArray("alternatives").objects().mapNotNull { text(it, "text") },
                            remark = text(step, "remark", "remark_localized"),
                            achievement = step.optBoolean("achievement", false),
                            saveKey = step.optNonBlankString("save_key"),
                        ).takeUnless { (type == WalkthroughStep.CHOICE || type == WalkthroughStep.ACTION) && !it.isNumbered }
                    },
                )
            },
            fetchedAt = fetchedAt,
        )
    }

    private fun parseNode(o: JSONObject?): WalkthroughNode =
        WalkthroughNode(o?.optNonBlankString("node_type") ?: WalkthroughNode.OPEN, o?.optNonBlankString("key"))
}

private fun org.json.JSONArray?.strings(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optString(it, "").takeIf { s -> s.isNotBlank() } }
}
