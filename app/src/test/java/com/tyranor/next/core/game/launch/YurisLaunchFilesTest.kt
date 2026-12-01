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
 * Windows 主程序解析：干扰项排除、安装程序后排、目录名匹配、体积兜底与手动覆盖。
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
        YurisLaunchFiles.candidatesOf(
            exes.map { YurisLaunchFiles.ExeCandidate(it.first, it.second) },
            dirName,
            EngineType.PC,
        ).map { it.name }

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

        // YU-RIS/PC：只列 .exe
        listOf(EngineType.YURIS, EngineType.PC).forEach { engine ->
            assertEquals(listOf("cs2.exe"), YurisLaunchFiles.candidates(dir, engine).map { it.name })
        }

        // CatSystem2：接受 .bin，且 cs2.exe 优先
        val cs2 = YurisLaunchFiles.candidates(dir, EngineType.CATSYSTEM2).map { it.name }
        assertEquals("cs2.exe", cs2.first())
        assertEquals(setOf("cs2.exe", "game.bin", "launcher.bin"), cs2.toSet())
    }

    @Test
    fun pcPutsInstallersAndCrashHandlersLargerThanMainExeLast() {
        // 体积取自真实安装目录；目录名与主程序名对不上，按体积排序时这些文件会排到主程序前面
        assertEquals(
            listOf("Saya.exe", "sdrt5030.exe"),
            pcNames(
                "沙耶之歌",
                "sdrt5030.exe" to 17_236_171L,
                "Saya.exe" to 2_250_752L,
                "patch_install.exe" to 130_560L,
            ),
        )
        assertEquals(
            listOf("eroge~.exe", "inst.exe"),
            pcNames("工口游戏", "inst.exe" to 1_151_360L, "eroge~.exe" to 1_083_392L),
        )
        assertEquals(
            listOf("Aokana.exe", "UnityCrashHandler32.exe"),
            pcNames("苍之彼方的四重奏", "UnityCrashHandler32.exe" to 1_278_408L, "Aokana.exe" to 637_952L),
        )
    }

    @Test
    fun pcPutsEveryKnownSpellingOfInstallersAndCrashHandlersLast() {
        listOf(
            "inst.exe", "INST.EXE", "sdrt5030.exe", "SDRT5030.exe", "sdrt5030_x64.exe", "sdrt5030_win32.exe",
            "sdrt4710.exe", "sdrt6000.exe", "UnityCrashHandler32.exe", "UnityCrashHandler64.exe",
        ).forEach { noise ->
            assertEquals(noise, listOf("main.exe", noise), pcNames("游戏", noise to 9_000L, "main.exe" to 10L))
        }
    }

    @Test
    fun pcKeepsMainExeThatOnlyResemblesInstallerNames() {
        listOf(
            "instinct.exe", "inst2.exe", "ins.exe", "Distinct.exe", "my_inst.exe", "inst.sdrt5030.exe",
            "sdrt.exe", "sdrt503.exe", "sdrt50300.exe", "sdrt503a.exe", "sdrt٥٠٣٠.exe", "xsdrt5030.exe",
            "sdrt5030 demo.exe", "sdrt5030_arm.exe", "sdrt5030_x64_win32.exe",
            "UnityCrashHandler.exe", "UnityCrashHandler128.exe", "UnityCrashHandler3264.exe",
            "MyUnityCrashHandler64.exe", "CrashHandler64.exe", "inst32.exe", "inst .exe",
            // 没有真实样本的后缀写法，暂不当安装程序
            "sdrt5030_x86.exe", "sdrt5030x64.exe", "sdrt_5030.exe",
        ).forEach { main ->
            assertEquals(main, listOf(main, "tool.exe"), pcNames("游戏", main to 9_000L, "tool.exe" to 10L))
        }
    }

    @Test
    fun pcInstallerInsideDirectoryNameDoesNotWin() {
        // 目录名包含 inst 时，名称匹配会盖过体积
        assertEquals(
            listOf("game.exe", "inst.exe"),
            pcNames("Instinct", "inst.exe" to 10L, "game.exe" to 9_000L, "data.bin" to 90_000L),
        )
        assertEquals(listOf("game.exe", "inst.exe"), pcNames("inst", "inst.exe" to 10L, "game.exe" to 9L))
    }

    @Test
    fun pcPicksInstallerWhenNothingElseIsLeft() {
        // 只剩安装程序时照常选它，不会因为它靠后而列出被排除的 settings、setup
        assertEquals(
            listOf("inst.exe"),
            pcNames("游戏", "settings.exe" to 100L, "inst.exe" to 10L, "setup.exe" to 90_000L),
        )
        // 多个安装程序之间仍按原来的规则排
        assertEquals(
            listOf("main.exe", "tool.exe", "sdrt5030.exe", "inst.exe", "UnityCrashHandler64.exe"),
            pcNames(
                "游戏",
                "inst.exe" to 100L,
                "sdrt5030.exe" to 900L,
                "tool.exe" to 10L,
                "UnityCrashHandler64.exe" to 100L,
                "main.exe" to 20L,
            ),
        )
        // 都是干扰项时列出全部
        assertEquals(listOf("setup.exe", "settings.exe"), pcNames("游戏", "settings.exe" to 1L, "setup.exe" to 2L))
    }

    @Test
    fun pcCandidatesNeverLoseAnEntry() {
        // 与不后排的引擎相比只有顺序不同，选错过的文件还能在「启动文件」里看到
        val entries = listOf("inst.exe", "sdrt5030_x64.exe", "UnityCrashHandler32.exe", "main.exe", "setup.exe")
            .map { YurisLaunchFiles.ExeCandidate(it, 1L) }
        (1 until (1 shl entries.size)).forEach { bits ->
            val subset = entries.filterIndexed { index, _ -> bits and (1 shl index) != 0 }
            assertEquals(
                YurisLaunchFiles.candidatesOf(subset, "游戏", EngineType.YURIS).toSet(),
                YurisLaunchFiles.candidatesOf(subset, "游戏", EngineType.PC).toSet(),
            )
        }
    }

    @Test
    fun launchFileOptionsFollowTheEngine() {
        val entries = listOf("inst.exe" to 900L, "main.exe" to 10L, "cs2.bin" to 5L)
            .map { LaunchFileCandidates.Entry(it.first, it.second) }
        fun options(engine: EngineType, manual: String? = null) =
            LaunchFileCandidates.windowsOptions(entries, "游戏", engine, manual)

        val pc = listOf("main.exe", "inst.exe")
        assertEquals(LaunchFileOptions(pc, "main.exe"), options(EngineType.PC))
        // 以前选错的安装程序仍在列表里，并且是当前项
        assertEquals(LaunchFileOptions(pc, "inst.exe"), options(EngineType.PC, "INST.exe"))
        // PC 不接受 .bin
        assertEquals("main.exe", options(EngineType.PC, "cs2.bin").current)
        val cs2 = listOf("cs2.bin", "inst.exe", "main.exe")
        assertEquals(LaunchFileOptions(cs2, "cs2.bin"), options(EngineType.CATSYSTEM2))
        assertEquals(LaunchFileOptions(cs2, "cs2.bin"), options(EngineType.CATSYSTEM2, "cs2.bin"))
        assertEquals(LaunchFileOptions(cs2, "main.exe"), options(EngineType.CATSYSTEM2, "main.exe"))
        val bins = listOf("Game.bin" to 10L, "other.bin" to 900L, "small.bin" to 1L)
            .map { LaunchFileCandidates.Entry(it.first, it.second) }
        // 目录名匹配优先，其余按体积
        assertEquals(
            LaunchFileOptions(listOf("Game.bin", "other.bin", "small.bin"), "small.bin"),
            LaunchFileCandidates.windowsOptions(bins, "Game", EngineType.CATSYSTEM2, "small.bin"),
        )
        assertEquals(
            listOf("z.exe", "a.exe"),
            LaunchFileCandidates.windowsOptions(
                listOf(LaunchFileCandidates.Entry("a.exe", 10L), LaunchFileCandidates.Entry("z.exe", 900L)),
                "游戏",
                EngineType.PC,
                null,
            ).names,
        )
    }

    @Test
    fun onlyCatSystem2PrefersCs2AndAcceptsBinOverride() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "cs2.exe", 10)
        file(dir, "main.exe", 900)
        file(dir, "data.bin", 10)
        file(dir, "readme.txt", 10)
        dir.resolve("folder.exe").mkdirs()
        fun resolved(engine: EngineType, launchFile: String? = null) =
            YurisLaunchFiles.resolveExe(game(dir, launchFile).copy(engine = engine), dir.absolutePath)?.name

        assertEquals("cs2.exe", resolved(EngineType.CATSYSTEM2))
        assertEquals("data.bin", resolved(EngineType.CATSYSTEM2, "data.bin"))
        assertEquals("cs2.exe", resolved(EngineType.CATSYSTEM2, "readme.txt"))
        listOf(EngineType.PC, EngineType.YURIS).forEach { engine ->
            assertEquals("main.exe", resolved(engine))
            assertEquals("main.exe", resolved(engine, "data.bin"))
            assertEquals("main.exe", resolved(engine, "readme.txt"))
            // 名为 folder.exe 的目录不算
            assertEquals(
                listOf("main.exe", "cs2.exe"),
                YurisLaunchFiles.candidates(dir, engine).map { it.name },
            )
        }
    }

    @Test
    fun equalSizesAreOrderedByName() {
        assertEquals(
            listOf("a.exe", "B.exe", "c.exe", "inst.exe", "sdrt5030.exe"),
            pcNames("游戏", "sdrt5030.exe" to 1L, "c.exe" to 1L, "inst.exe" to 1L, "B.exe" to 1L, "a.exe" to 1L),
        )
    }

    @Test
    fun pcManualOverrideAcceptsInstaller() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "main.exe", 10)
        file(dir, "inst.exe", 900)
        val pc = game(dir).copy(engine = EngineType.PC)

        assertEquals("main.exe", YurisLaunchFiles.resolveExe(pc, dir.absolutePath)?.name)
        fun resolved(launchFile: String) =
            YurisLaunchFiles.resolveExe(pc.copy(launchFile = launchFile), dir.absolutePath)?.name
        assertEquals("inst.exe", resolved("inst.exe"))
        assertEquals("main.exe", resolved("gone.exe"))
    }

    @Test
    fun otherEnginesKeepTheirCandidates() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "main.exe", 10)
        listOf("inst.exe", "sdrt5030.exe", "UnityCrashHandler64.exe")
            .forEachIndexed { index, name -> file(dir, name, 900 - index) }
        val expected = listOf("inst.exe", "sdrt5030.exe", "UnityCrashHandler64.exe", "main.exe")

        listOf(EngineType.YURIS, EngineType.CATSYSTEM2).forEach { engine ->
            assertEquals(
                "inst.exe",
                YurisLaunchFiles.resolveExe(game(dir).copy(engine = engine), dir.absolutePath)?.name,
            )
            assertEquals(expected, YurisLaunchFiles.candidates(dir, engine).map { it.name })
        }
    }

    @Test
    fun returnsNullWithoutExe() {
        val dir = temporaryFolder.newFolder("MyGame")
        file(dir, "readme.txt", 10)

        assertNull(YurisLaunchFiles.resolveExe(game(dir), dir.absolutePath))
    }
}
