package com.tyranor.next.core.diagnostics

import com.core.diagnostics.DiagnosticCode
import com.core.diagnostics.DiagnosticDetails
import com.core.diagnostics.DiagnosticSeverity
import com.core.diagnostics.DiagnosticSource
import com.core.diagnostics.Diagnostics
import kotlinx.coroutines.CancellationException

internal enum class AppDiagnosticOperation {
    AUTH, COVER, GAME_LIBRARY, GAME_SCAN, GAME_SAVE, HOME_WEB, ONLINE_PATCH,
    PLAY_STATUS, SETTINGS, UPDATE, WEB_DAV, XP3,
}

/** Stage and reason are code identifiers defined by the owning app domain. */
internal object AppDiagnostics {
    inline fun <T> observeFailure(
        operation: AppDiagnosticOperation,
        stage: String,
        reason: (Exception) -> String? = { "FAILED" },
        block: () -> T,
    ): T = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        runCatching { reason(error)?.let { record(operation, stage, it, error = error) } }
        throw error
    }

    fun record(
        operation: AppDiagnosticOperation,
        stage: String,
        reason: String = "FAILED",
        error: Throwable? = null,
        status: Int? = null,
        count: Int? = null,
        warning: Boolean = false,
    ) {
        if (error is CancellationException) return
        Diagnostics.record(
            code = DiagnosticCode(
                "APP_${operation.name}_${stage}_$reason",
                DiagnosticSource.APP,
                operation.name,
                stage,
                if (warning) DiagnosticSeverity.WARN else DiagnosticSeverity.ERROR,
            ),
            details = if (error != null) {
                runCatching { DiagnosticDetails.fromException(error) }.getOrElse { DiagnosticDetails() }
            } else {
                DiagnosticDetails(status = status, count = count)
            },
        )
    }
}
