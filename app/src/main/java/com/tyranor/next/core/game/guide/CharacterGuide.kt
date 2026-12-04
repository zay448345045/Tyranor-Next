package com.tyranor.next.core.game.guide

import com.tyranor.next.core.net.optNonBlankString
import org.json.JSONObject

/** 角色的一个特征（发型、性格、身份…）：[group] 是特征分类名。 */
data class GuideTrait(val group: GuideLocalized, val name: GuideLocalized)

/** 角色出场的一部作品：[role] 为 main / secondary / appears 等，[voices] 为这部作品里的声优。 */
data class GuideAppearance(
    val workId: String,
    val title: GuideLocalized,
    val role: String,
    val releaseDate: String?,
    val voices: List<String>,
    /** galgame / anime / manga…；只有 galgame 能在目录里查到作品详情。 */
    val medium: String = "",
)

/**
 * 角色详情（NextMoe `GET /v2/catalog/characters/{id}` + 出场作品）：书里「登场人物」点开的那一页。
 * 只收没有剧透、不涉性的特征与出场；三围之类的身体数据不收。
 */
data class CharacterGuide(
    val id: String,
    val name: GuideLocalized,
    val aliases: List<GuideText>,
    val gender: String?,
    val birthday: String?,
    val heightCm: Int?,
    val bloodType: String?,
    val image: GuideImage?,
    val traits: List<GuideTrait>,
    val intros: List<GuideText>,
    val appearances: List<GuideAppearance>,
    val fetchedAt: Long,
    val appearanceError: GuideErrorCode? = null,
) {
    fun intro(preferred: List<String>): GuideText? = pickIntro(intros, preferred)
}

/** 纯解析（JVM 可测）：缓存里存的是 `{ "character": 角色对象, "appearances": 出场列表 }`。 */
internal object CharacterGuideParser {
    private const val SPOILER_NONE = "none"

    fun parse(combined: JSONObject, fetchedAt: Long): CharacterGuide? {
        val o = combined.optJSONObject("character") ?: return null
        val id = o.optNonBlankString("id") ?: return null
        val name = o.optNonBlankString("display_name") ?: return null
        val lang = o.optNonBlankString("lang").orEmpty()
        return CharacterGuide(
            id = id,
            name = GuideLocalized(GuideText(name, lang), parseLocalized(o.optJSONObject("localized"))),
            aliases = o.optJSONArray("aliases").objects().mapNotNull { a ->
                val value = a.optNonBlankString("value") ?: return@mapNotNull null
                // 译名已经由 localized 给出，这里只留真正的别名 / 昵称 / 异写
                if (a.optNonBlankString("alias_kind") == "translation") return@mapNotNull null
                GuideText(value, a.optNonBlankString("lang").orEmpty(), a.optBoolean("is_machine", false))
            }.filter { it.value != name }.distinctBy { it.value },
            gender = o.optNonBlankString("gender"),
            birthday = o.optNonBlankString("birthday")?.takeIf { BIRTHDAY.matches(it) },
            heightCm = o.optInt("height_cm", 0).takeIf { !o.isNull("height_cm") && it in 30..300 },
            bloodType = o.optNonBlankString("blood_type"),
            image = o.optJSONObject("image")?.let(WorkGuideParser::parseSafeImage),
            traits = o.optJSONArray("traits").objects()
                .filter { (it.optNonBlankString("spoiler") ?: SPOILER_NONE) == SPOILER_NONE }
                .filter { !it.optBoolean("is_sexual", false) && !it.optBoolean("is_lie", false) }
                .mapNotNull { t ->
                    val traitName = t.optNonBlankString("display_name") ?: return@mapNotNull null
                    val group = t.optNonBlankString("group").orEmpty()
                    GuideTrait(
                        group = GuideLocalized(GuideText(group, "en"), parseLocalized(t.optJSONObject("group_localized"))),
                        name = GuideLocalized(GuideText(traitName, "en"), parseLocalized(t.optJSONObject("localized"))),
                    )
                },
            intros = parseIntros(o),
            appearances = combined.optJSONObject("appearances")?.optJSONArray("items").objects()
                .filter { (it.optNonBlankString("spoiler") ?: SPOILER_NONE) == SPOILER_NONE }
                .mapNotNull { a ->
                    val work = a.optJSONObject("work") ?: return@mapNotNull null
                    val workId = work.optNonBlankString("id") ?: return@mapNotNull null
                    val title = work.optNonBlankString("display_name") ?: return@mapNotNull null
                    GuideAppearance(
                        workId = workId,
                        title = GuideLocalized(
                            GuideText(title, work.optNonBlankString("olang").orEmpty()),
                            parseLocalized(work.optJSONObject("localized")),
                        ),
                        role = a.optNonBlankString("roster_role").orEmpty(),
                        releaseDate = work.optNonBlankString("release_date"),
                        voices = a.optJSONArray("voices").objects().mapNotNull { it.optNonBlankString("display_name") }.distinct(),
                        medium = work.optNonBlankString("medium").orEmpty(),
                    )
                }
                .distinctBy { it.workId },
            fetchedAt = fetchedAt,
        )
    }

    private val BIRTHDAY = Regex("""\d{2}-\d{2}""")
}
