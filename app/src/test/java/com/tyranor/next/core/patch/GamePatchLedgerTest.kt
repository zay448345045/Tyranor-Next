package com.tyranor.next.core.patch

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GamePatchLedgerTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun roundTripsARecordAndKeepsTheAliceHubShape() {
        val file = ledger()
        val record = GamePatchRecord(
            name = "汉化补丁",
            version = "汉化补丁",
            id = 0,
            base = 0,
            installedAt = 1234L,
            state = GamePatchState.INSTALLED,
            files = listOf(GamePatchFile("Data/CG.afa", true, 10), GamePatchFile("CHS.TBL", false, -1)),
            createdDirs = listOf("Data"),
            totalBytes = 10,
        )
        GamePatchLedgerCodec.write(file, record)

        assertEquals(record, GamePatchLedgerCodec.read(file))
        val json = JSONObject(file.readText())
        assertEquals("汉化补丁", json.getString("version"))
        assertEquals(0, json.getInt("id"))
        assertEquals(0, json.getInt("base"))
        val files = json.getJSONArray("files")
        assertEquals("Data/CG.afa", files.getJSONObject(0).getString("path"))
        assertTrue(files.getJSONObject(0).getBoolean("original"))
        // 标准部分严格保持 AliceHub 的形状：files[] 里只有 path 与 original
        assertEquals(setOf("path", "original"), files.getJSONObject(0).keys().asSequence().toSet())
        // 文件大小放在本应用私有的扩展键里，与 files 同序
        val sizes = json.getJSONObject("tyranor").getJSONArray("sizes")
        assertEquals(10L, sizes.getLong(0))
        assertEquals(-1L, sizes.getLong(1))
        assertEquals(1, record.replacedCount)
        assertEquals(1, record.addedCount)
    }

    @Test
    fun anUnsignedExtensionBlockIsIgnored() {
        // 手写或别的工具留下的 tyranor 块没有签名，不能当本应用写下的运行状态用：
        // 文件大小退回未知，名字退回标准字段里的 version
        val file = ledger()
        file.writeText(
            "{\"version\":\"Local archive\",\"id\":7,\"base\":3," +
                "\"files\":[{\"path\":\"a.ain\",\"original\":true}]," +
                "\"tyranor\":{\"name\":\"本地补丁\",\"state\":\"REMOVING\"}}",
        )

        val record = GamePatchLedgerCodec.read(file)!!
        assertEquals(-1L, record.files.single().size)
        assertEquals("Local archive", record.name)
        assertEquals(GamePatchState.INSTALLED, record.state)
    }

    @Test
    fun backslashesInRecordedPathsAreNormalized() {
        val file = ledger()
        file.writeText(
            "{\"version\":\"v\",\"id\":0,\"base\":0," +
                "\"files\":[{\"path\":\"Data\\\\CG.afa\",\"original\":true}]}",
        )

        assertEquals("Data/CG.afa", GamePatchLedgerCodec.read(file)!!.files.single().path)
    }

    @Test
    fun readsALedgerWrittenByAliceHub() {
        val file = ledger()
        file.writeText(
            """{"files":[{"path":"Data/CG.afa","original":true},{"path":"CHS.afa","original":false}],""" +
                """"version":"Local archive","id":7,"base":3}""",
        )

        val record = GamePatchLedgerCodec.read(file)!!
        assertEquals("Local archive", record.name)
        assertEquals(GamePatchState.INSTALLED, record.state)
        assertEquals(0L, record.installedAt)
        assertNull(record.createdDirs)
        assertEquals(7, record.id)
        assertEquals(3, record.base)
        assertEquals(2, record.files.size)
    }

    @Test
    fun missingLedgerMeansNoPatch() {
        assertNull(GamePatchLedgerCodec.read(ledger()))
    }

    @Test
    fun refusesAnUnreadableLedger() {
        val file = ledger()
        val broken = listOf(
            "not json",
            """{"files":{}}""",
            """{"files":[],"id":0}""",
            """{"files":[{"path":"../x","original":true}],"version":"v"}""",
            """{"files":[{"path":"a","original":"yes"}],"version":"v"}""",
        )
        broken.forEach { text ->
            file.writeText(text)
            try {
                GamePatchLedgerCodec.read(file)
                fail("expected LEDGER_CORRUPT for $text")
            } catch (expected: GamePatchException) {
                assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, expected.code)
            }
        }
    }

    @Test
    fun versionIsCutToWhatAliceHubCanReadWhileTheFullNameStaysInOurOwnKey() {
        val file = ledger()
        val longName = "补".repeat(100)
        GamePatchLedgerCodec.write(file, record(name = longName, version = longName))

        assertEquals(longName, GamePatchLedgerCodec.read(file)!!.name)
        // 它用 96 字节的缓冲保存版本串，超出部分在它那边会被截断
        val text = file.readText()
        assertTrue(JSONObject(text).getString("version").toByteArray(Charsets.UTF_8).size <= 95)
        // 标准字段在前、扩展键在后：它引擎侧那个手写解析器要先读到 files
        assertTrue(text.indexOf("\"files\"") < text.indexOf("\"tyranor\""))
    }

    @Test
    fun anUnreadablePrivateKeyFallsBackToTheAliceHubReading() {
        val file = ledger()
        file.writeText(
            """{"version":"v","id":1,"base":2,"files":[{"path":"a.ain","original":false}],"tyranor":"garbage"}""",
        )

        val record = GamePatchLedgerCodec.read(file)!!
        assertEquals("v", record.name)
        assertEquals(GamePatchState.INSTALLED, record.state)
        assertEquals(1, record.id)
        assertNull(record.createdDirs)
    }

    @Test
    fun aRecordLargerThanAliceHubCanReadIsRefused() {
        val file = ledger()
        // AliceHub 的账本上限是 1 MiB（mods.h 的 MODS_MAX_MANIFEST）：写更大的记录，它就读不回来
        val manyFiles = (0 until 3000).map {
            GamePatchFile("a".repeat(200) + "/" + "b".repeat(200) + "/$it.ald", false, 0)
        }
        val long = GamePatchRecord(
            name = "big",
            version = "big",
            id = 0,
            base = 0,
            installedAt = 1L,
            state = GamePatchState.INSTALLED,
            files = manyFiles,
            createdDirs = emptyList(),
            totalBytes = 0,
        )

        val failure = try {
            GamePatchLedgerCodec.write(file, long)
            null
        } catch (expected: GamePatchException) {
            expected
        }
        assertEquals(GamePatchErrorCode.PATCH_TOO_MANY_FILES, failure?.code)
        // 拒绝时要一个字节都不留下，否则下次进入会被当成损坏的记录
        assertFalse(file.exists())
    }

    @Test
    fun writingNullRemovesTheLedger() {
        val file = ledger()
        GamePatchLedgerCodec.write(file, record(name = "a", version = "a"))
        GamePatchLedgerCodec.write(file, null)
        assertFalse(file.exists())
        assertNull(GamePatchLedgerCodec.read(file))
    }

    @Test
    fun staleExtensionKeysAreIgnoredOnceTheStandardPartChanges() {
        // AliceHub 卸载并换装另一份补丁时会重写账本、保留未知键：陈旧的 tyranor.state 不能当当前状态用
        val record = GamePatchRecord(
            name = "ours",
            version = "ours",
            id = 0,
            base = 0,
            installedAt = 1L,
            state = GamePatchState.REMOVING,
            files = listOf(GamePatchFile("CHS.TBL", false, 3)),
            createdDirs = emptyList(),
            totalBytes = 3,
        )
        val file = File(temporary.root, GamePatchPaths.LEDGER_FILE)
        GamePatchLedgerCodec.write(file, record)
        assertEquals(GamePatchState.REMOVING, GamePatchLedgerCodec.read(file)!!.state)

        // AliceHub 换成了另一个补丁，它保留了 tyranor 键
        val rewritten = file.readText().replace("\"version\":\"ours\"", "\"version\":\"theirs\"")
        file.writeText(rewritten)

        val read = GamePatchLedgerCodec.read(file)!!
        assertEquals("theirs", read.name)
        // 状态退回 AliceHub 记录的默认值：那份补丁不是我们装到一半的那份
        assertEquals(GamePatchState.INSTALLED, read.state)
        assertNull(read.createdDirs)
    }

    private fun ledger(): File = File(temporary.newFolder("game"), GamePatchPaths.LEDGER_FILE)

    @Test
    fun aLedgerPathOccupiedByADirectoryKeepsTheRecoveryMaterial() {
        // 安装中断后账本路径若被目录占住，read 返回 null 会让管理页按「未安装」删掉进度日志，
        // 原文件只剩 .vanilla.bak 却没人知道要还原。必须报类型化错误。
        val file = ledger()
        assertTrue(file.mkdirs())
        val failure = assertThrows(GamePatchException::class.java) { GamePatchLedgerCodec.read(file) }
        assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, failure.code)
    }

    @Test
    fun aSignedExtensionWithAnUnknownStateIsRefused() {
        // state 不在签名覆盖范围内：改写它后签名仍然有效，读的时候不能退回 INSTALLED，
        // 否则中断的安装会被当成装好了，回滚被跳过。
        val file = ledger()
        GamePatchLedgerCodec.write(file, record("patch.zip", "patch.zip"))
        val rewritten = file.readText().replace("\"INSTALLED\"", "\"SOMETHING_ELSE\"")
        assertTrue(rewritten.contains("SOMETHING_ELSE"))
        file.writeText(rewritten)
        val failure = assertThrows(GamePatchException::class.java) { GamePatchLedgerCodec.read(file) }
        assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, failure.code)
    }

    @Test
    fun aManifestListingTheBackupOfAnotherEntryIsRefused() {
        // 外部账本可以把某个原文件的 .vanilla.bak 也列为新增项：卸载会先删备份再报 BACKUP_MISSING，
        // 原件永久丢失。这种清单在读取阶段就拒绝。
        val file = ledger()
        file.writeText(
            """{"files":[{"path":"Data/CG.afa","original":true},""" +
                """{"path":"Data/CG.afa.vanilla.bak","original":false}],"version":"v","id":0,"base":0}""",
        )
        val failure = assertThrows(GamePatchException::class.java) { GamePatchLedgerCodec.read(file) }
        assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, failure.code)
    }

    @Test
    fun aManifestTargetingTheLedgerOrJournalIsRefused() {
        // 账本与进度日志是还原依据本身，不能同时作为补丁落点（即使外部账本这么写）。
        listOf(GamePatchPaths.LEDGER_FILE, GamePatchPaths.JOURNAL_FILE).forEachIndexed { index, reserved ->
            val file = File(temporary.newFolder("game-$index"), GamePatchPaths.LEDGER_FILE)
            file.writeText(
                """{"files":[{"path":"${reserved}","original":false}],"version":"v","id":0,"base":0}""",
            )
            val failure = assertThrows(GamePatchException::class.java) { GamePatchLedgerCodec.read(file) }
            assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, failure.code)
        }
    }

    @Test
    fun aManifestWhoseEntriesResolveToTheSameFileIsRefused() {
        // `I.afa` 与 `ı.afa` 在落点解析（equals ignoreCase）里是同一个文件：
        // 卸载会先还原原件、再按「新增」把刚还原的原件删掉。读取阶段就拒绝。
        val file = ledger()
        file.writeText(
            """{"files":[{"path":"I.afa","original":true},""" +
                """{"path":"\u0131.afa","original":false}],"version":"v","id":0,"base":0}""",
        )
        val failure = assertThrows(GamePatchException::class.java) { GamePatchLedgerCodec.read(file) }
        assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, failure.code)
    }

    @Test
    fun aCorruptCreatedDirsFieldIsNotTreatedAsAnExternalLedger() {
        // 扩展里有 createdDirs 却不是数组时若读成 null，卸载会走 AliceHub 那一套清理（删空父目录），
        // 把本应用记录过的、原本就存在的目录也删掉。
        val file = ledger()
        GamePatchLedgerCodec.write(file, record("patch.zip", "patch.zip"))
        val rewritten = file.readText().replace("\"createdDirs\":[]", "\"createdDirs\":\"broken\"")
        assertTrue(rewritten.contains("\"createdDirs\":\"broken\""))
        file.writeText(rewritten)
        val failure = assertThrows(GamePatchException::class.java) { GamePatchLedgerCodec.read(file) }
        assertEquals(GamePatchErrorCode.LEDGER_CORRUPT, failure.code)
    }

    private fun record(name: String, version: String) = GamePatchRecord(
        name = name,
        version = version,
        id = 0,
        base = 0,
        installedAt = 1L,
        state = GamePatchState.INSTALLED,
        files = emptyList(),
        createdDirs = emptyList(),
        totalBytes = 0,
    )
}
