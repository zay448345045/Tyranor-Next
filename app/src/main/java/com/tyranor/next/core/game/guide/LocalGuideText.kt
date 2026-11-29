package com.tyranor.next.core.game.guide

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * 玩家从游戏目录导入的 txt 攻略：解码（编码识别）与排版解析，都是纯函数，JVM 可测。
 *
 * - 编码：有 BOM 按 BOM；没有时先试严格 UTF-8，再在 GB18030 / Shift_JIS / Big5 里按「读出来像不像人写的字」打分挑一个
 *   （假名、常用汉字加分；半角片假名、生僻区、控制符扣分）。都不像文字（二进制、乱码）时拒收。
 * - 排版：按攻略 txt 的常见写法认出章节标题（【…】、■…、第 N 章、下划线式标题）、分隔线、选项 / 步骤行与注释，
     *   用标题切成章节，长章节再按字数分页，优先在块与换行之间切分。
 */
object LocalGuideText {
    /** 一页大约多少字：手机单页滚两三屏，翻页不至于太频繁，单页组合也不重。 */
    const val PAGE_CHARS = 1800

    /** 解码结果：正文（已统一换行、去掉 BOM 与行尾空白）与识别出的编码名。 */
    data class Decoded(val text: String, val charset: String)

    fun decode(bytes: ByteArray): Decoded? {
        if (bytes.isEmpty()) return null
        bomCharset(bytes)?.let { (charset, skip) ->
            val text = strict(charset, bytes, skip) ?: return null
            return accept(text, charset.name())
        }
        utf16Guess(bytes)?.let { charset ->
            strict(charset, bytes, 0)?.let { return accept(it, charset.name()) }
        }
        // 不是 UTF-16 却有 NUL：二进制文件
        if (bytes.any { it.toInt() == 0 }) return null
        strict(Charsets.UTF_8, bytes, 0)?.let { return accept(it, "UTF-8") }
        return LEGACY_CHARSETS.mapNotNull { name ->
            val charset = runCatching { Charset.forName(name) }.getOrNull() ?: return@mapNotNull null
            val text = strict(charset, bytes, 0) ?: return@mapNotNull null
            val decoded = accept(text, name) ?: return@mapNotNull null
            val score = readabilityScore(text)
            if (score > 0 || (name == "windows-31j" && hasHalfWidthKanaText(decoded.text))) decoded to score else null
        }.maxByOrNull { it.second }?.first
    }

    private fun hasHalfWidthKanaText(text: String): Boolean =
        text.count { !it.isWhitespace() } > 1 &&
            text.any { it in '\uFF61'..'\uFF9F' } &&
            text.all { it in ' '..'~' || it == '\n' || it in '\uFF61'..'\uFF9F' }

    /** 读出来的字像不像人写的：越高越像。只用于在几种旧编码之间挑一个。 */
    internal fun readabilityScore(text: String): Int {
        var score = 0
        for (ch in text) {
            val c = ch.code
            score += when {
                c in 0x3040..0x30FF -> 3 // 平假名 / 片假名
                ch in COMMON_HAN -> 2
                c in 0x4E00..0x9FFF -> 0
                c in 0x3000..0x303F || c in 0xFF01..0xFF5E -> 1 // 全角标点与字母
                c in 0xFF61..0xFF9F -> -2 // 半角片假名：Shift_JIS 误读中文时满屏都是
                c == 0xFFFD -> -6
                c in 0xE000..0xF8FF || c in 0x3400..0x4DBF || c in 0x20000..0x2FFFF -> -3 // 私用区 / 生僻扩展区
                c < 0x20 && ch != '\n' && ch != '\r' && ch != '\t' -> -6
                else -> 0
            }
        }
        return score
    }

    private fun accept(raw: String, charset: String): Decoded? {
        val text = normalize(raw)
        if (text.isBlank()) return null
        // 控制字符占比过高：不是文本
        val controls = text.count { it.code < 0x20 && it != '\n' && it != '\t' }
        if (controls * 100 > text.length) return null
        return Decoded(text, charset)
    }

