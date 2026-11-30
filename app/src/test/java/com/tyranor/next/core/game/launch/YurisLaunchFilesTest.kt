package com.tyranor.next.core.game.launch

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * YU-RIS 主程序解析：干扰项排除、目录名匹配、体积兜底与手动覆盖。
 */
class YurisLaunchFilesTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun game(projectDir: File, launchFile: String? = null): ScanGame = ScanGame(
        title = projectDir.name,
        uri = projectDir.absolutePath,
        engine = EngineType.YURIS,
        launchTarget = "DIR",
        launchFile = launchFile,
    )

    private fun file(dir: File, name: String, size: Int): File =
        dir.resolve(name).apply { writeBytes(ByteArray(size)) }

    private fun pcNames(dirName: String, vararg exes: Pair<String, Long>): List<String> =
        YurisLaunchFiles.candidatesOf(exes.map { YurisLaunchFiles.ExeCandidate(it.first, it.second) }, dirName, manualPc = true)
            .map { it.name }

    @Test
    fun prefersLargestExeAndSkipsSettings() {
        val dir = temporaryFolder.newFolder("AnimalTrailGirlishSquare 2")
        file(dir, "settings.exe", 360)
        file(dir, "kemonomichi2.exe", 2100)
        file(dir, "unins000.exe", 100)

        val exe = YurisLaunchFiles.resolveExe(game(dir), dir.absolutePath)

        assertEquals("kemonomichi2.exe", exe?.name)
    }

    @Test
    fun prefersExeNameMatchingDirectoryWhenSmaller() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "OtherTool.exe", 5000)
        file(dir, "my_game.exe", 1000)

        val exe = YurisLaunchFiles.resolveExe(game(dir), dir.absolutePath)

        assertEquals("my_game.exe", exe?.name)
    }

    @Test
    fun manualOverrideWins() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "main.exe", 5000)
        file(dir, "alt.exe", 100)

        val exe = YurisLaunchFiles.resolveExe(game(dir, launchFile = "alt.exe"), dir.absolutePath)

        assertEquals("alt.exe", exe?.name)
    }

    @Test
    fun manualOverrideSupportsSubdirectory() {
        val dir = temporaryFolder.newFolder("MyGame")
        val sub = dir.resolve("bin").apply { mkdirs() }
        file(dir, "main.exe", 5000)
        file(sub, "nested.exe", 10)

        val exe = YurisLaunchFiles.resolveExe(game(dir, launchFile = "bin/nested.exe"), dir.absolutePath)

        assertEquals("nested.exe", exe?.name)
    }

    @Test
    fun fallsBackToUnfilteredWhenAllExcludedKeywordsMatch() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "settings.exe", 900)
        file(dir, "update.exe", 100)

        val exe = YurisLaunchFiles.resolveExe(game(dir), dir.absolutePath)

        assertEquals("settings.exe", exe?.name)
    }

    @Test
    fun cs2AcceptsBinAndPrefersCs2Runtime() {
        val dir = temporaryFolder.newFolder("CS2 Game")
        file(dir, "game.bin", 900)
        file(dir, "launcher.bin", 5000)
        file(dir, "cs2.exe", 100)

        // 默认（YU-RIS/PC）：只列 .exe
        assertEquals(listOf("cs2.exe"), YurisLaunchFiles.candidates(dir).map { it.name })

        // CatSystem2：接受 .bin，且 cs2.exe 优先
        val cs2 = YurisLaunchFiles.candidates(dir, allowBin = true, preferCs2Runtime = true).map { it.name }
        assertEquals("cs2.exe", cs2.first())
        assertEquals(setOf("cs2.exe", "game.bin", "launcher.bin"), cs2.toSet())
    }

    @Test
    fun pcSkipsInstallersAndCrashHandlersLargerThanMainExe() {
        // 体积取自真实安装目录；目录名与主程序名对不上，按体积排序时这些文件会排到主程序前面
        assertEquals(
            listOf("Saya.exe"),
            pcNames("沙耶之歌", "sdrt5030.exe" to 17_236_171L, "Saya.exe" to 2_250_752L, "patch_install.exe" to 130_560L),
        )
        assertEquals(
            listOf("eroge~.exe"),
            pcNames("工口游戏", "inst.exe" to 1_151_360L, "eroge~.exe" to 1_083_392L),
        )
        assertEquals(
            listOf("Aokana.exe"),
            pcNames("苍之彼方的四重奏", "UnityCrashHandler32.exe" to 1_278_408L, "Aokana.exe" to 637_952L),
        )
    }

    @Test
    fun pcSkipsEveryKnownSpellingOfInstallersAndCrashHandlers() {
        listOf(
            "inst.exe", "INST.EXE", "sdrt5030.exe", "SDRT5030.exe", "sdrt5030_x64.exe", "sdrt5030_win32.exe",
            "sdrt4710.exe", "sdrt6000.exe", "UnityCrashHandler32.exe", "UnityCrashHandler64.exe",
        ).forEach { noise ->
            assertEquals(noise, listOf("main.exe"), pcNames("游戏", noise to 9_000L, "main.exe" to 10L))
        }
    }

    @Test
    fun pcKeepsMainExeThatOnlyResemblesInstallerNames() {
        listOf(
            "instinct.exe", "inst2.exe", "ins.exe", "Distinct.exe", "my_inst.exe", "inst.sdrt5030.exe",
            "sdrt.exe", "sdrt503.exe", "sdrt50300.exe", "sdrt503a.exe", "xsdrt5030.exe", "sdrt5030 demo.exe", "sdrt5030_arm.exe",
            "sdrt5030_x64_win32.exe", "sdrt5030x64.exe", "UnityCrashHandler.exe", "UnityCrashHandler128.exe", "UnityCrashHandler3264.exe",
            "MyUnityCrashHandler64.exe", "CrashHandler64.exe", "inst32.exe", "inst .exe", "sdrt5030_x86.exe", "sdrt٥٠٣٠.exe",
        ).forEach { main ->
            assertEquals(main, listOf(main, "tool.exe"), pcNames("游戏", main to 9_000L, "tool.exe" to 10L))
        }
    }

    @Test
    fun pcInstallerInsideDirectoryNameDoesNotWin() {
        // 目录名包含 inst 时，名称匹配会盖过体积
        assertEquals(listOf("game.exe"), pcNames("Instinct", "inst.exe" to 10L, "game.exe" to 9_000L, "data.bin" to 90_000L))
    }

    @Test
    fun pcFallsBackToInstallerWhenNothingElseIsLeft() {
        assertEquals(
            listOf("inst.exe", "settings.exe"),
            pcNames("游戏", "settings.exe" to 100L, "inst.exe" to 900L),
        )
    }

    @Test
    fun pcManualOverrideAcceptsInstaller() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "main.exe", 10)
        file(dir, "inst.exe", 900)
        val pc = game(dir).copy(engine = EngineType.PC)

        assertEquals("main.exe", YurisLaunchFiles.resolveExe(pc, dir.absolutePath)?.name)
        assertEquals("inst.exe", YurisLaunchFiles.resolveExe(pc.copy(launchFile = "inst.exe"), dir.absolutePath)?.name)
        assertEquals("main.exe", YurisLaunchFiles.resolveExe(pc.copy(launchFile = "gone.exe"), dir.absolutePath)?.name)
    }

    @Test
    fun otherEnginesKeepTheirCandidates() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "main.exe", 10)
        listOf("inst.exe", "sdrt5030.exe", "UnityCrashHandler64.exe").forEachIndexed { index, name -> file(dir, name, 900 - index) }
        val expected = listOf("inst.exe", "sdrt5030.exe", "UnityCrashHandler64.exe", "main.exe")

        listOf(EngineType.YURIS, EngineType.CATSYSTEM2).forEach { engine ->
            assertEquals("inst.exe", YurisLaunchFiles.resolveExe(game(dir).copy(engine = engine), dir.absolutePath)?.name)
        }
        assertEquals(expected, YurisLaunchFiles.candidates(dir).map { it.name })
        assertEquals(expected, YurisLaunchFiles.candidates(dir, allowBin = true, preferCs2Runtime = true).map { it.name })
        val entries = expected.mapIndexed { index, name -> YurisLaunchFiles.ExeCandidate(name, 900L - index) }
        assertEquals(expected, YurisLaunchFiles.candidatesOf(entries, "MyGame").map { it.name })
    }

    @Test
    fun returnsNullWithoutExe() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "readme.txt", 10)

        assertNull(YurisLaunchFiles.resolveExe(game(dir), dir.absolutePath))
    }
}
