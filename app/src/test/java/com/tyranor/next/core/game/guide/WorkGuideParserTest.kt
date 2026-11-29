package com.tyranor.next.core.game.guide

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkGuideParserTest {
    private val work = JSONObject(
        """
        {
          "id": "1558", "display_name": "FLOWERS 夏篇", "olang": "ja",
          "localized": {"zh-Hans": {"value": "FLOWERS 夏篇", "is_machine": false}},
          "release_date": "2015-04-17", "release_date_precision": "day", "release_status": "released",
          "content_rating": "all_ages",
          "companies": [
            {"display_name": "Innocent Grey", "attribution_role": "developer"},
            {"display_name": "株式会社プロトタイプ", "attribution_role": "publisher"}
          ],
          "ratings": [
            {"source": "vndb", "score": 8.32, "vote_count": 1168, "rank": null},
            {"source": "bangumi", "score": 8.1, "vote_count": 1320, "rank": 334},
            {"source": "dlsite", "score": 0, "vote_count": 0, "rank": null}
          ],
          "playtimes": [{"source": "vndb", "minutes": 960, "vote_count": 89}, {"source": "x", "minutes": 0, "vote_count": 3}],
          "intros": [
            {"lang": "ja", "value": "心に傷を持った少女。", "is_machine": false, "source": "getchu"},
            {"lang": "zh-Hans", "value": "心有创伤的少女。\n\n她极力隐藏自己的失落。", "is_machine": false, "source": "bangumi"}
          ],
          "tags": [
            {"display_name": "百合", "tier": "core", "spoiler": "none", "is_sexual": false},
            {"display_name": "Galgame", "tier": "hidden", "spoiler": "none", "is_sexual": false},
            {"display_name": "杉菜水姫", "tier": null, "spoiler": "none", "is_sexual": false},
            {"display_name": "寄宿学校", "tier": "longtail", "spoiler": "none", "is_sexual": false},
            {"display_name": "真凶", "tier": "core", "spoiler": "major", "is_sexual": false},
            {"display_name": "百合", "tier": "longtail", "spoiler": "none", "is_sexual": false}
          ],
          "characters": [
            {"id": "84717", "display_name": "ダリア バスキア", "roster_role": "main", "spoiler": "none",
             "localized": {"ja": {"value": "Dalia Basquiat", "is_machine": false}, "zh-Hans": {"value": "达莉亚·巴斯基亚", "is_machine": false}},
             "image": {"url": "https://img.example/a.webp", "width": 256, "height": 267, "sexual": "safe"},
             "voices": [{"display_name": "高城みつ"}]},
            {"id": "2", "display_name": "黒幕", "roster_role": "main", "spoiler": "major"},
            {"id": "3", "display_name": "女子生徒", "roster_role": "unknown", "spoiler": "none",
             "image": {"url": "https://img.example/b.webp", "sexual": "explicit"}}
          ],
          "credits": [
            {"role_key": "scenario", "role_name": "脚本", "credits": [{"display_name": "鈴鹿美弥"}, {"display_name": "鈴鹿美弥"}]},
            {"role_key": "music", "role_name": "音乐", "credits": []}
          ],
          "screenshots": [
            {"url": "https://img.example/s1.webp", "width": 1280, "height": 720, "sexual": "safe"},
            {"url": "https://img.example/s2.webp", "width": 1280, "height": 720, "sexual": "suggestive"},
            {"url": "http://img.example/s3.webp", "width": 1280, "height": 720, "sexual": "safe"}
          ],
          "relations": [
            {"relation_type": "sequel_of", "phrase": "是…的续作",
             "work": {"id": "1557", "display_name": "FLOWERS 春篇", "olang": "ja", "release_date": "2014-04-18", "localized": {}}}
          ]
        }
        """.trimIndent(),
    )

    @Test
    fun parsesTheFieldsTheBookPrints() {
        val guide = WorkGuideParser.parse(work, fetchedAt = 42L)!!
        assertEquals("1558", guide.workId)
        assertEquals("ja", guide.title.original.lang)
        assertEquals("2015-04-17", guide.releaseDate)
        assertEquals("all_ages", guide.contentRating)
        assertEquals(listOf("developer", "publisher"), guide.companies.map { it.role })
        // 没有分数的来源不印
        assertEquals(listOf("vndb", "bangumi"), guide.ratings.map { it.source })
        assertEquals(334, guide.ratings[1].rank)
        assertNull(guide.ratings[0].rank)
        assertEquals(listOf(960), guide.playtimes.map { it.minutes })
        assertEquals(42L, guide.fetchedAt)
    }

    @Test
    fun tagsDropSpoilersHiddenFreeformAndDuplicatesWithCoreFirst() {
        val guide = WorkGuideParser.parse(work, 0L)!!
        assertEquals(listOf("百合", "寄宿学校"), guide.tags.map { it.name })
        assertTrue(guide.tags[0].core)
        assertFalse(guide.tags[1].core)
    }

    @Test
    fun charactersDropSpoilersAndOnlyKeepSafeImages() {
        val guide = WorkGuideParser.parse(work, 0L)!!
        assertEquals(listOf("84717", "3"), guide.characters.map { it.id })
        val dalia = guide.characters[0]
        assertTrue(dalia.main)
        assertEquals("ja", dalia.name.original.lang)
        assertEquals(listOf("高城みつ"), dalia.voices)
        assertEquals("https://img.example/a.webp", dalia.image?.url)
        assertNull(guide.characters[1].image)
    }

    @Test
    fun creditsDeduplicateNamesAndSkipEmptyGroups() {
        val guide = WorkGuideParser.parse(work, 0L)!!
        assertEquals(listOf("鈴鹿美弥"), guide.credit("scenario")?.names)
        assertNull(guide.credit("music"))
        assertEquals("scenario", guide.credit("illustration", "scenario")?.roleKey)
    }

    @Test
    fun screenshotsKeepOnlySafeHttpsImages() {
        val guide = WorkGuideParser.parse(work, 0L)!!
        assertEquals(listOf("https://img.example/s1.webp"), guide.screenshots.map { it.url })
    }

    @Test
    fun introFollowsTheInterfaceLanguage() {
        val guide = WorkGuideParser.parse(work, 0L)!!
        assertEquals("zh-Hans", guide.intro(listOf("zh-Hans", "zh"))?.lang)
        assertEquals("ja", guide.intro(listOf("ja"))?.lang)
        // 没有英文简介时退回日文原文
        assertEquals("ja", guide.intro(listOf("en"))?.lang)
    }

    @Test
    fun introPrefersExactLanguageInOrderWithinEachTranslationTier() {
        val preferred = listOf("zh-Hans", "zh-Hant", "zh")
        val generic = GuideText("Generic", "zh")
        val traditional = GuideText("Traditional", "zh-Hant")
        val simplified = GuideText("Simplified", "zh-hans")
        val intros = listOf(generic, traditional, simplified)
        assertEquals(simplified, pickIntro(intros, preferred))
        assertEquals(simplified.copy(machine = true), pickIntro(intros.map { it.copy(machine = true) }, preferred))
        assertEquals(traditional, pickIntro(listOf(traditional, simplified.copy(machine = true)), preferred))
        assertEquals(traditional, pickIntro(listOf(generic, traditional), preferred))
    }

    @Test
    fun relationsCarryTheRelatedWorkAndItsDate() {
        val relation = WorkGuideParser.parse(work, 0L)!!.relations.single()
        assertEquals("1557", relation.workId)
        assertEquals("FLOWERS 春篇", relation.title.original.value)
        assertEquals("2014-04-18", relation.releaseDate)
    }

    @Test
    fun workWithoutIdIsRejected() {
        assertNull(WorkGuideParser.parse(JSONObject("""{"display_name": "x"}"""), 0L))
    }

    @Test
    fun pickPrefersHumanTranslationThenMachineThenOriginal() {
        val name = GuideLocalized(
            GuideText("ルートＡ", "ja"),
            mapOf(
                "zh-Hans" to GuideText("路线A", "zh-Hans", machine = true),
                "en" to GuideText("Route A", "en", machine = false),
            ),
        )
        assertEquals("路线A", name.pick(listOf("zh-Hans", "zh")).value)
        assertSame(name.original, name.pick(listOf("zh-Hans"), allowMachine = false))
        assertEquals("Route A", name.pick(listOf("en")).value)
        assertSame(name.original, name.pick(listOf("ja")))
    }

    @Test
    fun languageFamiliesMatchWithoutMixingScripts() {
        assertTrue(sameLang("zh", "zh-Hans"))
        assertTrue(sameLang("zh-hans", "zh-Hans"))
        assertFalse(sameLang("zh-Hans", "zh-Hant"))
        assertFalse(sameLang("ja", "zh-Hans"))
        assertFalse(sameLang("", "ja"))
    }
}
