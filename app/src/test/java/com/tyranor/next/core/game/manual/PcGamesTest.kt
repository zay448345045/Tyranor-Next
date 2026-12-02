package com.tyranor.next.core.game.manual

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.launch.LaunchFileCandidates
import com.tyranor.next.core.game.launch.LaunchFileEntry
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.scan.EngineScanner
import org.junit.Assert.assertEquals
import org.junit.Test

/** 手动添加的 PC 游戏：添加弹窗的候选按 PC 规则排序，库记录字段。 */
class PcGamesTest {

    private fun names(dirName: String?, vararg entries: Pair<String, Long>): List<String> =
        PcGames.candidates(dirName, entries.map { LaunchFileEntry(it.first, it.second) }).map { it.name }

    @Test
    fun candidatesUsePcRules() {
        // 安装程序排最后；PC 不接受 .bin；cs2 不像 CatSystem2 那样置顶
        assertEquals(
            listOf("game.exe", "cs2.exe", "inst.exe"),
            names("游戏", "inst.exe" to 900L, "game.exe" to 20L, "cs2.exe" to 10L, "cs2.bin" to 5L, "readme.txt" to 1L),
        )
        // 目录名匹配仍优先
        assertEquals(listOf("Saya.exe", "big.exe"), names("saya", "big.exe" to 900L, "Saya.exe" to 1L))
    }

    @Test
    fun candidatesMatchTheLaunchFileListOfAPcGame() {
        val entries = listOf("inst.exe" to 900L, "Game.exe" to 10L, "a.bin" to 5L, "tool.exe" to 50L)
            .map { LaunchFileEntry(it.first, it.second) }
        // 添加时的候选与之后「启动文件」里的列表一致
        for (dirName in listOf("Game", "游戏", "")) {
            assertEquals(
                LaunchFileCandidates.windowsOptions(entries, dirName, EngineType.PC, null).names,
                PcGames.candidates(dirName, entries).map { it.name },
            )
        }
        // 读不到目录名时按空目录名处理
        assertEquals(listOf("tool.exe", "Game.exe", "inst.exe"), PcGames.candidates(null, entries).map { it.name })
    }

    @Test
    fun toScanGameRecordsTheChosenExe() {
        assertEquals(
            ScanGame(
                title = "沙耶之歌",
                uri = "content://tree/game",
                engine = EngineType.PC,
                launchTarget = EngineScanner.LAUNCH_TARGET_GAME_DIR,
                launchFile = "Saya.exe",
            ),
            PcGames.toScanGame("content://tree/game", "沙耶之歌", "Saya.exe"),
        )
        // 读不到目录名时用 exe 名作标题
        assertEquals("Saya.exe", PcGames.toScanGame("content://tree/game", null, "Saya.exe").title)
    }
}
