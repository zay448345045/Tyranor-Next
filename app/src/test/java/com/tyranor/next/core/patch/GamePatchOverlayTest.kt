package com.tyranor.next.core.patch

import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_INVALID
import com.tyranor.next.core.patch.GamePatchErrorCode.BACKUP_EXISTS
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.unpack.ArchiveIllegalNameException
import com.tyranor.next.core.patch.GamePatchErrorCode.BACKUP_MISSING
import com.tyranor.next.core.patch.GamePatchErrorCode.IO
import com.tyranor.next.core.patch.GamePatchErrorCode.LEDGER_CORRUPT
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_CONFLICT
import com.tyranor.next.core.patch.GamePatchErrorCode.PATH_BLOCKED
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_NAME_ILLEGAL
import com.tyranor.next.core.patch.GamePatchErrorCode.PROTECTED_TARGET
import com.tyranor.next.core.patch.GamePatchErrorCode.RECOVERY_FAILED
import com.tyranor.next.core.patch.GamePatchErrorCode.TARGET_IS_DIRECTORY
import com.tyranor.next.core.patch.GamePatchErrorCode.TARGET_CHANGED
import com.tyranor.next.core.patch.GamePatchErrorCode.UNSAFE_PATH
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files

class GamePatchOverlayTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private lateinit var game: File
    private lateinit var overlay: GamePatchOverlay
    private val ledgerFile get() = File(game, GamePatchPaths.LEDGER_FILE)
    /** 与 Service 传入的一致：System35 档案。落点复查与受保护路径规则都依赖它。 */
    private val profile = GamePatchProfiles.forEngine(EngineType.XSYS35)!!

    @Before
    fun setUp() {
        game = temporary.newFolder("game")
        File(game, "Data").mkdirs()
        File(game, "Data/CG.afa").writeText("original cg")
        File(game, "Rance10.ain").writeBytes(byteArrayOf(1, 2, 3, 4))
        overlay = GamePatchOverlay(game, profile)
    }

    @Test
    fun anExternalLedgerCannotDodgeTheProtectedCheckWithAUnicodeAlias() {
        // `ſavedata`（U+017F 开头）在 `equals(ignoreCase = true)` 下等于 `savedata`，
        // 磁盘解析会把它对齐到真实目录。按账本原文小写比较会被绕过，必须按解析后的路径判定。
        File(game, "savedata").mkdirs()
        File(game, "savedata/x.ald").writeText("user data")
        writeLedger(
            GamePatchState.INSTALLED,
            listOf(GamePatchFile("\u017Favedata/x.ald", false, 9)),
            createdDirs = emptyList(),
        )

        // detail 用账本里的写法：用户在记录里看到的就是它
        assertEquals("\u017Favedata/x.ald", assertCode(PROTECTED_TARGET) { overlay.uninstall() }.detail)
        assertEquals("user data", File(game, "savedata/x.ald").readText())
    }

    @Test
    fun aProtectedPathRecordedAsAnOverwrittenOriginalIsStillRestorable() {
        // `original = true` 的动作是「删补丁内容、把备份改回原名」，拒绝它只会把用户原件
        // 永久留在 `.vanilla.bak` 下。受保护复查只针对「新增」条目。
        writeLedger(
            GamePatchState.INSTALLED,
            listOf(GamePatchFile("Data/game.sav", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/game.sav.vanilla.bak").writeText("original save")
        File(game, "Data/game.sav").writeText("patched")

        overlay.uninstall()

        assertEquals("original save", File(game, "Data/game.sav").readText())
        assertFalse(File(game, "Data/game.sav.vanilla.bak").exists())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun anchorResourcesUnderADataDirectoryStillInstall() {
        // 受保护复查不能误伤正常资源：`.bgi`/`.wai`/`.fnl` 都是 anchor，且不在排除清单里。
        val plan = overlay.plan(source("Data/x.bgi" to "a", "Data/y.wai" to "b", "Data/z.fnl" to "c"))
        assertEquals(3, plan.files.size)
    }

    @Test
    fun aTargetIdentityLineDoesNotBecomeTheFilesFarthestStep() {
        // `T` 行的载荷带制表符；它必须被显式排除，不能靠「路径段校验失败」侥幸丢掉。
        // 一旦进入步骤表，它会以更高 rank 覆盖 `W`，让回滚走错分支。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("CHS.TBL", false, 3)),
            createdDirs = emptyList(),
        )
        File(game, "CHS.TBL").writeText("tbl")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "P CHS.TBL\nW CHS.TBL\nT CHS.TBL\t-\t-\n",
        )

        val overview = overlay.open()

        // `W` 分支会把新增文件删掉；若被 `T` 覆盖成非 P/W 步骤，这里会保留文件
        assertTrue(overview.recovered)
        assertFalse(File(game, "CHS.TBL").exists())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun aResolvedTargetThatHitsTheProtectedListIsRefusedBeforeConfirmation() {
        // 来源名过滤按包内相对路径判定，磁盘解析会按真实大小写/Unicode 等价类对齐。
        // 解析后的落点若落进受保护清单（这里是 `.sav` 与 `savedata/`），必须预演阶段就拒绝，
        // 不能等到写盘时才备份并覆盖用户存档。
        assertCode(UNSAFE_PATH) { overlay.plan(source("SaveData/game.sav" to "x")) }
        assertCode(UNSAFE_PATH) { overlay.plan(source("SaveData/extra.ald" to "x")) }
        // 关键对照：`slot.ſav`（U+017F）本身不命中 `.sav` 后缀规则，只有解析到磁盘上的
        // `slot.sav` 之后才命中。若预演错误地只检查 `entry.path`，这条会漏过。
        File(game, "Data/slot.sav").writeText("user save")
        assertCode(UNSAFE_PATH) { overlay.plan(source("Data/slot.\u017Fav" to "x")) }
        // 对照：同样在数据目录下、但不在排除清单里的资源仍然可以装（`data/` 只是外壳剥离用的目录名）
        assertTrue(overlay.plan(source("Data/extra.ald" to "x")).files.isNotEmpty())
    }

    @Test
    fun anExternalLedgerListingAProtectedTargetIsRefusedOnUninstall() {
        // AliceHub 写的账本没有 tyranor 扩展，读取层只校验结构，不排除存档。
        // 显式卸载必须自己再跑一遍受保护路径规则，否则会把标成「新增」的存档删掉。
        File(game, "Data/save.sav").writeText("user save")
        writeLedger(
            GamePatchState.INSTALLED,
            listOf(GamePatchFile("Data/save.sav", false, 9), GamePatchFile("saveData/x.ald", false, 1)),
            createdDirs = emptyList(),
        )

        assertCode(PROTECTED_TARGET) { overlay.uninstall() }
        // 拒绝发生在动文件之前：存档原样保留，账本仍在
        assertEquals("user save", File(game, "Data/save.sav").readText())
        assertEquals(GamePatchState.INSTALLED, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun aFileThatAppearsDuringTheCopyIsNotReplacedAndSurvivesARestart() {
        // 复制期间（条目 open 的瞬间）往落点放文件：提交用独占创建，必然失败且不覆盖它。
        // 之后再开一次（模拟进程被杀后重新进页），日志里的 `X` 行必须继续阻止回滚删它。
        val original = File(game, "Data/CG.afa").readText()
        val source = GamePatchSource(
            "patch.zip",
            listOf(
                GamePatchFileEntry("Data/CG.afa", 7L) {
                    File(game, "Data/CG.afa").writeText("late file")
                    "patched".byteInputStream()
                },
            ),
            0,
        )

        assertCode(TARGET_CHANGED) { overlay.install(overlay.plan(source)) }
        assertEquals("late file", File(game, "Data/CG.afa").readText())
        assertEquals(original, File(game, "Data/CG.afa.vanilla.bak").readText())

        val overview = GamePatchOverlay(game, profile).open()
        assertFalse(overview.recovered)
        assertEquals(TARGET_CHANGED, overview.recoveryError!!.code)
        assertEquals("late file", File(game, "Data/CG.afa").readText())
        assertEquals(original, File(game, "Data/CG.afa.vanilla.bak").readText())
        assertEquals(GamePatchState.INSTALLING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun aRefusedCommitKeepsTheLateFileInsteadOfDeletingItOnRollback() {
        // 提交被拒时日志写入 `X`：回滚必须跳过这条路径。
        // 这里直接构造现场（备份已就位、落点被后来文件占住、日志有 B/W/X），
        // 验证的是**跨次打开**也会保留——只记内存标记在重启后就失效了。
        val original = "original cg"
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, original.length.toLong())),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText(original)
        File(game, "Data/CG.afa").writeText("late file")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "B Data/CG.afa\nW Data/CG.afa\nX Data/CG.afa\n",
        )

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(TARGET_CHANGED, overview.recoveryError!!.code)
        assertEquals("late file", File(game, "Data/CG.afa").readText())
        assertEquals(original, File(game, "Data/CG.afa.vanilla.bak").readText())
        assertEquals(GamePatchState.INSTALLING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }
    @Test
    fun aCorruptedTargetIdentityLineKeepsTheFileInsteadOfRegisteringIt() {
        // `T` 行存在但数字损坏：这是「已登记、不可读」，不能当成未登记去重新登记并删除。
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, "Data/CG.afa").writeText("someone else")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("T Data/CG.afa\tnotanumber\t0\nR Data/CG.afa\n")

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(RECOVERY_FAILED, overview.recoveryError!!.code)
        assertEquals("someone else", File(game, "Data/CG.afa").readText())
        assertEquals("original cg", File(game, "Data/CG.afa.vanilla.bak").readText())
    }

    @Test
    fun aSameSizeAndMtimeReplacementIsStillRecognisedAsSomebodyElsesFile() {
        // 只比字节数与 mtime 不足以证明「这就是旧目标」：同一秒内等长改写会得到相同元数据。
        // `T` 行多记一列内容指纹，恢复时必须比对它。
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        // 落点上是别人的文件，与被删的旧目标等长，mtime 也一样
        File(game, "Data/CG.afa").writeText("AAAAAAAAAAA")
        val stamp = java.nio.file.Files.getLastModifiedTime(File(game, "Data/CG.afa").toPath()).toMillis()
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "T Data/CG.afa\t11\t$stamp\t" + "0".repeat(64) + "\nR Data/CG.afa\n",
        )

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(TARGET_CHANGED, overview.recoveryError!!.code)
        assertEquals("AAAAAAAAAAA", File(game, "Data/CG.afa").readText())
    }

    @Test
    fun aPlaceholderThatAppearedAfterTheTargetWasDeletedIsLeftAloneAcrossTwoOpens() {
        // 日志只有 T（还原开始时该落点没有文件），随后中断。用户在原位放了东西：
        // 两次进入管理页都必须拒绝删除它，并保留账本与日志。
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("T Data/CG.afa\t-\t-\nR Data/CG.afa\n")
        File(game, "Data/CG.afa").writeText("later file")

        repeat(2) { attempt ->
            val overview = overlay.open()
            assertFalse("attempt $attempt", overview.recovered)
            assertEquals("attempt $attempt", TARGET_CHANGED, overview.recoveryError!!.code)
            assertEquals("attempt $attempt", "later file", File(game, "Data/CG.afa").readText())
            assertEquals("attempt $attempt", GamePatchState.REMOVING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
            assertTrue("attempt $attempt", File(game, GamePatchPaths.JOURNAL_FILE).isFile)
            assertTrue("attempt $attempt", File(game, "Data/CG.afa.vanilla.bak").isFile)
        }
    }

    @Test
    fun anInterruptedReservationIsCleanedUpInsteadOfBeingTakenAsAnOriginal() {
        // 进程在「独占占位完成、W 尚未写入」之间退出：落点会留下一个 0 字节文件。
        // 靠日志里的占位登记认出它是本次留下的，回滚要清掉，不能留给下次预演当成原文件。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("CHS.TBL", false, 0)),
            createdDirs = emptyList(),
        )
        File(game, "CHS.TBL").writeText("")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("P CHS.TBL\n")

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.record)
        assertFalse(File(game, "CHS.TBL").exists())
    }

    @Test
    fun aMalformedRestoredIdentityLineDoesNotCountAsRestored() {
        // F 行缺列 / 非数字时不能当成「已还原」的证据：那会让回滚把仍在落点上的补丁
        // 当成原件，从而清掉账本。这里断言它退化为「无法确认、保留记录」。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa").writeText("patched")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "B Data/CG.afa\nW Data/CG.afa\nF Data/CG.afa\tnotanumber\t0\nR Data/CG.afa\n",
        )

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(BACKUP_MISSING, overview.recoveryError!!.code)
        assertEquals(GamePatchState.INSTALLING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun aRestoreRefusesToDeleteAFileThatTookThePathAfterTheOldTargetWasRemoved() {
        // 还原是「先删目标、再把备份改名回来」。两步之间中断后，用户可能在空位放进自己的文件：
        // 它有没自己的备份，恢复不能因为「备份还在」就把它删掉。
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        // 旧目标（补丁内容）身份已登记，随后被删除，用户放了同长度的自有文件
        val oldSize = "patched".length
        val oldMtime = 1_700_000_000_000L
        File(game, "Data/CG.afa").writeText("my file")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "T Data/CG.afa\t$oldSize\t$oldMtime\nR Data/CG.afa\n",
        )

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(TARGET_CHANGED, overview.recoveryError!!.code)
        // 后来者的文件必须原样保留，账本与日志也不能被清掉
        assertEquals("my file", File(game, "Data/CG.afa").readText())
        assertEquals(GamePatchState.REMOVING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun aRestoreStillProceedsWhenTheTargetIsTheSameOldOne() {
        // 对照：落点仍是当初登记的那个旧目标（身份一致），恢复必须正常删掉它并搬回原件。
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, "Data/CG.afa").writeText("patched")
        val size = File(game, "Data/CG.afa").length()
        val mtime = java.nio.file.Files.getLastModifiedTime(File(game, "Data/CG.afa").toPath()).toMillis()
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "T Data/CG.afa\t$size\t$mtime\nR Data/CG.afa\n",
        )

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.recoveryError)
        assertEquals("original cg", File(game, "Data/CG.afa").readText())
        assertFalse(File(game, "Data/CG.afa.vanilla.bak").exists())
    }

    @Test
    fun anInstallRollbackInterruptedAgainAfterRestoringResumesFromTheJournal() {
        // 回滚把原件搬回之后、账本清除之前再次中断：日志里只有 F 与 R，没有内存指纹。
        // 仅凭「落点是普通文件」无法区分「已还原」与「补丁还在」，必须靠 F 记录认账。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        val restored = File(game, "Data/CG.afa.vanilla.bak").apply { writeText("original cg") }
        val mtime = java.nio.file.Files.getLastModifiedTime(restored.toPath()).toMillis()
        val size = restored.length()
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "B Data/CG.afa\nW Data/CG.afa\nF Data/CG.afa\t$size\t$mtime\nR Data/CG.afa\n",
        )
        assertTrue(File(game, "Data/CG.afa").delete())
        assertTrue(restored.renameTo(File(game, "Data/CG.afa")))
        java.nio.file.Files.setLastModifiedTime(
            File(game, "Data/CG.afa").toPath(),
            java.nio.file.attribute.FileTime.fromMillis(mtime),
        )

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.recoveryError)
        assertNull(overview.record)
        assertEquals("original cg", File(game, "Data/CG.afa").readText())
    }

    @Test
    fun installRefusesAnEntryWhoseBytesDoNotMatchItsRecordedCrc() {
        // 长度一致但内容被改过的条目：不比对 CRC 就会把损坏的资源写进游戏目录并报安装成功。
        val before = snapshot()
        val failure = assertThrows(GamePatchException::class.java) {
            overlay.install(overlay.plan(forgedCrcSource("CHS.TBL", "tbl", forgedCrc = 0xDEADBEEFL)))
        }
        assertEquals(ARCHIVE_INVALID, failure.code)
        assertEquals(before, snapshot())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun installReplacesAndAddsThenUninstallRestoresByteForByte() {
        val before = snapshot()
        val plan = overlay.plan(source("Data/CG.afa" to "patched", "CHS.TBL" to "tbl", "New/x.ald" to "xxx"))

        assertEquals(listOf(true, false, false), plan.files.map { it.file.original })
        assertEquals(13L, plan.totalBytes)
        val record = overlay.install(plan)
        // 安装成功必须意味着记录已经是 INSTALLED：否则下次进入会被当成中断的安装回滚掉
        assertEquals(GamePatchState.INSTALLED, GamePatchLedgerCodec.read(ledgerFile)!!.state)

        assertEquals(GamePatchState.INSTALLED, record.state)
        assertEquals("patch.zip", record.name)
        assertEquals(1, record.replacedCount)
        assertEquals(2, record.addedCount)
        assertEquals("patched", File(game, "Data/CG.afa").readText())
        assertEquals("original cg", File(game, "Data/CG.afa.vanilla.bak").readText())
        assertEquals(listOf("New"), record.createdDirs)
        assertEquals(GamePatchState.INSTALLED, GamePatchLedgerCodec.read(ledgerFile)!!.state)

        assertEquals(record, overlay.uninstall())
        assertEquals(before, snapshot())
        assertFalse(File(game, "New").exists())
    }

    @Test
    fun allowsA255ByteNewFilenameWithoutProbingAnImpossibleBackupName() {
        val name = "a".repeat(251) + ".afa"
        val plan = overlay.plan(source(name to "payload"))
        val installed = overlay.install(plan)
        assertTrue(File(game, name).isFile)
        assertEquals(installed, overlay.uninstall())
        assertFalse(File(game, name).exists())
    }

    @Test
    fun targetsFollowTheCasingOnDisk() {
        // 大小写不敏感的文件系统上，「已存在的文件」才按磁盘上的名字命中。
        // 大小写敏感的 Linux CI 上这条整段跳过，那里只由 GamePatchPathsTest 的纯函数用例覆盖
        assumeTrue(File(game, "data/cg.afa").isFile)

        val record = overlay.install(overlay.plan(source("data/cg.afa" to "patched", "DATA/extra.ald" to "x")))

        assertEquals(listOf("Data/CG.afa", "Data/extra.ald"), record.files.map { it.path })
        overlay.uninstall()
        assertTrue(File(game, "Data").isDirectory)
    }

    @Test
    fun foldersThatExistedBeforeThePatchSurviveTheUninstall() {
        File(game, "Empty").mkdirs()

        overlay.install(overlay.plan(source("Empty/x.ald" to "x")))

        assertTrue(overlay.uninstall().createdDirs!!.isEmpty())
        assertTrue(File(game, "Empty").isDirectory)
    }

    @Test
    fun planRefusesASecondOverlay() {
        overlay.install(overlay.plan(source("CHS.TBL" to "a")))

        assertEquals("patch.zip", assertCode(PATCH_CONFLICT) { overlay.plan(source("CHS.TBL" to "b")) }.detail)
        // install 自己也必须拒绝：plan 抛错那条路证明不了安装入口的预检，因为 plan 根本没走完
        val second = source("x.ald" to "c")
        runCatching { overlay.plan(second) }
        assertCode(PATCH_CONFLICT) { overlay.install(overlay.plan(second)) }
    }

    @Test
    fun planFindsAFileFolderClashEvenWhenLowercasingChangesLength() {
        // `İ` 在小写后变成两个码元；用大写后的下标去截原路径会越界。这里断言走的是类型化冲突。
        val name = "\u0130\u0130\u0130\u0130\u0130\u0130\u0130\u0130.afa"
        assertEquals(name, assertCode(TARGET_IS_DIRECTORY) {
            overlay.plan(source(name to "x", "$name/x.afa" to "y"))
        }.detail)
    }

    @Test
    fun planRefusesALeftoverBackupEvenWhenTheTargetItselfIsGone() {
        // 安装中断后原文件可能已被改名成 `.vanilla.bak`、落点变空。按「新增」处理会绕过备份检查，
        // 装完再卸载只会删掉补丁文件，原文件再也回不到原名。
        File(game, "Data/gone.afa.vanilla.bak").writeText("original bytes")
        assertEquals("Data/gone.afa", assertCode(BACKUP_EXISTS) {
            overlay.plan(source("Data/gone.afa" to "x"))
        }.detail)
    }

    @Test
    fun forgetKeepsTheOnlyBackupAndPlanFailsClosedOnLeftover() {
        File(game, "Data/extra.afa").writeText("patched by someone")
        File(game, "Data/extra.afa.vanilla.bak").writeText("leftover")
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/extra.afa", original = true, size = 7)),
            createdDirs = emptyList(),
        )
        overlay.forget()
        // forget 只清账本，不删可能是唯一原件的备份；之后若有残留备份，安装明确 fail closed。
        assertTrue(File(game, "Data/extra.afa.vanilla.bak").exists())
        assertEquals("Data/extra.afa", assertCode(BACKUP_EXISTS) {
            overlay.plan(source("Data/extra.afa" to "x"))
        }.detail)

        File(game, "CHS.TBL").mkdir()
        assertEquals("CHS.TBL", assertCode(TARGET_IS_DIRECTORY) { overlay.plan(source("CHS.TBL" to "x")) }.detail)
        File(game, "CHS.TBL").delete()

        File(game, "New").writeText("a file where a folder should be")
        assertEquals("New/x.ald", assertCode(PATH_BLOCKED) { overlay.plan(source("New/x.ald" to "x")) }.detail)
    }

    @Test
    fun planRefusesAPathThatIsBothAFileAndAFolder() {
        // 同一个包里既有 CHS.TBL 又有 CHS.TBL/x.ald：写到一半必然失败，预演阶段就该拒绝
        assertEquals(
            "CHS.TBL",
            assertCode(TARGET_IS_DIRECTORY) { overlay.plan(source("CHS.TBL" to "tbl", "CHS.TBL/x.ald" to "x")) }.detail,
        )
        assertEquals(
            "CHS.TBL",
            assertCode(TARGET_IS_DIRECTORY) { overlay.plan(source("CHS.TBL/x.ald" to "x", "CHS.TBL" to "tbl")) }.detail,
        )
        assertFalse(File(game, "CHS.TBL").exists())
    }


    @Test
    fun planRefusesUnsafeAndRepeatedPaths() {
        assertCode(UNSAFE_PATH) { overlay.plan(source("../x.afa" to "x")) }
        assertCode(ARCHIVE_INVALID) { overlay.plan(source("CHS.TBL" to "a", "chs.tbl" to "b")) }
        // 只差 `ı`(U+0131) 与 `i` 的两个条目在磁盘解析里是同一个文件（matchExisting 用
        // equals(ignoreCase = true)），预演必须按同一规则拒绝，不能等到安装阶段才冲突回滚。
        assertCode(ARCHIVE_INVALID) { overlay.plan(source("I.afa" to "a", "\u0131.afa" to "b")) }
    }

    @Test
    fun aFailedInstallRollsBackEverything() {
        val before = snapshot()
        val source = GamePatchSource(
            "patch.zip",
            listOf(
                entry("Data/CG.afa", "patched"),
                entry("Rance10.ain", "patched ain"),
                GamePatchFileEntry("CHS.TBL", 3) { throw IOException("disk gone") },
                entry("New/x.ald", "xxx"),
            ),
            0,
        )

        assertCode(IO) { overlay.install(overlay.plan(source)) }

        assertEquals(before, snapshot())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun anEntryThatWritesMoreThanItDeclaredStopsImmediately() {
        val before = snapshot()
        // 压缩包可以谎报一个小体积再解出更多字节，写到一半就要停
        val source = GamePatchSource("patch.zip", listOf(GamePatchFileEntry("CHS.TBL", 3) { "0123456789".byteInputStream() }), 0)

        assertCode(ARCHIVE_INVALID) { overlay.install(overlay.plan(source)) }

        assertEquals(before, snapshot())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun aStaleJournalEntryForANewFileDoesNotStopItFromBeingRemoved() {
        overlay.install(overlay.plan(source("CHS.TBL" to "tbl")))
        // 日志是上一轮留下的：这条路在当前记录里是「新增文件」，不能按「原文件已续做」跳过
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("R CHS.TBL\n")
        val record = GamePatchLedgerCodec.read(ledgerFile)!!
        GamePatchLedgerCodec.write(ledgerFile, record.copy(state = GamePatchState.REMOVING))

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertFalse(File(game, "CHS.TBL").exists())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun aShortReadRollsBackTheInstall() {
        val before = snapshot()
        val source = GamePatchSource("patch.zip", listOf(GamePatchFileEntry("Data/CG.afa", 99) { "patched".byteInputStream() }), 0)

        assertCode(ARCHIVE_INVALID) { overlay.install(overlay.plan(source)) }

        assertEquals(before, snapshot())
    }

    @Test
    fun aCancelledInstallRollsBackWhatWasAlreadyWritten() {
        val before = snapshot()
        var checks = 0

        try {
            overlay.install(
                overlay.plan(source("Data/CG.afa" to "patched", "Rance10.ain" to "patched ain", "CHS.TBL" to "tbl")),
                isCancelled = { ++checks > 1 },
            )
            fail("expected cancellation")
        } catch (expected: CancellationException) {
            // 取消原样向上传播，已写的文件先回滚完
        }

        assertEquals(before, snapshot())
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun anInterruptedInstallIsRolledBackWhenThePageOpens() {
        val before = snapshot()
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7), GamePatchFile("Rance10.ain", true, 11), GamePatchFile("CHS.TBL", false, 3)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, "Data/CG.afa").writeText("patched")
        // Rance10.ain 只走到「已备份」这一步：原文件已改名成备份，落点空着
        File(game, "Rance10.ain.vanilla.bak").writeBytes(byteArrayOf(1, 2, 3, 4))
        File(game, "Rance10.ain").delete()
        File(game, "Data/.tyranor-patch-1.tyranor.tmp").writeText("half written")
        // 上次写完第一个文件、第二个刚备份完还没写进去的时候断了
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("B Data/CG.afa\nW Data/CG.afa\nB Rance10.ain\n")

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.record)
        assertNull(overview.recoveryError)
        assertEquals(before, snapshot())
    }

    @Test
    fun aTwiceInterruptedInstallRollbackStillFinishes() {
        val before = snapshot()
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7), GamePatchFile("Rance10.ain", true, 11)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa").writeText("patched")
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        // ain 的中断点在「改名已完成、补丁内容还没写」，所以落点是空的；备份里是原件。
        // 落点若被占用，新规则会拒绝覆盖（见上一条用例），续做就不再成立。
        File(game, "Rance10.ain.vanilla.bak").writeBytes(byteArrayOf(1, 2, 3, 4))
        assertTrue(File(game, "Rance10.ain").delete())
        // 第一次回滚把 CG.afa 还原完就把进程杀了：日志随之记到 F（原件身份）与 R。
        // F 是跨进程判断「这个路径确实还原过」的唯一依据，缺了它续做只能报备份丢失。
        val restored = File(game, "Data/CG.afa.vanilla.bak")
        val restoredMtime = java.nio.file.Files.getLastModifiedTime(restored.toPath()).toMillis()
        val restoredSize = restored.length()
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "B Data/CG.afa\nW Data/CG.afa\nF Data/CG.afa\t$restoredSize\t$restoredMtime\nR Data/CG.afa\nB Rance10.ain\n",
        )
        assertTrue(File(game, "Data/CG.afa").delete())
        assertTrue(restored.renameTo(File(game, "Data/CG.afa")))
        java.nio.file.Files.setLastModifiedTime(
            File(game, "Data/CG.afa").toPath(),
            java.nio.file.attribute.FileTime.fromMillis(restoredMtime),
        )
        assertFalse(restored.exists())
        assertEquals("original cg", File(game, "Data/CG.afa").readText())

        // 第二次回滚必须能继续把 Rance10.ain 也还原：不能把「R 且备份不在」当成外部删除
        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.record)
        assertNull(overview.recoveryError)
        assertEquals(before, snapshot())
    }

    @Test
    fun anInterruptedInstallLeavesFilesItNeverTouchedAlone() {
        // 记录是在动文件之前写好的，它列着全部文件；中断可能发生在第一个文件之前，
        // 那些路径上现在是用户自己的文件，回滚不能按记录删
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("CHS.TBL", false, 3), GamePatchFile("New/x.ald", false, 1)),
            createdDirs = emptyList(),
        )
        // 真实流程在动文件之前就建好了空日志（journalReset）；这里必须同样存在，
        // 否则「中间状态缺日志」会被判成恢复依据丢失。
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("")
        File(game, "CHS.TBL").writeText("user data")

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.record)
        assertEquals("user data", File(game, "CHS.TBL").readText())
    }

    @Test
    fun anInstallRollbackReportsWhenBothTheOriginalAndItsBackupAreGone() {
        // 日志只走到 B、落点与备份都不在了：原件已经丢失，不能当作「还没开始备份」跳过，
        // 否则记录被删、用户再也看不到这条待处理安装。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        // 日志记到 B 之后进程消失：原文件已被改名搬走，随后备份也被外部删掉
        assertTrue(File(game, "Data/CG.afa").delete())
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("B Data/CG.afa\n")

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(BACKUP_MISSING, overview.recoveryError!!.code)
        assertEquals(GamePatchState.INSTALLING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun aResumedUninstallRefusesADirectorySittingAtTheBackupPath() {
        // 中断期间备份路径被换成目录：续做不能把目录搬到落点上再删账本，那会把原文件路径变成目录。
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa").writeText("patched")
        File(game, "Data/CG.afa.vanilla.bak").mkdirs()
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("R Data/CG.afa\n")

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(BACKUP_MISSING, overview.recoveryError!!.code)
        assertEquals(GamePatchState.REMOVING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
        assertEquals("patched", File(game, "Data/CG.afa").readText())
    }

    @Test
    fun anInterruptedInstallAfterTheBackupPutsTheOriginalBack() {
        // 覆盖原文件的中断点：备份已就位（说明原件已被改名移走）、补丁内容还没写，落点为空。
        // 回滚只做「把备份改回去」。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        assertTrue(File(game, "Data/CG.afa").delete())
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("B Data/CG.afa\n")

        overlay.open()

        assertEquals("original cg", File(game, "Data/CG.afa").readText())
        assertFalse(File(game, "Data/CG.afa.vanilla.bak").exists())
    }

    @Test
    fun anInterruptedInstallAfterTheBackupDoesNotOverwriteAFileThatTookThePlace() {
        // 备份存在就说明原件已被改名移走，所以落点上此刻的文件不可能是原件——
        // 是中断期间别人放进去的。回滚不能删掉它再覆盖，必须保留并报冲突。
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, "Data/CG.afa").writeText("user edited")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("B Data/CG.afa\n")

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(TARGET_CHANGED, overview.recoveryError!!.code)
        // 三方都保留：后来文件、原件备份、安装记录
        assertEquals("user edited", File(game, "Data/CG.afa").readText())
        assertEquals("original cg", File(game, "Data/CG.afa.vanilla.bak").readText())
        assertEquals(GamePatchState.INSTALLING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun anInstallRollbackReportsABackupThatVanishedAfterTheOriginalWasMoved() {
        // 日志走到 W 就说明改名已经发生过：此时备份不在只能是被外部删掉，
        // 静默跳过等于「记录删了、补丁还在、再也卸不掉」，必须报出来留住记录
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa").writeText("patched")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("B Data/CG.afa\nW Data/CG.afa\n")

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(BACKUP_MISSING, overview.recoveryError!!.code)
        assertEquals(GamePatchState.INSTALLING, overview.record!!.state)
        // 收不了尾时不能把记录删掉：那是用户唯一的还原依据
        assertEquals(GamePatchState.INSTALLING, GamePatchLedgerCodec.read(ledgerFile)!!.state)
    }

    @Test
    fun openingReadOnlyLeavesAnInterruptedInstallInPlace() {
        // 游戏正在运行时只读：收尾要改游戏目录，必须等游戏退出
        writeLedger(
            GamePatchState.INSTALLING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, "Data/CG.afa").writeText("patched")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("B Data/CG.afa\nW Data/CG.afa\n")

        val overview = overlay.open(recover = false)

        assertFalse(overview.recovered)
        assertEquals(GamePatchState.INSTALLING, overview.record!!.state)
        assertEquals("patched", File(game, "Data/CG.afa").readText())
        assertEquals("original cg", File(game, "Data/CG.afa.vanilla.bak").readText())
    }

    @Test
    fun anInterruptedUninstallIsFinishedWhenThePageOpens() {
        val before = snapshot()
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7), GamePatchFile("CHS.TBL", false, 3)),
            createdDirs = emptyList(),
        )
        // 上次停在「补丁文件已删、备份还没改回原名」之后
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")
        File(game, "CHS.TBL").writeText("tbl")
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("R Data/CG.afa\n")
        // 真实现场是「原文件已被删、落点为空」：不删掉它，用例无法证明恢复能处理缺失的落点
        assertTrue(File(game, "Data/CG.afa").delete())

        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.record)
        assertNull(overview.recoveryError)
        assertEquals(before, snapshot())
    }

    @Test
    fun aTwiceInterruptedUninstallStillFinishes() {
        val before = snapshot()
        overlay.install(overlay.plan(source("Data/CG.afa" to "patched", "Rance10.ain" to "ain", "CHS.TBL" to "tbl")))
        // 第一次卸载：记下第一个文件后被打断
        val record = GamePatchLedgerCodec.read(ledgerFile)!!
        GamePatchLedgerCodec.write(ledgerFile, record.copy(state = GamePatchState.REMOVING))
        // 第一次恢复把 CG.afa 还原完，然后再次被打断：日志留下 F（原件身份）与 R
        val pendingBackup = File(game, "Data/CG.afa.vanilla.bak")
        val pendingMtime = java.nio.file.Files.getLastModifiedTime(pendingBackup.toPath()).toMillis()
        val pendingSize = pendingBackup.length()
        File(game, GamePatchPaths.JOURNAL_FILE).writeText(
            "F Data/CG.afa\t$pendingSize\t$pendingMtime\nR Data/CG.afa\n",
        )
        assertTrue(File(game, "Data/CG.afa").delete())
        assertTrue(pendingBackup.renameTo(File(game, "Data/CG.afa")))
        java.nio.file.Files.setLastModifiedTime(
            File(game, "Data/CG.afa").toPath(),
            java.nio.file.attribute.FileTime.fromMillis(pendingMtime),
        )
        // 断言改名确实生效：否则第二次恢复走的是普通还原分支，用例名不副实
        assertFalse(pendingBackup.exists())

        // 第二次恢复必须还能继续：日志里那一条不能被清掉
        val overview = overlay.open()

        assertTrue(overview.recovered)
        assertNull(overview.recoveryError)
        assertNull(overview.record)
        assertEquals(before, snapshot())
    }

    @Test
    fun installRefusesWhenANewTargetTurnsIntoAFolderAfterThePreview() {
        val plan = overlay.plan(source("CHS.TBL" to "tbl"))
        // 确认弹窗停留期间，待写入的位置被建成了文件夹
        File(game, "CHS.TBL").mkdir()

        assertCode(TARGET_IS_DIRECTORY) { overlay.install(plan) }
        assertTrue(File(game, "CHS.TBL").isDirectory)
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
    }

    @Test
    fun installRefusesWhenANewTargetAppearedAfterThePreview() {
        val plan = overlay.plan(source("CHS.TBL" to "tbl"))
        // 预演时不存在、确认期间被别的程序写入：再装就会无备份地把它覆盖掉
        File(game, "CHS.TBL").writeText("user data")

        assertEquals("CHS.TBL", assertCode(TARGET_CHANGED) { overlay.install(plan) }.detail)
        assertEquals("user data", File(game, "CHS.TBL").readText())
        assertFalse(File(game, "CHS.TBL.vanilla.bak").exists())
    }

    @Test
    fun anUninstallThatCannotFinishBlocksNewOperationsUntilForgotten() {
        writeLedger(
            GamePatchState.REMOVING,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, GamePatchPaths.JOURNAL_FILE).writeText("")
        // 备份还在、落点却被用户换成了同名文件夹：还原无从下手，也不能把文件夹当文件删
        File(game, "Data/CG.afa").delete()
        File(game, "Data/CG.afa").mkdirs()
        File(game, "Data/CG.afa.vanilla.bak").writeText("original cg")

        val overview = overlay.open()

        assertFalse(overview.recovered)
        assertEquals(TARGET_IS_DIRECTORY, overview.recoveryError!!.code)
        val blocked = assertCode(RECOVERY_FAILED) { overlay.plan(source("CHS.TBL" to "a")) }
        assertEquals(GamePatchState.REMOVING.name, blocked.related)
        assertCode(RECOVERY_FAILED) { overlay.uninstall() }
        // 收不了尾的时候游戏文件保持现状：备份原样留着
        assertEquals("original cg", File(game, "Data/CG.afa.vanilla.bak").readText())
        assertTrue(File(game, "Data/CG.afa").isDirectory)

        overlay.forget()
        assertNull(overlay.open().record)
    }

    @Test
    fun uninstallRefusesToStartWhenABackupIsMissing() {
        overlay.install(overlay.plan(source("Data/CG.afa" to "patched", "CHS.TBL" to "tbl")))
        File(game, "Data/CG.afa.vanilla.bak").delete()

        assertEquals("Data/CG.afa", assertCode(BACKUP_MISSING) { overlay.uninstall() }.detail)
        // 游戏目录没动过，补丁照常可用
        assertEquals("patched", File(game, "Data/CG.afa").readText())
        assertTrue(File(game, "CHS.TBL").isFile)
        assertEquals(GamePatchState.INSTALLED, GamePatchLedgerCodec.read(ledgerFile)!!.state)
        assertFalse(File(game, GamePatchPaths.JOURNAL_FILE).exists())

        overlay.forget()
        assertNull(GamePatchLedgerCodec.read(ledgerFile))
        assertEquals("patched", File(game, "Data/CG.afa").readText())
    }

    @Test
    fun uninstallRefusesToStartWhenATargetBecameAFolder() {
        overlay.install(overlay.plan(source("Data/CG.afa" to "patched", "CHS.TBL" to "tbl")))
        File(game, "CHS.TBL").delete()
        File(game, "CHS.TBL").mkdir()

        assertEquals("CHS.TBL", assertCode(TARGET_IS_DIRECTORY) { overlay.uninstall() }.detail)
        assertEquals("patched", File(game, "Data/CG.afa").readText())
        assertEquals(GamePatchState.INSTALLED, GamePatchLedgerCodec.read(ledgerFile)!!.state)

        File(game, "CHS.TBL").delete()
        overlay.uninstall()
        assertEquals("original cg", File(game, "Data/CG.afa").readText())
    }

    @Test
    fun uninstallNeverDeletesAFolderTheUserPutThere() {
        overlay.install(overlay.plan(source("CHS.TBL" to "tbl")))
        File(game, "CHS.TBL").delete()
        File(game, "CHS.TBL").mkdirs()
        File(game, "CHS.TBL/keep.txt").writeText("user data")

        assertCode(TARGET_IS_DIRECTORY) { overlay.uninstall() }
        // 用户放进来的东西原样保留
        assertEquals("user data", File(game, "CHS.TBL/keep.txt").readText())
    }

    @Test
    fun anExternalLedgerWithoutDirectoryOwnershipKeepsTheDirectories() {
        ledgerFile.writeText(
            """{"files":[{"path":"CHS.TBL","original":false},{"path":"New/x.ald","original":false}],""" +
                """"version":"Local archive","id":7,"base":3}""",
        )
        File(game, "New").mkdirs()
        File(game, "New/x.ald").writeText("x")
        File(game, "CHS.TBL").writeText("tbl")

        val removed = overlay.uninstall()

        assertEquals("Local archive", removed.name)
        assertEquals(7, removed.id)
        assertFalse(File(game, "CHS.TBL").exists())
        // 标准形状的账本没有目录归属信息：只删它列出的文件，不猜哪些目录是补丁建的。
        // 猜错的代价是删掉用户原有的空目录，所以宁可留下空目录。
        assertTrue(File(game, "New").isDirectory)
        assertFalse(ledgerFile.exists())
    }

    @Test
    fun anUnreadableLedgerIsReportedAndBlocksOperationsUntilForgotten() {
        ledgerFile.writeText("not json")

        assertCode(LEDGER_CORRUPT) { overlay.open() }
        assertCode(LEDGER_CORRUPT) { overlay.plan(source("CHS.TBL" to "a")) }
        assertCode(LEDGER_CORRUPT) { overlay.uninstall() }

        overlay.forget()
        assertNull(overlay.open().record)
    }

    @Test
    fun openingACleanGameReportsNothingToDo() {
        val overview = overlay.open()

        assertNull(overview.record)
        assertFalse(overview.recovered)
        assertNull(overview.recoveryError)
    }

    @Test
    fun openingWithoutRecoveryDoesNotMutateTheJournal() {
        val journal = File(game, GamePatchPaths.JOURNAL_FILE).apply { writeText("W CHS.TBL\n") }

        assertNull(overlay.open(recover = false).record)
        assertEquals("W CHS.TBL\n", journal.readText())
    }

    @Test
    fun progressCountsEveryFile() {
        val install = ArrayList<Int>()
        overlay.install(
            overlay.plan(source("Data/CG.afa" to "patched", "CHS.TBL" to "tbl")),
            onProgress = { done, total -> install += done * 100 + total },
        )
        assertEquals(listOf(102, 202), install)

        val removal = ArrayList<Int>()
        overlay.uninstall(onProgress = { done, total -> removal += done * 100 + total })
        assertEquals(listOf(102, 202), removal)
    }

    @Test
    fun aSymlinkedParentDirectoryIsRefusedOnInstall() {
        val outside = temporary.newFolder("outside")
        File(outside, "CG.afa").writeText("outside data")
        assumeTrue(createSymlink(outside, File(game, "Linked")))

        // 中间目录是指向游戏根之外的符号链接：写进去就等于写到游戏外面
        assertCode(UNSAFE_PATH) { overlay.plan(source("Linked/CG.afa" to "patched")) }
        assertEquals("outside data", File(outside, "CG.afa").readText())
        assertFalse(File(outside, "CG.afa.vanilla.bak").exists())
    }

    @Test
    fun aSymlinkedParentDirectoryIsRefusedOnUninstall() {
        val outside = temporary.newFolder("outside")
        File(outside, "CG.afa").writeText("outside data")
        // 记录是补丁刚装好时写下的，之后那个目录被换成了指向外面的符号链接
        writeLedger(
            GamePatchState.INSTALLED,
            listOf(GamePatchFile("Linked/CG.afa", false, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Linked").mkdirs()
        File(game, "Linked/CG.afa").writeText("patched")
        File(game, "Linked").deleteRecursively()
        assumeTrue(createSymlink(outside, File(game, "Linked")))

        assertCode(UNSAFE_PATH) { overlay.uninstall() }
        assertEquals("outside data", File(outside, "CG.afa").readText())
    }

    @Test
    fun aSymlinkedBackupIsRefusedOnUninstall() {
        val outside = temporary.newFolder("outside")
        File(outside, "keep.txt").writeText("outside data")
        writeLedger(
            GamePatchState.INSTALLED,
            listOf(GamePatchFile("Data/CG.afa", true, 7)),
            createdDirs = emptyList(),
        )
        File(game, "Data/CG.afa").writeText("patched")
        assumeTrue(createSymlink(File(outside, "keep.txt"), File(game, "Data/CG.afa.vanilla.bak")))

        assertCode(UNSAFE_PATH) { overlay.uninstall() }
        assertEquals("patched", File(game, "Data/CG.afa").readText())
        assertEquals("outside data", File(outside, "keep.txt").readText())
    }

    @Test
    fun aSymlinkedJournalIsRefusedBeforeInstall() {
        val outside = temporary.newFolder("outside")
        val protected = File(outside, "keep.txt").apply { writeText("outside data") }
        assumeTrue(createSymlink(protected, File(game, GamePatchPaths.JOURNAL_FILE)))

        assertCode(UNSAFE_PATH) { overlay.install(overlay.plan(source("Data/CG.afa" to "patched"))) }
        assertEquals("outside data", protected.readText())
        assertEquals("original cg", File(game, "Data/CG.afa").readText())
    }

    @Test
    fun aSymlinkedLedgerIsRefusedBeforeReadOrWrite() {
        val outside = temporary.newFolder("outside")
        val protected = File(outside, "keep.txt").apply { writeText("outside data") }
        assumeTrue(createSymlink(protected, ledgerFile))

        assertCode(UNSAFE_PATH) { overlay.open() }
        assertCode(UNSAFE_PATH) { overlay.forget() }
        assertEquals("outside data", protected.readText())
    }

    @Test
    fun aSymlinkedCreatedDirectoryIsNotDeletedOnUninstall() {
        val outside = temporary.newFolder("outside")
        File(outside, "keep.txt").writeText("outside data")
        writeLedger(
            GamePatchState.INSTALLED,
            listOf(GamePatchFile("x.ald", false, 1)),
            createdDirs = listOf("Linked"),
        )
        File(game, "x.ald").writeText("x")
        // 记录里说「补丁新建了 Linked 这个目录」，但那个位置现在是指向游戏根之外的符号链接
        assumeTrue(createSymlink(outside, File(game, "Linked")))

        // 删除「补丁新建的目录」不能顺着符号链接把外面的目录删掉。
        // 这一步是「跳过」而不是报错（removeCreatedDirs 对符号链接直接 return@forEach），
        // 所以这里不收错误码，只要求卸载本身正常完成——用 runCatching 吞掉异常会让断言退化成恒真
        assertEquals("x.ald", overlay.uninstall().files.single().path)
        assertTrue(outside.isDirectory)
        assertEquals("outside data", File(outside, "keep.txt").readText())
    }

    private fun writeLedger(state: GamePatchState, files: List<GamePatchFile>, createdDirs: List<String>?) {
        GamePatchLedgerCodec.write(
            ledgerFile,
            GamePatchRecord(
                name = "patch.zip",
                version = "patch.zip",
                id = 0,
                base = 0,
                installedAt = 1L,
                state = state,
                files = files,
                createdDirs = createdDirs,
                totalBytes = 0,
            ),
        )
    }

    private fun source(vararg files: Pair<String, String>) = GamePatchSource(
        "patch.zip",
        files.map { (path, text) -> entry(path, text) },
        0,
    )

    private fun entry(path: String, text: String) = GamePatchFileEntry(path, text.length.toLong()) { text.byteInputStream() }

    /** 声明长度与内容一致、但 CRC 记录被改过的条目：只有比对校验值才能发现。 */
    private fun forgedCrcSource(path: String, text: String, forgedCrc: Long) = GamePatchSource(
        "patch.zip",
        listOf(GamePatchFileEntry(path, text.length.toLong(), forgedCrc) { text.byteInputStream() }),
        0,
    )

    /** 游戏目录的全部内容：相对路径 → 每个字节的十进制串（字节数组本身按引用比较，不能直接断言）。 */
    private fun snapshot(): Map<String, String> = game.walkTopDown().filter { it.isFile }
        .associateBy { game.toPath().relativize(it.toPath()).joinToString("/") }
        .mapValues { (_, file) -> file.readBytes().joinToString(",") { byte -> (byte.toInt() and 0xFF).toString() } }

    /** 在 [link] 处建一个指向 [target] 的符号链接；不支持（未提权的 Windows、受限文件系统）时返回 false，调用方用 assumeTrue 跳过。 */
    private fun createSymlink(target: File, link: File): Boolean = try {
        Files.createSymbolicLink(link.toPath(), target.toPath())
        true
    } catch (_: IOException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    }

    @Test
    fun theStagingNameExceptionMapsToItsOwnErrorCode() {
        // 暂存层不认识补丁层的错误码，抛的是自带的 IOException 子类型。补丁层必须把它
        // 映射成 PATCH_NAME_ILLEGAL，否则 UI 只能兜底成通用「读写失败」，用户不知道要改名。
        val mapped = GamePatchService.stagingFailure(ArchiveIllegalNameException("bad\u0001name")) as GamePatchException
        assertEquals(PATCH_NAME_ILLEGAL, mapped.code)
        assertEquals("bad\u0001name", mapped.detail)
    }

    private fun assertCode(code: GamePatchErrorCode, block: () -> Unit): GamePatchException {
        val failure = assertThrows(GamePatchException::class.java, block)
        assertEquals(code, failure.code)
        return failure
    }
}
