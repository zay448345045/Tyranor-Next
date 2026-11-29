package com.tyranor.next.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tyranor.next.R
import com.tyranor.next.core.settings.EngineSettingsStore
import com.tyranor.next.ui.common.SwitchPreference
import com.tyranor.next.ui.common.motion.PressSquishDefaults
import com.tyranor.next.ui.common.motion.pressSquish
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Ren'Py 8.6 运行时设置卡片（全局）。
 *
 * 与 [RenPySettingsCard]（JoiPlay 插件开关）分开：两者的键、默认值都不同，8.6 运行时只读本卡片的设置。
 * 控件只更新本地状态，由外层顶部保存按钮统一落盘。
 */
@Composable
internal fun RenPy86SettingsCard(
    settings: EngineSettingsStore.RenPy86,
    onSettings: (EngineSettingsStore.RenPy86) -> Unit,
) {
    val triState = renpy86TriStateOptions()

    EngineCard(stringResource(R.string.engine_settings_renpy86_card)) {
        Text(
            stringResource(R.string.engine_settings_renpy86_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MiuixTheme.colorScheme.onBackground,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        RenPy86GroupLabel(stringResource(R.string.engine_settings_renpy_group_performance))
        DropdownRow(stringResource(R.string.engine_settings_renpy_hw_video), triState, settings.hwVideo) {
            onSettings(settings.copy(hwVideo = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy_vsync), settings.vsync) {
            onSettings(settings.copy(vsync = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy_less_memory), settings.lessMemory) {
            onSettings(settings.copy(lessMemory = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy86_less_updates), settings.lessUpdates) {
            onSettings(settings.copy(lessUpdates = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy_phone_small_variant), settings.phoneSmallVariant) {
            onSettings(settings.copy(phoneSmallVariant = it))
        }

        RenPy86GroupLabel(stringResource(R.string.engine_settings_renpy86_group_save))
        DropdownRow(stringResource(R.string.engine_settings_renpy_autosave), triState, settings.autosave) {
            onSettings(settings.copy(autosave = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy_recompile), settings.recompile) {
            onSettings(settings.copy(recompile = it))
        }

        RenPy86GroupLabel(stringResource(R.string.engine_settings_renpy86_group_controls))
        RenPy86Switch(stringResource(R.string.engine_settings_renpy86_virtual_keys), settings.virtualKeys) {
            onSettings(settings.copy(virtualKeys = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy86_gamepad), settings.gamepad) {
            onSettings(settings.copy(gamepad = it))
        }
        RenPy86Switch(stringResource(R.string.engine_settings_renpy86_update_check), settings.updateCheck) {
            onSettings(settings.copy(updateCheck = it))
        }
    }
}

@Composable
private fun RenPy86Switch(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    SwitchPreference(
        modifier = Modifier.pressSquish(scale = PressSquishDefaults.RowScale),
        title = title,
        checked = checked,
        onCheckedChange = onCheckedChange,
    )
}

@Composable
private fun RenPy86GroupLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 2.dp),
    )
}
