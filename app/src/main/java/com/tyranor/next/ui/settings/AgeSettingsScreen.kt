package com.tyranor.next.ui.settings

import android.widget.Toast
import androidx.annotation.StringRes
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
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.tyranor.next.R
import com.tyranor.next.core.engine.external.AgeExternalEngineModule
import com.tyranor.next.core.engine.external.ExternalEngineLauncher
import com.tyranor.next.core.engine.external.ExternalEngineUpdate
import com.tyranor.next.core.engine.external.ExternalEngineUpdateChecker
import com.tyranor.next.core.settings.AgeSettings
import com.tyranor.next.core.settings.EngineSettingsStore
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.NoRippleTextButton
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
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AgeSettingsScreen() {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(EngineSettingsStore.loadAge(context)) }
    var moduleReady by remember {
        mutableStateOf(ExternalEngineLauncher.isPackageInstalled(context, AgeExternalEngineModule))
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        moduleReady = ExternalEngineLauncher.isPackageInstalled(context, AgeExternalEngineModule)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val moduleUpdate by produceState<ExternalEngineUpdate?>(null, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            value = ExternalEngineUpdateChecker.check(context, AgeExternalEngineModule)
        }
    }

    MiuixSettingsTheme {
        Scaffold(
            modifier = Modifier.skipEntranceOnDrag(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                AppSecondaryTopBar(
                    title = stringResource(R.string.engine_settings_age_title),
                    background = Color.Transparent,
                    contentColor = PageTextColor,
                    trailing = {
                        TopBarIcon(
                            painterResource(R.drawable.ic_save),
                            stringResource(R.string.engine_settings_save_content_description),
                            MiuixTheme.colorScheme.primary,
                        ) {
                            EngineSettingsStore.saveAge(context, settings)
                            AppNotice.makeText(
                                context,
                                R.string.engine_settings_saved,
                                Toast.LENGTH_SHORT,
                                kind = AppNotice.Kind.Success,
                            ).show()
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(top = padding.calculateTopPadding()),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Box(Modifier.staggeredEntrance(0)) {
                        EngineCard(stringResource(R.string.engine_settings_age_card)) {
                            ExternalHostStatusRow(installed = moduleReady, update = moduleUpdate)
                            ExpandVisibility(!moduleReady || moduleUpdate != null) {
                                val actionLabel = if (moduleUpdate != null) {
                                    R.string.engine_module_download_latest
                                } else {
                                    R.string.engine_settings_impacto_module_get
                                }
                                NoRippleTextButton(
                                    text = stringResource(actionLabel),
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                    onClick = {
                                        val opened = moduleUpdate?.let {
                                            ExternalEngineLauncher.openInstallPage(context, it.releasesUrl)
                                        } ?: ExternalEngineLauncher.openInstallPage(context, AgeExternalEngineModule)
                                        if (!opened) {
                                            AppNotice.makeText(
                                                context,
                                                R.string.engine_open_download_failed,
                                                Toast.LENGTH_SHORT,
                                                kind = AppNotice.Kind.Failure,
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
                        EngineCard(stringResource(R.string.engine_settings_age_runtime)) {
                            AgeSettingsRows(settings) { settings = it }
                        }
                    }
                }
            }
        }
    }
}

private enum class ExternalHostState { Ready, UpdateAvailable, Unavailable }

/** 外置宿主安装与更新检测状态行（对齐 MAGES. 外置模块卡片样式），AGE 与 Minori 设置页共用。 */
@Composable
internal fun ExternalHostStatusRow(installed: Boolean, update: ExternalEngineUpdate?) {
    val state = when {
        update != null -> ExternalHostState.UpdateAvailable
        installed -> ExternalHostState.Ready
        else -> ExternalHostState.Unavailable
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.engine_settings_impacto_module_status),
                style = MaterialTheme.typography.titleMedium,
            )
            BlurCrossfade(Triple(state, update?.installedVersion, update?.latestVersion)) { (currentState, curVer, latestVer) ->
                val summary = when {
                    currentState == ExternalHostState.UpdateAvailable && curVer != null && latestVer != null ->
                        stringResource(R.string.engine_module_update_versions, curVer, latestVer)
                    currentState == ExternalHostState.Ready ->
                        stringResource(R.string.engine_module_installed)
                    else ->
                        stringResource(R.string.engine_module_install_or_update)
                }
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        BlurCrossfade(state) { currentState ->
            val icon = when (currentState) {
                ExternalHostState.Ready -> Icons.Filled.CheckCircle
                ExternalHostState.UpdateAvailable -> Icons.AutoMirrored.Filled.Help
                ExternalHostState.Unavailable -> Icons.Filled.Cancel
            }
            val tint = when (currentState) {
                ExternalHostState.Ready -> MiuixTheme.colorScheme.primary
                ExternalHostState.UpdateAvailable -> MaterialTheme.colorScheme.tertiary
                ExternalHostState.Unavailable -> MaterialTheme.colorScheme.error
            }
            Icon(
                painter = rememberSharedVectorPainter(icon),
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = tint,
            )
        }
    }
}

@Composable
internal fun AgeSettingsRows(
    settings: AgeSettings,
    global: AgeSettings? = null,
    onChange: (AgeSettings) -> Unit,
) {
    val base = (global ?: AgeSettings.Defaults).withFallback(AgeSettings.Defaults)
    val isOverride = global != null

    AgeChoice(
        R.string.engine_settings_renderer,
        AgeSettings.RENDER_BACKENDS.zip(
            listOf(
                stringResource(R.string.engine_settings_age_renderer_gl),
                stringResource(R.string.engine_settings_age_renderer_software),
            ),
        ),
        settings.renderBackend,
        requireNotNull(base.renderBackend),
        isOverride,
    ) { onChange(settings.copy(renderBackend = it)) }

    AgeChoice(
        R.string.engine_settings_age_chinese_text,
        AgeSettings.CHINESE_TEXT_MODES.zip(
            listOf(
                stringResource(R.string.engine_settings_age_chinese_auto),
                stringResource(R.string.engine_settings_age_chinese_on),
                stringResource(R.string.engine_settings_age_chinese_off),
            ),
        ),
        settings.chineseText,
        requireNotNull(base.chineseText),
        isOverride,
    ) { onChange(settings.copy(chineseText = it)) }

    AgeChoice(
        R.string.engine_settings_age_language,
        AgeSettings.LANGUAGES.zip(
            listOf(
                stringResource(R.string.engine_settings_age_follow_app),
                stringResource(R.string.engine_settings_age_lang_zh_hans),
                stringResource(R.string.engine_settings_age_lang_zh_hant),
                stringResource(R.string.settings_language_ja),
                stringResource(R.string.settings_language_en),
            ),
        ),
        settings.language,
        requireNotNull(base.language),
        isOverride,
    ) { onChange(settings.copy(language = it)) }

    AgeSwitch(
        R.string.engine_settings_age_no_mods,
        settings.noMods,
        base.noMods == true,
        isOverride,
    ) { onChange(settings.copy(noMods = it)) }

    AgeSwitch(
        R.string.engine_settings_age_allow_bmp_as_agf,
        settings.allowBmpAsAgf,
        base.allowBmpAsAgf == true,
        isOverride,
    ) { onChange(settings.copy(allowBmpAsAgf = it)) }

    AgeSwitch(
        R.string.engine_settings_age_touch_controls,
        settings.touchControls,
        base.touchControls == true,
        isOverride,
    ) { onChange(settings.copy(touchControls = it)) }
}

@Composable
private fun AgeChoice(
    @StringRes label: Int,
    options: List<Pair<String, String>>,
    value: String?,
    base: String,
    isOverride: Boolean,
    onChange: (String?) -> Unit,
) {
    val title = stringResource(label)
    if (isOverride) {
        val optionMap = options.toMap()
        OverrideChoice(title, optionMap, base, value, emptyLabel = optionMap[""].orEmpty(), onSet = onChange)
    } else {
        DropdownRow(title, options, value ?: base, onChange)
    }
}

@Composable
private fun AgeSwitch(
    @StringRes label: Int,
    value: Boolean?,
    base: Boolean,
    isOverride: Boolean,
    onChange: (Boolean?) -> Unit,
) {
    val title = stringResource(label)
    if (isOverride) {
        OverrideSwitch(title, base, value, onSet = onChange)
    } else {
        SwitchPreference(
            modifier = Modifier.pressSquish(scale = PressSquishDefaults.RowScale),
            title = title,
            checked = value ?: base,
            onCheckedChange = onChange,
        )
    }
}
