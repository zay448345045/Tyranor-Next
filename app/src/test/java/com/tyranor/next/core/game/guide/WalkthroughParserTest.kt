package com.tyranor.next.core.game.guide

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkthroughParserTest {
    private fun step(type: String, text: String? = null, save: String? = null, zh: String? = null): String {
        val localized = if (zh != null) """{"zh-Hans": {"value": "$zh", "is_machine": true}}""" else "{}"
        val textJson = if (text != null) "\"$text\"" else "null"
        val saveJson = if (save != null) "\"$save\"" else "null"
        return """{"step_type": "$type", "text": $textJson, "localized": $localized, "alternatives": [],
            "remark": null, "remark_localized": {}, "achievement": false, "save_key": $saveJson}"""
    }

    private val chart = JSONObject(
        """
        {
          "id": "4", "work_id": "9751", "source": "sagaoz_foolmaker",
          "source_url": "https://sagaoz.net/foolmaker/game/a/aiongarden.html", "source_author": "mon",
          "source_updated_on": "2008-07-19", "lang": "ja", "ending_count": 3, "save_count": 2, "segment_count": 3,
          "work_route_hints": true, "release": null,
          "characters": [{"key": "c1", "name": "ユカリ", "display_name": "ユカリ=E=レイチェルウッド", "localized": {}}],
          "chart": {
            "legend": [{"text": "◆は時期不定", "localized": {"zh-Hans": {"value": "◆时机不定", "is_machine": true}}}],
            "sections": [{"key": "s1", "title": "ルートＡ", "localized": {}, "character_keys": ["c1"]}],
            "entries": [{"key": "start", "label": "はじめ", "localized": {}, "unlocked_by_ending_key": null}],
            "saves": [{"key": "sv01", "label": "セーブ１", "localized": {}}, {"key": "sv02", "label": "セーブ２", "localized": {}}],
            "endings": [
              {"key": "e1", "name": "ユカリ END", "localized": {}, "ending_type": "heroine", "other_label": null, "character_keys": ["c1"]},
              {"key": "e2", "name": "BAD END", "localized": {}, "ending_type": "bad", "other_label": null, "character_keys": []}
            ],
            "segments": [
              {"key": "g1", "section_key": "s1", "from_node": {"node_type": "entry", "key": "start"},
               "to_node": {"node_type": "ending", "key": "e1"}, "condition": null, "condition_localized": {},
               "requires_ending_keys": [],
               "steps": [${step("save", save = "sv01")}, ${step("choice", "大丈夫だろう", zh = "应该没关系吧")},
                         ${step("heading", "一日目")}, ${step("choice", "俺にか？")}, ${step("save", save = "sv02")},
                         ${step("action", "ミニゲーム")}]},
              {"key": "g2", "section_key": "s1", "from_node": {"node_type": "save", "key": "sv02"},
               "to_node": {"node_type": "ending", "key": "e2"}, "condition": "※ユカリEND後", "condition_localized": {},
               "requires_ending_keys": ["e1"], "steps": [${step("choice", "断る")}]},
              {"key": "g3", "section_key": null, "from_node": {"node_type": "save", "key": "sv01"},
               "to_node": {"node_type": "collect", "key": null}, "condition": null, "condition_localized": {},
               "requires_ending_keys": [], "steps": [${step("choice", "見る")}]}
            ]
          }
        }
        """.trimIndent(),
    )

    @Test
    fun summaryCarriesSourceAndCounts() {
        val summary = WalkthroughParser.parseSummary(chart)!!
        assertEquals("4", summary.id)
        assertEquals("9751", summary.workId)
        assertEquals("mon", summary.sourceAuthor)
        assertEquals(3, summary.endingCount)
        assertTrue(summary.routeHints)
        assertNull(summary.releaseTitle)
    }

    @Test
    fun chartParsesNodesStepsAndTranslations() {
        val w = WalkthroughParser.parse(chart, 7L)!!
        assertEquals(3, w.segments.size)
        val first = w.segments[0]
        assertEquals(WalkthroughNode(WalkthroughNode.ENTRY, "start"), first.from)
        assertEquals(WalkthroughNode(WalkthroughNode.ENDING, "e1"), first.to)
        assertEquals(
            listOf("save", "choice", "heading", "choice", "save", "action"),
            first.steps.map { it.type },
        )
        val choice = first.steps[1].text!!
        assertEquals("大丈夫だろう", choice.original.value)
        assertEquals("应该没关系吧", choice.pick(listOf("zh-Hans")).value)
        assertEquals(listOf("e1"), w.segments[1].requiresEndings)
        assertEquals("※ユカリEND後", w.segments[1].condition?.original?.value)
        assertEquals(WalkthroughNode(WalkthroughNode.COLLECT, null), w.segments[2].to)
        assertEquals("BAD END", w.ending("e2")?.name?.original?.value)
        assertEquals("◆时机不定", w.legend.single().pick(listOf("zh-Hans")).value)
        assertEquals(7L, w.fetchedAt)
    }

    @Test
    fun saveOriginsCountOnlyChoicesAndActions() {
        val w = WalkthroughParser.parse(chart, 0L)!!
        // sv01 一开始就存，sv02 存在第二个选项之后（小标题不计步）
        assertEquals(WalkthroughSaveOrigin(segmentIndex = 0, stepNumber = 0), w.saveOrigins["sv01"])
        assertEquals(WalkthroughSaveOrigin(segmentIndex = 0, stepNumber = 2), w.saveOrigins["sv02"])
    }

    @Test
    fun saveOriginsCountChoiceAlternativesWithoutMainText() {
        val guide = JSONObject(chart.toString())
        val segment = guide.getJSONObject("chart").getJSONArray("segments").getJSONObject(0)
        segment.put("steps", JSONArray("""[
            {"step_type":"choice","text":null,"alternatives":[{"text":"学校に行く"}]},
            {"step_type":"choice","text":" "},
            {"step_type":"save","save_key":"sv01"}
        ]"""))

        val walkthrough = WalkthroughParser.parse(guide, 0L)!!
        val steps = walkthrough.segments.first().steps
        assertEquals(2, steps.size)
        assertTrue(steps.first().isNumbered)
        assertNull(steps.first().text)
        assertEquals("学校に行く", steps.first().alternatives.single().original.value)
        assertEquals(WalkthroughSaveOrigin(segmentIndex = 0, stepNumber = 1), walkthrough.saveOrigins["sv01"])
    }

    @Test
    fun routesGroupBySectionInSourceOrder() {
        val groups = WalkthroughParser.parse(chart, 0L)!!.routeGroups()
        assertEquals(2, groups.size)
        assertEquals("s1", groups[0].section?.key)
        assertEquals(listOf(0, 1), groups[0].segmentIndices)
        assertNull(groups[1].section)
        assertEquals(listOf(2), groups[1].segmentIndices)
    }

    @Test
    fun listItemWithoutChartIsNotAWalkthrough() {
        assertNull(WalkthroughParser.parse(JSONObject("""{"id": "1", "lang": "ja"}"""), 0L))
    }
}
