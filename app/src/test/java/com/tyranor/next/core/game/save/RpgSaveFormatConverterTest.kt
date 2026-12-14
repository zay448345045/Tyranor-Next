package com.tyranor.next.core.game.save

import com.tyranor.next.core.engine.EngineType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RpgSaveFormatConverterTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // 引擎 MV 侧实际落盘名 = key_<sha256(legacy 键)>.bin（下面由真实键算出，可复核）
    private val mvGlobal = "key_215007509301dd409efc2827bcef990f603bba0b5f3deceed8e025c3b67392eb.bin"
    private val mvFile1 = "key_a7fccfa2378924192142c2ab1c361c0a2c005a332478e0668c371f6107eb18d2.bin"
    private val mvFile2 = "key_5dac4a9edf2025cfe97652d03fb468ca8a9b5c2d7b75480c5edefd0870f0fb9a.bin"
    private val mvFile1bak = "key_3f32fc82424f2dfbfd3025ba06953d159794c744f4d9adb789ae307af21bf40f.bin"
    private val mvGlobalbak = "key_4ae7448b065f23ae346c44c97189f5f9b7f0dbf0c2a0c892468d4dd20600cfbb.bin"

    private fun mvGameRoot(name: String = "Game"): java.io.File {
        val gameRoot = temporaryFolder.newFolder(name)
        gameRoot.resolve("www/js").mkdirs()
        gameRoot.resolve("www/index.html").writeText("<html></html>")
        gameRoot.resolve("www/js/rpg_core.js").writeText("// MV")
        return gameRoot
    }

    @Test
    fun convertsMvStandardSavesFromSavedataIncludingBackups() {        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val globalBytes = "GLOBAL-DATA".toByteArray()
        val file1Bytes = "FILE1-DATA".toByteArray()
        val bakBytes = "BAK-DATA".toByteArray()
        savedata.resolve("global.rpgsave").writeBytes(globalBytes)
        savedata.resolve("file1.rpgsave").writeBytes(file1Bytes)
        savedata.resolve("file1.rpgsave.bak").writeBytes(bakBytes)

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(3, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(0, result.failed)
        assertArrayEquals(globalBytes, savedata.resolve(mvGlobal).readBytes())
        assertArrayEquals(file1Bytes, savedata.resolve(mvFile1).readBytes())
        assertArrayEquals(bakBytes, savedata.resolve(mvFile1bak).readBytes())
        assertFalse(savedata.resolve("global.rpgsave").exists())
        assertTrue(savedata.resolve("original/global.rpgsave").isFile)
    }

    @Test
    fun convertsMzSaves() {
        val gameRoot = mvGameRoot("Mz Game")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        // MZ 标准存档是 deflate 二进制流（不是明文），converter 必须解压成引擎可读的 JSON
        val globalJson = """{"version":1,"title":"MZ Global"}""".toByteArray()
        val configJson = """{"version":1,"autoSave":false}""".toByteArray()
        savedata.resolve("global.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(globalJson))
        savedata.resolve("config.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(configJson))

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MZ)

        assertEquals(2, result.converted)
        assertEquals(0, result.failed)
        assertArrayEquals(globalJson, savedata.resolve("global.bin").readBytes())
        assertArrayEquals(configJson, savedata.resolve("config.bin").readBytes())
        assertTrue(savedata.resolve("global.bin").isFile)
    }

    @Test
    fun rejectsCorruptMzPayloadInsteadOfWritingGarbage() {
        val gameRoot = mvGameRoot("Mz Corrupt")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        // 既不是明文 JSON（首字节非 '{'）也不是合法 deflate 流
        savedata.resolve("global.rmmzsave").writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MZ)

        assertEquals(0, result.converted)
        assertEquals(1, result.failed)
        assertFalse(savedata.resolve("global.bin").exists())
        // 源文件必须留在活动目录，供用户重试/手工处理
        assertTrue(savedata.resolve("global.rmmzsave").isFile)
    }

    @Test
    fun skipsWhenTargetAlreadyExists() {
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val existing = "EXISTING-TYRANOR".toByteArray()
        savedata.resolve(mvGlobal).writeBytes(existing)
        savedata.resolve("global.rpgsave").writeBytes("STANDARD".toByteArray())

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(0, result.converted)
        assertEquals(1, result.skipped)
        assertArrayEquals(existing, savedata.resolve(mvGlobal).readBytes())
        assertTrue(savedata.resolve("original/global.rpgsave").isFile)
    }

    @Test
    fun originalNameCollisionGetsSuffix() {
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve("original").mkdirs()
        savedata.resolve("original/global.rpgsave").writeText("OLD")
        savedata.resolve("global.rpgsave").writeText("NEW")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(1, result.converted)
        assertEquals("OLD", savedata.resolve("original/global.rpgsave").readText())
        assertEquals("NEW", savedata.resolve("original/global_1.rpgsave").readText())
    }

    @Test
    fun hashedSavesAreReportedButNotConverted() {
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val hashed = "key_" + "c".repeat(64) + ".bin"
        savedata.resolve(hashed).writeText("hashed")
        savedata.resolve("global.rpgsave").writeText("std")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(1, result.converted)
        assertEquals(1, result.hashedCount)
        assertTrue(savedata.resolve(hashed).isFile)
    }

    @Test
    fun preserveFailureIsReportedAsFailedNotConverted() {
        // original/ 无法创建时不能报告转化成功：源文件仍在活动目录，下次检测会重复提示转化
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve("global.rpgsave").writeText("std")
        // 用同名文件占位 original/，迫使留底目录创建失败
        savedata.resolve("original").writeText("block")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(0, result.converted)
        assertEquals(1, result.failed)
    }

    @Test
    fun legacyNamedTyranorSaveBlocksConversionAndIsNotDuplicated() {
        // 引擎优先读 legacy 名：该槽位已有 legacy 即视为「目标已存在」——跳过不覆盖，
        // 不得再写一份哈希文件（否则同槽位两份且被 legacy 遮蔽）
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve("RPG Global.bin").writeText("LEGACY")
        savedata.resolve("global.rpgsave").writeText("STANDARD")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(0, result.converted)
        assertEquals(1, result.skipped)
        assertEquals("LEGACY", savedata.resolve("RPG Global.bin").readText())
        assertFalse(savedata.resolve(mvGlobal).exists())
        assertTrue(savedata.resolve("original/global.rpgsave").isFile)
    }

    @Test
    fun nothingToConvertReturnsZero() {
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve(mvGlobal).writeText("tyranor")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)
        assertEquals(0, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(0, result.failed)
    }

    @Test
    fun nonRpgEngineIsNoOp() {
        val gameRoot = mvGameRoot()
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve("global.rpgsave").writeText("std")
        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.TYRANO)
        assertEquals(0, result.converted)
        assertTrue(savedata.resolve("global.rpgsave").isFile)
    }

    @Test
    fun convertsIntoEffectiveSaveDirectory() {
        // B1 回归：独立存档开启时引擎读外部目录——检测与转化必须消费传入的生效目录，
        // 而不是写死 <游戏根>/savedata（默认配置下写死会让转化结果永远不被引擎读取）
        val external = temporaryFolder.newFolder("external/tyrano/G1")
        external.resolve("global.rpgsave").writeText("G")
        external.resolve("file2.rpgsave").writeText("F2")

        val result = RpgSaveFormatConverter.convert(
            outputDir = external,
            sourceDirs = listOf(external),
            engine = EngineType.RPG_MV,
        )

        assertEquals(2, result.converted)
        assertEquals("G", external.resolve(mvGlobal).readText())
        assertEquals("F2", external.resolve(mvFile2).readText())
        assertTrue(external.resolve("original/global.rpgsave").isFile)
    }

    @Test
    fun convertsFromLegacySavedataIntoEffectiveDirectory() {
        // 非独立存档布局：历史 Savedata/ 里的标准存档也要被搬进生效目录转化
        val gameRoot = mvGameRoot()
        val legacy = gameRoot.resolve("Savedata").apply { mkdirs() }
        legacy.resolve("file1.rpgsave").writeText("LEGACY")

        val result = RpgSaveFormatConverter.convert(
            outputDir = gameRoot.resolve("savedata"),
            sourceDirs = listOf(gameRoot.resolve("savedata"), legacy),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals("LEGACY", gameRoot.resolve("savedata").resolve(mvFile1).readText())
        assertTrue(legacy.resolve("original/file1.rpgsave").isFile)
        assertFalse(gameRoot.resolve("Savedata/file1.rpgsave").exists())
    }

    // ===== `_N` 副本（同一槽位的多份标准存档）=====

    @Test
    fun convertsCopySuffixedSavesAsOneSlotAndPreservesEveryCopy() {
        val gameRoot = mvGameRoot("Copies")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        listOf("file1.rpgsave", "file1_1.rpgsave", "file1_2.rpgsave").forEach { name ->
            standard.resolve(name).writeText("FILE1")
            standard.resolve(name).setLastModified(5_000)
        }

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        // 一个槽位只写一个引擎可读的代表文件，副本全部留底——不能「只转化一部分」
        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(2, result.duplicates)
        assertEquals(0, result.failed)
        assertEquals("FILE1", savedata.resolve(mvFile1).readText())
        assertFalse(standard.resolve("file1.rpgsave").exists())
        assertEquals(
            setOf("file1.rpgsave", "file1_1.rpgsave", "file1_2.rpgsave"),
            standard.resolve("original").listFiles().orEmpty().map { it.name }.toSet(),
        )
    }

    @Test
    fun onlyCopySuffixedSavesAreConvertedAndOriginalsKeepNumbering() {
        // 复现用户场景：标准目录只剩 `file1_1.rpgsave`，original/ 里已有 base/_1/_2 留底
        val gameRoot = mvGameRoot("OnlyCopies")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val original = standard.resolve("original").apply { mkdirs() }
        original.resolve("file1.rpgsave").writeText("OLD0")
        original.resolve("file1_1.rpgsave").writeText("OLD1")
        original.resolve("file1_2.rpgsave").writeText("OLD2")
        standard.resolve("file1_1.rpgsave").writeText("LIVE")

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(0, result.failed)
        assertEquals("LIVE", savedata.resolve(mvFile1).readText())
        assertFalse(standard.resolve("file1_1.rpgsave").exists())
        // 副本名先收敛回规范名再找空位：不会出现 file1_1_1.rpgsave
        assertTrue(standard.resolve("original/file1_3.rpgsave").isFile)
        assertEquals("LIVE", standard.resolve("original/file1_3.rpgsave").readText())
    }

    @Test
    fun canonicalNameWinsOverCopyEvenIfCopyIsNewer() {
        // 规范名是 PC/JoiPlay 实际读写的名字；副本即使 mtime 更新也可能只是恢复出来的旧留底，
        // 不能让它覆盖当前槽位
        val gameRoot = mvGameRoot("CanonicalCopy")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        standard.resolve("file1.rpgsave").writeText("CANONICAL")
        standard.resolve("file1.rpgsave").setLastModified(1_000)
        standard.resolve("file1_1.rpgsave").writeText("COPY")
        standard.resolve("file1_1.rpgsave").setLastModified(9_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(1, result.duplicates)
        assertEquals("CANONICAL", savedata.resolve(mvFile1).readText())
        assertEquals("CANONICAL", standard.resolve("original/file1.rpgsave").readText())
        assertEquals("COPY", standard.resolve("original/file1_1.rpgsave").readText())
    }

    @Test
    fun newestCopyWinsWhenNoCanonicalNameExists() {
        val gameRoot = mvGameRoot("OnlyCopiesNewest")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        standard.resolve("file1_1.rpgsave").writeText("OLD")
        standard.resolve("file1_1.rpgsave").setLastModified(1_000)
        standard.resolve("file1_2.rpgsave").writeText("NEW")
        standard.resolve("file1_2.rpgsave").setLastModified(9_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(1, result.duplicates)
        assertEquals("NEW", savedata.resolve(mvFile1).readText())
        // 代表文件先按规范名留底，其余副本顺延编号
        assertEquals("NEW", standard.resolve("original/file1.rpgsave").readText())
        assertEquals("OLD", standard.resolve("original/file1_1.rpgsave").readText())
    }

    @Test
    fun existingTargetSkipsEveryCopyOfTheSlot() {
        val gameRoot = mvGameRoot("TargetExists")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        savedata.resolve(mvFile1).writeText("TARGET")
        listOf("file1.rpgsave", "file1_1.rpgsave", "file1_2.rpgsave").forEach { name ->
            standard.resolve(name).writeText("STANDARD")
        }

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(0, result.converted)
        assertEquals(1, result.skipped)
        assertEquals(2, result.duplicates)
        assertEquals(0, result.failed)
        assertEquals("TARGET", savedata.resolve(mvFile1).readText())
        assertTrue(standard.resolve("original/file1.rpgsave").isFile)
        assertTrue(standard.resolve("original/file1_1.rpgsave").isFile)
        assertTrue(standard.resolve("original/file1_2.rpgsave").isFile)
    }

    @Test
    fun fallsBackToCopyWhenCanonicalPayloadIsCorrupt() {
        // MZ：规范名坏档（非 deflate、非明文 JSON）不能让整槽位永远转不进去；
        // 应回退到完好的同槽位副本，坏档同样留底
        val gameRoot = mvGameRoot("Mz Fallback")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val json = """{"title":"OK"}""".toByteArray()
        standard.resolve("global.rmmzsave").writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
        standard.resolve("global.rmmzsave").setLastModified(9_000)
        standard.resolve("global_1.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(json))
        standard.resolve("global_1.rmmzsave").setLastModified(1_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MZ,
        )

        assertEquals(1, result.converted)
        assertEquals(1, result.duplicates)
        assertEquals(0, result.failed)
        assertArrayEquals(json, savedata.resolve("global.bin").readBytes())
        assertTrue(standard.resolve("original/global.rmmzsave").isFile)
        assertTrue(standard.resolve("original/global_1.rmmzsave").isFile)
    }

    @Test
    fun convertsCopySuffixedBackupSavesWithContinuousNumbering() {
        val gameRoot = mvGameRoot("BakCopy")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val targetName = requireNotNull(
            RpgSaveFormat.tyranorFileNameForStandard("file3.rpgsave.bak", EngineType.RPG_MV),
        )
        standard.resolve("file3.rpgsave.bak").writeText("CANONICAL-BAK")
        standard.resolve("file3.rpgsave.bak").setLastModified(5_000)
        standard.resolve("file3_2.rpgsave.bak").writeText("COPY-BAK")
        standard.resolve("file3_2.rpgsave.bak").setLastModified(5_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals(1, result.duplicates)
        assertEquals(0, result.failed)
        assertEquals("CANONICAL-BAK", savedata.resolve(targetName).readText())
        assertEquals("CANONICAL-BAK", standard.resolve("original/file3.rpgsave.bak").readText())
        assertEquals("COPY-BAK", standard.resolve("original/file3_1.rpgsave.bak").readText())
    }

    @Test
    fun emptyCanonicalPayloadFallsBackToValidCopy() {
        // 0 字节规范名不是合法 MZ 存档：必须回退到同槽位完好副本，不能把空档写成成功
        val gameRoot = mvGameRoot("Mz Empty")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val json = """{"title":"OK"}""".toByteArray()
        standard.resolve("global.rmmzsave").writeBytes(ByteArray(0))
        standard.resolve("global.rmmzsave").setLastModified(9_000)
        standard.resolve("global_1.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(json))
        standard.resolve("global_1.rmmzsave").setLastModified(1_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MZ,
        )

        assertEquals(1, result.converted)
        assertEquals(1, result.duplicates)
        assertEquals(0, result.failed)
        assertArrayEquals(json, savedata.resolve("global.bin").readBytes())
    }

    @Test
    fun zeroByteExistingTargetIsReplaced() {
        // 被中断写入留下的 0 字节目标不能当「已存在」把标准档全部跳过并留底
        val gameRoot = mvGameRoot("Zero Target")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve(mvGlobal).writeBytes(ByteArray(0))
        savedata.resolve("global.rpgsave").writeText("STANDARD")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(0, result.failed)
        assertEquals("STANDARD", savedata.resolve(mvGlobal).readText())
        assertTrue(savedata.resolve("original/global.rpgsave").isFile)
    }

    @Test
    fun syncedDeflateTargetIsArchivedAndRewrittenOnConversion() {
        // MZ 互通按字节复制会把 PC 的 deflate 流写进 savedata；转化必须识别它不可读，
        // 留底后用标准档解压出的明文替换，否则引擎永远读到坏档
        val gameRoot = mvGameRoot("Mz Sync Target")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val oldJson = """{"title":"OLD"}""".toByteArray()
        val newJson = """{"title":"NEW"}""".toByteArray()
        savedata.resolve("global.bin").writeBytes(RpgSaveFormat.encodeMzPayload(oldJson))
        standard.resolve("global.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(newJson))

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MZ,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(0, result.failed)
        assertArrayEquals(newJson, savedata.resolve("global.bin").readBytes())
        assertTrue(savedata.resolve("original/global.bin").isFile)
    }

    @Test
    fun emptyLegacyTargetIsArchivedBeforeWritingHashedName() {
        // MV 引擎优先读 legacy 名：0 字节 legacy 会遮蔽新写入的哈希目标，必须先留底再写
        val gameRoot = mvGameRoot("Empty Legacy")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve("RPG File1.bin").writeBytes(ByteArray(0))
        savedata.resolve("file1.rpgsave").writeText("STANDARD")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(0, result.failed)
        assertEquals("STANDARD", savedata.resolve(mvFile1).readText())
        assertFalse(savedata.resolve("RPG File1.bin").exists())
        assertTrue(savedata.resolve("original/RPG File1.bin").isFile)
    }

    @Test
    fun emptyLegacyIsArchivedEvenWhenHashedTargetIsValid() {
        // 空 legacy 会遮蔽引擎优先读取的有效哈希目标：即使哈希目标可用也必须把空 legacy 留底
        val gameRoot = mvGameRoot("Empty Legacy With Hash")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        savedata.resolve("RPG File1.bin").writeBytes(ByteArray(0))
        savedata.resolve(mvFile1).writeText("HASHED")
        savedata.resolve("file1.rpgsave").writeText("STANDARD")

        val result = RpgSaveFormatConverter.convert(gameRoot, EngineType.RPG_MV)

        assertEquals(0, result.converted)
        assertEquals(1, result.skipped)
        assertEquals("HASHED", savedata.resolve(mvFile1).readText())
        assertFalse(savedata.resolve("RPG File1.bin").exists())
        assertTrue(savedata.resolve("original/RPG File1.bin").isFile)
    }

    @Test
    fun unreadableTargetIsKeptWhenAllCandidatesFail() {
        // original/ 无法创建时不能先移走引擎目标再失败：目标与源文件都必须留在原处
        val gameRoot = mvGameRoot("Restore Invalid")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        savedata.resolve(mvGlobal).writeBytes(ByteArray(0))
        savedata.resolve("original").writeText("BLOCKER")
        standard.resolve("global.rpgsave").writeText("STANDARD")

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(0, result.converted)
        assertEquals(1, result.failed)
        assertEquals(0, savedata.resolve(mvGlobal).length())
        assertTrue(standard.resolve("global.rpgsave").isFile)
    }

    @Test
    fun truncatedPlainJsonTargetIsArchivedAndRewritten() {
        // 首字节是 `{` 但尾部不闭合的截断明文同样不可读，必须留底后重写
        val gameRoot = mvGameRoot("Truncated Target")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val json = """{"title":"OK"}""".toByteArray()
        savedata.resolve("global.bin").writeText("""{"system":{}""")
        standard.resolve("global.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(json))

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MZ,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.failed)
        assertArrayEquals(json, savedata.resolve("global.bin").readBytes())
        assertTrue(savedata.resolve("original/global.bin").isFile)
    }

    @Test
    fun readablePlainJsonTargetIsSkipped() {
        // 引擎可读的明文 JSON 目标不能被当成坏档重写：只跳过并把标准源留底
        val gameRoot = mvGameRoot("Readable Target")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        standard.resolve("global.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload("""{"new":1}""".toByteArray()))
        savedata.resolve("global.bin").writeText("""{"old":1}""")

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MZ,
        )

        assertEquals(0, result.converted)
        assertEquals(1, result.skipped)
        assertEquals("""{"old":1}""", savedata.resolve("global.bin").readText())
        assertTrue(standard.resolve("original/global.rmmzsave").isFile)
    }

    @Test
    fun canonicalConflictAcrossStandardDirsPicksNewest() {
        // 两个标准目录各有一份同名规范名：转化取 mtime 较新者（同步则以首选目录为准，见 SPEC）
        val gameRoot = mvGameRoot("Canonical Conflict")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val lower = gameRoot.resolve("save").apply { mkdirs() }
        val upper = gameRoot.resolve("save_alt").apply { mkdirs() }
        lower.resolve("file1.rpgsave").writeText("OLD")
        lower.resolve("file1.rpgsave").setLastModified(1_000)
        upper.resolve("file1.rpgsave").writeText("NEW")
        upper.resolve("file1.rpgsave").setLastModified(9_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(lower, upper),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals("NEW", savedata.resolve(mvFile1).readText())
        assertEquals("OLD", lower.resolve("original/file1.rpgsave").readText())
    }

    @Test
    fun oversizedMvTargetIsArchivedAndRewritten() {
        // 引擎对 >8 MiB 的目标返回空串（MV/MZ 共用），不能当「已存在且可读」把标准源跳过
        val gameRoot = mvGameRoot("Oversized Target")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        savedata.resolve(mvGlobal).writeBytes(ByteArray(8 * 1024 * 1024 + 1))
        standard.resolve("global.rpgsave").writeText("STANDARD")

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MV,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals("STANDARD", savedata.resolve(mvGlobal).readText())
        assertTrue(savedata.resolve("original/$mvGlobal").isFile)
    }

    @Test
    fun convertsMzCopySuffixedSavesAndTranscodesPayload() {
        val gameRoot = mvGameRoot("Mz Copies")
        val savedata = gameRoot.resolve("savedata").apply { mkdirs() }
        val standard = gameRoot.resolve("save").apply { mkdirs() }
        val globalJson = """[{"title":"MZ Global"}]""".toByteArray()
        standard.resolve("global.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(globalJson))
        standard.resolve("global_2.rmmzsave").writeBytes(RpgSaveFormat.encodeMzPayload(globalJson))
        standard.resolve("global.rmmzsave").setLastModified(5_000)
        standard.resolve("global_2.rmmzsave").setLastModified(5_000)

        val result = RpgSaveFormatConverter.convert(
            outputDir = savedata,
            sourceDirs = listOf(savedata, standard),
            engine = EngineType.RPG_MZ,
        )

        assertEquals(1, result.converted)
        assertEquals(0, result.skipped)
        assertEquals(1, result.duplicates)
        assertEquals(0, result.failed)
        assertArrayEquals(globalJson, savedata.resolve("global.bin").readBytes())
        // 副本按规范名重新编号留底，不会保留 _2 这种原样后缀
        assertTrue(standard.resolve("original/global.rmmzsave").isFile)
        assertTrue(standard.resolve("original/global_1.rmmzsave").isFile)
    }
}