    /** 统一换行、去掉 BOM、制表符换成空格、去行尾空白，三行以上的空行收成一行空行。 */
    internal fun normalize(raw: String): String {
        val unified = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').replace("\t", "    ")
        val out = StringBuilder(unified.length)
        var blankRun = 0
        for (line in unified.split('\n')) {
            val trimmed = line.trimEnd()
            if (trimmed.isEmpty()) {
                blankRun++
                if (blankRun > 1) continue
            } else {
                blankRun = 0
            }
            out.append(trimmed).append('\n')
        }
        return out.toString().trim('\n')
    }

    private fun bomCharset(bytes: ByteArray): Pair<Charset, Int>? = when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8 to 3
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE to 2
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE to 2
        else -> null
    }

    /** 没有 BOM 的 UTF-16：英数字多的文本，每两个字节里有一个是 0。 */
    private fun utf16Guess(bytes: ByteArray): Charset? {
        val sample = minOf(bytes.size, 4096) and 0x7FFFFFFE
        if (sample < 4) return null
        var evenZero = 0
        var oddZero = 0
        for (i in 0 until sample) {
            if (bytes[i].toInt() == 0) if (i % 2 == 0) evenZero++ else oddZero++
        }
        val half = sample / 2
        return when {
            oddZero * 10 > half * 3 && evenZero * 20 < half -> Charsets.UTF_16LE
            evenZero * 10 > half * 3 && oddZero * 20 < half -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun strict(charset: Charset, bytes: ByteArray, offset: Int): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }

    private val LEGACY_CHARSETS = listOf("GB18030", "windows-31j", "Big5")

    /** 简繁常用字（各取最常见的一批）：用来分辨「读对了的中文」与「按别的编码读出来的一串生僻字」。 */
    private val COMMON_HAN: Set<Char> = (
        "的一是了不在有人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经" +
            "十三之进着等部度家电力里如水化高自二理起小物现实加量都两体制机当使点从业本去把性好应开它合还因由其些然前外天政四日那社义事平形相" +
            "全表间样与关各重新线内数正心反你明看原又么利比或但质气第向道命此变条只没结解问意建月公无系军很情者最立代想已通并提直题党程展五果" +
            "料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则" +
            "任取据处府选择项结局线路存档读档攻略好感角色剧情回答" +
            "這個為來們過時說會對發動當從應開還與關問點後裡麼們實現經學進種業頭邊級圖統較組見計別幾區強決戰則據處選擇項結局線讀檔攻略" +
            "私彼女何事時間気持本当言思見分自前今後彼方手目話来行入出上下中大小少多選択肢攻略分岐終了好感度"
        ).toSet()

    /** 文件名像不像攻略（攻略 / 選択肢 / walkthrough / guide…）：列游戏目录里的 txt 时排在前面。 */
    fun guideLikeName(path: String): Boolean {
        val name = path.lowercase(Locale.ROOT)
        return GUIDE_NAME_HINTS.any { it in name }
    }

    private val GUIDE_NAME_HINTS = listOf("攻略", "選択肢", "选项", "選項", "流程", "フロー", "walkthrough", "guide", "flowchart", "route")

    // ----------------------------------------------------------------------------------------------
    // 排版
    // ----------------------------------------------------------------------------------------------

    /** 把正文解析成可分页阅读的文档。 */
    fun layout(text: String, pageChars: Int = PAGE_CHARS): LocalGuideDocument {
        val lines = text.split('\n')
        val kinds = classify(lines)
        val splitKind = chooseSplitKind(kinds)
        val sections = ArrayList<Pair<String?, MutableList<LocalGuideBlock>>>()
        var current: Pair<String?, MutableList<LocalGuideBlock>> = null to ArrayList()
        val paragraph = StringBuilder()
        fun flushParagraph() {
            if (paragraph.isNotEmpty()) {
                current.second += LocalGuideBlock.Paragraph(paragraph.toString())
                paragraph.setLength(0)
            }
        }
        for ((index, line) in lines.withIndex()) {
            val kind = kinds[index]
            if (kind !is LineKind.Text) flushParagraph()
            when (kind) {
                LineKind.Blank -> Unit
                LineKind.Underline -> Unit
                LineKind.Rule -> {
                    val blocks = current.second
                    if (blocks.isNotEmpty() && blocks.last() != LocalGuideBlock.Rule) blocks += LocalGuideBlock.Rule
                }
                is LineKind.Heading -> if (splitKind != null && kind.style == splitKind) {
                    if (current.first != null || current.second.isNotEmpty()) sections += current
                    current = kind.title to ArrayList()
                } else {
                    current.second += LocalGuideBlock.Heading(kind.title)
                }
                is LineKind.Choice -> current.second += LocalGuideBlock.Choice(kind.marker, kind.text)
                is LineKind.Note -> current.second += LocalGuideBlock.Note(kind.text)
                LineKind.Text -> {
                    if (paragraph.isNotEmpty()) paragraph.append('\n')
                    paragraph.append(line)
                }
            }
        }
        flushParagraph()
        if (current.first != null || current.second.isNotEmpty()) sections += current

        val pages = ArrayList<LocalGuidePage>()
        val refs = ArrayList<LocalGuideSection>()
        sections.forEachIndexed { sectionIndex, (title, rawBlocks) ->
            val blocks = rawBlocks.dropWhile { it == LocalGuideBlock.Rule }.dropLastWhile { it == LocalGuideBlock.Rule }
            val chunks = paginate(blocks, pageChars)
            refs += LocalGuideSection(title, pages.size, chunks.size)
            chunks.forEachIndexed { part, chunk ->
                pages += LocalGuidePage(sectionIndex, title, part, chunks.size, chunk)
            }
        }
        if (pages.isEmpty()) pages += LocalGuidePage(0, null, 0, 1, emptyList())
        if (refs.isEmpty()) refs += LocalGuideSection(null, 0, 1)
        return LocalGuideDocument(pages, refs, text.count { !it.isWhitespace() })
    }

    /** 每一行是什么：空行、分隔线、标题（哪种写法）、选项 / 步骤、注释或普通文字。 */
    internal sealed interface LineKind {
        data object Blank : LineKind
        data object Rule : LineKind

        /** 下划线式标题下面的那条线（已算进标题，不再单画分隔线）。 */
        data object Underline : LineKind
        data class Heading(val title: String, val style: HeadingStyle) : LineKind
        data class Choice(val marker: String, val text: String) : LineKind
        data class Note(val text: String) : LineKind
        data object Text : LineKind
    }

    /** 标题的写法，按「更像大章节」的顺序排；同一份攻略里用得最多、最靠前的那种拿来切章节。 */
    internal enum class HeadingStyle { DoubleUnderline, Chapter, Bracket, SolidMark, HollowMark, SingleUnderline, Label }

    internal fun classify(lines: List<String>): List<LineKind> {
        val kinds = MutableList<LineKind>(lines.size) { LineKind.Text }
        for ((i, raw) in lines.withIndex()) {
            val line = raw.trim().trim('　')
            kinds[i] = when {
                line.isEmpty() -> LineKind.Blank
                isRule(line) -> LineKind.Rule
                else -> heading(line) ?: choice(line) ?: note(line) ?: LineKind.Text
            }
        }
        // 下划线式标题：一行不长的字，紧跟一条分隔线，上面是空行 / 分隔线 / 开头
        for (i in 0 until lines.size - 1) {
            if (kinds[i] != LineKind.Text || kinds[i + 1] != LineKind.Rule) continue
            val line = lines[i].trim().trim('　')
            if (line.length > HEADING_MAX_CHARS) continue
            val above = if (i == 0) LineKind.Blank else kinds[i - 1]
            if (above != LineKind.Blank && above != LineKind.Rule && above !is LineKind.Heading) continue
            val rule = lines[i + 1].trim()
            val style = if (rule.first() in DOUBLE_RULE_CHARS) HeadingStyle.DoubleUnderline else HeadingStyle.SingleUnderline
            kinds[i] = LineKind.Heading(line, style)
            kinds[i + 1] = LineKind.Underline
        }
        return kinds
    }

    /** 拿来切章节的那种标题：出现至少两次（一次的不切），按写法的优先顺序取第一种。 */
    internal fun chooseSplitKind(kinds: List<LineKind>): HeadingStyle? {
        val counts = kinds.filterIsInstance<LineKind.Heading>().groupingBy { it.style }.eachCount()
        return HeadingStyle.entries.firstOrNull { it != HeadingStyle.Label && (counts[it] ?: 0) in 2..MAX_SECTIONS }
    }

    private fun isRule(line: String): Boolean {
        if (line.length < 3) return false
        val distinct = line.toSet()
        return distinct.size <= 2 && distinct.all { it in RULE_CHARS || it == ' ' } && distinct.any { it != ' ' }
    }

    private fun heading(line: String): LineKind.Heading? {
        if (line.length > HEADING_MAX_CHARS + 2) return null
        BRACKETS.forEach { (open, close) ->
            if (line.length >= 3 && line.first() == open && line.last() == close) {
                val inner = line.substring(1, line.length - 1).trim().trim('　')
                if (inner.isNotEmpty() && open !in inner && close !in inner) return LineKind.Heading(inner, HeadingStyle.Bracket)
            }
        }
        val first = line.first()
        if (first in SOLID_MARKS || first in HOLLOW_MARKS) {
            val rest = line.drop(1).trimStart(' ', '　', first)
            if (rest.isNotEmpty() && rest.length <= HEADING_MAX_CHARS) {
                return LineKind.Heading(rest, if (first in SOLID_MARKS) HeadingStyle.SolidMark else HeadingStyle.HollowMark)
            }
        }
        if (line.length <= HEADING_MAX_CHARS && (CHAPTER_CJK.containsMatchIn(line) || CHAPTER_LATIN.containsMatchIn(line))) {
            return LineKind.Heading(line, HeadingStyle.Chapter)
        }
        // 「第二天：」「進入条件:」这种以冒号收尾的短行：一小段的小标题（不拿来切章节）
        if (line.length in 2..LABEL_MAX_CHARS && line.last() in LABEL_ENDS) {
            return LineKind.Heading(line.dropLast(1).trimEnd(), HeadingStyle.Label)
        }
        return null
    }

    private fun choice(line: String): LineKind.Choice? {
        CHOICE_PREFIXES.forEach { prefix ->
            if (line.startsWith(prefix) && line.length > prefix.length) {
                val text = line.substring(prefix.length).trimStart(' ', '　')
                if (text.isNotEmpty()) return LineKind.Choice(prefix, text)
            }
        }
        NUMBERED.find(line)?.let { match ->
            val text = line.substring(match.range.last + 1).trimStart(' ', '　')
            if (text.isNotEmpty()) return LineKind.Choice(match.value.trim(), text)
        }
        return null
    }

    private fun note(line: String): LineKind.Note? {
        NOTE_PREFIXES.forEach { prefix ->
            if (line.startsWith(prefix) && line.length > prefix.length) {
                return LineKind.Note(line.substring(prefix.length).trimStart(' ', '　', ':', '：'))
            }
        }
        return null
    }

    /** 按字数分页：优先保留块与换行，单行超过一页时也限制每页文本量。 */
    internal fun paginate(blocks: List<LocalGuideBlock>, pageChars: Int): List<List<LocalGuideBlock>> {
        val pieces = ArrayList<LocalGuideBlock>()
        for (block in blocks) {
            if (block.chars <= pageChars) {
                pieces += block
                continue
            }
            when (block) {
                is LocalGuideBlock.Paragraph -> pieces += splitLongText(block.text, pageChars).map { LocalGuideBlock.Paragraph(it) }
                is LocalGuideBlock.Choice -> {
                    val chunks = splitLongText(block.text, (pageChars - 8).coerceAtLeast(2))
                    pieces += block.copy(text = chunks.first())
                    pieces += chunks.drop(1).map { LocalGuideBlock.Paragraph(it) }
                }
                is LocalGuideBlock.Note -> {
                    val chunks = splitLongText(block.text, (pageChars - 8).coerceAtLeast(2))
                    pieces += block.copy(text = chunks.first())
                    pieces += chunks.drop(1).map { LocalGuideBlock.Paragraph(it) }
                }
                else -> pieces += block
            }
        }
        val pages = ArrayList<List<LocalGuideBlock>>()
        var page = ArrayList<LocalGuideBlock>()
        var chars = 0
        for (piece in pieces) {
            val size = piece.chars
            // 小标题不留在页尾：它属于下一页的内容
            val lastIsHeading = page.lastOrNull() is LocalGuideBlock.Heading
            if (page.isNotEmpty() && chars + size > pageChars && !(lastIsHeading && page.size == 1)) {
                val carry = if (lastIsHeading) page.removeAt(page.lastIndex) else null
                if (page.isNotEmpty()) pages += page
                page = ArrayList()
                chars = 0
                carry?.let {
                    page += it
                    chars += it.chars
                }
            }
            if (page.isEmpty() && piece == LocalGuideBlock.Rule) continue
            page += piece
            chars += size
        }
        if (page.isNotEmpty()) pages += page
        return pages.map { it.dropLastWhile { block -> block == LocalGuideBlock.Rule } }.filter { it.isNotEmpty() }
            .ifEmpty { listOf(emptyList()) }
    }

    private fun splitLongText(text: String, pageChars: Int): List<String> = buildList {
        val limit = pageChars.coerceAtLeast(2)
        var start = 0
        while (text.length - start > limit) {
            var end = start + limit
            var newline = end
            while (newline > start && text[newline] != '\n') newline--
            if (newline > start) {
                add(text.substring(start, newline))
                start = newline + 1
            } else {
                if (Character.isSurrogatePair(text[end - 1], text[end])) end--
                add(text.substring(start, end))
                start = end
            }
        }
        add(text.substring(start))
    }

    private const val HEADING_MAX_CHARS = 32
    private const val LABEL_MAX_CHARS = 16
    private const val LABEL_ENDS = ":："
    private const val MAX_SECTIONS = 400
    private const val RULE_CHARS = "=-－＝ー─━＊*~～・·_＿#＃+＋.。…━─═―‐"
    private const val DOUBLE_RULE_CHARS = "=＝═━#＃"
    private const val SOLID_MARKS = "■◆●▼▲★◎"
    private const val HOLLOW_MARKS = "□◇○▽△☆"
    private val BRACKETS = listOf(
        '【' to '】', '〔' to '〕', '《' to '》', '［' to '］', '[' to ']', '＜' to '＞', '<' to '>', '『' to '』', '〈' to '〉',
    )
    private val CHOICE_PREFIXES = listOf("→", "⇒", "⇨", "▶", "►", "▷", "・", "･", "-", "＊", "*", "＞", ">")
    private val NOTE_PREFIXES = listOf("※", "注：", "注:", "注意：", "注意:", "Note:", "NOTE:")
    private val NUMBERED = Regex("""^(?:\(?[0-9０-９]{1,3}[.．、)）]|[①-⑳]|\([0-9０-９]{1,3}\))""")
    private val CHAPTER_CJK = Regex("""^第[0-9０-９一二三四五六七八九十百零〇]+[章話话节節部幕回日夜]""")
    private val CHAPTER_LATIN = Regex("""^(?i)(chapter|route|part|episode|day)\s*[0-9０-９]+\b""")
}

