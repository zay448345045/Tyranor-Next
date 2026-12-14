package com.tyranor.next.ui.tools

import android.app.Application
import android.util.Log
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tyranor.next.R
import com.tyranor.next.core.game.storage.GameMediaHider
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.core.privacy.AppLockController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class GameMediaHidingViewModel(private val application: Application) : AndroidViewModel(application) {
    var running by mutableStateOf(false)
        private set

    fun hideImages() {
        if (running) return
        running = true
        viewModelScope.launch {
            try {
                val context = AppLocaleController.wrap(application)
                Toast.makeText(context, R.string.tools_hide_game_images_running, Toast.LENGTH_SHORT).show()
                val report = hideLibrary()
                val message = when {
                    report == null -> context.getString(R.string.tools_hide_game_images_failed)
                    report.failed > 0 -> context.getString(R.string.tools_hide_game_images_incomplete, report.failed)
                    report.hidden == 0 -> context.getString(R.string.tools_hide_game_images_empty)
                    else -> context.getString(R.string.tools_hide_game_images_done)
                }
                if (!AppLockController.lockedState.value) {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            } finally {
                running = false
            }
        }
    }

    private suspend fun hideLibrary(): GameMediaHider.Report? = try {
        GameMediaHider.hideLibrary(application)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Log.w("GameMediaHiding", "Could not read the game library", failure)
        null
    }
}
