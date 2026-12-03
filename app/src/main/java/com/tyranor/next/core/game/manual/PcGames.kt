package com.tyranor.next.core.game.manual

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.launch.LaunchFileEntry
import com.tyranor.next.core.game.launch.YurisLaunchFiles
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.scan.EngineScanner

/**
 * 手动添加的 PC 游戏（[EngineType.PC]）：不参与扫描，从游戏页顶栏「添加游戏 → 添加电脑游戏」
 * 选择目录（SAF）并指定启动 exe 入库，经外置 Winlator 运行。
 *
 * `uri` 为目录树 URI，`launchTarget` 为目录哨兵，启动 exe 写入 `launchFile`，之后可在「启动文件」里切换。
 */
object PcGames {

    /** 所选目录：目录名（读不到时为 null）与排好序的候选 exe。 */
    data class Listing(val dirName: String?, val candidates: List<LaunchFileEntry>)

    /** 读取所选目录（SAF）的根层文件并给出候选；读取失败时目录名为 null、候选为空。 */
    fun listDirectory(context: Context, uri: Uri): Listing = runCatching {
        val tree = DocumentFile.fromTreeUri(context, uri)
        val name = tree?.name
        val entries = tree?.listFiles()
            ?.filter { it.isFile }
            ?.mapNotNull { file -> file.name?.let { LaunchFileEntry(it, file.length()) } }
            .orEmpty()
        Listing(name, candidates(name, entries))
    }.getOrElse { Listing(null, emptyList()) }

    /** 候选 exe：按 PC 规则过滤和排序（规则见 [YurisLaunchFiles.candidatesOf]），首项为默认选中。 */
    fun candidates(dirName: String?, entries: List<LaunchFileEntry>): List<LaunchFileEntry> =
        YurisLaunchFiles.candidatesOf(entries, dirName.orEmpty(), EngineType.PC)

    /** 添加时的库记录：[toScanGame] 加上目录里的本地封面（见 [EngineScanner.applyLocalCover]）。 */
    fun newGame(context: Context, uri: Uri, dirName: String?, exe: String): ScanGame =
        EngineScanner.applyLocalCover(context, toScanGame(uri.toString(), dirName, exe))

    /** 由所选目录与 exe 构造库记录（标题默认目录名，读不到目录名时用 exe 名）。 */
    fun toScanGame(uri: String, dirName: String?, exe: String): ScanGame = ScanGame(
        title = dirName ?: exe,
        uri = uri,
        engine = EngineType.PC,
        launchTarget = EngineScanner.LAUNCH_TARGET_GAME_DIR,
        launchFile = exe,
    )
}
