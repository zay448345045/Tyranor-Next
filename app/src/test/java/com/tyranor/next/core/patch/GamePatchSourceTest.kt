package com.tyranor.next.core.patch

import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_EMPTY
import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_INVALID
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_TOO_MANY_FILES
import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_NAME_ENCODING
import com.tyranor.next.core.patch.GamePatchErrorCode.UNSAFE_PATH
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class GamePatchSourceTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val profile = GamePatchProfiles.ALICE_SOFT

    @Test
    fun stripsTheWrapperFolderAndIgnoresUnrelatedEntries() {
        val source = GamePatchSourceReader.read(
            zip(
                "说明.txt" to "readme",
                "截图/1.png" to "shot",
                "补丁/CHS.afa" to "patched",
                "补丁/Data/CG.afa" to "cg",
                "__MACOSX/补丁/._CHS.afa" to "junk",
                "补丁/setup.exe" to "exe",
            ),
            profile,
        )

        try {
            assertEquals("patch.zip", source.name)
            assertEquals(listOf("CHS.afa", "Data/CG.afa"), source.entries.map { it.path })
            assertEquals(4, source.skipped)
            assertEquals("patched", source.entries[0].open().use { it.readBytes().toString(Charsets.UTF_8) })
            assertEquals(7L, source.entries[0].size)
        } finally {
            source.close()
        }
    }

    @Test
    fun keepsAPathThatAlreadyMirrorsTheGameFolder() {
        val source = GamePatchSourceReader.read(zip("CHS.afa" to "a", "Data/CG.afa" to "b"), profile)
        try {
            assertEquals(listOf("CHS.afa", "Data/CG.afa"), source.entries.map { it.path })
        } finally {
            source.close()
        }
    }

    @Test
    fun decodesGbkEntryNames() {
        val source = GamePatchSourceReader.read(zip("汉化补丁/数据.ain" to "ain", charset = Charset.forName("GBK")), profile)
        try {
            assertEquals(listOf("数据.ain"), source.entries.map { it.path })
        } finally {
            source.close()
        }
    }

    @Test
    fun decodesWesternEntryNames() {
        val source = GamePatchSourceReader.read(
            zip("Défi/Don’t Read.ain" to "ain", charset = Charset.forName("windows-1252")),
            profile,
        )
        try {
            assertEquals(listOf("Don’t Read.ain"), source.entries.map { it.path })
        } finally {
            source.close()
        }
    }

    /**
     * 包内已声明 UTF-8 的条目名，其码点可能全部落在 0x80..0xFF（Ä、Æ、é 等）。
     * 这些名字不能被 ISO-8859-1 拆回字节重猜，否则会装到与包内声明不同的落点上。
     */
    @Test
    fun keepsUtf8DeclaredNamesWhoseCodePointsAreAllInLatin1Range() {
        val source = GamePatchSourceReader.read(
            zip("folder/" to "", "folder/\u00C4a.afa" to "a", "folder/\u00C6.ain" to "b", "folder/Caf\u00E9.ald" to "c"),
            profile,
        )
        try {
            assertEquals(listOf("Caf\u00E9.ald", "\u00C4a.afa", "\u00C6.ain"), source.entries.map { it.path }.sorted())
        } finally {
            source.close()
        }
    }

    @Test
    fun alignsUtf8FlagsAcrossDirectoryEntriesAndMixedFlags() {
        val file = mixedFlagZip(
            listOf(
                MixedZipEntry("wrapper/", "", utf8 = false),
                MixedZipEntry("wrapper/\u00C4a.afa", "one", utf8 = true),
                MixedZipEntry("wrapper/legacy.afa", "two", utf8 = false),
            ),
        )
        val source = GamePatchSourceReader.read(file, profile)
        try {
            assertEquals(listOf("\u00C4a.afa", "legacy.afa"), source.entries.map { it.path })
        } finally {
            source.close()
        }
    }

    @Test
    fun reportsAnArchiveWithNoEntriesAsEmpty() {
        // 合法空包：ZipFile 能正常打开、零条目，应报 ARCHIVE_EMPTY 而不是「压缩包损坏」
        assertCode(ARCHIVE_EMPTY) { GamePatchSourceReader.read(zip(), profile) }
    }

    @Test
    fun refusesAnArchiveWhoseEntryPathIsTooDeep() {
        // 超深路径要整包拒绝，不能只跳过那一条、把剩下的装进去
        val deep = (1..33).joinToString("/") { "d$it" } + "/config.tbl"
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip(deep to "x", "CHS.afa" to "a"), profile) }
    }

    @Test
    fun refusesAnArchiveWhoseSegmentIsTooLongEvenForAnUnanchoredAsset() {
        // 超长段会让路径解析失败；非锚点资源若按「无关文件」跳过，补丁会缺文件却报安装成功
        val overlong = "Data/" + "a".repeat(256) + ".tbl"
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip(overlong to "x", "CHS.afa" to "a"), profile) }
    }

    @Test
    fun refusesEntriesThatEscapeTheArchiveWhateverTheyAre() {
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip("../evil.afa" to "x"), profile) }
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip("../notes.txt" to "x", "CHS.afa" to "a"), profile) }
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip("C:/x.afa" to "x"), profile) }
    }

    @Test
    fun ignoresInvalidPathsOnUnrelatedEntriesButNotOnGameAssets() {
        // 名字解不出或路径不合法的条目一律中止整包，不再因为「不是锚点」就静默跳过：
        // 跳过 `.tbl` 这类资源会装出缺文件的补丁。`a/./b.txt` 就属于路径不合法。
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip("a/./b.txt" to "x", "CHS.afa" to "a"), profile) }
        assertCode(UNSAFE_PATH) { GamePatchSourceReader.read(zip("a//CG.afa" to "x"), profile) }
        // 对照：名字与路径都合法的无关条目仍然照旧跳过，不影响可安装的资源
        val ignored = GamePatchSourceReader.read(zip("readme.exe" to "x", "CHS.afa" to "a"), profile)
        try {
            assertEquals(listOf("CHS.afa"), ignored.entries.map { it.path })
            assertEquals(1, ignored.skipped)
        } finally {
            ignored.close()
        }
    }

    @Test
    fun refusesGameAssetsWhoseNamesNoEncodingCanRead() {
        // 0x81 0x7F 在 UTF-8 / Shift-JIS / GBK / Windows-1252 下都不是合法字符
        val file = File(temporary.newFolder(), "bad.zip")
        ZipOutputStream(file.outputStream(), Charsets.ISO_8859_1).use { out ->
            out.putNextEntry(ZipEntry("\u0081\u007F.afa"))
            out.write(byteArrayOf(1))
            out.closeEntry()
        }

        assertCode(ARCHIVE_NAME_ENCODING) { GamePatchSourceReader.read(file, profile) }
    }

    @Test
    fun rejectsFilesThatAreNotZipArchives() {
        val file = File(temporary.newFolder(), "patch.7z").apply { writeText("7z") }

        assertCode(ARCHIVE_INVALID) { GamePatchSourceReader.read(file, profile) }
    }

    @Test
    fun rejectsPackagesWithoutInstallableFiles() {
        assertCode(ARCHIVE_EMPTY) { GamePatchSourceReader.read(zip("Setup.exe" to "x"), profile) }
        assertCode(ARCHIVE_EMPTY) { GamePatchSourceReader.read(zip("savedata/slot.asd" to "x", ".DS_Store" to "y"), profile) }
    }

    @Test
    fun theDisplayNameIsWhatTheUserPickedNotTheStagingFolderName() {
        // 目录来源经 SAF 暂存后统一叫 input_dir，记录与界面要显示用户选的那个名字
        val dir = File(temporary.newFolder(), "input_dir").apply { mkdirs() }
        File(dir, "CHS.TBL").writeText("tbl")

        val source = GamePatchSourceReader.read(dir, profile, displayName = "汉化补丁")
        try {
            assertEquals("汉化补丁", source.name)
        } finally {
            source.close()
        }
        // 没有给显示名时退回目录名
        val fallback = GamePatchSourceReader.read(dir, profile)
        try {
            assertEquals("input_dir", fallback.name)
        } finally {
            fallback.close()
        }
    }

    @Test
    fun readsAFolderTheSameWayAsAnArchive() {
        val dir = File(temporary.newFolder(), "补丁")
        File(dir, "Data").mkdirs()
        File(dir, "Data/CG.afa").writeText("cg")
        File(dir, "说明.txt").writeText("r")
        File(dir, ".DS_Store").writeText("d")

        val source = GamePatchSourceReader.read(dir, profile)
        assertEquals("补丁", source.name)
        // 目录遍历的次序取决于文件系统，比较前先排序
        assertEquals(listOf("Data/CG.afa", "说明.txt"), source.entries.map { it.path }.sorted())
        assertEquals(1, source.skipped)
        assertEquals("cg", source.entries.first { it.path == "Data/CG.afa" }.open().use { it.readBytes().toString(Charsets.UTF_8) })
        source.close()
    }

    private fun zip(vararg entries: Pair<String, String>, charset: Charset = Charsets.UTF_8): File {
        val file = File(temporary.newFolder(), "patch.zip")
        ZipOutputStream(file.outputStream().buffered(), charset).use { out ->
            for ((name, text) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(text.toByteArray(Charsets.UTF_8))
                out.closeEntry()
            }
        }
        return file
    }

    /** [forgedCrc] 用于构造「声明大小一致、CRC 不符」的损坏条目；为 null 时按真实内容计算。 */
    private data class MixedZipEntry(
        val name: String,
        val text: String,
        val utf8: Boolean,
        val forgedCrc: Int? = null,
    )

    private fun mixedFlagZip(entries: List<MixedZipEntry>): File {
        val file = File(temporary.newFolder(), "mixed-flags.zip")
        val local = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        entries.forEach { entry ->
            val name = entry.name.toByteArray(if (entry.utf8) Charsets.UTF_8 else Charsets.ISO_8859_1)
            val data = entry.text.toByteArray(Charsets.UTF_8)
            val crc = entry.forgedCrc ?: java.util.zip.CRC32().apply { update(data) }.value.toInt()
            val flags = if (entry.utf8) 0x800 else 0
            offsets += local.size()
            DataOutputStream(local).apply {
                writeIntLE(0x04034b50); writeShortLE(20); writeShortLE(flags); writeShortLE(0)
                writeShortLE(0); writeShortLE(0); writeIntLE(crc); writeIntLE(data.size); writeIntLE(data.size)
                writeShortLE(name.size); writeShortLE(0); write(name); write(data)
            }
        }
        entries.forEachIndexed { index, entry ->
            val name = entry.name.toByteArray(if (entry.utf8) Charsets.UTF_8 else Charsets.ISO_8859_1)
            val data = entry.text.toByteArray(Charsets.UTF_8)
            val crc = entry.forgedCrc ?: java.util.zip.CRC32().apply { update(data) }.value.toInt()
            val flags = if (entry.utf8) 0x800 else 0
            DataOutputStream(central).apply {
                writeIntLE(0x02014b50); writeShortLE(20); writeShortLE(20)
                writeShortLE(flags); writeShortLE(0); writeShortLE(0); writeShortLE(0)
                writeIntLE(crc); writeIntLE(data.size); writeIntLE(data.size)
                writeShortLE(name.size); writeShortLE(0); writeShortLE(0)
                writeShortLE(0); writeShortLE(0); writeIntLE(0); writeIntLE(offsets[index]); write(name)
            }
        }
        val cenOffset = local.size()
        val bytes = ByteArrayOutputStream().apply {
            write(local.toByteArray()); write(central.toByteArray())
            DataOutputStream(this).apply {
                writeIntLE(0x06054b50); writeShortLE(0); writeShortLE(0)
                writeShortLE(entries.size); writeShortLE(entries.size)
                writeIntLE(central.size()); writeIntLE(cenOffset); writeShortLE(0)
            }
        }.toByteArray()
        file.writeBytes(bytes)
        return file
    }

    private fun DataOutputStream.writeShortLE(value: Int) {
        writeByte(value and 0xFF); writeByte((value ushr 8) and 0xFF)
    }

    private fun DataOutputStream.writeIntLE(value: Int) {
        writeShortLE(value and 0xFFFF); writeShortLE(value ushr 16)
    }

    @Test
    fun anArchiveWithTooManyEntriesIsRejectedWhileEnumerating() {
        // 条目数在枚举过程中就卡住：先 toList() 再判会让恶意包在判之前把内存吃掉
        val zip = File(temporary.root, "many.zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            repeat(20_001) { index ->
                out.putNextEntry(ZipEntry("f$index.txt"))
                out.write(0)
                out.closeEntry()
            }
        }

        // 超限必须保留自己的错误码：GamePatchException 也是 IOException，
        // 若被通用的 ZIP 损坏捕获吞掉，用户会看到「补丁包已损坏」而不是「文件过多」。
        assertCode(PATCH_TOO_MANY_FILES) { GamePatchSourceReader.read(zip, GamePatchProfiles.ALICE_SOFT) }
    }

    private fun assertCode(code: GamePatchErrorCode, block: () -> Unit) {
        assertEquals(code, assertThrows(GamePatchException::class.java, block).code)
    }
}
