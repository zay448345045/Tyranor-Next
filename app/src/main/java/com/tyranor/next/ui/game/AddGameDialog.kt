package com.tyranor.next.ui.game

import com.tyranor.next.ui.common.DialogActionButton
import com.tyranor.next.ui.common.DialogActionRole
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tyranor.next.R
import com.tyranor.next.theme.DialogItemSurface
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.AppNavItem
import com.tyranor.next.ui.common.motion.ProvideEntrance
import com.tyranor.next.ui.common.motion.skipEntranceOnDrag
import com.tyranor.next.ui.common.motion.staggeredEntrance

/**
 * 「添加游戏」分支弹窗（游戏页顶栏入口）：选择扫描添加（SAF 目录，自动识别受支持引擎）、
 * 添加 PC 游戏（SAF 目录 + exe，经外置 Winlator 启动）或安卓游戏（已安装应用列表）。
 * 选择后关闭本弹窗，由调用方挂载对应二级弹窗或直接进入目录选择。
 */
@Composable
internal fun AddGameDialog(
    onDismiss: () -> Unit,
    onAddFolder: () -> Unit,
    onAddPc: () -> Unit,
    onAddAndroid: () -> Unit,
) {
    // 分支入口点击后：本弹窗先沉下退场，再挂载对应二级弹窗（一出一进，不再瞬间替换）
    val exitHandle = rememberGameDialogExitHandle()
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(R.string.game_add_dialog_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            exitHandle.capture()
            // 分支入口依次弹入；扫描添加为推荐路径，置于首位
            ProvideEntrance {
            Column(
                modifier = Modifier.fillMaxWidth().skipEntranceOnDrag(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AppNavItem(
                    modifier = Modifier.staggeredEntrance(0),
                    title = stringResource(R.string.game_add_folder),
                    summary = stringResource(R.string.game_add_folder_summary),
                    leadingIcon = R.drawable.ic_sheet_folder,
                    containerColor = DialogItemSurface,
                    indication = null,
                    onClick = { exitHandle.closeThen(onAddFolder) },
                )
                AppNavItem(
                    modifier = Modifier.staggeredEntrance(1),
                    title = stringResource(R.string.game_add_pc),
                    summary = stringResource(R.string.game_add_pc_summary),
                    leadingIcon = R.drawable.ic_sheet_pc,
                    containerColor = DialogItemSurface,
                    indication = null,
                    onClick = { exitHandle.closeThen(onAddPc) },
                )
                AppNavItem(
                    modifier = Modifier.staggeredEntrance(2),
                    title = stringResource(R.string.game_add_android),
                    summary = stringResource(R.string.game_add_android_summary),
                    leadingIcon = R.drawable.ic_sheet_phone,
                    containerColor = DialogItemSurface,
                    indication = null,
                    onClick = { exitHandle.closeThen(onAddAndroid) },
                )
            }
            }
        },
        actions = listOf(
            DialogActionButton(
                text = stringResource(R.string.common_cancel),
                role = DialogActionRole.Cancel,
                onClick = onDismiss,
            ),
        ),
    )
}
