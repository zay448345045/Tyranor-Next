package com.tyranor.next.core.patch

import com.tyranor.next.core.engine.EngineType

/**
 * 接入覆盖层的引擎对补丁包的文件约定（扩展名与名字一律小写比较）：
 * [anchorExtensions] 用来识别压缩包的外层目录，其余几项是永远不写进游戏目录的条目。
 */
class GamePatchProfile(
    val anchorExtensions: Set<String>,
    /** 文件名以这些串结尾的条目（可执行文件、安装器、存档、本功能自己的备份与临时文件）。 */
    val skippedExtensions: Set<String> = emptySet(),
    /** 任何一段路径叫这个名字（不论是目录还是文件）都整体忽略。 */
    val skippedNames: Set<String> = emptySet(),
    val skippedFiles: Set<String> = emptySet(),
    /** 以这些前缀开头的说明图（png）。 */
    val skippedImagePrefixes: Set<String> = emptySet(),
    /** 游戏自己的数据目录名（小写）：补丁包顶层只剩这一个目录时也不当作外层目录剥掉。 */
    val dataDirectories: Set<String> = emptySet(),
)

internal object GamePatchProfiles {
    /**
     * System 3.x / 4：忽略清单与 AliceHub 的 safe_overlay_path 一致——点开头的文件、可执行文件、
     * 安装器、存档、它自己的无码 CG 补丁都不碰，存档文件绝不覆盖。
     */
    val ALICE_SOFT = GamePatchProfile(
        anchorExtensions = setOf(".ain", ".afa", ".ex", ".ald", ".bgi", ".wai", ".fnl"),
        skippedExtensions = setOf(
            ".vanilla.bak", ".vanilla.bak.tmp",
            ".exe", ".dll", ".lnk", ".bat", ".cmd", ".ps1", ".mds", ".asd", ".sav", ".torrent",
        ),
        skippedNames = setOf("__macosx", "android-port", "savedata", "directx"),
        skippedFiles = setOf(
            "opensavefolder.exe", "resetconfig.exe", "uninstaller.exe", "staff.png",
            "alicehubuncensoredcg.afa", "alicehubuncensoredcg.ald",
        ),
        // 「请读我」开头的说明图；写作转义以免被硬编码文案检查当成界面字符串
        skippedImagePrefixes = setOf("\u8bf7\u8bfb\u6211"),
        // 游戏自己的数据目录：补丁包顶层只剩这些名字时，那是补丁对位的目录，不是压缩包外套的那层。
        // 判据有据可查的三项是 GAMEDATA/（System35 的 CD 镜像布局，见 System35 接入方案）、
        // data/（AliceHub 的 apply_archive 与 System4 布局）、NSPic/ 与 NSPicDSR/（AliceHub 对大戦国
        // CG 目录有专门处理）；其余是两代通用的资源目录名。
        // 取「宁可少剥一层」：误剥会把文件装到游戏根、可能盖掉游戏自己的文件；漏剥只会装到子目录，
        // 游戏不生效，而确认页会列出落点供用户当场发现。
        dataDirectories = setOf(
            "gamedata", "data",
            "nspic", "nspicdsr",
            "cg", "bgm", "sound", "voice", "sys", "dat", "flg", "gse", "evt", "grp",
        ),
    )

    /** 目前只有 System 3.x / 4 接入；其它引擎返回 null，入口不显示。 */
    fun forEngine(engine: EngineType): GamePatchProfile? = when (engine) {
        EngineType.XSYS35, EngineType.XSYS4 -> ALICE_SOFT
        else -> null
    }
}
