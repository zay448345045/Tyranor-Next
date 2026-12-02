package com.tyranor.next.ui.settings

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.EngineSettingsStore
import com.tyranor.next.core.settings.GodotSettings
import com.tyranor.next.theme.MiuixSettingsTheme
import com.tyranor.next.theme.PageTextColor
import com.tyranor.next.ui.common.AppSecondaryTopBar
import com.tyranor.next.ui.common.SwitchPreference
import com.tyranor.next.ui.common.TopBarIcon
import com.tyranor.next.ui.common.motion.skipEntranceOnDrag
import com.tyranor.next.ui.common.notice.AppNotice
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun GodotSettingsScreen(engine: EngineType, @StringRes titleRes: Int) {
    val context = LocalContext.current
    var settings by remember(engine) { mutableStateOf(EngineSettingsStore.loadGodot(context, engine)) }

    MiuixSettingsTheme {
        Scaffold(
            modifier = Modifier.skipEntranceOnDrag(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                AppSecondaryTopBar(
                    title = stringResource(titleRes),
                    background = Color.Transparent,
                    contentColor = PageTextColor,
                    trailing = {
                        TopBarIcon(
                            painterResource(R.drawable.ic_save),
                            stringResource(R.string.engine_settings_save_content_description),
                            MiuixTheme.colorScheme.primary,
                        ) {
                            EngineSettingsStore.saveGodot(context, engine, settings)
                            AppNotice.makeText(context, R.string.engine_settings_saved, Toast.LENGTH_SHORT).show()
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
                    EngineCard(stringResource(R.string.engine_settings_godot_gamepad)) {
                        GodotSettingsRows(settings) { settings = it }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GodotSettingsRows(
    settings: GodotSettings,
    global: GodotSettings? = null,
    onChange: (GodotSettings) -> Unit,
) {
    GodotSwitch(R.string.engine_settings_godot_diagonal_movement, settings.diagonalMovement, global?.diagonalMovement) {
        onChange(settings.copy(diagonalMovement = it))
    }
    GodotSwitch(R.string.engine_settings_godot_hide_gamepad, settings.hideGamepad, global?.hideGamepad) {
        onChange(settings.copy(hideGamepad = it))
    }
    GodotSwitch(R.string.engine_settings_godot_haptic_feedback, settings.hapticFeedback, global?.hapticFeedback) {
        onChange(settings.copy(hapticFeedback = it))
    }
}

@Composable
private fun GodotSwitch(
    @StringRes titleRes: Int,
    value: Boolean?,
    globalValue: Boolean?,
    onChange: (Boolean?) -> Unit,
) {
    val title = stringResource(titleRes)
    if (globalValue != null) {
        OverrideSwitch(title, globalValue, value, onSet = onChange)
    } else {
        SwitchPreference(title = title, checked = value == true, onCheckedChange = { onChange(it) })
    }
}
