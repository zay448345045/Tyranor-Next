package com.tyranor.next.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.tyranor.next.R
import com.tyranor.next.core.engine.external.ExternalEngineLauncher
import com.tyranor.next.core.engine.external.YurisExternalEngineModule
import com.tyranor.next.core.settings.EngineSettingsStore
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.NoRippleTextButton
import com.tyranor.next.ui.common.Slider
import com.tyranor.next.ui.common.SliderValueHeader
import com.tyranor.next.ui.common.SwitchPreference
import com.tyranor.next.ui.common.TopBarIcon
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.PressSquishDefaults
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.skipEntranceOnDrag
import com.tyranor.next.ui.common.motion.staggeredEntrance
import com.tyranor.next.ui.common.notice.AppNotice
import com.tyranor.next.ui.common.rememberSharedVectorPainter
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * YU-RIS 外置宿主全局设置：宿主安装状态 + 画面 / 文本与字体 / 音频 / 兼容性 / 输入与调试。
 * 由顶部保存按钮统一落盘；字体保存原始本地路径（不复制），启动时随设置下发给宿主
 * （宿主是独立 APK，读不到主 App 私有目录）。
 */
@Composable
internal fun YurisSettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(EngineSettingsStore.loadYuris(context)) }
    var moduleInstalled by remember {
        mutableStateOf(ExternalEngineLauncher.isPackageInstalled(context, YurisExternalEngineModule))
    }
    var importingFont by remember { mutableStateOf(false) }

    // 从安装器返回后刷新宿主状态（与 EasyRPG / Impacto 设置页一致）
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        moduleInstalled = ExternalEngineLauncher.isPackageInstalled(context, YurisExternalEngineModule)
    }

    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && !importingFont) {
            importingFont = true
            scope.launch {
                try {
                    val imported = resolveYurisFontPath(context, uri)
                    if (imported != null) {
                        settings = settings.copy(fontFile = imported)
                    } else {
                        AppNotice.makeText(
                            context,
                            R.string.engine_settings_yuris_font_path_unavailable,
                            Toast.LENGTH_SHORT,
                            AppNotice.Kind.Failure,
                        ).show()
                    }
                } finally {
                    importingFont = false
                }
            }
        }
    }

    MiuixSettingsTheme {
        Scaffold(
            modifier = Modifier.skipEntranceOnDrag(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                AppSecondaryTopBar(
                    title = stringResource(R.string.engine_settings_yuris_title),
                    background = Color.Transparent,
                    contentColor = PageTextColor,
                    trailing = {
                        TopBarIcon(
                            painterResource(R.drawable.ic_save),
                            stringResource(R.string.engine_settings_save_content_description),
                            MiuixTheme.colorScheme.primary,
                        ) {
                            EngineSettingsStore.saveYuris(context, settings)
                            AppNotice.makeText(
                                context,
                                R.string.engine_settings_saved,
                                Toast.LENGTH_SHORT,
                                AppNotice.Kind.Success,
                            ).show()
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().navigationBarsPadding()
                    .padding(top = padding.calculateTopPadding()),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Box(Modifier.staggeredEntrance(0)) {
                        EngineCard(stringResource(R.string.engine_settings_yuris_card)) {
                            YurisHostStatusRow(moduleInstalled)
                            ExpandVisibility(!moduleInstalled) {
                                NoRippleTextButton(
                                    text = stringResource(R.string.engine_settings_yuris_module_get),
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    onClick = {
                                        if (!ExternalEngineLauncher.openInstallPage(context, YurisExternalEngineModule)) {
                                            AppNotice.makeText(
                                                context,
                                                R.string.engine_open_download_failed,
                                                Toast.LENGTH_SHORT,
                                                AppNotice.Kind.Failure,
                                            ).show()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
                item {
                    Box(Modifier.staggeredEntrance(1)) {
                        EngineCard(stringResource(R.string.engine_settings_yuris_card_display)) {
                            YurisIntSliderRow(
                                title = stringResource(R.string.engine_settings_yuris_fps),
                                valueText = stringResource(R.string.engine_settings_yuris_fps_value, settings.fps),
                                value = settings.fps,
                                range = EngineSettingsStore.YURIS_FPS_RANGE,
                                onValueChange = {
                                    settings = settings.copy(
                                        fps = EngineSettingsStore.normalizeYurisFps(it),
                                    )
                                },
                            )
                            DropdownRow(
                                stringResource(R.string.engine_settings_yuris_backend),
                                yurisBackendOptions(),
                                settings.backend,
                            ) {
                                settings = settings.copy(backend = EngineSettingsStore.normalizeYurisBackend(it))
                            }
                            // GPU 接口只对 wgpu 后端有意义；soft 后端下整行隐藏。
                            if (settings.backend == EngineSettingsStore.YURIS_BACKEND_WGPU) {
                                DropdownRow(
                                    stringResource(R.string.engine_settings_yuris_gpu_backend),
                                    yurisGpuBackendOptions(),
                                    settings.gpuBackend,
                                ) {
                                    settings = settings.copy(
                                        gpuBackend = EngineSettingsStore.normalizeYurisGpuBackend(it),
                                    )
                                }
                            }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_bilinear),
                                settings.bilinearScale,
                            ) { settings = settings.copy(bilinearScale = it) }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_snapshot_defer),
                                settings.snapshotDefer,
                            ) { settings = settings.copy(snapshotDefer = it) }
                        }
                    }
                }
                item {
                    Box(Modifier.staggeredEntrance(2)) {
                        EngineCard(stringResource(R.string.engine_settings_yuris_card_text_font)) {
                            DropdownRow(
                                stringResource(R.string.engine_settings_yuris_patch),
                                yurisPatchOptions(),
                                settings.patch,
                            ) {
                                settings = settings.copy(patch = EngineSettingsStore.normalizeYurisPatch(it))
                            }
                            FontPreference(
                                label = stringResource(R.string.engine_settings_yuris_font),
                                value = settings.fontFile.substringAfterLast('/')
                                    .substringAfterLast('\\')
                                    .ifBlank { stringResource(R.string.engine_settings_yuris_font_none) },
                                followLabel = stringResource(R.string.engine_settings_yuris_font_none),
                                onFollow = {
                                    if (!importingFont) settings = settings.copy(fontFile = "")
                                },
                                onPick = { if (!importingFont) fontPicker.launch("*/*") },
                                enabled = !importingFont,
                            )
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_font_fallback),
                                settings.fontFallback,
                            ) { settings = settings.copy(fontFallback = it) }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_font_lock),
                                settings.fontLock,
                            ) { settings = settings.copy(fontLock = it) }
                        }
                    }
                }
                item {
                    Box(Modifier.staggeredEntrance(3)) {
                        EngineCard(stringResource(R.string.engine_settings_yuris_card_audio)) {
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_audio),
                                settings.audio,
                            ) { settings = settings.copy(audio = it) }
                        }
                    }
                }
                item {
                    Box(Modifier.staggeredEntrance(4)) {
                        EngineCard(stringResource(R.string.engine_settings_yuris_card_compat)) {
                            DropdownRow(
                                stringResource(R.string.engine_settings_yuris_compat_mode),
                                yurisCompatOptions(),
                                settings.compatMode,
                            ) {
                                settings = settings.copy(
                                    compatMode = EngineSettingsStore.normalizeYurisCompatMode(it),
                                )
                            }
                            DropdownRow(
                                stringResource(R.string.engine_settings_yuris_movie_backend),
                                yurisMovieBackendOptions(),
                                settings.movieBackend,
                            ) {
                                settings = settings.copy(
                                    movieBackend = EngineSettingsStore.normalizeYurisMovieBackend(it),
                                )
                            }
                            DropdownRow(
                                stringResource(R.string.engine_settings_yuris_save_codec),
                                yurisSaveCodecOptions(),
                                settings.saveCodec,
                            ) {
                                settings = settings.copy(
                                    saveCodec = EngineSettingsStore.normalizeYurisSaveCodec(it),
                                )
                            }
                        }
                    }
                }
                item {
                    Box(Modifier.staggeredEntrance(5)) {
                        EngineCard(stringResource(R.string.engine_settings_yuris_card_input)) {
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_mouse_mode),
                                settings.mouseMode,
                            ) { settings = settings.copy(mouseMode = it) }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_show_fps),
                                settings.showFps,
                            ) { settings = settings.copy(showFps = it) }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_show_version),
                                settings.showVersion,
                            ) { settings = settings.copy(showVersion = it) }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_prefetch),
                                settings.prefetch,
                            ) { settings = settings.copy(prefetch = it) }
                            YurisSwitchRow(
                                stringResource(R.string.engine_settings_yuris_debug_log),
                                settings.debugLog,
                            ) { settings = settings.copy(debugLog = it) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun YurisHostStatusRow(installed: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.engine_settings_yuris_module_status),
                style = MaterialTheme.typography.titleMedium,
            )
            BlurCrossfade(installed) { isInstalled ->
                Text(
                    stringResource(
                        if (isInstalled) R.string.engine_module_installed else R.string.engine_module_install_or_update,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        BlurCrossfade(installed) { isInstalled ->
            Icon(
                painter = rememberSharedVectorPainter(if (isInstalled) Icons.Filled.CheckCircle else Icons.Filled.Cancel),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (isInstalled) MiuixTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun YurisSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    SwitchPreference(
        modifier = Modifier.pressSquish(scale = PressSquishDefaults.RowScale),
        title = title,
        checked = checked,
        onCheckedChange = onCheckedChange,
    )
}

@Composable
private fun YurisIntSliderRow(
    title: String,
    valueText: String,
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        SliderValueHeader(
            title = title,
            value = valueText,
            modifier = Modifier.fillMaxWidth(),
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(range.first, range.last)) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
