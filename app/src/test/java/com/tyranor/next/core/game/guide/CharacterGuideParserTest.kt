package com.tyranor.next.core.game.guide

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CharacterGuideParserTest {
    private val combined = JSONObject(
        """
        {
          "character": {
            "id": "84459", "display_name": "八代 譲葉", "lang": "ja",
            "localized": {"ja": {"value": "Yatsushiro Yuzuriha", "is_machine": false}, "zh-Hans": {"value": "八代让叶", "is_machine": false}},
            "gender": "female", "birthday": "01-06", "height_cm": 170, "blood_type": null,
            "measurements": {"bust_cm": 83},
            "image": {"url": "https://img.example/y.webp", "width": 256, "height": 244, "sexual": "safe"},
            "aliases": [
              {"lang": "ja", "value": "Yatsushiro Yuzuriha", "alias_kind": "spelling_variant", "is_machine": false},
              {"lang": "zh-Hans", "value": "八代让叶", "alias_kind": "translation", "is_machine": false},
              {"lang": "ja", "value": "八代 譲葉", "alias_kind": "nickname", "is_machine": false}
            ],
            "traits": [
              {"display_name": "Ankle Length", "group": "Hair", "localized": {"zh-Hans": {"value": "及地长发", "is_machine": false}},
               "group_localized": {"zh-Hans": {"value": "毛发", "is_machine": false}}, "spoiler": "none", "is_sexual": false, "is_lie": false},
              {"display_name": "Secret", "group": "Role", "spoiler": "major", "is_sexual": false, "is_lie": false},
              {"display_name": "Lie", "group": "Role", "spoiler": "none", "is_sexual": false, "is_lie": true}
            ],
            "intros": [{"lang": "en", "value": "Eccentric. [spoiler]She is the culprit.[/spoiler]\n[url=https://x]Read more[/url]", "is_machine": false}],
            "links": [
              {"source": "vndb", "url": "https://vndb.org/c16866", "is_identity": true},
              {"source": "vndb", "url": "https://vndb.org/c16866", "is_identity": true},
              {"source": "x", "url": "javascript:alert(1)", "is_identity": false}
            ]
          },
          "appearances": {"items": [
            {"work": {"id": "1557", "display_name": "FLOWERS 春篇", "olang": "ja", "release_date": "2014-04-18", "localized": {}},
             "roster_role": "secondary", "spoiler": "none", "voices": [{"display_name": "瑞沢渓"}]},
            {"work": {"id": "9", "display_name": "Hidden", "olang": "ja"}, "roster_role": "main", "spoiler": "major", "voices": []}
          ]}
        }
        """.trimIndent(),
    )

    @Test
    fun parsesProfileWithoutBodyMeasurements() {
        val c = CharacterGuideParser.parse(combined, 5L)!!
        assertEquals("84459", c.id)
        assertEquals("female", c.gender)
        assertEquals("01-06", c.birthday)
        assertEquals(170, c.heightCm)
        assertNull(c.bloodType)
        assertEquals("https://img.example/y.webp", c.image?.url)
        assertEquals(5L, c.fetchedAt)
    }

    @Test
    fun aliasesSkipTranslationsAndTheNameItself() {
        val c = CharacterGuideParser.parse(combined, 0L)!!
        assertEquals(listOf("Yatsushiro Yuzuriha"), c.aliases.map { it.value })
    }

    @Test
    fun traitsDropSpoilersAndLies() {
        val c = CharacterGuideParser.parse(combined, 0L)!!
        assertEquals(1, c.traits.size)
        assertEquals("及地长发", c.traits.single().name.pick(listOf("zh-Hans")).value)
        assertEquals("毛发", c.traits.single().group.pick(listOf("zh-Hans")).value)
    }

    @Test
    fun introDropsSpoilerBlocksAndMarkup() {
        val c = CharacterGuideParser.parse(combined, 0L)!!
        assertEquals("Eccentric. \nRead more", c.intros.single().value)
    }

    @Test
    fun appearancesSkipSpoilers() {
        val c = CharacterGuideParser.parse(combined, 0L)!!
        val only = c.appearances.single()
        assertEquals("1557", only.workId)
        assertEquals("secondary", only.role)
        assertEquals(listOf("瑞沢渓"), only.voices)
    }

    @Test
    fun missingCharacterIsRejected() {
        assertNull(CharacterGuideParser.parse(JSONObject("""{"appearances": {}}"""), 0L))
    }

    @Test
    fun catalogTextCleanup() {
        assertEquals("a\n\nb", cleanCatalogText("a\n\n\n\n[b]b[/b]"))
        assertEquals("x  y", cleanCatalogText("x [SPOILER]z[/spoiler] y"))
        assertTrue(cleanCatalogText("[url=/v1]Title[/url]") == "Title")
    }

    @Test
    fun workRatingsCarryTheirDistributionAndStats() {
        val work = JSONObject(
            """
            {"id": "1", "display_name": "x", "olang": "ja",
             "ratings": [{"source": "erogamescape", "score": 82, "vote_count": 206, "rank": null,
               "distribution": [{"score": 60, "count": 7}, {"score": 50, "count": 2}],
               "stats": {"average": 82, "stdev": 8, "min": 55, "max": 100}}],
             "popularity": [{"source": "bangumi", "metric": "bgm_wish", "value": 851}, {"source": "x", "metric": "y", "value": null}],
             "cover": {"url": "https://img.example/c.webp", "width": 720, "height": 1080, "sexual": "suggestive"},
             "links": [{"source": "official_site", "url": "https://example.com/", "is_identity": false},
                       {"source": "vndb", "url": "https://vndb.org/v1", "is_identity": true}]}
            """.trimIndent(),
        )
        val guide = WorkGuideParser.parse(work, 0L)!!
        val egs = guide.ratings.single()
        assertEquals(listOf(50.0, 60.0), egs.distribution.map { it.score })
        assertEquals(8.0, egs.stdev!!, 0.0)
        assertEquals(listOf(851L), guide.popularity.map { it.value })
        assertEquals("https://img.example/c.webp", guide.cover?.url)
    }

    @Test
    fun explicitCoversAreNotPrinted() {
        val work = JSONObject("""{"id": "1", "display_name": "x", "cover": {"url": "https://img.example/c.webp", "sexual": "explicit"}}""")
        assertNull(WorkGuideParser.parse(work, 0L)!!.cover)
    }
}
