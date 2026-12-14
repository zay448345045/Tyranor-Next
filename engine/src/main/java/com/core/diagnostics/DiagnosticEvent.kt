package com.core.diagnostics

import android.content.Intent
import com.core.engine.LaunchContract
import org.json.JSONArray
import org.json.JSONObject

enum class DiagnosticSource { APP, ENGINE, SYSTEM }

enum class DiagnosticSeverity { INFO, WARN, ERROR, FATAL }

enum class DiagnosticTermination { NORMAL, REPLACED, STARTUP_FAILED, WATCHDOG }

private val identifier = Regex("[A-Z][A-Z0-9_]{0,95}")
private val uuid = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
private val key = Regex("[a-z0-9:-]{1,90}")
private val frame = Regex("[A-Za-z0-9_.$<>-]{1,160}(:[0-9]{1,8})?")

internal fun String?.diagnosticId(): String? = this?.takeIf { uuid.matches(it) }
private fun String?.identifier(): String? = this?.takeIf { identifier.matches(it) }
private fun String?.frame(): String? = this?.takeIf { frame.matches(it) }

data class DiagnosticCode @JvmOverloads constructor(
    val id: String,
    val source: DiagnosticSource,
    val operation: String,
    val stage: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.ERROR,
) {
    internal fun valid(): Boolean = identifier.matches(id) && identifier.matches(operation) && identifier.matches(stage)
}

data class DiagnosticContext @JvmOverloads constructor(
    val engine: String? = null,
    val launchId: String? = null,
    val attempt: Int? = null,
    val operationId: String? = null,
) {
    internal fun sanitized() = DiagnosticContext(
        engine.identifier(), launchId.diagnosticId(), attempt?.takeIf { it in 1..100 }, operationId.diagnosticId(),
    )

    companion object {
        @JvmStatic fun fromIntent(intent: Intent?): DiagnosticContext = try {
            DiagnosticContext(
                engine = intent?.getStringExtra(LaunchContract.DIAGNOSTIC_ENGINE),
                launchId = intent?.getStringExtra(LaunchContract.DIAGNOSTIC_LAUNCH_ID),
                attempt = intent?.getIntExtra(LaunchContract.DIAGNOSTIC_ATTEMPT, 1),
                operationId = intent?.getStringExtra(LaunchContract.DIAGNOSTIC_OPERATION_ID),
            ).sanitized()
        } catch (_: RuntimeException) {
            DiagnosticContext()
        }
    }
}

class DiagnosticDetails private constructor(
    val status: Int?,
    val count: Int?,
    val exceptionType: String?,
    val frames: List<String>,
) {
    @JvmOverloads constructor(status: Int? = null, count: Int? = null) : this(status, count, null, emptyList())

    companion object {
        private val trustedPrefixes = listOf(
            "com.tyranor.next.", "com.tyranor.runtime.", "com.core.", "com.akira.", "com.yuri.",
            "com.ies_net.", "org.tvp.", "org.libsdl", "org.cocos2dx.", "bridge.",
            "java.", "javax.", "android.", "androidx.", "kotlin.", "kotlinx.",
        )

        @JvmStatic fun fromException(error: Throwable): DiagnosticDetails {
            val type = error.javaClass.name.takeIf { name -> trustedPrefixes.any(name::startsWith) } ?: "Throwable"
            // Avoid file names, thread names and exception messages. OOM takes the minimal path.
            val frames = if (error is OutOfMemoryError) emptyList() else error.stackTrace.asSequence()
                .filter { entry -> trustedPrefixes.any(entry.className::startsWith) }
                .mapNotNull { entry -> "${entry.className}.${entry.methodName}:${entry.lineNumber.coerceIn(0, 99_999_999)}".frame() }
                .take(12).toList()
            return DiagnosticDetails(null, null, type.frame(), frames)
        }

        internal fun decode(json: JSONObject): DiagnosticDetails {
            val stack = json.optJSONArray("frames")
            val frames = (0 until minOf(stack?.length() ?: 0, 12)).mapNotNull {
                stack?.optString(it).frame()?.takeIf { name -> trustedPrefixes.any(name::startsWith) }
            }
            val type = json.optString("exceptionType").frame()?.takeIf { name -> name == "Throwable" || trustedPrefixes.any(name::startsWith) }
            return DiagnosticDetails(json.optionalInt("status"), json.optionalInt("count"), type, frames)
        }
    }
}

