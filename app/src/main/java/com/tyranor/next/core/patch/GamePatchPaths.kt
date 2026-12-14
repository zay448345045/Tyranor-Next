package com.tyranor.next.core.patch

import java.io.File
import java.util.Locale

/**
 * 补丁包内相对路径的校验、压缩包文件名的编码判定与大小写不敏感解析（纯函数，不碰文件系统，供 JVM 单测）。
 * 路径与文件名规则沿用 AliceHub 的 hub_install_relative_path / decode_zip_name / resolve_relative
 * （保证两边写出的安装记录可以互相还原）；外层目录的识别见 [wrapperDirectory]。
 */
internal object GamePatchPaths {
    /** 与 AliceHub 相同的落盘约定：安装记录文件名与被覆盖原文件的备份后缀。 */
    const val LEDGER_FILE = ".hub-mod-v1.json"
    const val BACKUP_SUFFIX = ".vanilla.bak"

    /** 本应用私有的文件：写入前的同目录临时文件与卸载进度日志（AliceHub 不读取）。 */
    const val TEMP_PREFIX = ".tyranor-patch-"
    const val TEMP_SUFFIX = ".tyranor.tmp"
    const val JOURNAL_FILE = ".tyranor-patch-journal"

    /** 条目名按某种编码解不出时 Java 会填入的替换符，见 [decodeName]。 */
    const val REPLACEMENT = '\uFFFD'

    private const val MAX_SEGMENT_BYTES = 255
    private val ILLEGAL_CHARS = ":*?\"<>|".toSet()

    /** 在目录现有条目里按大小写不敏感查找一段路径名的结果。 */
    sealed interface Existing {
        data class Found(val name: String) : Existing
        data object Missing : Existing
        data object Ambiguous : Existing
    }

