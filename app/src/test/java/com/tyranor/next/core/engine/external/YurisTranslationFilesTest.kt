package com.tyranor.next.core.engine.external

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * YurisTranslationFiles 的纯 JVM 回归（导入链路依赖 Context，不在 JVM 覆盖范围）：
 * 导出默认名清洗非法字符，并按码点截断——不把代理对劈成孤立代理。
 */
class YurisTranslationFilesTest {

    @Test
    fun blankTitleFallsBackToYuris() {
        assertEquals("yuris-translate.json", YurisTranslationFiles.exportDefaultName(""))
        assertEquals("yuris-translate.json", YurisTranslationFiles.exportDefaultName("   "))
    }

    @Test
    fun illegalFilenameCharactersAreReplaced() {
        assertEquals(
            "a_b_c_d_e_f_g_h_i-translate.json",
            YurisTranslationFiles.exportDefaultName("""a\b:c*d?e"f<g|h|i"""),
        )
    }

    @Test
    fun surrogatePairAtTruncationBoundaryIsKeptIntact() {
        // 79 个 BMP 字符 + 1 个扩展汉字（代理对）：恰好在 80 码点截断位上，
        // 结果必须保留完整代理对（高代理在 79 位、低代理在 80 位），
        // 而不是旧实现 take(80) 劈出的孤立高代理。
        val title = "a".repeat(79) + "𠮷"
        val name = YurisTranslationFiles.exportDefaultName(title)
        assertEquals(title + "-translate.json", name)
        assertTrue(Character.isHighSurrogate(name[79]))
        assertTrue(Character.isLowSurrogate(name[80]))
    }

    @Test
    fun overlongTitleIsCutAtCodePointBoundary() {
        // 82 个码点（80 个 BMP + 代理对 + 1）：截到 80 码点后代理对整体不出现，
        // 也不残留半个代理（旧实现 take(80) 会留下孤立高代理，SAF 拒建这样的文件名）。
        val title = "a".repeat(80) + "𠮷" + "b"
        assertEquals("a".repeat(80) + "-translate.json", YurisTranslationFiles.exportDefaultName(title))
    }

    @Test
    fun emojiTitleKeepsNameWithinFilenameByteBudget() {
        // 61 个四字节 emoji = 244 字节，超出 255 - 后缀 15 = 240 的字节预算；
        // 按字节逐码点回退到 60 个（240 字节），整名恰 255 字节且不劈代理对。
        // （按码点限长数不到这个坑：61 个码点远小于 80。）
        val name = YurisTranslationFiles.exportDefaultName("🦊".repeat(61))
        assertEquals("🦊".repeat(60) + "-translate.json", name)
        assertTrue(
            "文件名不得超过 ext4 的 255 字节上限",
            name.toByteArray(Charsets.UTF_8).size <= 255,
        )
        val lastBaseChar = name[name.length - "-translate.json".length - 1]
        assertFalse("截断不得劈开代理对", Character.isHighSurrogate(lastBaseChar))
    }
}
