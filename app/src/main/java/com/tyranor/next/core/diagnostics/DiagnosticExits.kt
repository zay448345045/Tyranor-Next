package com.tyranor.next.core.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.core.diagnostics.DiagnosticCode
import com.core.diagnostics.DiagnosticContext
import com.core.diagnostics.DiagnosticDetails
import com.core.diagnostics.DiagnosticSeverity
import com.core.diagnostics.DiagnosticSource
import com.core.diagnostics.Diagnostics
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/** Reads short, structured exit metadata. Raw descriptions, ANR traces and tombstones stay with Android. */
internal object DiagnosticExits {
    private val running = AtomicBoolean()
    private const val RECENT_EXITS = 64
    private const val JOIN_WINDOW_MS = 5_000L
    private const val RETENTION_MS = 7 * 24 * 60 * 60 * 1000L

    fun refresh(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !running.compareAndSet(false, true)) return
        try {
            runCatching { importRecent(context) }
        } finally {
            running.set(false)
        }
    }

    fun clear(context: Context) {
        val known = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { history(context).map { exitId(it) }.toSet() }.getOrDefault(emptySet())
        } else emptySet()
        Diagnostics.clear(context, known)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun importRecent(context: Context) {
        val state = Diagnostics.exitState(context)
        val now = System.currentTimeMillis()
        val recent = history(context).filter { it.timestamp in (now - RETENTION_MS)..now }
        if (recent.isEmpty()) return
        val local = Diagnostics.snapshot(context, 128) {
            it.code == "JVM_UNCAUGHT_EXCEPTION" || it.code.startsWith("ENGINE_EXIT_") || it.code == "APP_HOST_REPLACED"
        }
        if (local.generation != state.generation) return
        val events = recent.mapNotNull { exit ->
            val process = Diagnostics.processBucket(context.packageName, exit.processName)
            val summary = Diagnostics.parseProcessSummary(exit.processStateSummary)
            val candidates = local.events.filter { event ->
                val sameInstance = if (summary != null) summary.processInstanceId == event.processInstanceId else event.pid == exit.pid
                event.process == process && sameInstance && exit.timestamp - event.wallTimeMs in 0..JOIN_WINDOW_MS
            }
            val evidence = if (summary != null || (process != "unknown" && candidates.isNotEmpty() &&
                    candidates.map { it.processInstanceId }.distinct().singleOrNull() != null)) candidates else emptyList()
            if (state.clearedWallTimeMs > 0 && summary?.generation != state.generation && evidence.isEmpty()) return@mapNotNull null
            if (exit.reason == ApplicationExitInfo.REASON_CRASH && evidence.any { it.code == "JVM_UNCAUGHT_EXCEPTION" }) return@mapNotNull null
            if (mayBeIntentional(exit) && evidence.any { it.code.startsWith("ENGINE_EXIT_") }) return@mapNotNull null
            if (exit.reason == ApplicationExitInfo.REASON_SIGNALED && exit.status == 9 && local.events.any {
                    it.code == "APP_HOST_REPLACED" && it.details.status == exit.pid &&
                        it.context.engine?.lowercase() == process && exit.timestamp - it.wallTimeMs in 0..JOIN_WINDOW_MS
                }) return@mapNotNull null
            val code = classify(exit.reason)
            val owner = evidence.firstOrNull()?.context ?: DiagnosticContext(launchId = summary?.launchId)
            Diagnostics.systemExit(exitId(exit), exit.timestamp, process, exit.pid, code, owner,
                DiagnosticDetails(status = exit.status), summary?.processInstanceId)
        }
        Diagnostics.importExits(context, state.generation, events)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun history(context: Context): List<ApplicationExitInfo> = context.getSystemService(ActivityManager::class.java)
        ?.getHistoricalProcessExitReasons(context.packageName, 0, RECENT_EXITS).orEmpty()
        .filter { it.packageUid == android.os.Process.myUid() }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun exitId(exit: ApplicationExitInfo): String {
        val key = "${exit.processName}:${exit.pid}:${exit.timestamp}:${exit.reason}:${exit.status}"
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return "exit:" + digest.take(16).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun mayBeIntentional(exit: ApplicationExitInfo): Boolean =
        (exit.reason == ApplicationExitInfo.REASON_EXIT_SELF && exit.status == 0) ||
            (exit.reason == ApplicationExitInfo.REASON_SIGNALED && exit.status == 9)

    @RequiresApi(Build.VERSION_CODES.R)
    private fun classify(reason: Int): DiagnosticCode {
        val (id, severity) = when (reason) {
            ApplicationExitInfo.REASON_CRASH -> "SYSTEM_JVM_CRASH" to DiagnosticSeverity.FATAL
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "SYSTEM_NATIVE_CRASH" to DiagnosticSeverity.FATAL
            ApplicationExitInfo.REASON_ANR -> "SYSTEM_ANR" to DiagnosticSeverity.ERROR
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "SYSTEM_INITIALIZATION_FAILED" to DiagnosticSeverity.ERROR
            ApplicationExitInfo.REASON_LOW_MEMORY -> "SYSTEM_LOW_MEMORY" to DiagnosticSeverity.WARN
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> "SYSTEM_USER_STOPPED" to DiagnosticSeverity.INFO
            ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "SYSTEM_PACKAGE_UPDATED" to DiagnosticSeverity.INFO
            ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "SYSTEM_PERMISSION_CHANGED" to DiagnosticSeverity.INFO
            else -> "SYSTEM_EXIT_UNCONFIRMED" to DiagnosticSeverity.INFO
        }
        return DiagnosticCode(id, DiagnosticSource.SYSTEM, "PROCESS", "EXIT", severity)
    }
}
