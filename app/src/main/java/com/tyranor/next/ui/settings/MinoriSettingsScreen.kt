package com.tyranor.next.ui.settings

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.tyranor.next.core.engine.external.ExternalEngineLauncher
import com.tyranor.next.core.engine.external.ExternalEngineUpdate
import com.tyranor.next.core.engine.external.ExternalEngineUpdateChecker
import com.tyranor.next.core.engine.external.MinoriExternalEngineModule
import com.tyranor.next.core.settings.EngineSettingsStore
import com.tyranor.next.core.settings.MinoriSettings
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.NoRippleTextButton
import com.tyranor.next.ui.common.TopBarIcon
import com.tyranor.next.ui.common.motion.PressSquishDefaults
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.skipEntranceOnDrag
import com.tyranor.next.ui.common.motion.staggeredEntrance
import com.tyranor.next.ui.common.notice.AppNotice
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun MinoriSettingsScreen() {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(EngineSettingsStore.loadMinori(context)) }
    var moduleReady by remember {
        mutableStateOf(ExternalEngineLauncher.checkInstallation(context, MinoriExternalEngineModule) == null)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        moduleReady = ExternalEngineLauncher.checkInstallation(context, MinoriExternalEngineModule) == null
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val moduleUpdate by produceState<ExternalEngineUpdate?>(null, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            value = ExternalEngineUpdateChecker.check(context, MinoriExternalEngineModule)
        }
    }

    MiuixSettingsTheme {
        Scaffold(
            modifier = Modifier.skipEntranceOnDrag(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                AppSecondaryTopBar(
                    title = stringResource(R.string.engine_settings_minori_title),
                    background = Color.Transparent,
                    contentColor = PageTextColor,
                    trailing = {
                        TopBarIcon(
                            painterResource(R.drawable.ic_save),
                            stringResource(R.string.engine_settings_save_content_description),
                            MiuixTheme.colorScheme.primary,
                        ) {
                            EngineSettingsStore.saveMinori(context, settings)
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
                        EngineCard(stringResource(R.string.engine_settings_minori_card)) {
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
                                        } ?: ExternalEngineLauncher.openInstallPage(context, MinoriExternalEngineModule)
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
                        EngineCard(stringResource(R.string.engine_settings_minori_runtime)) {
                            MinoriSettingsRows(settings) { settings = it }
                            Text(
                                stringResource(R.string.external_minori_settings_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 全局页与单游戏页共用；[global] 非空表示单游戏覆盖模式。 */
@Composable
internal fun MinoriSettingsRows(
    settings: MinoriSettings,
    global: MinoriSettings? = null,
    onChange: (MinoriSettings) -> Unit,
) {
    val isOverride = global != null
    val followGame = stringResource(R.string.engine_settings_minori_follow_game)

    MinoriChoice(
        R.string.external_minori_language,
        listOf(
            MinoriSettings.LANGUAGE_AUTO to stringResource(R.string.external_minori_language_auto),
            MinoriSettings.LANGUAGE_JA to stringResource(R.string.external_minori_language_ja),
            MinoriSettings.LANGUAGE_ZH_CN to stringResource(R.string.external_minori_language_zh),
        ),
        settings.gameLanguage,
        global?.gameLanguage ?: MinoriSettings.LANGUAGE_AUTO,
        isOverride,
        followGame,
    ) { onChange(settings.copy(gameLanguage = it)) }

    // 0..100 的十档；空值 = 不下发（单游戏模式下由「跟随全局」表达，不单列）。
    val percentOptions = (MinoriSettings.PERCENT step 10).map { it.toString() to "$it%" }

    @Composable
    fun percent(@StringRes label: Int, value: Int?, globalValue: Int?, onSet: (Int?) -> Unit) {
        MinoriChoice(
            label, percentOptions, value?.toString(), globalValue?.toString().orEmpty(), isOverride, followGame,
        ) { onSet(it?.toIntOrNull()) }
    }

    percent(R.string.engine_settings_minori_text_speed, settings.textSpeed, global?.textSpeed) {
        onChange(settings.copy(textSpeed = it))
    }
    percent(R.string.engine_settings_minori_read_text_speed, settings.readTextSpeed, global?.readTextSpeed) {
        onChange(settings.copy(readTextSpeed = it))
    }
    percent(R.string.engine_settings_minori_auto_speed, settings.autoSpeed, global?.autoSpeed) {
        onChange(settings.copy(autoSpeed = it))
    }
    percent(R.string.engine_settings_minori_bgm_volume, settings.bgmVolume, global?.bgmVolume) {
        onChange(settings.copy(bgmVolume = it))
    }
    percent(R.string.engine_settings_minori_voice_volume, settings.voiceVolume, global?.voiceVolume) {
        onChange(settings.copy(voiceVolume = it))
    }
    percent(R.string.engine_settings_minori_se_volume, settings.seVolume, global?.seVolume) {
        onChange(settings.copy(seVolume = it))
    }

    // 三态开关：null = 全局页不下发 / 单游戏页跟随全局；未设置时开关停在宿主引擎的默认位置，摘要标明跟随对象。
    val followGlobalAndGame = stringResource(R.string.engine_settings_follow_global_with_value, followGame)
    val followGlobal = stringResource(R.string.engine_settings_follow_global)
    val restoreGlobal = stringResource(R.string.engine_settings_restore_follow_global)
    val restoreGame = stringResource(R.string.engine_settings_minori_restore_follow_game)

    @Composable
    fun toggle(
        @StringRes label: Int,
        value: Boolean?,
        globalValue: Boolean?,
        engineDefault: Boolean,
        onSet: (Boolean?) -> Unit,
    ) {
        OverrideSwitch(
            label = stringResource(label),
            global = globalValue ?: engineDefault,
            override = value,
            followSummary = when {
                !isOverride -> followGame
                globalValue == null -> followGlobalAndGame
                else -> followGlobal
            },
            restoreText = if (isOverride) restoreGlobal else restoreGame,
            modifier = Modifier.pressSquish(scale = PressSquishDefaults.RowScale),
            onSet = onSet,
        )
    }

    toggle(
        R.string.engine_settings_minori_stop_voice, settings.stopVoiceOnAdvance, global?.stopVoiceOnAdvance, false,
    ) { onChange(settings.copy(stopVoiceOnAdvance = it)) }
    toggle(R.string.engine_settings_minori_screen_effects, settings.screenEffects, global?.screenEffects, true) {
        onChange(settings.copy(screenEffects = it))
    }
    toggle(R.string.engine_settings_minori_sprite_animation, settings.spriteAnimation, global?.spriteAnimation, true) {
        onChange(settings.copy(spriteAnimation = it))
    }
    toggle(R.string.engine_settings_minori_quick_bar, settings.quickBar, global?.quickBar, true) {
        onChange(settings.copy(quickBar = it))
    }
}

/**
 * 三态下拉行。[value] 为 null 时：单游戏模式表示跟随全局，全局模式停在「跟随游戏内设置」
 * （语言没有该项，停在首项「自动」）。
 */
@Composable
private fun MinoriChoice(
    @StringRes label: Int,
    options: List<Pair<String, String>>,
    value: String?,
    globalValue: String,
    isOverride: Boolean,
    followGameLabel: String,
    onChange: (String?) -> Unit,
) {
    val title = stringResource(label)
    if (isOverride) {
        OverrideChoice(title, options.toMap(), globalValue, value, emptyLabel = followGameLabel, onSet = onChange)
    } else {
        val withFollow = if (options.first().first == MinoriSettings.LANGUAGE_AUTO) {
            options
        } else {
            listOf("" to followGameLabel) + options
        }
        DropdownRow(title, withFollow, value.orEmpty()) { onChange(it.ifEmpty { null }) }
    }
}
