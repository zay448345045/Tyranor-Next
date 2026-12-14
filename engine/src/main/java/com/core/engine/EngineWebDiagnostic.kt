package com.core.engine

import android.webkit.ConsoleMessage
import com.core.diagnostics.DiagnosticContext
import com.core.diagnostics.DiagnosticDetails

/** The Web hosts share error classification while each host retains its own navigation lifecycle. */
internal object EngineWebDiagnostic {
    fun network(context: DiagnosticContext, mainFrame: Boolean, initial: Boolean, status: Int?) {
        val diagnostic = when {
            initial -> EngineHostDiagnostic.ENGINE_WEB_INITIAL_NETWORK_FAILED
            mainFrame -> EngineHostDiagnostic.ENGINE_WEB_MAIN_NETWORK_FAILED
            else -> EngineHostDiagnostic.ENGINE_WEB_RESOURCE_NETWORK_FAILED
        }
        diagnostic.record(context, DiagnosticDetails(status = status))
    }

    fun http(context: DiagnosticContext, mainFrame: Boolean, initial: Boolean, status: Int) {
        val diagnostic = when {
            initial -> EngineHostDiagnostic.ENGINE_WEB_INITIAL_HTTP_FAILED
            mainFrame -> EngineHostDiagnostic.ENGINE_WEB_MAIN_HTTP_FAILED
            else -> EngineHostDiagnostic.ENGINE_WEB_RESOURCE_HTTP_FAILED
        }
        diagnostic.record(context, DiagnosticDetails(status = status))
    }

    fun console(context: DiagnosticContext, level: ConsoleMessage.MessageLevel?) {
        val diagnostic = when (level) {
            ConsoleMessage.MessageLevel.ERROR -> EngineHostDiagnostic.ENGINE_WEB_JAVASCRIPT_ERROR
            ConsoleMessage.MessageLevel.WARNING -> EngineHostDiagnostic.ENGINE_WEB_JAVASCRIPT_WARNING
            else -> return
        }
        diagnostic.record(context)
    }
}