@ConsistentCopyVisibility
data class DiagnosticEvent internal constructor(
    val eventId: String,
    val wallTimeMs: Long,
    val process: String,
    val source: DiagnosticSource,
    val operation: String,
    val stage: String,
    val severity: DiagnosticSeverity,
    val code: String,
    val context: DiagnosticContext,
    val details: DiagnosticDetails,
    val repeatCount: Int,
    val appVersionCode: Long?,
    val processInstanceId: String?,
    val pid: Int?,
    val elapsedTimeNs: Long?,
    val sequence: Long?,
)

data class DiagnosticSnapshot(
    val generation: String,
    val events: List<DiagnosticEvent>,
    val dropped: Long,
    val limited: Boolean,
    val incomplete: Boolean = false,
)

internal object DiagnosticCodec {
    const val MAX_RECORD_BYTES = 4096

    fun encode(event: DiagnosticEvent): String = JSONObject().apply {
        put("schemaVersion", 1)
        put("eventId", event.eventId)
        put("wallTimeMs", event.wallTimeMs)
        put("process", event.process)
        put("source", event.source.name)
        put("operation", event.operation)
        put("stage", event.stage)
        put("severity", event.severity.name)
        put("code", event.code)
        put("engine", event.context.engine)
        put("launchId", event.context.launchId)
        put("attempt", event.context.attempt)
        put("operationId", event.context.operationId)
        put("repeatCount", event.repeatCount)
        put("appVersionCode", event.appVersionCode)
        put("processInstanceId", event.processInstanceId)
        put("pid", event.pid)
        put("elapsedTimeNs", event.elapsedTimeNs?.toString())
        put("sequence", event.sequence)
        put("details", JSONObject().apply {
            put("status", event.details.status)
            put("count", event.details.count)
            put("exceptionType", event.details.exceptionType)
            if (event.details.frames.isNotEmpty()) put("frames", JSONArray(event.details.frames))
        })
    }.toString()

    fun decode(line: String): DiagnosticEvent? = runCatching {
        val json = JSONObject(line)
        if (json.optInt("schemaVersion") != 1) return null
        DiagnosticEvent(
            eventId = json.getString("eventId").takeIf(key::matches) ?: return null,
            wallTimeMs = json.getLong("wallTimeMs").takeIf { it >= 0 } ?: return null,
            process = json.getString("process").takeIf(DiagnosticStore::validProcess) ?: return null,
            source = DiagnosticSource.valueOf(json.getString("source")),
            operation = json.getString("operation").identifier() ?: return null,
            stage = json.getString("stage").identifier() ?: return null,
            severity = DiagnosticSeverity.valueOf(json.getString("severity")),
            code = json.getString("code").identifier() ?: return null,
            context = DiagnosticContext(json.optString("engine"), json.optString("launchId"),
                json.optionalInt("attempt"), json.optString("operationId")).sanitized(),
            details = json.optJSONObject("details")?.let(DiagnosticDetails::decode) ?: DiagnosticDetails(),
            repeatCount = json.optInt("repeatCount", 1).coerceAtLeast(1),
            appVersionCode = json.optionalLong("appVersionCode"),
            processInstanceId = json.optString("processInstanceId").diagnosticId(),
            pid = json.optionalInt("pid"),
            elapsedTimeNs = json.optionalLong("elapsedTimeNs"),
            sequence = json.optionalLong("sequence"),
        )
    }.getOrNull()
}

private fun JSONObject.optionalInt(name: String): Int? = optString(name).toIntOrNull()
internal fun JSONObject.optionalLong(name: String): Long? = optString(name).toLongOrNull()
