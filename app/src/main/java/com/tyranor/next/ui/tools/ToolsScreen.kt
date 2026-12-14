package com.tyranor.next.ui.tools

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tyranor.next.R
import com.tyranor.next.core.engine.runtime.RuntimeModuleRegistry
import com.tyranor.next.core.game.launch.EngineLauncher
import com.tyranor.next.ui.archive.ArchiveUnpackActivity
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.ui.common.BannerEntryCard
import com.tyranor.next.ui.common.FeatureEntryCard
import com.tyranor.next.ui.common.AppTopBar
import com.tyranor.next.ui.common.LaunchErrorDialog
import com.tyranor.next.ui.common.LaunchErrorState
import com.tyranor.next.ui.common.coachAnchor
import com.tyranor.next.ui.common.glassNavBottomInset
import com.tyranor.next.ui.common.motion.staggeredEntrance
import com.tyranor.next.ui.common.motion.startActivityWithPageTransition
import com.tyranor.next.ui.common.toErrorState
import com.tyranor.next.ui.runtime.EngineModuleManagementActivity
import com.tyranor.next.ui.save.WebDavSettingsActivity
import com.tyranor.next.ui.settings.DiagnosticsActivity
import com.tyranor.next.ui.settings.InputSettingsActivity
import com.tyranor.next.ui.settings.PrivacySettingsActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ToolEntry(
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
fun ToolsScreen(
    modifier: Modifier = Modifier,
    onCoachAnchorChanged: (Rect) -> Unit = {},
    reportCoachAnchor: Boolean = true,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 锚点生命周期跟随页面，而不是 LazyColumn 首项；拖动时保留上一帧目标，避免立即退化为全屏拦截。
    DisposableEffect(reportCoachAnchor) {
        onDispose { onCoachAnchorChanged(Rect.Zero) }
    }
    var launchError by remember { mutableStateOf<LaunchErrorState?>(null) }
    var launchingNative by remember { mutableStateOf(false) }
    val gameMediaHiding: GameMediaHidingViewModel = viewModel()
    // 置顶横幅的模块计数：进程内快照直接读取；模块发现由 MainScreen 在回到前台时统一刷新
    // （延迟 1.5s 避开安装器 / 包替换窗口），本页不再重复发现
    val moduleSnapshot by RuntimeModuleRegistry.state.collectAsStateWithLifecycle()
    val entries = listOf(
        ToolEntry(R.string.side_panel_kr2_native_title, R.drawable.ic_settings_engine, enabled = !launchingNative) {
            if (!launchingNative) {
                launchingNative = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            EngineLauncher.launchNativeKirikiroidUi(context)
                        }
                        launchError = result.toErrorState(context)
                    } finally {
                        launchingNative = false
                    }
                }
            }
        },
        ToolEntry(R.string.side_panel_archive_tool_title, R.drawable.ic_sheet_archive) {
            startActivityWithPageTransition(context, ArchiveUnpackActivity.createIntent(context))
        },
        ToolEntry(R.string.webdav_title, R.drawable.ic_save_cloud) {
            startActivityWithPageTransition(context, WebDavSettingsActivity.createIntent(context))
        },
        ToolEntry(R.string.side_panel_input_tool_title, R.drawable.ic_input_gamepad) {
            startActivityWithPageTransition(context, InputSettingsActivity.createIntent(context))
        },
        ToolEntry(R.string.privacy_settings_title, R.drawable.ic_settings_privacy) {
            startActivityWithPageTransition(context, PrivacySettingsActivity.createIntent(context))
        },
        ToolEntry(R.string.diagnostics_title, R.drawable.ic_tools_diagnostics) {
            startActivityWithPageTransition(context, DiagnosticsActivity.createIntent(context))
        },
        ToolEntry(
            R.string.tools_hide_game_images,
            R.drawable.ic_tools_hide_game_images,
            enabled = !gameMediaHiding.running,
            onClick = gameMediaHiding::hideImages,
        ),
    )
    MiuixSettingsTheme {
        Column(modifier.fillMaxSize()) {
            AppTopBar(title = stringResource(R.string.nav_tools))
            LazyColumn(
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp + glassNavBottomInset()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 引擎模块管理单独置顶为横幅卡，其余工具条目保持统一入口卡列表
                item(key = "engine_modules") {
                    BannerEntryCard(
                        title = stringResource(R.string.tools_engine_module_title),
                        summary = stringResource(R.string.tools_engine_module_summary),
                        statusText = if (moduleSnapshot.loaded) {
                            stringResource(
                                R.string.tools_engine_module_count,
                                moduleSnapshot.modules.size,
                            )
                        } else {
                            ""
                        },
                        iconRes = R.drawable.ic_engine_manage,
                        modifier = Modifier
                            .staggeredEntrance(0)
                            .coachAnchor(reportCoachAnchor, onCoachAnchorChanged),
                        onClick = {
                            startActivityWithPageTransition(
                                context,
                                EngineModuleManagementActivity.createIntent(context),
                            )
                        },
                    )
                }
                itemsIndexed(entries, key = { _, entry -> entry.title }) { index, entry ->
                    FeatureEntryCard(
                        title = stringResource(entry.title),
                        iconRes = entry.icon,
                        modifier = Modifier.staggeredEntrance(index + 1),
                        enabled = entry.enabled,
                        onClick = entry.onClick,
                    )
                }
            }
        }
    }
    launchError?.let { state ->
        LaunchErrorDialog(state = state, onDismiss = { launchError = null })
    }
}
