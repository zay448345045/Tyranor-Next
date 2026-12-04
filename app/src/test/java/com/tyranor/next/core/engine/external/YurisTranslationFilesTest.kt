package com.tyranor.next.core.engine.external

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * YurisTranslationFiles 的 JVM 回归：导出默认名清洗与代理对安全；
 * 导入链路经 [YurisTranslationFiles.importTo] 的测试缝（注入假来源）覆盖
 * 成功 / 超限 / 格式无效 / 取消清理；暂存文件名的原子唯一与字节预算经
 * [YurisTranslationFiles.claimUniqueStagingFile] 直接驱动。
 */
class YurisTranslationFilesTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    // ───────── 导出默认名 ─────────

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

    // ───────── 暂存文件名的原子唯一与字节预算 ─────────

    @Test
    fun sameStampCollisionClaimsDistinctFilesAtomically() {
        val dir = temporaryFolder.newFolder("claim")
        // 第二次调用撞上同一时间戳：createNewFile 原子失败后必须顺延换名
        // （顺延到 max(时间戳+1, 当前毫秒)），绝不覆盖第一次抢占的文件
        // ——时钟回拨 / 同毫秒并发的回归锚点。
        val first = checkNotNull(YurisTranslationFiles.claimUniqueStagingFile(dir, "t", 1000L))
        val second = checkNotNull(YurisTranslationFiles.claimUniqueStagingFile(dir, "t", 1000L))
        assertEquals("t.1000.json", first.name)
        assertFalse("同毫秒撞名必须换名，不得覆盖第一次抢占的文件", second.name == first.name)
        assertTrue(first.isFile && second.isFile)
        assertTrue(second.name.endsWith(".json"))
    }

    @Test
    fun claimRespectsFilenameByteBudgetWithEmojiBase() {
        val dir = temporaryFolder.newFolder("claim-bytes")
        // 64 个四字节 emoji = 256 字节，超预算；为 19 字节后缀预留后按字节截断。
        val claimed = checkNotNull(YurisTranslationFiles.claimUniqueStagingFile(dir, "🦊".repeat(64), 2000L))
        assertTrue(
            "暂存名不得超过 ext4 的 255 字节上限",
            claimed.name.toByteArray(Charsets.UTF_8).size <= 255,
        )
        val lastBaseChar = claimed.name[claimed.name.length - ".json".length - 1]
        assertFalse("截断不得劈开代理对", Character.isHighSurrogate(lastBaseChar))
    }

    @Test
    fun emptyBaseFallsBackToTranslate() {
        val dir = temporaryFolder.newFolder("claim-empty")
        val claimed = checkNotNull(YurisTranslationFiles.claimUniqueStagingFile(dir, "", 3000L))
        assertEquals("translate.3000.json", claimed.name)
    }

    // ───────── 导出路径的协议校验（宿主回传不可信） ─────────

    @Test
    fun exportPathInsideProtocolDirectoryIsAccepted() {
        val gameDir = temporaryFolder.newFolder("exp-ok")
        val exported = File(File(File(gameDir, "tyranor"), "export"), "t-translate.json")
            .apply { parentFile.mkdirs(); writeText("{}") }
        assertTrue(YurisTranslationFiles.isProtocolExportPath(exported.absolutePath, gameDir.absolutePath))
    }

    @Test
    fun exportPathOutsideExportDirectoryIsRejected() {
        val gameDir = temporaryFolder.newFolder("exp-bad")
        // 游戏目录内但不在 export 子目录
        val wrongDir = File(gameDir, "save").apply { mkdirs() }
        val wrong = File(wrongDir, "steal.json").apply { writeText("{}") }
        assertFalse(YurisTranslationFiles.isProtocolExportPath(wrong.absolutePath, gameDir.absolutePath))
        // 前缀相近的兄弟目录（export-evil）不得通过 startsWith 误判
        val evil = File(File(gameDir, "tyranor"), "export-evil.json").apply { parentFile.mkdirs(); writeText("{}") }
        assertFalse(YurisTranslationFiles.isProtocolExportPath(evil.absolutePath, gameDir.absolutePath))
        // 游戏目录之外的绝对路径
        val outside = File(temporaryFolder.newFolder("exp-outside"), "x.json").apply { writeText("{}") }
        assertFalse(YurisTranslationFiles.isProtocolExportPath(outside.absolutePath, gameDir.absolutePath))
    }

    @Test
    fun missingOrUnreadableExportPathIsRejected() {
        val gameDir = temporaryFolder.newFolder("exp-missing")
        assertFalse(
            YurisTranslationFiles.isProtocolExportPath(
                File(File(File(gameDir, "tyranor"), "export"), "ghost.json").absolutePath,
                gameDir.absolutePath,
            ),
        )
    }

    // ───────── 导入链路（经测试缝注入假来源） ─────────

    private fun validJsonStream(): InputStream =
        ByteArrayInputStream("""{"schema":"yuris-translate-1","units":[]}""".toByteArray())

    @Test
    fun validImportSucceedsAndKeepsFile() = runTest {
        val dir = temporaryFolder.newFolder("import-ok")
        val result = YurisTranslationFiles.importTo(dir, { "我的翻译.json" }, { validJsonStream() })
        val success = checkNotNull(result as? YurisTranslationFiles.TranslationImport.Success)
        assertTrue(File(success.path).isFile)
        assertEquals(1, dir.listFiles()?.size)
    }

    @Test
    fun nonJsonDisplayNameIsRejectedWithoutCreatingFiles() = runTest {
        val dir = temporaryFolder.newFolder("import-ext")
        val result = YurisTranslationFiles.importTo(dir, { "翻译.txt" }, { validJsonStream() })
        assertTrue(result is YurisTranslationFiles.TranslationImport.InvalidFormat)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun invalidJsonMapsToInvalidFormatAndCleansFile() = runTest {
        val dir = temporaryFolder.newFolder("import-badjson")
        val result = YurisTranslationFiles.importTo(dir, { "a.json" }, { ByteArrayInputStream("[".toByteArray()) })
        assertTrue(result is YurisTranslationFiles.TranslationImport.InvalidFormat)
        assertEquals("校验失败不得留下半截文件", 0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun schemaMismatchMapsToInvalidFormatAndCleansFile() = runTest {
        val dir = temporaryFolder.newFolder("import-schema")
        val result = YurisTranslationFiles.importTo(
            dir, { "a.json" },
            { ByteArrayInputStream("""{"schema":"nope"}""".toByteArray()) },
        )
        assertTrue(result is YurisTranslationFiles.TranslationImport.InvalidFormat)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun oversizeImportMapsToTooLargeAndCleansFile() = runTest {
        val dir = temporaryFolder.newFolder("import-big")
        // 永不 EOF 的流：循环边写边计数，超过 16 MiB 即须按 TooLarge 收场。
        val endless = object : InputStream() {
            override fun read(): Int = 'x'.code
            override fun read(b: ByteArray, off: Int, len: Int): Int = len
        }
        val result = YurisTranslationFiles.importTo(dir, { "a.json" }, { endless })
        assertTrue(result is YurisTranslationFiles.TranslationImport.TooLarge)
        assertEquals("超限不得留下已写入的字节", 0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun emptySourceMapsToInvalidFormatAndCleansFile() = runTest {
        val dir = temporaryFolder.newFolder("import-empty")
        val result = YurisTranslationFiles.importTo(dir, { "a.json" }, { ByteArrayInputStream(ByteArray(0)) })
        assertTrue(result is YurisTranslationFiles.TranslationImport.InvalidFormat)
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test
    fun cancellationDuringCopyDeletesStagingFile() = runTest {
        val dir = temporaryFolder.newFolder("import-cancel")
        // 首次读取即取消自身所在协程（LAZY 启动保证先登记 Job 再起跑，无竞态）；
        // 复制循环内的 ensureActive() 应当抛取消，暂存文件被内外两层清理删净。
        val jobRef = AtomicReference<Job?>(null)
        val cancelOnFirstRead = object : InputStream() {
            private var first = true
            override fun read(): Int {
                if (first) {
                    first = false
                    jobRef.get()?.cancel()
                }
                return 'x'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (first) {
                    first = false
                    jobRef.get()?.cancel()
                }
                b.fill('x'.code.toByte(), off, off + len)
                return len
            }
        }
        val job = launch(start = CoroutineStart.LAZY) {
            YurisTranslationFiles.importTo(dir, { "t.json" }, { cancelOnFirstRead })
        }
        jobRef.set(job)
        job.start()
        job.join()
        assertTrue("取消必须以取消（而非完成 / 失败）收场", job.isCancelled)
        assertEquals("取消不得留下本次导入的文件", 0, dir.listFiles()?.size ?: 0)
    }
}
