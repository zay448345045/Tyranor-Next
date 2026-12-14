package com.tyranor.next.core.patch

import java.io.IOException

/**
 * 游戏目录补丁错误码：核心层只抛 [GamePatchException]，UI 层按 [GamePatchErrorCode] 映射本地化文案。
 * [GamePatchException.detail] / [GamePatchException.related] 只携带需要拼入文案的参数
 * （相对路径、已安装的补丁名等），不含任何文案本身。
 */
enum class GamePatchErrorCode {
    GAME_DIR_UNAVAILABLE,
    UNSUPPORTED_ENGINE,
    GAME_RUNNING,
    OPERATION_BUSY,
    PATCH_CONFLICT,
    /** 预演之后落点被别的程序改过：不是「已装补丁」，而是这次预演过期了，需要重新选包。 */
    TARGET_CHANGED,
    PATCH_NOT_FOUND,
    UNSAFE_PATH,
    AMBIGUOUS_TARGET,
    PATH_BLOCKED,
    TARGET_IS_DIRECTORY,
    BACKUP_EXISTS,
    ARCHIVE_INVALID,
    PATCH_IS_GAME_DIR,
    ARCHIVE_NAME_ENCODING,
    ARCHIVE_EMPTY,
    LEDGER_CORRUPT,
    PATCH_TOO_MANY_FILES,
    RECOVERY_FAILED,
    BACKUP_MISSING,
    /**
     * 安装记录里的目标属于受保护路径（存档、点文件、安装器等），拒绝按它删除。
     *
     * 与 [UNSAFE_PATH] 分开：那个说的是「补丁包里的路径不安全」，而这条发生在卸载已有记录时，
     * 用户手上可能根本没有补丁包（记录来自旧版本或外部工具）。
     */
    PROTECTED_TARGET,
    /** 补丁来源（zip 或目录）里有文件名含控制字符，无法安全落盘；用户需要自己改来源文件名。 */
    PATCH_NAME_ILLEGAL,
    /** 补丁来源的总量超过解析上限（不是磁盘空间不足，清空间不会好转）。 */
    PATCH_TOO_LARGE,
    NOT_ENOUGH_SPACE,
    IO,
}

class GamePatchException(
    val code: GamePatchErrorCode,
    val detail: String? = null,
    val related: String? = null,
    cause: Throwable? = null,
) : IOException(code.name, cause)

/**
 * 同一错误码出现在不同阶段时要给不同提示：收尾阶段的冲突说明补丁包不在手上，
 * 提示不能要求「重新选择补丁包」。`related` 承载这个阶段标记。
 */
internal const val RECOVERY_STAGE = "recovery"

/** 标记为「发生在中断收尾阶段」，供 UI 选择对应文案。其它字段原样保留。 */
internal fun GamePatchException.markedAsRecovery(): GamePatchException =
    if (related == RECOVERY_STAGE) {
        this
    } else {
        GamePatchException(code, detail, RECOVERY_STAGE, this)
    }
