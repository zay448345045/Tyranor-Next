package com.tyranor.next.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.engine.runtime.RuntimeModuleBindings
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.playtime.GamePlaytimeRepository
import com.tyranor.next.core.game.playtime.GamePlaytimeStats
import com.tyranor.next.core.game.playtime.RuntimeModulePlaytimeRefresh
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart

internal fun ScanGame.hasNativePlaytime(): Boolean =
    GamePlaytimeRepository.supports(RuntimeModuleBindings.builtInSystemNnn(this).engine)

private fun ScanGame.mayHaveModulePlaytime(): Boolean =
    engine == EngineType.RUNTIME_MODULE ||
        (engine == EngineType.UNKNOWN && !runtimeModulePackage.isNullOrBlank())

internal fun ScanGame.showsPlaytimeStats(stats: GamePlaytimeStats?): Boolean =
    hasNativePlaytime() || (mayHaveModulePlaytime() && (stats?.totalMillis ?: 0L) > 0L)

@Composable
internal fun observeGamePlaytime(game: ScanGame): GamePlaytimeStats? {
    if (!game.hasNativePlaytime() && !game.mayHaveModulePlaytime()) return null
    val context = LocalContext.current.applicationContext
    return key(context, game.uri) {
        val flow = remember { GamePlaytimeRepository.observe(context, game.uri) }
        flow.collectAsStateWithLifecycle(initialValue = null).value
    }
}

/** Refreshes an opened game, or recent module games when the main window regains focus. */
@Composable
internal fun RefreshRuntimeModulePlaytime(game: ScanGame? = null) {
    if (game != null && (game.engine != EngineType.RUNTIME_MODULE || game.runtimeModulePackage.isNullOrBlank())) return
    val gameUri = game?.uri
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val window = LocalWindowInfo.current
    LaunchedEffect(context, lifecycle, window, gameUri, game?.runtimeModulePackage) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            snapshotFlow { window.isWindowFocused }
                .onStart { if (gameUri != null) emit(true) }
                .distinctUntilChanged()
                .filter { it }
                .collectLatest {
                    if (gameUri == null) {
                        RuntimeModulePlaytimeRefresh.refreshRecent(context)
                    } else {
                        RuntimeModulePlaytimeRefresh.refreshGame(context, gameUri)
                    }
                }
        }
    }
}