    /** 文件扩展名（含点，小写）；没有扩展名返回空串。 */
    fun extension(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot < 0 || dot == name.length - 1) return ""
        return name.substring(dot).lowercase(Locale.ROOT)
    }

    /**
     * 把条目名拆成路径段（反斜杠视同分隔符）。空段、`.`、`..`、绝对路径、
     * 控制字符与 Windows 不允许的符号都返回 null。
     */
    fun segments(rawName: String): List<String>? {
        val name = rawName.replace('\\', '/')
        if (name.isEmpty() || name.startsWith('/') || name.endsWith('/')) return null
        val parts = name.split('/')
        // 段数上限：深度无上限时，预演里每个祖先前缀都会被物化成短字符串，深路径能把条目数放大成 OOM
        if (parts.size > MAX_PATH_DEPTH) return null
        if (parts.any { !isValidSegment(it) || it == "." || it == ".." }) return null
        return parts
    }

    /** 单条路径的最大段数；超过按非法路径拒绝（与空段、`..` 同一出口）。 */
    private const val MAX_PATH_DEPTH = 32

    /**
     * 条目名的段数是否超过 [MAX_PATH_DEPTH]。
     *
     * 与 `segments()` 返回 null 的其他原因分开：深度超限要整包拒绝，否则补丁包会「装一半」——
     * 超限的那条被悄悄跳过，用户以为装全了。
     */
    fun exceedsDepth(rawName: String): Boolean =
        rawName.replace('\\', '/').split('/').size > MAX_PATH_DEPTH

    /** 条目名想跳出补丁包自己的目录：绝对路径、盘符或 `..` 段。出现在任何条目上都整体拒绝，不当无关文件忽略。 */
    fun escapesRoot(rawName: String): Boolean {
        val name = rawName.replace('\\', '/')
        if (name.startsWith('/') || (name.length >= 2 && name[1] == ':')) return true
        return name.split('/').any { it == ".." }
    }

    /**
     * 单段名超出文件系统上限（255 字节）。与「无关文件」区分开：正常 `.tbl` 这类非锚点资源
     * 一旦因为名字过长被静默跳过，补丁就会缺资源却报安装成功，确认页也只显示一个跳过数。
     */
    fun hasOverlongSegment(rawName: String): Boolean =
        rawName.replace('\\', '/').split('/').any { it.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES }

    /**
     * 无需写入游戏目录的条目：点开头的文件、macOS 打包残留、安装器与存档、本功能自己的备份与临时文件、
     * 引擎声明排除的名字。
     *
     * **同一份清单有两种用法**，往里加名字前先想清楚属于哪一种：
     * - 来源侧：`assemble` 用它把无关条目**跳过**（补丁包里的说明文档、可执行文件等）；
     * - 落点侧：`plan` 与 `uninstall` 用它把命中项**拒绝**（解析后的真实落点若落在存档、
     *   安装器或点文件上，就是越界写入/删除，必须整包或整次操作失败）。
     *
     * 因此新增一项会把行为从「安静跳过」变成「硬失败」——这正是受保护路径的意图，
     * 但如果只是想忽略某个无关文件，应确认它不会被当作落点。
     */
    fun isSkipped(parts: List<String>, profile: GamePatchProfile): Boolean {
        for (part in parts) {
            if (part.startsWith(".") || part.lowercase(Locale.ROOT) in profile.skippedNames) return true
        }
        val name = parts.last().lowercase(Locale.ROOT)
        if (name in profile.skippedFiles || profile.skippedExtensions.any { name.endsWith(it) }) return true
        return extension(name) == ".png" && profile.skippedImagePrefixes.any { name.startsWith(it) }
    }

    fun isAnchor(parts: List<String>, profile: GamePatchProfile): Boolean =
        extension(parts.last()) in profile.anchorExtensions

    /**
     * 补丁包多套的那一层外层目录，安装时剥掉；返回空列表表示以顶层为根。
     * 资源文件只出现在唯一的一个顶层目录里时，它就是外层目录（压缩包顶层零散的说明文档、截图等随之忽略）；
     * 顶层就有资源文件、或资源分散在多个顶层目录时不剥。比 AliceHub 的「最浅资源目录」少剥一层——
     * `外层/Data/X.afa` 里的 Data 是游戏自己的目录；名字是游戏数据目录常见名的顶层目录同样不剥。
     */
    fun wrapperDirectory(files: List<List<String>>, profile: GamePatchProfile): List<String> {
        val anchors = files.filter { isAnchor(it, profile) }
        // 有资源文件时按它判断；没有时（例如只改 .tbl / .dat 的补丁）退到「全部文件只落在一个顶层目录」
        val basis = anchors.ifEmpty { files }
        if (basis.isEmpty()) return emptyList()
        // 有任意顶层文件就不剥。只看首项会让结果随 ZIP 条目顺序变化：
        // `bundle.afa/child.afa` 排在 `bundle.afa` 之前时会被误剥，根资源被丢、子资源装到别处。
        if (basis.any { it.size == 1 }) return emptyList()
        val topLevel = basis.map { it.first() }.distinct()
        if (topLevel.size != 1) return emptyList()
        val directory = topLevel.single()
        // 顶层就是游戏自己的数据目录时不剥：那是补丁直接对位的目录，剥掉会把文件装错位置
        return if (directory.lowercase(Locale.ROOT) in profile.dataDirectories) emptyList() else listOf(directory)
    }

    /** 在目录现有条目名 [existing] 里按大小写不敏感查找 [segment]；[existing] 为 null 表示目录不存在。 */
    fun matchExisting(existing: List<String>?, segment: String): Existing {
        if (existing == null) return Existing.Missing
        var found: String? = null
        var count = 0
        for (name in existing) {
            if (!name.equals(segment, ignoreCase = true)) continue
            count++
            if (count == 1) found = name
        }
        return when (count) {
            0 -> Existing.Missing
            1 -> Existing.Found(checkNotNull(found))
            else -> Existing.Ambiguous
        }
    }

    /**
     * 压缩包条目名的编码判定（与 AliceHub 的 decode_zip_name 同一套规则）。[raw] 是条目名的原始字节
     * （每字节一个字符，取值 0..255）；其余四个参数是同一串字节按各编码解出的名字，解不出的位置带 [REPLACEMENT]。
     * 优先 UTF-8；字节分布像西文的取 Windows-1252，否则在 Shift-JIS 与 GBK 之间择一
     * （字节落在 GB2312 汉字区且 Shift-JIS 结果里没有假名的取 GBK）；都不行再退 Windows-1252。全部解不出返回 null。
     */
    fun decodeName(raw: String, utf8: String, sjis: String, gbk: String, cp1252: String): String? {
        if (REPLACEMENT !in utf8) return utf8
        val hasSjis = REPLACEMENT !in sjis
        val hasGbk = REPLACEMENT !in gbk
        val hasCp1252 = REPLACEMENT !in cp1252
        val western = looksWestern(raw, if (hasSjis) sjis else null, if (hasGbk) gbk else null)
        return when {
            western && hasCp1252 -> cp1252
            hasSjis && !hasGbk -> sjis
            hasGbk && !hasSjis -> gbk
            // 两种旧编码都能严格解出时按证据分档，不做无条件优先级猜测：
            // - 解出同一个名字（纯 ASCII 等）：确定，直接用；
            // - Shift-JIS 解出假名、GBK 解出 GB2312 汉字：前者是 0xA1–0xDF 半角假名区的噪声，
            //   后者才是真实文本，取 GBK（汉化补丁的常态）；
            // - Shift-JIS 解出假名、但 GBK 没有汉字证据：日文名，取 Shift-JIS；
            // - Shift-JIS 不是假名（像真日文）、GBK 又有汉字：两边都像真实文本，无法判定，
            //   返回 null 交给调用方按 ARCHIVE_NAME_ENCODING 拒绝，而不是按优先级猜一个。
            hasSjis && hasGbk -> when {
                sjis == gbk -> sjis
                hasKana(sjis) && hasGb2312Pair(raw) -> gbk
                hasKana(sjis) -> sjis
                hasGb2312Pair(raw) -> null
                else -> sjis
            }
            hasCp1252 -> cp1252
            else -> null
        }
    }

    /**
     * 字节更像西文 Windows 编码而不是日中编码：重音字母、弯引号散落在英文单词里（Défi、Don’t）时，
     * Shift-JIS 与 GBK 往往也能「解出」一串汉字，靠字节的分布把它们区分开。
     * [sjis] / [gbk] 是这两个编码解出的结果，解不出传 null。
     */
    private fun looksWestern(raw: String, sjis: String?, gbk: String?): Boolean {
        var letters = 0
        var foreign = 0
        var adjacent = false
        var allTypographic = true
        var allInWord = true
        for ((index, ch) in raw.withIndex()) {
            val byte = ch.code
            if (byte < 0x80) {
                if (byte.isAsciiLetter()) letters++
                continue
            }
            foreign++
            if ((raw.getOrNull(index - 1)?.code ?: -1) >= 0x80 || (raw.getOrNull(index + 1)?.code ?: -1) >= 0x80) {
                adjacent = true
            }
            if (!byte.isCp1252LetterOrPunct()) allTypographic = false
            if (!sitsInWesternWord(raw, index)) allInWord = false
        }
        if (foreign == 0) return false
        if (sjis == null && gbk == null) return allTypographic || (letters >= 2 && !adjacent)
        return !adjacent && allTypographic && allInWord && letters >= 2 && (sjis == null || !hasKana(sjis))
    }

    /** [index] 处的非 ASCII 字节像是嵌在英文单词里：紧挨着英文字母，或落在文件名末尾的引号、破折号一类符号。 */
    private fun sitsInWesternWord(raw: String, index: Int): Boolean {
        val byte = raw[index].code
        val previous = raw.getOrNull(index - 1)?.code ?: -1
        val next = raw.getOrNull(index + 1)?.code ?: -1
        val nextIsLower = next in 'a'.code..'z'.code
        return when {
            byte in 0x80..0x9F ->
                // 夹在单词中间的只认英文缩写里的弯引号
                if (next >= 0x40) byte == 0x92 && isContraction(raw, index) else byte.isCp1252LetterOrPunct()
            byte in 0xE0..0xEF -> {
                val nextOk = next < 0 || nextIsLower || next == ' '.code || next == '.'.code || next == '-'.code ||
                    next == '_'.code || next == '/'.code || next == '\\'.code
                nextOk && stemLetters(raw, index) >= 2 &&
                    (previous.isAsciiLetter() ||
                        (nextIsLower && raw.getOrNull(index + 2)?.code?.isAsciiLetter() == true))
            }
            else ->
                byte.isCp1252LetterOrPunct() && stemLetters(raw, index) >= 2 &&
                    (previous.isAsciiLetter() ||
                        (nextIsLower &&
                            (previous < 0 || previous == ' '.code || previous == '/'.code ||
                                previous == '\\'.code || previous == '-'.code || previous == '_'.code)))
        }
    }

    /** [index] 所在那一级文件名（不含扩展名）里的英文字母数。 */
    private fun stemLetters(raw: String, index: Int): Int {
        var start = index
        while (start > 0 && raw[start - 1] != '/' && raw[start - 1] != '\\') start--
        var end = index
        while (end < raw.length && raw[end] != '/' && raw[end] != '\\') end++
        var stemEnd = end
        for (position in end downTo start + 1) {
            if (raw[position - 1] != '.') continue
            // 点不在开头才算扩展名
            if (position - 1 > start) stemEnd = position - 1
            break
        }
        return (start until stemEnd).count { raw[it].code.isAsciiLetter() }
    }

    /** [index] 处的弯引号是英文缩写（Don’t、I’m、we’re、we’ll、I’ll）的一部分。 */
    private fun isContraction(raw: String, index: Int): Boolean {
        if (!raw.getOrNull(index - 1).isAsciiLetter() || index + 1 >= raw.length) return false
        val first = raw[index + 1].lowercaseChar()
        val second = raw.getOrNull(index + 2)?.lowercaseChar()
        val third = raw.getOrNull(index + 3)?.lowercaseChar()
        val stopsAfterFirst = !second.isAsciiLetter()
        val secondIsE = second == 'e' && !third.isAsciiLetter()
        val secondIsL = second == 'l' && !third.isAsciiLetter()
        val twoLettersBefore = index >= 2 && raw[index - 2].code.isAsciiLetter()
        val standaloneI = raw[index - 1] == 'I' && (index == 1 || !raw[index - 2].code.isAsciiLetter())
        return when {
            standaloneI -> when (first) {
                'm', 'd' -> stopsAfterFirst
                'v' -> secondIsE
                'l' -> secondIsL
                else -> false
            }
            twoLettersBefore -> when (first) {
                's', 't', 'd', 'm' -> stopsAfterFirst
                'r', 'v' -> secondIsE
                'l' -> secondIsL
                else -> false
            }
            else -> false
        }
    }

    private fun hasGb2312Pair(raw: String): Boolean {
        var index = 0
        while (index + 1 < raw.length) {
            val lead = raw[index].code
            if (lead < 0x80) {
                index++
                continue
            }
            val trail = raw[index + 1].code
            if (lead in 0xB0..0xF7 && trail in 0xA1..0xFE) return true
            index += 2
        }
        return false
    }

    /**
     * Shift-JIS 解出的名字里是否有假名，含**半角假名**（U+FF61–U+FF9F）。
     *
     * 半角假名这一档必须算进来：Shift-JIS 的 0xA1–0xDF 全落在半角假名区，而 GBK 汉字的两个
     * 字节恰好也在这个范围里，所以「GBK 中文名」在 Shift-JIS 下几乎总能解成一串半角假名。
     * 漏掉它就会把这种噪声当成真实日文证据。
     */
    private fun hasKana(sjis: String): Boolean =
        sjis.any { it in '\u3041'..'\u309F' || it in '\u30A1'..'\u30FF' || it in '\uFF61'..'\uFF9F' }

    private fun isValidSegment(part: String): Boolean {
        if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ")) return false
        if (part.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES) return false
        return part.none { it.code < 0x20 || it.code == 0x7F || it in ILLEGAL_CHARS }
    }

    /** Windows-1252 里有明确含义的字节：弯引号、省略号等符号与带重音的字母。 */
    private fun Int.isCp1252LetterOrPunct(): Boolean =
        this == 0x85 || this in 0x91..0x94 || this == 0x96 || this == 0x97 || this == 0x99 ||
            this == 0xA9 || this == 0xAE || this == 0xB0 || (this >= 0xC0 && this != 0xD7 && this != 0xF7)

    private fun Int.isAsciiLetter(): Boolean = this in 'A'.code..'Z'.code || this in 'a'.code..'z'.code

    private fun Char?.isAsciiLetter(): Boolean = this != null && this.code.isAsciiLetter()
}
