package com.tyranor.next.ui.patch

import android.content.Context
import com.tyranor.next.R
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.core.patch.GamePatchErrorCode
import com.tyranor.next.core.patch.GamePatchException
import com.tyranor.next.core.patch.GamePatchState
import com.tyranor.next.core.patch.RECOVERY_STAGE
import com.tyranor.next.ui.common.ByteFormats

/**
 * 游戏目录补丁操作异常 → 用户文案映射：core 只抛 [GamePatchException] 类型，
 * 本地化文案统一在 UI 层按 [GamePatchErrorCode] 组装。
 */
internal fun GamePatchException.toGamePatchMessage(context: Context): String {
    val localized = AppLocaleController.wrap(context)
    val path = detail.orEmpty()
    return when (code) {
        GamePatchErrorCode.GAME_DIR_UNAVAILABLE ->
            localized.getString(R.string.game_dir_patch_error_dir_unavailable)
        GamePatchErrorCode.UNSUPPORTED_ENGINE ->
            localized.getString(R.string.game_dir_patch_error_unsupported)
        GamePatchErrorCode.GAME_RUNNING ->
            localized.getString(R.string.game_dir_patch_game_running)
        GamePatchErrorCode.OPERATION_BUSY ->
            localized.getString(R.string.game_dir_patch_error_busy)
        GamePatchErrorCode.PATCH_CONFLICT ->
            localized.getString(R.string.game_dir_patch_error_conflict, path)
        GamePatchErrorCode.TARGET_CHANGED ->
            if (related == RECOVERY_STAGE) {
                // 收尾冲突：补丁包不在手上，页面也没有选包入口，只能让用户先挪走那个文件
                localized.getString(R.string.game_dir_patch_error_target_changed_recovery, path)
            } else {
                localized.getString(R.string.game_dir_patch_error_target_changed, path)
            }
        GamePatchErrorCode.PATCH_NOT_FOUND ->
            localized.getString(R.string.game_dir_patch_error_not_found)
        GamePatchErrorCode.UNSAFE_PATH ->
            localized.getString(R.string.game_dir_patch_error_unsafe_path, path)
        GamePatchErrorCode.PROTECTED_TARGET ->
            localized.getString(R.string.game_dir_patch_error_protected_target, path)
        GamePatchErrorCode.PATCH_NAME_ILLEGAL ->
            localized.getString(R.string.game_dir_patch_error_name_illegal, path)
        GamePatchErrorCode.PATCH_TOO_LARGE ->
            localized.getString(R.string.game_dir_patch_error_too_large, path)
        GamePatchErrorCode.AMBIGUOUS_TARGET ->
            localized.getString(R.string.game_dir_patch_error_ambiguous, path)
        GamePatchErrorCode.PATH_BLOCKED ->
            localized.getString(R.string.game_dir_patch_error_path_blocked, path)
        GamePatchErrorCode.TARGET_IS_DIRECTORY ->
            localized.getString(R.string.game_dir_patch_error_target_is_directory, path)
        GamePatchErrorCode.BACKUP_EXISTS ->
            localized.getString(R.string.game_dir_patch_error_backup_exists, path)
        GamePatchErrorCode.ARCHIVE_INVALID ->
            localized.getString(R.string.game_dir_patch_error_archive_invalid)
        GamePatchErrorCode.PATCH_IS_GAME_DIR ->
            localized.getString(R.string.game_dir_patch_error_is_game_dir)
        GamePatchErrorCode.ARCHIVE_NAME_ENCODING ->
            // detail 里是那条条目的转义名（core 用 describeName 生成）：不传进去，
            // 文案新增的 %1$s 就永远是空的，用户拿不到可用于定位的条目名。
            localized.getString(R.string.game_dir_patch_error_name_encoding, path)
        GamePatchErrorCode.ARCHIVE_EMPTY ->
            localized.getString(R.string.game_dir_patch_error_archive_empty)
        GamePatchErrorCode.LEDGER_CORRUPT ->
            localized.getString(R.string.game_dir_patch_error_ledger_corrupt)
        GamePatchErrorCode.PATCH_TOO_MANY_FILES ->
            localized.getString(R.string.game_dir_patch_error_too_many_files, path)
        // 收不了尾的原因才是用户要看的那一条
        GamePatchErrorCode.RECOVERY_FAILED ->
            localized.getString(
                R.string.game_dir_patch_error_recovery_failed,
                (cause as? GamePatchException)?.toGamePatchMessage(context)
                    // 记录还停在安装 / 卸载中途而这一次没收尾（游戏在跑，或收尾没成功）：
                    // 告诉用户怎么收尾，而不是只给一句「无法自动完成」
                    ?: if (related == GamePatchState.INSTALLING.name || related == GamePatchState.REMOVING.name) {
                        localized.getString(R.string.game_dir_patch_pending_recovery)
                    } else {
                        localized.getString(R.string.game_dir_patch_error_generic)
                    },
            )
        GamePatchErrorCode.BACKUP_MISSING ->
            localized.getString(R.string.game_dir_patch_error_backup_missing, path)
        GamePatchErrorCode.NOT_ENOUGH_SPACE ->
            localized.getString(R.string.game_dir_patch_error_no_space, ByteFormats.formatBinarySize(path.toLongOrNull() ?: 0L))
        GamePatchErrorCode.IO ->
            localized.getString(R.string.game_dir_patch_error_io)
    }
}

/** 补丁已经没法按安装记录还原（备份丢了、记录坏了、落点被占）时，页面才给出「移除安装记录」的出路。 */
internal fun GamePatchException.leavesOnlyForgetting(): Boolean = when (code) {
    GamePatchErrorCode.LEDGER_CORRUPT,
    GamePatchErrorCode.RECOVERY_FAILED,
    GamePatchErrorCode.BACKUP_MISSING,
    GamePatchErrorCode.TARGET_IS_DIRECTORY,
    // 落点路径本身已不安全（祖先被换成符号链接、被同名文件占住）：用户改不回来，也没法按记录还原。
    // 落点歧义（仅大小写不同的同名文件）不在此列——改名就能解决，不该让用户丢掉记录
    GamePatchErrorCode.UNSAFE_PATH,
    GamePatchErrorCode.PATH_BLOCKED,
    // 安装记录指向受保护路径（存档/点文件/安装器）：用户改不回来，也不能按记录删，
    // 只能「移除安装记录」收场。
    GamePatchErrorCode.PROTECTED_TARGET,
    // 中断恢复时落点已被后来文件占用：我们拒绝删除那个文件（它没有备份），
    // 于是每次进页面都会得到同一结果，必须给「移除安装记录」这条出路。
    GamePatchErrorCode.TARGET_CHANGED,
    -> true
    else -> false
}
