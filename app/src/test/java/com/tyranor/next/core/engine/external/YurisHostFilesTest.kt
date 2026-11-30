package com.tyranor.next.core.engine.external

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * YurisHostFiles 的复制 / 跳过 / 路径映射回归：
 * 字体沿原名落 `<GAME_DIR>/fonts/tyranor/`，翻译固定为 `<GAME_DIR>/tyranor/translate.json`；
 * 长度与修改时间都一致的目标跳过复制，同长度的内容改写（mtime 变化）必须重拷。
 */
class YurisHostFilesTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun fontTargetKeepsOriginalNameUnderFontsTyranor() {
        val gameDir = temporaryFolder.newFolder("game")
        assertEquals(
            File(File(gameDir, "fonts/tyranor"), "msgothic.ttc").absolutePath,
            YurisHostFiles.fontTarget(gameDir.absolutePath, "/private/fonts/msgothic.ttc"),
        )
        // 目标源已在游戏目录内时直接复用原路径，不再映射
        val inside = File(gameDir, "built-in.ttf").absolutePath
        assertEquals(inside, YurisHostFiles.fontTarget(gameDir.absolutePath, inside))
        assertNull("空白源没有目标", YurisHostFiles.fontTarget(gameDir.absolutePath, " "))
    }

    @Test
    fun translateTargetIsFixedTranslateJsonRegardlessOfSourceName() {
        val gameDir = temporaryFolder.newFolder("game2")
        assertEquals(
            File(File(gameDir, "tyranor"), "translate.json").absolutePath,
            YurisHostFiles.translateTarget(gameDir.absolutePath, "/private/我的翻译.json"),
        )
        // 宿主只认固定路径：已在游戏目录内的源同样原样复用
        val inside = File(File(gameDir, "tyranor"), "translate.json").absolutePath
        assertEquals(inside, YurisHostFiles.translateTarget(gameDir.absolutePath, inside))
        assertNull(YurisHostFiles.translateTarget(gameDir.absolutePath, ""))
    }

    @Test
    fun prepareFontCopiesContentUnderOriginalName() {
        val gameDir = temporaryFolder.newFolder("game3")
        val source = File(temporaryFolder.newFolder("src3"), "font.ttf").apply { writeBytes("ABC".toByteArray()) }

        assertTrue(YurisHostFiles.prepareFont(gameDir.absolutePath, source.absolutePath))

        val dest = File(File(gameDir, "fonts/tyranor"), "font.ttf")
        assertTrue(dest.isFile)
        assertEquals("ABC", dest.readText())
    }

    @Test
    fun prepareTranslateWritesFixedNameDiscardingSourceName() {
        val gameDir = temporaryFolder.newFolder("game4")
        val source = File(temporaryFolder.newFolder("src4"), "我的翻译.json").apply { writeText("{}") }

        assertTrue(YurisHostFiles.prepareTranslate(gameDir.absolutePath, source.absolutePath))

        assertEquals("{}", File(File(gameDir, "tyranor"), "translate.json").readText())
    }

    @Test
    fun unchangedSourceWithSameLengthAndMtimeSkipsRecopy() {
        val gameDir = temporaryFolder.newFolder("game5")
        val base = System.currentTimeMillis()
        val source = File(temporaryFolder.newFolder("src5"), "f.ttf").apply {
            writeBytes("AAA".toByteArray())
            setLastModified(base)
        }
        assertTrue(YurisHostFiles.prepareFont(gameDir.absolutePath, source.absolutePath))
        val dest = File(File(gameDir, "fonts/tyranor"), "f.ttf")
        assertEquals(base, dest.lastModified())

        // 目标被同长度改写、但 mtime 保持与源一致：这正是「只比长度」会误判跳过的形态，
        // 双校验下依旧跳过（说明 mtime 参与判定，而不是每次都重拷盖掉断言前提）。
        dest.writeBytes("BBB".toByteArray())
        dest.setLastModified(base)

        assertTrue(YurisHostFiles.prepareFont(gameDir.absolutePath, source.absolutePath))
        assertEquals("BBB", dest.readText())
    }

    @Test
    fun rewrittenSourceWithSameLengthIsRecopied() {
        val gameDir = temporaryFolder.newFolder("game6")
        val base = System.currentTimeMillis()
        val source = File(temporaryFolder.newFolder("src6"), "f.json").apply {
            writeText("AAA")
            setLastModified(base)
        }
        assertTrue(YurisHostFiles.prepareTranslate(gameDir.absolutePath, source.absolutePath))
        assertEquals("AAA", File(File(gameDir, "tyranor"), "translate.json").readText())

        // 源内容同长度改写（mtime 更新）：必须重拷，宿主不能拿到上一版译文
        source.writeText("BBB")
        source.setLastModified(base + 60_000)

        assertTrue(YurisHostFiles.prepareTranslate(gameDir.absolutePath, source.absolutePath))
        assertEquals("BBB", File(File(gameDir, "tyranor"), "translate.json").readText())
    }

    @Test
    fun missingSourceFailsWithoutCreatingTarget() {
        val gameDir = temporaryFolder.newFolder("game7")
        val missing = File(temporaryFolder.newFolder("src7"), "ghost.ttf").absolutePath

        assertFalse(YurisHostFiles.prepareFont(gameDir.absolutePath, missing))
        assertFalse("复制失败不得留下半成品", File(File(gameDir, "fonts/tyranor"), "ghost.ttf").exists())
    }

    @Test
    fun blankSourceIsANoOpSuccess() {
        val gameDir = temporaryFolder.newFolder("game8")
        assertTrue(YurisHostFiles.prepareFont(gameDir.absolutePath, " "))
        assertTrue(YurisHostFiles.prepareTranslate(gameDir.absolutePath, ""))
    }
}
