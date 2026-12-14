package com.tyranor.next.core.patch

import android.os.Build
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 游戏目录补丁层在真实设备（aarch64 / Android 13+ / FUSE 共享存储）上的验收。
 *
 * JVM 单测（`GamePatchOverlayTest`）跑在临时目录里，碰不到这里的三类真机语义：
 *  - 共享存储的 `rename` / `ATOMIC_MOVE` 行为与大小写不敏感解析；
 *  - 符号链接祖先（FUSE 上符号链接与普通目录的判定路径不同）；
 *  - 共享存储上预先构造的中断账本与日志由下一次 `open()` 收尾（不模拟操作系统杀进程）。
 *
 * 夹具是本用例自己生成的原创文件，不含任何商业游戏资产；只在共享存储的
 * `Download/tyn-patch-acceptance/<随机名>` 下建目录，结束时整棵删掉。
 *
 * 运行（隔离包，不碰正式 `com.tyranor.next`）：
 * ```
 * TYRANOR_APPLICATION_ID=com.tyranor.next.patchtest ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
 * adb install -r app/build/outputs/apk/debug/app-debug.apk
 * adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
 * adb shell appops set com.tyranor.next.patchtest MANAGE_EXTERNAL_STORAGE allow
 * adb shell am instrument -w -r \
 *   -e patch_device_acceptance true \
 *   -e motion_target_package com.tyranor.next.patchtest \
 *   -e patch_source_root "/sdcard/Download/tyn-alicesoft-acceptance/<fixture-dir>/source" \
 *   -e class com.tyranor.next.core.patch.GamePatchOverlayDeviceTest \
 *   com.tyranor.next.patchtest.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class GamePatchOverlayDeviceTest {
    private lateinit var sandbox: File
    private lateinit var gameRoot: File
    private lateinit var staging: File
    private lateinit var sourceFixture: File
    /** 本次运行是否显式指定了样本目录：决定了缺文件时该跳过还是该失败。 */
    private var sourceSupplied = false
    /** 每个用例打开的补丁包都要在删 sandbox 之前关闭：FUSE 上删掉仍被 ZipFile 打开的文件会让 JVM cleaner 报 EIO。 */
    private val openSources = ArrayList<GamePatchSource>()

    @Before
    fun setUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val arguments = InstrumentationRegistry.getArguments()
        check(arguments.getString(ARGUMENT) == "true") {
            "Patch device acceptance requires explicit '-e $ARGUMENT true'; no checks were run. " +
                "See app/src/androidTest/README.md."
        }
        val expected = arguments.getString(TARGET_PACKAGE_ARGUMENT)?.trim().orEmpty()
        check(expected.startsWith("com.tyranor.next.") && !expected.endsWith(".test")) {
            "Set '-e $TARGET_PACKAGE_ARGUMENT <isolated applicationId>'; the production package is never accepted."
        }
        assertEquals(expected, instrumentation.targetContext.packageName)
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            "Patch device acceptance requires Android 13 or newer"
        }
        check(Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a") {
            "Patch device acceptance requires arm64-v8a"
        }
        // 该检查只排除模拟器指纹（generic/unknown），不能证明是物理设备：
        // 「真机」是操作人员必须自行核实并记录在验收记录里的前提。
        check(!Build.FINGERPRINT.startsWith("generic") && Build.FINGERPRINT != "unknown") {
            "Patch device acceptance must not run on an emulator"
        }
        check(Environment.isExternalStorageManager()) {
            "Grant 'all files access' to the isolated test application"
        }

        val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val fixtureParent = File(downloads, "tyn-patch-acceptance").apply {
            check(mkdirs() || isDirectory) { "cannot create fixture parent: $this" }
        }
        sandbox = Files.createTempDirectory(fixtureParent.toPath(), "fixture-").toFile()
        gameRoot = File(sandbox, "game")
        staging = File(sandbox, "staging")
        val suppliedSource = arguments.getString(SOURCE_FIXTURE_ARGUMENT)?.trim().orEmpty()
        sourceSupplied = suppliedSource.isNotEmpty()
        if (!sourceSupplied) {
            sourceFixture = File(sandbox, "source")
            check(sourceFixture.mkdirs() || sourceFixture.isDirectory) { "cannot create $sourceFixture" }
        } else {
            sourceFixture = File(suppliedSource).canonicalFile
            val permittedRoot = File(downloads, "tyn-alicesoft-acceptance").canonicalPath + File.separator
            check(sourceFixture.path.startsWith(permittedRoot) && sourceFixture.isDirectory) {
                "'$SOURCE_FIXTURE_ARGUMENT' must be an existing directory under ${File(downloads, "tyn-alicesoft-acceptance")}"
            }
        }
        listOf(gameRoot, staging).forEach { check(it.mkdirs() || it.isDirectory) { "cannot create $it" } }

        // 一个最小的 System 3.x 目录形状：启动资源 + 一个会被覆盖的数据文件
        write(gameRoot, "System39.ain", "AIN-FIXTURE")
        write(gameRoot, "Data/base.dat", "BASE-ORIGINAL")
        write(gameRoot, "keep.txt", "UNTOUCHED")
    }

    @After
    fun tearDown() {
        openSources.forEach { source -> runCatching { source.close() } }
        openSources.clear()
        // 只删本轮自己建的那一棵；不递归外部路径
        if (::sandbox.isInitialized && sandbox.path.startsWith(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path +
                    "/tyn-patch-acceptance/"
            )
        ) {
            check(sandbox.deleteRecursively() || !sandbox.exists()) { "cannot remove fixture sandbox: $sandbox" }
        }
    }

    @Test
    fun installOverwritesAndAddsThenUninstallRestoresByteForByte() {
        val before = snapshot(gameRoot)
        val source = read(buildZip(
            "patch-ok.zip",
            "Data/base.dat" to "BASE-PATCHED",
            "Data/new/added.dat" to "ADDED-BY-PATCH",
            "readme.exe" to "INSTALLER-NEVER-WRITTEN",
            ".hidden" to "NEVER",
        ))

        val overlay = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT)
        val plan = overlay.plan(source)
        assertEquals(2, plan.files.size)
        assertEquals(1, plan.replacedCount)
        assertEquals(1, plan.addedCount)
        assertTrue("plan must not touch the game directory", snapshot(gameRoot) == before)

        val installed = overlay.install(plan)
        assertEquals(GamePatchState.INSTALLED, installed.state)
        assertEquals("BASE-PATCHED", File(gameRoot, "Data/base.dat").readText())
        assertEquals("ADDED-BY-PATCH", File(gameRoot, "Data/new/added.dat").readText())
        assertEquals("BASE-ORIGINAL", File(gameRoot, "Data/base.dat.vanilla.bak").readText())
        assertFalse("installer must never be written", File(gameRoot, "readme.exe").exists())
        assertFalse(File(gameRoot, ".hidden").exists())
        assertTrue(File(gameRoot, ".hub-mod-v1.json").isFile)

        // 第二个补丁被拒绝：一个游戏同一时刻只有一份覆盖
        val conflict = assertThrows(GamePatchException::class.java) {
            read(buildZip("second.zip", "Data/base.dat" to "SECOND")).let(overlay::plan)
        }
        assertEquals(GamePatchErrorCode.PATCH_CONFLICT, conflict.code)

        overlay.uninstall()
        assertNull("ledger must be gone", overlay.open().record)
        assertEquals("uninstall must restore byte-for-byte", before, snapshot(gameRoot))
        assertFalse("patch-created directory must be pruned", File(gameRoot, "Data/new").exists())
    }

    @Test
    fun aliceSoftRance10AmsPatchRestoresMatchedReleaseFilesOnSharedStorage() {
        // The fixture is the published 0.491.A MOD release plus its matching Ams patch. Do not boot the game.
        val expectedBase = linkedMapOf(
            "AliceStart.ini" to "8e77545370e82a97aeb175ff359c20bd401d707a9de0415b30d53a4a7659eadc",
            "Rance10.ain" to "c2d50c4b0c47501ab2027c401c3bcc371c138f827d531ab01573e18a4863781e",
            "Rance10EX.ex" to "e684e5dafb8c3b15b24643088f88d1fae677cd9858d5e219f4e94e0ee39ddb9e",
            "Rance10Pact.afa" to "0af4d314e3506450f5c35e5353a2948e27883bd8dea46eac90c93d2303b3f367",
        )
        val expectedPatch = mapOf(
            "Rance10.ain" to "13187d861ee8c053132a344e62cbab5339be4321530126cdbd9126b175b2778f",
            "Rance10EX.ex" to "6c7d5e78ceff8605e1a9e05e1d5ecd0a81f3bfcf980058268b334f1ed3850def",
            "Rance10AmsIcons.afa" to "f76c2b9efe33605dff1bcb21d5e9f59cc64b53e8a661c776da9547509077d332",
        )
        // Both releases contain Rance10.ain / Rance10EX.ex, so base and patch live in separate source subdirectories.
        val baseSource = File(sourceFixture, "base")
        val patchSource = File(sourceFixture, "patch")
        val missing = expectedBase.keys.filter { !File(baseSource, it).isFile }.map { "base/$it" } +
            expectedPatch.keys.filter { !File(patchSource, it).isFile }.map { "patch/$it" }
        // 没显式传样本目录时跳过是合理的（默认夹具里没有真实文件）。显式传了却缺文件，
        // 跳过会让 runner 汇总成 OK 而实际一项都没验——必须列出来判失败。
        if (!sourceSupplied) {
            assumeTrue("Push hash-verified Rance 10 v0.491.A base/ and patch/ files: $missing", missing.isEmpty())
        } else {
            check(missing.isEmpty()) {
                "'$SOURCE_FIXTURE_ARGUMENT' is missing required files: ${missing.joinToString(", ")}"
            }
        }
        expectedBase.forEach { (relative, expectedSha256) ->
            assertEquals("base SHA-256: $relative", expectedSha256, sha256(File(baseSource, relative).readBytes()))
        }
        expectedPatch.forEach { (relative, expectedSha256) ->
            assertEquals("patch SHA-256: $relative", expectedSha256, sha256(File(patchSource, relative).readBytes()))
        }

        val gameCopy = File(sandbox, "rance10-0491A").apply { mkdirs() }
        expectedBase.keys.forEach { relative ->
            File(baseSource, relative).copyTo(File(gameCopy, relative), overwrite = false)
        }
        val before = snapshot(gameCopy)
        val patchZip = buildZipBytes(
            "Rance10-Ams-0.491A.zip",
            *expectedPatch.keys.map { relative -> relative to File(patchSource, relative).readBytes() }.toTypedArray(),
        )

        val overlay = GamePatchOverlay(gameCopy, GamePatchProfiles.ALICE_SOFT)
        // Plan entries open their stream lazily during install, so the source must stay open until install
        // returns. Closing it earlier fails with "zip file closed"; leaving it open until teardown makes the
        // JVM ZipFile cleaner hit EIO on the deleted FUSE file.
        val installed = read(patchZip).use { source ->
            val plan = overlay.plan(source)
            assertEquals(3, plan.files.size)
            assertEquals(2, plan.replacedCount)
            assertEquals(1, plan.addedCount)
            assertEquals(before, snapshot(gameCopy))
            overlay.install(plan)
        }
        assertEquals(GamePatchState.INSTALLED, installed.state)
        expectedPatch.forEach { (relative, expectedSha256) ->
            assertEquals("patched SHA-256: $relative", expectedSha256, sha256(File(gameCopy, relative).readBytes()))
        }
        assertEquals(expectedBase.getValue("Rance10.ain"), sha256(File(gameCopy, "Rance10.ain.vanilla.bak").readBytes()))
        assertEquals(expectedBase.getValue("Rance10EX.ex"), sha256(File(gameCopy, "Rance10EX.ex.vanilla.bak").readBytes()))
        assertTrue(File(gameCopy, ".hub-mod-v1.json").isFile)

        overlay.uninstall()
        assertNull(overlay.open().record)
        assertEquals("uninstall restores matched release copy byte-for-byte", before, snapshot(gameCopy))
    }

    @Test
    fun anInterruptedInstallIsRolledBackWhenThePageOpensAgain() {
        val before = snapshot(gameRoot)
        // 直接造出进程中断后的磁盘现场：原文件已改名，清单处于 INSTALLING，日志只记录 B。
        // 不调用 install 的取消路径，因为它会主动回滚，不能代表进程突然消失。
        val interrupted = GamePatchRecord(
            name = "patch-cancel.zip",
            version = "patch-cancel.zip",
            id = 0,
            base = 0,
            installedAt = System.currentTimeMillis(),
            state = GamePatchState.INSTALLING,
            files = listOf(GamePatchFile("Data/base.dat", original = true, size = 13)),
            createdDirs = emptyList(),
            totalBytes = 13,
        )
        assertTrue(File(gameRoot, "Data/base.dat").renameTo(File(gameRoot, "Data/base.dat.vanilla.bak")))
        GamePatchLedgerCodec.write(File(gameRoot, ".hub-mod-v1.json"), interrupted)
        File(gameRoot, ".tyranor-patch-journal").writeText("B Data/base.dat\n")

        // 下次打开管理页时按日志还原；测试覆盖的是恢复逻辑，不模拟操作系统杀进程本身。
        assertFalse("precondition: original path is vacant", File(gameRoot, "Data/base.dat").exists())
        assertTrue("precondition: original is in backup", File(gameRoot, "Data/base.dat.vanilla.bak").isFile)

        val overview = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT).open(recover = true)
        assertTrue("open() must report the recovery", overview.recovered)
        assertNull(overview.recoveryError)
        assertNull("record is consumed by the rollback", overview.record)
        assertEquals(before, snapshot(gameRoot))
    }

    @Test
    fun anInterruptedUninstallIsFinishedWhenThePageOpensAgain() {
        val before = snapshot(gameRoot)
        val source = read(buildZip("patch-uninstall.zip", "Data/base.dat" to "BASE-PATCHED"))
        val overlay = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT)
        overlay.install(overlay.plan(source))

        // 模拟「卸载写到一半被杀」：状态已落 REMOVING、日志已有 R 行，但改名还没发生
        val record = overlay.open().record!!
        GamePatchLedgerCodec.write(
            File(gameRoot, ".hub-mod-v1.json"),
            record.copy(state = GamePatchState.REMOVING),
        )
        File(gameRoot, ".tyranor-patch-journal").writeText("R Data/base.dat\n")

        val overview = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT).open(recover = true)
        assertTrue(overview.recovered)
        assertNull(overview.recoveryError)
        assertEquals("interrupted uninstall must finish on the next open", before, snapshot(gameRoot))
    }

    @Test
    fun aSymlinkedDirectoryInsideTheGameRootIsRefused() {
        val outside = File(sandbox, "outside").apply { mkdirs() }
        write(outside, "victim.dat", "OUTSIDE-ORIGINAL")
        val link = File(gameRoot, "Data/Linked")
        try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
        } catch (failure: Exception) {
            assumeTrue("Filesystem must support symlinks: $failure", false)
            return
        }
        val source = read(buildZip("patch-symlink.zip", "Data/Linked/victim.dat" to "PATCHED-THROUGH-LINK"))
        val overlay = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT)
        val conflict = assertThrows(GamePatchException::class.java) { overlay.plan(source) }
        assertEquals(GamePatchErrorCode.UNSAFE_PATH, conflict.code)
        val outsideText = File(outside, "victim.dat").readText()
        assertEquals("OUTSIDE-ORIGINAL", outsideText)
        assertFalse("never write through the link", File(outside, "victim.dat.vanilla.bak").exists())
    }

    @Test
    fun aPatchEntryThatEscapesTheGameRootIsRefused() {
        val overlay = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT)
        val escape = assertThrows(GamePatchException::class.java) {
            read(buildZip("escape.zip", "../escaped.dat" to "NOPE"))
        }
        // Android 的 ZipFile 会先拒绝含 `..` 条目名的包（ZipException），于是这里报 ARCHIVE_INVALID 而不是
        // 我们自己的 UNSAFE_PATH；桌面 JVM 走 UNSAFE_PATH。两种都要在写盘前拒绝，故两者都接受。
        assertTrue(
            "code=${escape.code} cause=${escape.cause}",
            escape.code == GamePatchErrorCode.UNSAFE_PATH || escape.code == GamePatchErrorCode.ARCHIVE_INVALID,
        )
        assertFalse(File(sandbox, "escaped.dat").exists())
        // plan 连一次都不该被调用；这里再证一次 game root 没被碰
        assertNull(overlay.open().record)
    }

    @Test
    fun anAliceHubWrittenLedgerCanBeUninstalled() {
        val before = snapshot(gameRoot)
        // AliceHub 写的记录没有 tyranor 扩展键、没有 createdDirs：按它的口径还原
        File(gameRoot, "Data/base.dat.vanilla.bak").writeText("BASE-ORIGINAL")
        File(gameRoot, "Data/base.dat").writeText("BASE-PATCHED")
        File(gameRoot, "Data/hub-added.dat").writeText("ADDED-BY-ALICEHUB")
        File(gameRoot, "Data/hub-new/hub-added.dat").apply { parentFile?.mkdirs() }
            .writeText("ADDED-BY-ALICEHUB")
        File(gameRoot, ".hub-mod-v1.json").writeText(
            """{"version":"alicehub-patch","id":0,"base":0,"files":["""
                + """{"path":"Data/base.dat","original":true},"""
                + """{"path":"Data/hub-added.dat","original":false},"""
                + """{"path":"Data/hub-new/hub-added.dat","original":false}]}""",
        )

        val overview = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT).open()
        assertEquals(GamePatchState.INSTALLED, overview.record?.state)
        GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT).uninstall()
        assertEquals(before, snapshot(gameRoot))
        assertFalse("AliceHub-added folder is pruned when empty", File(gameRoot, "Data/hub-new").exists())
    }

    @Test
    fun aStaleJournalLeftAfterASuccessfulInstallDoesNotBlockTheNextOne() {
        val source = read(buildZip("patch-journal.zip", "Data/base.dat" to "BASE-PATCHED"))
        val overlay = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT)
        overlay.install(overlay.plan(source))
        File(gameRoot, ".tyranor-patch-journal").writeText("W Data/base.dat\n")
        assertEquals(GamePatchState.INSTALLED, GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT).open().record?.state)
        assertFalse("a settled ledger drops the stray journal", File(gameRoot, ".tyranor-patch-journal").exists())
        overlay.uninstall()
        assertEquals("BASE-ORIGINAL", File(gameRoot, "Data/base.dat").readText())
    }

    /** 这套断言在共享存储上必须成立：FUSE 的 rename/ATOMIC_MOVE 与 inode 复用都会走到这里。 */
    @Test
    fun aReplacedFileKeepsItsBytesWhenThePatchWritesAConvertedCopy() {
        val original = ByteArray(64 * 1024) { (it % 251).toByte() }
        File(gameRoot, "Data/big.dat").writeBytes(original)
        val before = snapshot(gameRoot)
        val replacement = ByteArray(64 * 1024) { ((it + 7) % 251).toByte() }
        val source = read(buildZipBytes("patch-big.zip", "Data/big.dat" to replacement))
        val overlay = GamePatchOverlay(gameRoot, GamePatchProfiles.ALICE_SOFT)
        overlay.install(overlay.plan(source))
        assertTrue(File(gameRoot, "Data/big.dat").readBytes().contentEquals(replacement))
        assertTrue(
            "backup must be the untouched original",
            File(gameRoot, "Data/big.dat.vanilla.bak").readBytes().contentEquals(original),
        )
        overlay.uninstall()
        assertEquals(before, snapshot(gameRoot))
    }

    private fun buildZip(name: String, vararg entries: Pair<String, String>): File =
        buildZipBytes(name, *entries.map { it.first to it.second.toByteArray() }.toTypedArray())

    private fun buildZipBytes(name: String, vararg entries: Pair<String, ByteArray>): File {
        val file = File(staging, name)
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            entries.forEach { (path, bytes) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun read(file: File): GamePatchSource =
        GamePatchSourceReader.read(file, GamePatchProfiles.ALICE_SOFT).also { openSources += it }



    /** 目录的完整指纹：相对路径 → 内容摘要（含空目录），用于「逐字节一致」的断言。 */
    private fun snapshot(root: File): Map<String, String> {
        val result = sortedMapOf<String, String>()
        root.walkTopDown().forEach { item ->
            val relative = item.relativeTo(root).invariantSeparatorsPath
            if (relative.isEmpty()) return@forEach
            result[relative] = if (item.isDirectory) "<dir>" else MessageDigest.getInstance("SHA-256")
                .digest(item.readBytes()).joinToString("") { "%02x".format(it) }
        }
        return result
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    /** 在夹具里写一个小文件（父目录按需建）。 */
    private fun write(root: File, path: String, text: String) {
        val file = File(root, path)
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    private companion object {
        const val ARGUMENT = "patch_device_acceptance"
        const val TARGET_PACKAGE_ARGUMENT = "motion_target_package"
        const val SOURCE_FIXTURE_ARGUMENT = "patch_source_root"
    }
}
