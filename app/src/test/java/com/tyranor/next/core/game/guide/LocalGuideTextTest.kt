package com.tyranor.next.core.game.guide

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class LocalGuideTextTest {

    @Test
    fun utf8WithAndWithoutBomDecodes() {
        val text = "共通ルート\n選択肢A"
        assertEquals(text, LocalGuideText.decode(text.toByteArray(Charsets.UTF_8))?.text)
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray(Charsets.UTF_8)
        val decoded = LocalGuideText.decode(bom)!!
        assertEquals(text, decoded.text)
        assertEquals("UTF-8", decoded.charset)
    }

    @Test
    fun utf16WithBomAndWithoutBomDecodes() {
        val text = "Route A\nChoice 1"
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        assertEquals(text, LocalGuideText.decode(le)?.text)
        // 没有 BOM、英数字为主的 UTF-16LE：靠「隔一个字节一个 0」认出来
        assertEquals(text, LocalGuideText.decode(text.toByteArray(Charsets.UTF_16LE))?.text)
    }

    @Test
    fun legacyJapaneseIsReadAsShiftJis() {
        val text = "攻略チャート\n選択肢：はい、そうします\n→ 学校へ行く\nエンディング：トゥルーエンド"
        val decoded = LocalGuideText.decode(text.toByteArray(Charset.forName("windows-31j")))!!
        assertEquals("windows-31j", decoded.charset)
        assertEquals(text, decoded.text)
    }

    @Test
    fun windows31jWithOnlyAsciiAndHalfWidthKanaDecodes() {
        val text = "1. ｱ\n2. ｲ"
        val decoded = LocalGuideText.decode(text.toByteArray(Charset.forName("windows-31j")))
        assertEquals(LocalGuideText.Decoded(text, "windows-31j"), decoded)
    }

    @Test
    fun legacyChineseIsReadAsGb18030() {
        val text = "第一章 共通线\n选择：去学校的路上\n→ 和她一起回家\n结局：好结局，这是我们的选择"
        val decoded = LocalGuideText.decode(text.toByteArray(Charset.forName("GB18030")))!!
        assertEquals("GB18030", decoded.charset)
        assertEquals(text, decoded.text)
    }

    @Test
    fun binaryIsRejected() {
        val binary = ByteArray(256) { (it * 37).toByte() }.also { it[10] = 0; it[11] = 0 }
        assertNull(LocalGuideText.decode(binary))
        assertNull(LocalGuideText.decode(ByteArray(0)))
        assertNull(LocalGuideText.decode("   \n\n  ".toByteArray()))
    }

    @Test
    fun normalizeUnifiesLineBreaksAndCollapsesBlankRuns() {
        assertEquals("a\n\nb\nc", LocalGuideText.normalize("\uFEFFa  \r\n\r\n\r\n\r\nb\rc\n\n"))
        assertEquals("    x", LocalGuideText.normalize("\tx"))
    }

    @Test
    fun repeatedBracketHeadingsSplitChapters() {
        val text = """
            はじめに
            このテキストは攻略です。

            【共通ルート】
            → 学校へ行く
            ※ 好感度が上がる

            【ヒロインA】
            ① 話しかける
            ② 一緒に帰る
        """.trimIndent()
        val doc = LocalGuideText.layout(text)
        assertEquals(listOf(null, "共通ルート", "ヒロインA"), doc.sections.map { it.title })
        val common = doc.pages[doc.sections[1].firstPage].blocks
        assertEquals(LocalGuideBlock.Choice("→", "学校へ行く"), common[0])
        assertEquals(LocalGuideBlock.Note("好感度が上がる"), common[1])
        val heroine = doc.pages[doc.sections[2].firstPage].blocks
        assertEquals(listOf("①", "②"), heroine.map { (it as LocalGuideBlock.Choice).marker })
    }

    @Test
    fun shortColonLabelsBecomeSmallHeadingsButNeverSplitChapters() {
        val doc = LocalGuideText.layout("【A】\n第二天：\n1. 去图书馆\n进入条件:\nx\n【B】\n作者：测试用文本")
        assertEquals(listOf("A", "B"), doc.sections.map { it.title })
        val a = doc.pages[0].blocks
        assertEquals(LocalGuideBlock.Heading("第二天"), a[0])
        assertEquals(LocalGuideBlock.Heading("进入条件"), a[2])
        // 冒号不在行尾的是正文
        assertEquals(LocalGuideBlock.Paragraph("作者：测试用文本"), doc.pages[1].blocks.single())
    }

    @Test
    fun aSingleHeadingStaysInlineInsteadOfSplitting() {
        val doc = LocalGuideText.layout("前書き\n\n■ 注意事項\n本文")
        assertEquals(1, doc.sections.size)
        assertTrue(doc.pages.single().blocks.contains(LocalGuideBlock.Heading("注意事項")))
    }

    @Test
    fun underlinedHeadingsSplitAndTheirRuleIsNotDrawnTwice() {
        val text = "Common\n=====\nline one\n\nRoute A\n=====\nline two\n-----\nline three"
        val doc = LocalGuideText.layout(text)
        assertEquals(listOf("Common", "Route A"), doc.sections.map { it.title })
        val routeA = doc.pages[doc.sections[1].firstPage].blocks
        assertEquals(
            listOf(LocalGuideBlock.Paragraph("line two"), LocalGuideBlock.Rule, LocalGuideBlock.Paragraph("line three")),
            routeA,
        )
    }

    @Test
    fun longChaptersArePaginatedAtBlockBoundaries() {
        val paragraphs = (1..40).joinToString("\n\n") { "Paragraph $it " + "x".repeat(100) }
        val doc = LocalGuideText.layout("【One】\n$paragraphs\n\n【Two】\nshort", pageChars = 500)
        val one = doc.sections[0]
        assertTrue(one.pageCount > 5)
        assertEquals(one.pageCount, doc.pages.count { it.section == 0 })
        assertEquals(one.pageCount, doc.sections[1].firstPage)
        doc.pages.filter { it.section == 0 }.forEachIndexed { part, page ->
            assertEquals(part, page.part)
            assertTrue(page.blocks.sumOf { it.chars } <= 500 + 120)
        }
        // 没有一段被从中间切开
        val rebuilt = doc.pages.filter { it.section == 0 }.flatMap { it.blocks }.filterIsInstance<LocalGuideBlock.Paragraph>()
        assertEquals(40, rebuilt.size)
    }

    @Test
    fun aHugeParagraphIsSplitByLines() {
        val lines = (1..300).joinToString("\n") { "step $it" }
        val doc = LocalGuideText.layout(lines, pageChars = 400)
        assertTrue(doc.pages.size > 3)
        val joined = doc.pages.flatMap { it.blocks }.joinToString("\n") { (it as LocalGuideBlock.Paragraph).text }
        assertEquals(lines, joined)
    }

    @Test
    fun aSingleLongLineIsPaginatedWithoutBreakingSurrogatePairs() {
        val text = "x" + "🌕".repeat(40)
        val chunks = LocalGuideText.layout(text, pageChars = 20)
            .pages.flatMap { it.blocks }.filterIsInstance<LocalGuideBlock.Paragraph>().map { it.text }
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 20 && !Character.isHighSurrogate(it.last()) })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun emptyTextStillHasOnePage() {
        val doc = LocalGuideText.layout("")
        assertEquals(1, doc.pages.size)
        assertEquals(1, doc.sections.size)
    }

    @Test
    fun guideLikeFilesAreListedFirstThenShallowOnes() {
        val sorted = sortCandidates(
            listOf(
                LocalGuideCandidate("readme.txt", 10, "/a"),
                LocalGuideCandidate("doc/manual.txt", 10, "/b"),
                LocalGuideCandidate("extra/攻略.txt", 10, "/c"),
                LocalGuideCandidate("Walkthrough.TXT", 10, "/d"),
            ),
        )
        assertEquals(listOf("Walkthrough.TXT", "extra/攻略.txt", "readme.txt", "doc/manual.txt"), sorted.map { it.relativePath })
    }

    @Test
    fun candidateLimits() {
        assertTrue(LocalGuideCandidate("a.txt", LocalGuideStore.MAX_BYTES + 1, "/a").tooLarge)
        assertTrue(LocalGuideCandidate("a.txt", 0, "/a").empty)
        val ok = LocalGuideCandidate("a.txt", LocalGuideStore.MAX_BYTES, "/a")
        assertTrue(!ok.tooLarge && !ok.empty)
        val unspecified = LocalGuideCandidate("a.txt", -1, "content://guide")
        assertTrue(!unspecified.tooLarge && !unspecified.empty)
    }

    @Test
    fun metaRoundTripsAndRejectsAnotherGame() {
        val info = LocalGuideCodec.Info("guide/攻略.txt", 1234, "GB18030", 99L, 7, bodyExtension = "alt.txt")
        val json = JSONObject(LocalGuideCodec.encode(info, "content://game/a").toString())
        assertEquals(info, LocalGuideCodec.decode(json, "content://game/a"))
        assertNull(LocalGuideCodec.decode(json, "content://game/b"))
        assertNotNull(LocalGuideCodec.decode(JSONObject("""{"uri":"u","file":"x.txt","page":-3}"""), "u"))
        val legacy = LocalGuideCodec.decode(JSONObject("""{"uri":"u","file":"x.txt","page":-3}"""), "u")!!
        assertEquals(0, legacy.page)
        assertEquals("txt", legacy.bodyExtension)
    }
}
