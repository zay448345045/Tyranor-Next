package com.tyranor.next.core.patch

import com.tyranor.next.core.game.model.GamePathUtils

/**
 * 判断「是否已有别的库条目在占用与当前游戏相同的资源目录」的纯决策部分。
 *
 * 与 `GamePatchService` 分开是为了可 JVM 单测：真正的目录解析与运行态探测需要 `Context`，
 * 而「拿到这些事实之后该怎么判」是纯逻辑，之前散在 `Context` 依赖里没有任何回归保护。
 *
 * 判定原则：
 * - 拿不到路径的条目**不参与**重叠判定——连路径都没有，既不可能与当前游戏重叠，也不可能
 *   由本应用从该路径启动过。把它当成「判不了 → 在运行」会让库里一条坏条目永久禁用补丁页
 *   （安卓应用条目、已拔出的 SD 卡、失效的 SAF 授权都属这一类）。
 * - 只有「路径确实重叠」且「该条目确证在运行」才算占用。
 * - 当前游戏自己的路径拿不到时返回 `false`：由调用方的目录解析给出 `GAME_DIR_UNAVAILABLE`，
 *   而不是误报成 `GAME_RUNNING`。
 */
internal object GamePatchResourceGuard {

    /** 库内其它条目的一条观测：它的资源目录（拿不到为 null）与是否确证在运行。 */
    data class Entry(val path: String?, val running: Boolean)

    fun busy(minePath: String?, others: List<Entry>): Boolean {
        if (minePath == null) return false
        return others.any { other ->
            val theirs = other.path ?: return@any false
            if (!GamePathUtils.pathsOverlap(minePath, theirs)) return@any false
            other.running
        }
    }
}
