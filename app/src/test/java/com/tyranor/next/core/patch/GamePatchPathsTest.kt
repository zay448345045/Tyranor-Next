package com.tyranor.next.core.patch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class GamePatchPathsTest {
    private val profile = GamePatchProfiles.ALICE_SOFT

    @Test
    fun segmentsAcceptPlainRelativePathsAndTreatBackslashAsSeparator() {
        assertEquals(listOf("Data", "CG.afa"), GamePatchPaths.segments("Data/CG.afa"))
        assertEquals(listOf("Data", "CG.afa"), GamePatchPaths.segments("Data\\CG.afa"))
    }

    @Test
    fun segmentsRejectTraversalAbsoluteAndIllegalNames() {
        val rejected = listOf(
            "../x.afa", "a/../x.afa", "/x.afa", "C:/x.afa", "a//b", "a/", "a/.",
            "a/trailing.", "a/trailing ", "a/x\u0000y", "a/x:y", "a/x*y", "a/x?y",
        )
        rejected.forEach { assertNull(it, GamePatchPaths.segments(it)) }
    }

    @Test
    fun escapesRootFlagsOnlyTheWaysOutOfTheArchive() {
        listOf("../x", "a/../b", "/x", "C:/x", "a\\..\\b").forEach {
            assertTrue(it, GamePatchPaths.escapesRoot(it))
        }
        listOf("a/b", "a..b/c", "a/b..", ".hidden/x").forEach {
            assertFalse(it, GamePatchPaths.escapesRoot(it))
        }
    }

    @Test
    fun hiddenEntriesAndPackagingLeftoversAreNeverInstalled() {
        val skipped = listOf(
            listOf(".xsys4rc"),
            listOf(".DS_Store"),
            listOf(".git", "x.afa"),
            listOf("__MACOSX", "patch", "x.afa"),
            listOf("savedata", "slot.asd"),
            listOf("Savedata"),
            listOf("patch", "directx", "x.afa"),
            listOf("Setup.exe"),
            listOf("lib", "helper.dll"),
            listOf("Data", "CG.afa.vanilla.bak"),
            listOf("CG.afa.vanilla.bak.tmp"),
            listOf("请读我.png"),
            listOf("staff.png"),
            listOf("AliceHubUncensoredCG.afa"),
        )
        skipped.forEach { assertTrue(it.joinToString("/"), GamePatchPaths.isSkipped(it, profile)) }
    }

    @Test
    fun gameDataSurvivesTheSkipRules() {
        val kept = listOf(
            listOf("Data", "CHS.TBL"),
            listOf("Rance10.ain"),
            listOf("请读我.txt"),
            listOf("savedata.dat"),
        )
        kept.forEach { assertFalse(it.joinToString("/"), GamePatchPaths.isSkipped(it, profile)) }
    }

    @Test
    fun wrapperDirectoryIsTheOnlyTopFolderHoldingGameAssets() {
        val files = listOf(
            listOf("readme.txt"),
            listOf("截图", "1.png"),
            listOf("patch", "CHS.afa"),
            listOf("patch", "Data", "CG.afa"),
        )
        assertEquals(listOf("patch"), GamePatchPaths.wrapperDirectory(files, profile))
    }

    @Test
    fun wrapperDirectoryKeepsTheGamesOwnFolders() {
        // System35 的资源也可能放在 GAMEDATA/ 下：那是游戏自己的目录，不是压缩包外套的那层
        assertEquals(emptyList<String>(), wrapper(listOf("GAMEDATA", "SA.ALD")))
        // 大戦国的 CG 目录（AliceHub 对它另有专门处理），同样不能当外套剥掉
        assertEquals(emptyList<String>(), wrapper(listOf("NSPic", "cg001.bmp")))
        assertEquals(emptyList<String>(), wrapper(listOf("NSPicDSR", "cg001.bmp")))
        // AliceHub 在这里会把 Data 一起剥掉，文件被装到游戏根目录
        assertEquals(listOf("patch"), wrapper(listOf("patch", "Data", "CG.afa"), listOf("patch", "readme.txt")))
        assertEquals(emptyList<String>(), wrapper(listOf("Data", "CG.afa")))
    }

    @Test
    fun nothingIsStrippedWhenAssetsSitAtTheTopOrInSeveralFolders() {
        // 顶层就有资源文件：不剥
        assertEquals(emptyList<String>(), wrapper(listOf("CHS.afa"), listOf("sub", "x.ain")))
        // 资源分散在多个顶层目录：不剥
        assertEquals(emptyList<String>(), wrapper(listOf("a", "x.ain"), listOf("b", "y.ain")))
    }

    @Test
    fun aPackageWithoutGameAssetsStillLosesItsSingleWrapperFolder() {
        // 只改 .tbl 这类数据的补丁没有 anchor，靠「全部文件只落在一个顶层目录」判断外层
        assertEquals(listOf("补丁"), wrapper(listOf("补丁", "Data", "x.tbl"), listOf("补丁", "readme.txt")))
        // 全部文件就在顶层：没什么可剥的
        assertEquals(emptyList<String>(), wrapper(listOf("x.tbl"), listOf("y.tbl")))
    }

    @Test
    fun matchExistingIgnoresCaseAndRefusesAmbiguity() {
        assertEquals(GamePatchPaths.Existing.Found("Data"), GamePatchPaths.matchExisting(listOf("Data", "Save"), "data"))
        assertEquals(GamePatchPaths.Existing.Missing, GamePatchPaths.matchExisting(listOf("Data"), "cg.afa"))
        assertEquals(GamePatchPaths.Existing.Missing, GamePatchPaths.matchExisting(null, "cg.afa"))
        assertEquals(GamePatchPaths.Existing.Ambiguous, GamePatchPaths.matchExisting(listOf("Data", "DATA"), "data"))
    }

    @Test
    fun decodeNameKeepsUtf8Names() {
        assertEquals("汉化/CG.afa", decode("汉化/CG.afa".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun decodeNamePrefersGbkForSimplifiedChineseBytes() {
        // 这些字节按 Shift-JIS 解是一串半角片假名，按 GBK 才是汉字
        assertEquals("汉化补丁.ain", decode("汉化补丁.ain".toByteArray(Charset.forName("GBK"))))
    }

    @Test
    fun decodeNameKeepsShiftJisForJapaneseBytes() {
        assertEquals("データ.ain", decode("データ.ain".toByteArray(Charset.forName("windows-31j"))))
    }

    @Test
    fun decodeNameReadsWesternNamesAsWindows1252() {
        assertEquals("Défi.afa", decode("Défi.afa".toByteArray(Charset.forName("windows-1252"))))
        // 日中编码都解不出的字节
        assertEquals("Café.afa", decode("Café.afa".toByteArray(Charset.forName("windows-1252"))))
    }

    @Test
    fun decodeNameReadsCurlyQuotesInWesternNames() {
        assertEquals("Don’t Read.afa", decode("Don’t Read.afa".toByteArray(Charset.forName("windows-1252"))))
    }

    @Test
    fun decodeNameGivesUpWhenNoEncodingFits() {
        assertNull(decode(byteArrayOf(0x81.toByte(), 0x7F)))
    }

    private fun wrapper(vararg files: List<String>) = GamePatchPaths.wrapperDirectory(files.toList(), profile)

    /** 与读取器一致：原始字节经 ISO-8859-1 取回，四种编码各解一遍。 */
    private fun decode(bytes: ByteArray): String? = GamePatchPaths.decodeName(
        raw = String(bytes, Charsets.ISO_8859_1),
        utf8 = String(bytes, Charsets.UTF_8),
        sjis = String(bytes, Charset.forName("windows-31j")),
        gbk = String(bytes, Charset.forName("GBK")),
        cp1252 = String(bytes, Charset.forName("windows-1252")),
    )
}
