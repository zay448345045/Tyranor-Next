package com.tyranor.next.core.game.scan

import com.tyranor.next.core.engine.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EngineScannerMinoriTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun detectsEdenOriginalWithNonZeroTrailingPaddingAfterNul() {
        val root = temporaryFolder.newFolder("eden_original")
        createV1Archives(
            root = root,
            names = listOf("scr.paz", "bg.paz", "sys.paz", "bgm.paz", "voice.paz", "se.paz", "mov.paz", "st.paz"),
            prefix = "eden_main",
            xorKey = 0xAA,
            indexSize = 128,
            extraBodyBytes = 128,
            dirtyPaddingAfterNul = true,
        )

        val detection = EngineScanner.detectEngine(root)
        assertEquals(EngineType.MINORI, detection.engine)
        assertEquals(EngineScanner.LAUNCH_TARGET_GAME_DIR, detection.launchTarget)
        assertEquals("internal.minori", detection.externalModuleAlias)
    }

    @Test
    fun detectsEdenChineseAndMixedXorKeysWithoutCreatingExtraGames() {
        val outer = temporaryFolder.newFolder("outer_wrapper")
        val gameDir = outer.resolve("eden_cn_edition").apply { mkdir() }
        // 原版核心包 xor=0xAA，汉化覆盖包 xor=0x00，均共享 eden_main 前缀
        gameDir.resolve("scr.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))
        gameDir.resolve("bg.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0xAA, indexSize = 128, extraBodyBytes = 128))
        gameDir.resolve("sys.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0xAA, indexSize = 96, extraBodyBytes = 96))
        // 汉化补丁与 PlusMosaic 附加包
        gameDir.resolve("scr_cn.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))
        gameDir.resolve("mov_cn.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0x00, indexSize = 296, extraBodyBytes = 64))
        gameDir.resolve("PMscr.paz").writeBytes(syntheticV1Paz("eden_PlusMosaic", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))

        // 外层目录不应被误识别，内层游戏目录被准确识别
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(outer).engine)
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(gameDir).engine)

        // 只有 *_cn.paz 或 PM*.paz 的目录不得单独识别为游戏
        val patchOnly = temporaryFolder.newFolder("patch_only")
        patchOnly.resolve("scr_cn.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))
        patchOnly.resolve("bg_cn.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))
        patchOnly.resolve("sys_cn.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))
        patchOnly.resolve("PMscr.paz").writeBytes(syntheticV1Paz("eden_PlusMosaic", xorKey = 0x00, indexSize = 64, extraBodyBytes = 64))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(patchOnly).engine)
    }

    @Test
    fun detectsOtherMinoriV1AndV0TitlesWithMinimalCoreSetAndMixedCase() {
        val otherV1 = temporaryFolder.newFolder("other_minori_v1")
        createV1Archives(
            root = otherV1,
            names = listOf("SCR.PAZ", "Bg.Paz", "SYS.paz"),
            prefix = "supipara",
            xorKey = 0x5C,
            indexSize = 48,
            extraBodyBytes = 64,
        )
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(otherV1).engine)

        val otherV0 = temporaryFolder.newFolder("other_minori_v0")
        listOf("scr.paz", "bg.paz", "bgm.paz").forEach { name ->
            otherV0.resolve(name).writeBytes(syntheticV0Paz(xorKey = 0x7A, indexSize = 32, extraBodyBytes = 64))
        }
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(otherV0).engine)
    }

    @Test
    fun splitVolumesProduceExactlyOneGameAndNeverCountOnTheirOwn() {
        val library = temporaryFolder.newFolder("library")
        val game = library.resolve("perseus").apply { mkdir() }
        createV1Archives(game, listOf("scr.paz", "bg.paz", "sys.paz"), "perseus", 0x87, 64, 64)
        // 续卷是无头的裸数据，bg.pazA … bg.pazJ
        ('A'..'J').forEach { game.resolve("bg.paz$it").writeBytes(ByteArray(64) { 0x5A }) }
        val detection = EngineScanner.detectEngine(game)
        assertEquals(EngineType.MINORI, detection.engine)
        assertEquals(EngineScanner.LAUNCH_TARGET_GAME_DIR, detection.launchTarget)
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(library).engine)

        val volumesOnly = temporaryFolder.newFolder("volumes_only")
        listOf("scr.pazA", "bg.pazA", "sys.pazA").forEach {
            volumesOnly.resolve(it).writeBytes(syntheticV1Paz("perseus", 0x87, 64, 64))
        }
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(volumesOnly).engine)
    }

    @Test
    fun rejectsSingleOrIncompleteArchiveSets() {
        val singlePaz = temporaryFolder.newFolder("single_paz")
        singlePaz.resolve("scr.paz").writeBytes(syntheticV1Paz("eden_main", xorKey = 0xAA, indexSize = 64, extraBodyBytes = 64))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(singlePaz).engine)

        val twoPaz = temporaryFolder.newFolder("two_paz")
        createV1Archives(twoPaz, listOf("scr.paz", "bg.paz"), "eden_main", 0xAA, 64, 64)
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(twoPaz).engine)

        val noScr = temporaryFolder.newFolder("no_scr")
        createV1Archives(noScr, listOf("bg.paz", "sys.paz", "bgm.paz", "mov.paz"), "eden_main", 0xAA, 64, 64)
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(noScr).engine)
    }

    @Test
    fun rejectsFakeTruncatedUnalignedOrMismatchedPazFiles() {
        // 伪 .paz（ZIP / 文本）
        val fakeZip = temporaryFolder.newFolder("fake_zip_paz")
        listOf("scr.paz", "bg.paz", "sys.paz").forEach { name ->
            fakeZip.resolve(name).writeBytes(("PK\u0003\u0004" + "x".repeat(120)).toByteArray(Charsets.US_ASCII))
        }
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(fakeZip).engine)

        // index_size 非 8 字节对齐
        val unaligned = temporaryFolder.newFolder("unaligned_paz")
        createV1Archives(unaligned, listOf("scr.paz", "bg.paz", "sys.paz"), "eden_main", 0x33, indexSize = 60, extraBodyBytes = 64)
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(unaligned).engine)

        // 前缀不一致（混杂无关文件）
        val mismatchedPrefix = temporaryFolder.newFolder("mismatched_prefix")
        mismatchedPrefix.resolve("scr.paz").writeBytes(syntheticV1Paz("eden_main", 0xAA, 64, 64))
        mismatchedPrefix.resolve("bg.paz").writeBytes(syntheticV1Paz("other_game", 0xAA, 64, 64))
        mismatchedPrefix.resolve("sys.paz").writeBytes(syntheticV1Paz("eden_main", 0xAA, 64, 64))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(mismatchedPrefix).engine)

        // 截断（文件体小于 36 + indexSize）
        val truncated = temporaryFolder.newFolder("truncated_paz")
        createV1Archives(truncated, listOf("scr.paz", "bg.paz", "sys.paz"), "eden_main", 0x77, indexSize = 256, extraBodyBytes = 100)
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(truncated).engine)

        // SAF fileSize == null 且读到的头短于 64 KiB 时，截断仍须被拒
        val truncatedHead = syntheticV1Paz("eden_main", 0x55, indexSize = 256, extraBodyBytes = 16)
        assertNull(MinoriPazProbe.parseV1Header(truncatedHead, fileSize = null))
        assertNull(MinoriPazProbe.parseV1Header(null, fileSize = null))
        assertNull(MinoriPazProbe.parseV0Header(syntheticV0Paz(0x12, indexSize = 64, extraBodyBytes = 0), fileSize = null))

        // 同名子目录 scr.paz 不得被当作文件识别
        val dirCollision = temporaryFolder.newFolder("scr_paz_dir")
        createV1Archives(dirCollision, listOf("bg.paz", "sys.paz"), "eden_main", 0x22, 64, 64)
        dirCollision.resolve("scr.paz").mkdir()
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(dirCollision).engine)
        assertFalse(dirCollision.resolve("scr.paz").isFile)
    }

    @Test
    fun brokenV1ArchivesAreNotReinterpretedAsV0() {
        // 前缀 yorino 的 v1 头按 4 字节解，正好得到对齐且不超限的 v0 索引长度
        val truncated = temporaryFolder.newFolder("truncated_yorino")
        createV1Archives(
            truncated,
            listOf("scr.paz", "bg.paz", "sys.paz"),
            "yorino",
            0x8B,
            indexSize = 4 * 1024 * 1024,
            extraBodyBytes = 2_000_000 - MinoriPazProbe.PAZ_V1_HEADER_LEN,
        )
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(truncated).engine)

        // 长度合法但前缀不一致的包同样不能借 v0 凑数
        val mixed = temporaryFolder.newFolder("mixed_yorino")
        val body = 2_000_000
        mixed.resolve("scr.paz").writeBytes(syntheticV1Paz("yorino", 0x8B, 64, body))
        mixed.resolve("bg.paz").writeBytes(syntheticV1Paz("yorino_bugbug", 0x8B, 64, body))
        mixed.resolve("sys.paz").writeBytes(syntheticV1Paz("yorino_bugbug", 0x8B, 64, body))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(mixed).engine)

        // 真正的 v0 封包仍然识别
        val v0 = temporaryFolder.newFolder("v0_archives")
        listOf("scr.paz", "bg.paz", "sys.paz").forEach {
            v0.resolve(it).writeBytes(syntheticV0Paz(0x5A, indexSize = 64, extraBodyBytes = 128))
        }
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(v0).engine)
    }

    @Test
    fun unknownSizeStillRequiresTheDeclaredIndexToExist() {
        val buffer = 64 * 1024
        val head = syntheticV1Paz("eden_main", 0x2D, indexSize = 1024 * 1024, extraBodyBytes = buffer)
            .copyOf(buffer)
        val nodes = listOf("scr.paz", "bg.paz", "sys.paz")
        fun detect(size: Long?, realLength: Long?): EngineType = EngineScanner.detectEngine(
            children = nodes,
            nameOf = { it },
            isDirectory = { false },
            childrenOf = { emptyList() },
            headOf = { head },
            sizeOf = { size },
            lengthUpTo = { _, limit -> realLength?.let { minOf(it, limit) } },
        ).engine

        val complete = MinoriPazProbe.PAZ_V1_HEADER_LEN + 1024L * 1024L
        // 大小已知：只有 64 KiB 的包放不下声明的 1 MiB 索引
        assertEquals(EngineType.UNKNOWN, detect(size = buffer.toLong(), realLength = null))
        assertEquals(EngineType.MINORI, detect(size = complete, realLength = null))
        // 大小未知：以有界读取到的长度为准
        assertEquals(EngineType.UNKNOWN, detect(size = null, realLength = buffer.toLong()))
        assertEquals(EngineType.UNKNOWN, detect(size = null, realLength = complete - 1))
        assertEquals(EngineType.MINORI, detect(size = null, realLength = complete))
        // 大小未知且读不出长度时不放行
        assertEquals(EngineType.UNKNOWN, detect(size = null, realLength = null))

        assertEquals(10L, MinoriPazProbe.countUpTo(ByteArray(10).inputStream(), 64L))
        assertEquals(64L, MinoriPazProbe.countUpTo(ByteArray(200).inputStream(), 64L))
    }

    @Test
    fun doesNotOverrideExistingEnginesInMixedDirectories() {
        val krkrMixed = temporaryFolder.newFolder("mixed_krkr")
        createV1Archives(krkrMixed, listOf("scr.paz", "bg.paz", "sys.paz"), "eden_main", 0x19, 64, 64)
        krkrMixed.resolve("data.xp3").writeBytes(ByteArray(32))
        assertEquals(EngineType.KIRIKIRI, EngineScanner.detectEngine(krkrMixed).engine)

        val onsMixed = temporaryFolder.newFolder("mixed_ons")
        createV1Archives(onsMixed, listOf("scr.paz", "bg.paz", "sys.paz"), "eden_main", 0x19, 64, 64)
        onsMixed.resolve("nscript.dat").writeBytes(ByteArray(32))
        assertEquals(EngineType.ONS, EngineScanner.detectEngine(onsMixed).engine)
    }

    @Test
    fun detectsChinesePatchLayoutsAlongsideOriginalArchives() {
        val core = listOf("scr.paz", "bg.paz", "sys.paz", "bgm.paz")
        // cn 前缀封包，其中背景补丁是 FUYINPAK 而非 PAZ
        val cnPrefixed = temporaryFolder.newFolder("cn_prefixed")
        createV1Archives(cnPrefixed, core + listOf("cnscr.paz", "cnsys.paz"), "yorino", 0x8B, 64, 64)
        cnPrefixed.resolve("cnbg.paz").writeBytes("FUYINPAK".toByteArray(Charsets.US_ASCII) + ByteArray(64))
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(cnPrefixed).engine)

        // MYS 外挂汉化
        val mys = temporaryFolder.newFolder("mys")
        createV1Archives(mys, core, "perseus", 0x87, 64, 64)
        mys.resolve("perseus_chs.mys").writeBytes(ByteArray(64) { 0x68 })
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(mys).engine)

        // 补丁直接覆盖了某个伴生包（换成非 PAZ 内容），其余核心包仍一致
        val overwritten = temporaryFolder.newFolder("overwritten")
        createV1Archives(overwritten, core, "yorino", 0x8B, 64, 64)
        overwritten.resolve("bg.paz").writeBytes("FUYINPAK".toByteArray(Charsets.US_ASCII) + ByteArray(64))
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(overwritten).engine)
    }

    @Test
    fun detectsTrialWithTinyArchivesAndUnrelatedFiles() {
        val trial = temporaryFolder.newFolder("trial")
        createV1Archives(
            trial,
            listOf("scr.paz", "bg.paz", "sys.paz", "se.paz", "cnscr.paz"),
            "yorino_bugbug",
            0x00,
            indexSize = 104,
            extraBodyBytes = 104,
        )
        trial.resolve("mov.paz").writeBytes(syntheticV1Paz("yorino_bugbug", 0x00, indexSize = 304, extraBodyBytes = 305))
        // 同名风格的可执行文件冒充 .paz，不属于核心包
        trial.resolve("yorino_bugbug_sc.paz").writeBytes("MZ".toByteArray() + ByteArray(64))
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(trial).engine)
    }

    @Test
    fun bundledWebManualDoesNotTurnGameIntoWebOrRuffle() {
        val game = temporaryFolder.newFolder("with_manual")
        createV1Archives(game, listOf("scr.paz", "bg.paz", "sys.paz"), "eden_main", 0xAA, 64, 64)
        game.resolve("index.html").writeText("<html></html>")
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(game).engine)
        game.resolve("opening.swf").writeBytes(ByteArray(32))
        assertEquals(EngineType.MINORI, EngineScanner.detectEngine(game).engine)
    }

    @Test
    fun rejectsPazExtensionUsedByOtherFormats() {
        // 非 Minori 命名的 .paz（如 pad00000.paz 一类数据包），即使头部结构凑巧合法也不识别
        val numbered = temporaryFolder.newFolder("numbered_paz")
        createV1Archives(numbered, listOf("pad00000.paz", "pad00001.paz", "data.paz"), "eden_main", 0xAA, 64, 64)
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(numbered).engine)

        // 核心包同名但是其他格式：统一魔数头 / 全零 / 固定伪随机内容
        listOf(
            "magic" to "PACKFILE".toByteArray(Charsets.US_ASCII) + ByteArray(120),
            "zero" to ByteArray(128),
            "noise" to ByteArray(128) { ((it * 37 + 11) and 0xFF).toByte() },
        ).forEach { (name, bytes) ->
            val dir = temporaryFolder.newFolder("other_$name")
            listOf("scr.paz", "bg.paz", "sys.paz", "bgm.paz").forEach { dir.resolve(it).writeBytes(bytes) }
            assertEquals(name, EngineType.UNKNOWN, EngineScanner.detectEngine(dir).engine)
        }
    }

    private fun createV1Archives(
        root: File,
        names: List<String>,
        prefix: String,
        xorKey: Int,
        indexSize: Int,
        extraBodyBytes: Int,
        dirtyPaddingAfterNul: Boolean = false,
    ) {
        for (name in names) {
            root.resolve(name).writeBytes(
                syntheticV1Paz(prefix, xorKey, indexSize, extraBodyBytes, dirtyPaddingAfterNul),
            )
        }
    }

    private fun syntheticV1Paz(
        prefix: String,
        xorKey: Int,
        indexSize: Int,
        extraBodyBytes: Int,
        dirtyPaddingAfterNul: Boolean = false,
    ): ByteArray {
        val header = ByteArray(MinoriPazProbe.PAZ_V1_HEADER_LEN)
        val prefixBytes = prefix.toByteArray(Charsets.US_ASCII)
        System.arraycopy(prefixBytes, 0, header, 0, minOf(prefixBytes.size, 31))
        if (dirtyPaddingAfterNul && prefixBytes.size + 1 < 32) {
            for (i in prefixBytes.size + 1 until 32) {
                header[i] = 0xCC.toByte()
            }
        }
        header[32] = (indexSize and 0xFF).toByte()
        header[33] = ((indexSize ushr 8) and 0xFF).toByte()
        header[34] = ((indexSize ushr 16) and 0xFF).toByte()
        header[35] = ((indexSize ushr 24) and 0xFF).toByte()
        for (i in header.indices) {
            header[i] = ((header[i].toInt() and 0xFF) xor xorKey).toByte()
        }
        return header + ByteArray(extraBodyBytes)
    }

    private fun syntheticV0Paz(xorKey: Int, indexSize: Int, extraBodyBytes: Int): ByteArray {
        val header = byteArrayOf(
            ((indexSize and 0xFF) xor xorKey).toByte(),
            (((indexSize ushr 8) and 0xFF) xor xorKey).toByte(),
            (((indexSize ushr 16) and 0xFF) xor xorKey).toByte(),
            (((indexSize ushr 24) and 0xFF) xor xorKey).toByte(),
        )
        return header + ByteArray(extraBodyBytes)
    }
}
