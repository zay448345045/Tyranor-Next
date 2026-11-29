package com.tyranor.next.core.game.save

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * 导出 ZIP 时的**载荷转码范围**：只有最终条目名是标准存档名时才转码。
 *
 * 背景：MZ 引擎侧存明文 JSON，标准 `.rmmzsave` 是 deflate 流，导出时要补一次压缩。
 * 但 `writeZipContents` 的条目名可能**映射不到**标准名（插件自定义键），此时条目保留
 * 原名。若对这些条目也压缩，导入侧按字节复制回来、转换层也不会还原，那个文件就永久
 * 坏掉——而且现场没有报错，只有 PC 版读不出来。
 */
class GameSaveExportEncodeScopeTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val marker = "ENCODED:".toByteArray()

    /** `ByteArray` 没有 startsWith，用前缀比较表达「被这个假编码器处理过」。 */
    private fun ByteArray.wasEncoded(): Boolean =
        size >= marker.size && marker.indices.all { this[it] == marker[it] }

    private fun exportWith(
        files: Map<String, ByteArray>,
        shouldEncode: ((String) -> Boolean)?,
    ): Pair<Map<String, ByteArray>, Int> {
        val root = temporaryFolder.newFolder()
        files.forEach { (name, bytes) ->
            val f = root.resolve(name)
            f.parentFile.mkdirs()
            f.writeBytes(bytes)
        }
        val output = ByteArrayOutputStream()
        val marked: (ByteArray) -> ByteArray = { payload -> "ENCODED:".toByteArray() + payload }
        val count = ZipOutputStream(output).use { zip ->
            GameSaveManager.writeZipContents(
                root, root, zip, mutableSetOf(), { false }, null, false, false,
                marked, shouldEncode,
            )
        }
        val result = mutableMapOf<String, ByteArray>()
        ZipInputStream(output.toByteArray().inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                result[entry.name] = zip.readBytes()
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return result to count
    }

    @Test
    fun encodesOnlyEntriesTheFilterAccepts() {
        val plain = """{"version":1}""".toByteArray()
        val files = mapOf(
            "global.rmmzsave" to plain,
            "plugin.bin" to plain,
        )
        // 只认标准存档名
        val (exported, count) = exportWith(files) { it.endsWith(".rmmzsave") }

        assertEquals(2, count)
        assertTrue("标准名必须被转码", exported.getValue("global.rmmzsave").wasEncoded())
        assertArrayEquals(
            "映射不到标准名的条目必须保持原字节（压了就会永久坏掉）",
            plain,
            exported.getValue("plugin.bin"),
        )
    }

    @Test
    fun nullFilterEncodesEverythingForBackwardCompatibility() {
        val plain = """{"version":1}""".toByteArray()
        val (exported, _) = exportWith(mapOf("any.bin" to plain), null)
        assertTrue(exported.getValue("any.bin").wasEncoded())
    }

    @Test
    fun filterRejectingEverythingWritesOriginalBytes() {
        val plain = """{"version":1}""".toByteArray()
        val (exported, _) = exportWith(mapOf("file1.bin" to plain)) { false }
        assertArrayEquals(plain, exported.getValue("file1.bin"))
    }

    /** 目录递归时过滤器必须一路传下去，否则子目录里的条目会被全部转码。 */
    @Test
    fun filterAppliesInsideSubdirectories() {
        val plain = """{"version":1}""".toByteArray()
        val (exported, _) = exportWith(
            mapOf("slot/global.rmmzsave" to plain, "slot/custom.bin" to plain),
        ) { it.endsWith(".rmmzsave") }

        assertTrue(exported.getValue("slot/global.rmmzsave").wasEncoded())
        assertArrayEquals(plain, exported.getValue("slot/custom.bin"))
    }
}