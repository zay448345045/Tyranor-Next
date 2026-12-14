package com.tyranor.next.core.game.save

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Xs4LegacySaveImportTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun preservesCurrentFilesAndCopiesAuxiliaryProgressAndNestedSaves() {
        val source = temporary.newFolder("old").canonicalFile
        val target = temporary.newFolder("current").canonicalFile
        source.resolve("slot.rsm").writeText("previous")
        target.resolve("slot.rsm").writeText("current")
        source.resolve("MsgSkip.asd").writeBytes(byteArrayOf(0, 1, 1, 0))
        source.resolve("game-specific/sub").mkdirs()
        source.resolve("game-specific/sub/progress.dat").writeText("progress")
        source.resolve(".tyranor_resource_partial.tmp").writeText("incomplete")

        val result = Xs4LegacySaveImport.importKnownDirectory(source, target)

        assertEquals(Xs4LegacySaveImport.Result(copied = 2, conflicts = 1), result)
        assertEquals("current", target.resolve("slot.rsm").readText())
        assertEquals("previous", source.resolve("slot.rsm").readText())
        assertEquals("progress", target.resolve("game-specific/sub/progress.dat").readText())
        assertEquals(listOf<Byte>(0, 1, 1, 0), target.resolve("MsgSkip.asd").readBytes().toList())
        assertFalse(target.resolve(".tyranor_resource_partial.tmp").exists())
    }
}
