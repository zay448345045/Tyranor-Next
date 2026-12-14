package com.core.engine

import android.app.Activity
import android.content.Intent
import com.core.diagnostics.DiagnosticCode
import com.core.diagnostics.DiagnosticContext
import com.core.diagnostics.DiagnosticDetails
import com.core.diagnostics.DiagnosticSeverity
import com.core.diagnostics.DiagnosticSeverity.INFO
import com.core.diagnostics.DiagnosticSeverity.WARN
import com.core.diagnostics.DiagnosticSource
import com.core.diagnostics.DiagnosticTermination
import com.core.diagnostics.Diagnostics

/** Structured outcomes owned by the host or an existing host callback. */
internal enum class EngineHostDiagnostic(
    operation: String,
    stage: String,
    severity: DiagnosticSeverity = DiagnosticSeverity.ERROR,
) {
    ENGINE_STARTUP_OVERLAY_RELEASED("LAUNCH", "PRESENTATION", INFO),
    ENGINE_STARTUP_FAILED("LAUNCH", "STARTUP"),
    ENGINE_LAUNCH_CONTEXT_REUSED("LAUNCH", "ADMISSION", INFO),
    ENGINE_LAUNCH_CONTEXT_REJECTED("LAUNCH", "ADMISSION", INFO),
    ENGINE_GAME_DIRECTORY_INVALID("LAUNCH", "PREPARE"),
    ENGINE_ENTRY_MISSING("LAUNCH", "PREPARE"),
    ENGINE_ASAR_UNREADABLE("LAUNCH", "PREPARE"),
    ENGINE_SAVE_DIRECTORY_UNAVAILABLE("LAUNCH", "PREPARE"),
    ENGINE_LIBRARY_UNAVAILABLE("LAUNCH", "NATIVE_LOAD"),
    ENGINE_NATIVE_INITIALIZATION_FAILED("LAUNCH", "NATIVE_INIT"),
    ENGINE_NATIVE_RUNTIME_FAILED("RUNTIME", "NATIVE_STEP"),
    ENGINE_NATIVE_CALLBACK_SETUP_FAILED("RUNTIME", "NATIVE_INIT", WARN),
    ENGINE_NATIVE_MAIN_RETURNED_NONZERO("RUNTIME", "NATIVE_MAIN", WARN),
    ENGINE_SURFACE_STARTUP_TIMEOUT("LAUNCH", "FIRST_FRAME"),
    ENGINE_SURFACE_SOURCE_INVALID("LAUNCH", "FIRST_FRAME"),
    ENGINE_SURFACE_COPY_FAILED("LAUNCH", "FIRST_FRAME"),
    ENGINE_SURFACE_UNAVAILABLE("LAUNCH", "FIRST_FRAME"),
    ENGINE_WEB_SERVER_START_FAILED("LAUNCH", "LOCAL_SERVER"),
    ENGINE_WEB_ASSET_UNAVAILABLE("LAUNCH", "PREPARE"),
    ENGINE_WEB_ASSET_FALLBACK("LAUNCH", "PREPARE", WARN),
    ENGINE_WEB_NAVIGATION_CONSUMED("LAUNCH", "NAVIGATION"),
    ENGINE_WEB_INITIAL_NETWORK_FAILED("LAUNCH", "NETWORK"),
    ENGINE_WEB_MAIN_NETWORK_FAILED("WEB", "NETWORK"),
    ENGINE_WEB_RESOURCE_NETWORK_FAILED("WEB", "NETWORK", WARN),
    ENGINE_WEB_INITIAL_HTTP_FAILED("LAUNCH", "HTTP"),
    ENGINE_WEB_MAIN_HTTP_FAILED("WEB", "HTTP"),
    ENGINE_WEB_RESOURCE_HTTP_FAILED("WEB", "HTTP", WARN),
    ENGINE_WEB_CERTIFICATE_REJECTED("WEB", "SECURITY", WARN),
    ENGINE_WEB_JAVASCRIPT_ERROR("WEB", "JAVASCRIPT", WARN),
    ENGINE_WEB_JAVASCRIPT_WARNING("WEB", "JAVASCRIPT", WARN),
    ENGINE_WEB_RENDERER_CRASHED("WEB", "RENDERER"),
    ENGINE_WEB_RENDERER_RECLAIMED("WEB", "RENDERER", WARN),
    ENGINE_WEB_VISUAL_STATE_FAILED("LAUNCH", "FIRST_FRAME"),
    ENGINE_WEB_READINESS_FALLBACK("LAUNCH", "FIRST_FRAME", WARN),
    ENGINE_WEB_SAVE_FLUSH_FAILED("SAVE", "WEB_STORAGE", WARN),
    ENGINE_SAVE_WRITE_FAILED("SAVE", "WRITE"),
    ENGINE_SAVE_READ_FAILED("SAVE", "READ"),
    ENGINE_SAVE_VALIDATION_FAILED("SAVE", "VALIDATE"),
    ENGINE_SAVE_RECOVERY_REQUIRED("SAVE", "RESTORE", WARN),
    ENGINE_ARTEMIS_COMPATIBILITY_RETRY("LAUNCH", "RETRY", WARN),
    ENGINE_ARTEMIS_COMPATIBILITY_RETRY_FAILED("LAUNCH", "RETRY"),
    ENGINE_ARTEMIS_BOOTSTRAP_FAILED("LAUNCH", "NATIVE_LOAD"),
    ENGINE_VIDEO_PLAYBACK_FAILED("VIDEO", "PLAYBACK", WARN),
    ENGINE_VIDEO_PREPARATION_FAILED("VIDEO", "PREPARE", WARN),
    ENGINE_GRAPHICS_PRESENTATION_FALLBACK("GRAPHICS", "PRESENTATION", WARN),
    ENGINE_AUDIO_INITIALIZATION_FAILED("AUDIO", "INITIALIZE", WARN),
    ENGINE_MANUAL_UNAVAILABLE("MANUAL", "OPEN", WARN),
    ENGINE_SENA_FIRST_FRAME_TIMEOUT("LAUNCH", "FIRST_FRAME"),
    ENGINE_ETHORNELL_FORCED_EXIT("RUNTIME", "WATCHDOG"),
    ENGINE_CMVS_HANDSHAKE_FAILED("LAUNCH", "NATIVE_INIT"),
    ENGINE_CMVS_LIBRARY_LOAD_FAILED("LAUNCH", "NATIVE_LOAD"),
    ENGINE_CMVS_ENTRYPOINT_MISSING("LAUNCH", "NATIVE_INIT"),
    ENGINE_SDL_UNSUPPORTED_RECREATION("LAUNCH", "ADMISSION"),
    ENGINE_SDL_LIBRARY_SETUP_FAILED("LAUNCH", "NATIVE_LOAD"),
    ENGINE_DEVICE_REQUIREMENT_UNMET("LAUNCH", "PREPARE"),
    ;

    private val code = DiagnosticCode(name, DiagnosticSource.ENGINE, operation, stage, severity)

    @JvmOverloads
    fun record(context: DiagnosticContext, details: DiagnosticDetails = DiagnosticDetails()) =
        Diagnostics.record(code, context, details)

    @JvmOverloads
    fun record(activity: Activity, details: DiagnosticDetails = DiagnosticDetails()) =
        record(DiagnosticContext.fromIntent(activity.intent), details)

    companion object {
        @JvmStatic fun bind(activity: Activity) = Diagnostics.bindHost(DiagnosticContext.fromIntent(activity.intent))

        @JvmStatic fun recordAdmission(intent: Intent?, rejected: Boolean) {
            val context = DiagnosticContext.fromIntent(intent)
            if (context.launchId == null) return
            (if (rejected) ENGINE_LAUNCH_CONTEXT_REJECTED else ENGINE_LAUNCH_CONTEXT_REUSED).record(context)
        }

        @JvmStatic fun recordTermination(activity: Activity, termination: DiagnosticTermination) =
            Diagnostics.recordTermination(DiagnosticContext.fromIntent(activity.intent), termination)

        @JvmStatic fun surfaceFailure(failure: EngineSurfaceReadyProbe.Failure) = when (failure) {
            EngineSurfaceReadyProbe.Failure.TIMEOUT -> ENGINE_SURFACE_STARTUP_TIMEOUT
            EngineSurfaceReadyProbe.Failure.SOURCE_INVALID -> ENGINE_SURFACE_SOURCE_INVALID
            EngineSurfaceReadyProbe.Failure.PIXEL_COPY_ERROR -> ENGINE_SURFACE_COPY_FAILED
            EngineSurfaceReadyProbe.Failure.SURFACE_UNAVAILABLE -> ENGINE_SURFACE_UNAVAILABLE
        }
    }
}