/** 解析好的攻略：按阅读顺序的页、章节目录（每章从第几页开始、几页）与字数。 */
data class LocalGuideDocument(
    val pages: List<LocalGuidePage>,
    val sections: List<LocalGuideSection>,
    val charCount: Int,
)

/** 一章：标题（开头没有标题的那一段为 null）、第一页的页码（0 起）与页数。 */
data class LocalGuideSection(val title: String?, val firstPage: Int, val pageCount: Int)

/** 一页：属于第几章、章名、本章第几页 / 共几页，以及这一页上的块。 */
data class LocalGuidePage(
    val section: Int,
    val title: String?,
    val part: Int,
    val parts: Int,
    val blocks: List<LocalGuideBlock>,
)

/** 排版块：段落（保留原文换行）、小标题、选项 / 步骤（带原来的记号）、注释与分隔线。 */
sealed interface LocalGuideBlock {
    val chars: Int

    data class Paragraph(val text: String) : LocalGuideBlock {
        override val chars: Int get() = text.length
    }

    data class Heading(val text: String) : LocalGuideBlock {
        override val chars: Int get() = text.length + 40
    }

    data class Choice(val marker: String, val text: String) : LocalGuideBlock {
        override val chars: Int get() = text.length + 8
    }

    data class Note(val text: String) : LocalGuideBlock {
        override val chars: Int get() = text.length + 8
    }

    data object Rule : LocalGuideBlock {
        override val chars: Int get() = 20
    }
}
