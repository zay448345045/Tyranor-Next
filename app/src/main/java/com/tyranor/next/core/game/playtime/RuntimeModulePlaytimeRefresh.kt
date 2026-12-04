package com.tyranor.next.core.game.playtime

import android.content.Context
import android.util.Log
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.engine.runtime.RuntimeModuleBindings
import com.tyranor.next.core.engine.runtime.RuntimeModuleDiscoveryResult
import com.tyranor.next.core.engine.runtime.RuntimeModuleRegistry
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.storage.GameLibraryFacade
import com.tyranor.next.core.process.AppProcess
import com.tyranor.next.core.settings.AppSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.security.MessageDigest

/** Reads optional exports for recently played or currently opened games in the main process. */
internal object RuntimeModulePlaytimeRefresh {
    private const val TAG = "RuntimeModulePlaytime"
    private const val RETRY_DELAY_MILLIS = 400L
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshSlots = Semaphore(2)
    private val inFlight = HashMap<Binding, Job>()

    suspend fun refreshRecent(context: Context) {
        refresh(context) { app -> GameLibraryFacade.loadRecentGames(app).map(ScanGame::uri) }
    }

    suspend fun refreshGame(context: Context, gameUri: String) {
        if (gameUri.isNotBlank()) refresh(context) { listOf(gameUri) }
    }

    private suspend fun refresh(context: Context, requestedGames: (Context) -> List<String>) {
        if (!AppProcess.isMain(context)) return
        val app = context.applicationContext
        try {
            withContext(Dispatchers.IO) {
                val requested = requestedGames(app).distinct()
                if (requested.isEmpty()) return@withContext
                val enabled = AppSettingsStore.getEnabledRuntimeModules(app)
                if (enabled.isEmpty()) return@withContext
                val games = GameLibraryFacade.loadGames(app).associateBy(ScanGame::uri)
                val bindings = requested.mapNotNull { uri ->
                    games[uri]?.let(::bindingOf)?.takeIf { it.packageName in enabled }
                }
                if (bindings.isEmpty()) return@withContext
                val discovery = RuntimeModuleRegistry.refresh(app) as? RuntimeModuleDiscoveryResult.Success
                    ?: return@withContext
                val found = discovery.modules.filter { it.enabled }.mapTo(HashSet()) { it.packageName }
                bindings.filter { it.packageName in found }.map { enqueue(app, it) }.joinAll()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Could not refresh module playtime", failure)
        }
    }

    private fun enqueue(context: Context, binding: Binding): Job = synchronized(inFlight) {
        inFlight[binding] ?: refreshScope.launch(start = CoroutineStart.LAZY) {
            try {
                refreshBinding(context, binding)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "Could not import module playtime", failure)
            }
        }.also { job ->
            inFlight[binding] = job
            job.invokeOnCompletion {
                synchronized(inFlight) { inFlight.remove(binding, job) }
            }
            job.start()
        }
    }

    private suspend fun refreshBinding(context: Context, binding: Binding) {
        var previousHash: ByteArray? = null
        // A module may publish its pause checkpoint just after the launcher returns to the foreground.
        repeat(2) { attempt ->
            if (attempt > 0) delay(RETRY_DELAY_MILLIS)
            refreshSlots.withPermit {
                if (!isCurrent(context, binding)) return
                val bytes = RuntimeModulePlaytimeReader.read(context, binding.gameUri, binding.packageName)
                    ?: return@withPermit
                val hash = MessageDigest.getInstance("SHA-256").digest(bytes)
                if (previousHash?.contentEquals(hash) == true) return@withPermit
                previousHash = hash
                val records = decodeRuntimeModulePlaytime(bytes) ?: return@withPermit
                GamePlaytimeRepository.importRuntimeModule(context, binding.gameUri, binding.packageName, records) {
                    isCurrent(context, binding)
                }
            }
        }
    }

    private fun isCurrent(context: Context, binding: Binding): Boolean {
        val modules = RuntimeModuleRegistry.state.value
        return modules.lastError == null &&
            modules.modules.any { it.enabled && it.packageName == binding.packageName } &&
            binding.packageName in AppSettingsStore.getEnabledRuntimeModules(context) &&
            GameLibraryFacade.findCachedGame(binding.gameUri)?.let(::bindingOf) == binding
    }

    private fun bindingOf(game: ScanGame): Binding? {
        val current = RuntimeModuleBindings.builtInSystemNnn(game)
        if (current.engine != EngineType.RUNTIME_MODULE) return null
        val packageName = current.runtimeModulePackage?.takeIf { it.isNotBlank() } ?: return null
        return Binding(current.uri, packageName)
    }

    private data class Binding(val gameUri: String, val packageName: String)
}
