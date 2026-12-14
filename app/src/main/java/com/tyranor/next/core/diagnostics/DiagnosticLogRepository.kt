package com.tyranor.next.core.diagnostics

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import com.core.diagnostics.DiagnosticEvent
import com.core.diagnostics.DiagnosticSeverity
import com.core.diagnostics.DiagnosticSnapshot
import com.core.diagnostics.DiagnosticSource
import com.core.diagnostics.Diagnostics
import com.tyranor.next.BuildConfig
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal enum class LogSource { ALL, APP, ENGINE, SYSTEM }

internal enum class LogLevel { FAILURES, ALL, FATAL, ERROR, WARNING, INFO }

internal enum class LogPeriod(val durationMs: Long) {
    DAY(86_400_000),
    WEEK(7 * 86_400_000L),
}

internal data class LogFilter(
    val source: LogSource = LogSource.ALL,
    val level: LogLevel = LogLevel.FAILURES,
    val period: LogPeriod = LogPeriod.WEEK,
    val launchId: String? = null,
) {
    fun forLaunch(id: String) = LogFilter(level = LogLevel.ALL, launchId = id)
}

internal data class LogEntry(
    val id: String,
    val timeMs: Long,
    val process: String,
    val source: LogSource,
    val level: LogLevel,
    val code: String,
    val operation: String,
    val stage: String,
    val engine: String?,
    val launchId: String?,
    val attempt: Int?,
    val operationId: String?,
    val versionCode: Long?,
    val repetitions: Int,
    val status: Int?,
    val count: Int?,
    val exceptionType: String?,
    val frames: List<String>,
)

internal data class LogCursor(val timeMs: Long, val eventId: String)

internal data class LogPage(
    val generation: String,
    val entries: List<LogEntry>,
    val next: LogCursor?,
    val dropped: Long,
)

internal sealed interface LogExportPreparation {
    data class Ready(val ticket: String, val fileName: String) : LogExportPreparation
    data object Empty : LogExportPreparation
    data object Busy : LogExportPreparation
    data object Failed : LogExportPreparation
}

internal enum class LogExportResult { SAVED, CANCELLED, FAILED, PARTIAL, EXPIRED }

/** Serializes staged exports and clears for the main process. */
internal object DiagnosticLogRepository {
    private const val PAGE_SIZE = 50
    private const val EXPORT_SCAN_LIMIT = 4_096
    private val operations = Mutex()
    private val clearEpoch = AtomicLong()
    private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val exportDateFormat = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    private var pending: StagedExport? = null
    private var invalidatedTicket: String? = null

    private data class StagedExport(val ticket: String, val generation: String, val epoch: Long, val file: File)

    suspend fun page(context: Context, filter: LogFilter, after: LogCursor?, refresh: Boolean): LogPage =
        withContext(Dispatchers.IO) {
            if (refresh) {
                operations.withLock {
                    if (pending == null) {
                        // A staging cleanup failure must not hide already persisted events.
                        runCatching { deleteLocalCopies(exportDirectory(context)) }
                    }
                }
                DiagnosticExits.refresh(context)
            }
            val matches = filter.predicate()
            val snapshot = readCompleteDiagnosticSnapshot {
                Diagnostics.snapshot(context, PAGE_SIZE + 1) { event ->
                    matches(event) && (after == null || event.wallTimeMs < after.timeMs ||
                        (event.wallTimeMs == after.timeMs && event.eventId < after.eventId))
                }
            }
            val entries = snapshot.events.take(PAGE_SIZE).map(DiagnosticEvent::logEntry)
            val next = entries.lastOrNull()?.takeIf { snapshot.events.size > PAGE_SIZE }
            LogPage(snapshot.generation, entries, next?.let { LogCursor(it.timeMs, it.id) }, snapshot.dropped)
        }

    suspend fun clear(context: Context) {
        clearEpoch.incrementAndGet()
        withContext(Dispatchers.IO) {
            operations.withLock {
                pending?.let { invalidatedTicket = it.ticket }
                pending = null
                deleteLocalCopies(exportDirectory(context))
                DiagnosticExits.clear(context)
            }
        }
    }

    suspend fun prepare(context: Context, filter: LogFilter): LogExportPreparation {
        val ticket = UUID.randomUUID().toString()
        try {
            return withContext(Dispatchers.IO) {
                operations.withLock {
                    if (pending != null) return@withLock LogExportPreparation.Busy
                    val epoch = clearEpoch.get()
                    val directory = exportDirectory(context)
                    deleteLocalCopies(directory)
                    if (!directory.isDirectory && !directory.mkdirs()) return@withLock LogExportPreparation.Failed
                    val part = File(directory, "export.part")
                    val staged = File(directory, "export.zip")
                    val matches = filter.predicate()
                    try {
                        repeat(2) { attempt ->
                            val snapshot = try {
                                Diagnostics.snapshot(context, EXPORT_SCAN_LIMIT, matches)
                            } catch (failure: IOException) {
                                if (attempt == 0) return@repeat
                                throw failure
                            }
                            if (snapshot.incomplete) return@repeat
                            if (snapshot.events.isEmpty()) return@withLock LogExportPreparation.Empty
                            val coroutine = currentCoroutineContext()
                            val manifest = manifest(filter, snapshot.dropped)
                            DiagnosticArchive.write(
                                output = part.outputStream(),
                                rows = snapshot.events.asSequence().map { event ->
                                    coroutine.ensureActive()
                                    ensureEpoch(epoch)
                                    Diagnostics.encode(event)
                                },
                                manifest = manifest,
                                limited = snapshot.limited,
                            )
                            ensureEpoch(epoch)
                            if (snapshot.generation == Diagnostics.generation(context)) {
                                if (!part.renameTo(staged)) throw IOException("Cannot stage diagnostic export")
                                pending = StagedExport(ticket, snapshot.generation, epoch, staged)
                                val now = Instant.now().atZone(ZoneId.systemDefault())
                                val name = "TyranorNext-diagnostics-${exportDateFormat.format(now)}.zip"
                                return@withLock LogExportPreparation.Ready(ticket, name)
                            }
                        }
                        LogExportPreparation.Failed
                    } finally {
                        part.delete()
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { discard(ticket) }
            throw cancelled
        } catch (_: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { discard(ticket) }
            return LogExportPreparation.Failed
        }
    }

    /** Finishes only the staged export for this picker callback. */
    suspend fun deliver(context: Context, ticket: String?, uri: Uri?): LogExportResult {
        val caller = currentCoroutineContext()
        return withContext(NonCancellable + Dispatchers.IO) {
            operations.withLock {
                val stage = pending?.takeIf { ticket == it.ticket }
                val invalidated = ticket != null && invalidatedTicket == ticket
                if (invalidated) invalidatedTicket = null
                if (uri == null) {
                    stage?.let(::removePending)
                    return@withLock LogExportResult.CANCELLED
                }
                if (uri.scheme != ContentResolver.SCHEME_CONTENT) {
                    stage?.let(::removePending)
                    return@withLock LogExportResult.FAILED
                }
                var committed = false
                var result = LogExportResult.FAILED
                try {
                    caller.ensureActive()
                    if (stage == null || stage.epoch != clearEpoch.get() ||
                        stage.generation != Diagnostics.generation(context) || !stage.file.isFile
                    ) {
                        result = LogExportResult.EXPIRED
                    } else {
                        val resolver = context.contentResolver
                        val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("No document output")
                        output.use { target ->
                            stage.file.inputStream().use { input ->
                                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                                while (true) {
                                    caller.ensureActive()
                                    ensureEpoch(stage.epoch)
                                    val size = input.read(buffer)
                                    if (size < 0) break
                                    target.write(buffer, 0, size)
                                }
                            }
                        }
                        caller.ensureActive()
                        ensureEpoch(stage.epoch)
                        committed = true
                        result = LogExportResult.SAVED
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: IOException) {
                    // The provider can fail after creating or partially writing the document.
                } catch (_: RuntimeException) {
                    // Includes permission revocation and provider-specific failures.
                } finally {
                    if (!committed && (stage != null || invalidated) && !deleteDocument(context, uri)) {
                        result = LogExportResult.PARTIAL
                    }
                    stage?.let(::removePending)
                }
                result
            }
        }
    }

    fun abandon(ticket: String) {
        cleanupScope.launch { discard(ticket) }
    }

    private suspend fun discard(ticket: String) = operations.withLock {
        pending?.takeIf { it.ticket == ticket }?.let(::removePending)
    }

    private fun removePending(stage: StagedExport) {
        pending = null
        stage.file.delete()
    }

    private fun exportDirectory(context: Context) = File(context.noBackupFilesDir, "diagnostics/export")

    private fun deleteLocalCopies(directory: File) {
        for (name in listOf("export.part", "export.zip")) {
            val file = File(directory, name)
            if (file.exists() && !file.delete() && file.exists()) throw IOException("Cannot remove diagnostic export")
        }
    }

    private fun deleteDocument(context: Context, uri: Uri): Boolean =
        runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false)

    private fun ensureEpoch(epoch: Long) {
        if (epoch != clearEpoch.get()) throw IOException("Diagnostic export expired")
    }

    private fun manifest(filter: LogFilter, dropped: Long): JSONObject = JSONObject()
        .put("schemaVersion", 1)
        .put("createdAtMs", System.currentTimeMillis())
        .put("appVersionCode", BuildConfig.VERSION_CODE)
        .put("sdk", Build.VERSION.SDK_INT)
        .put("abi", Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown")
        .put("droppedCount", dropped)
        .put("range", filter.period.name)
        .put("source", filter.source.name)
        .put("level", filter.level.name)
        .apply { filter.launchId?.let { put("launchId", it) } }
}

internal fun readCompleteDiagnosticSnapshot(read: () -> DiagnosticSnapshot): DiagnosticSnapshot {
    repeat(2) { attempt ->
        try {
            val snapshot = read()
            if (!snapshot.incomplete) return snapshot
        } catch (failure: IOException) {
            if (attempt == 1) throw failure
        }
    }
    throw IOException("Diagnostic snapshot incomplete")
}

private fun LogFilter.predicate(): (DiagnosticEvent) -> Boolean {
    val since = System.currentTimeMillis() - period.durationMs
    return { event ->
        event.wallTimeMs >= since &&
            (source == LogSource.ALL || source == event.source.logSource()) &&
            (level == LogLevel.ALL || level == event.severity.logLevel() ||
                (level == LogLevel.FAILURES && event.severity != DiagnosticSeverity.INFO)) &&
            (launchId == null || launchId == event.context.launchId)
    }
}

private fun DiagnosticSource.logSource(): LogSource = when (this) {
    DiagnosticSource.APP -> LogSource.APP
    DiagnosticSource.ENGINE -> LogSource.ENGINE
    DiagnosticSource.SYSTEM -> LogSource.SYSTEM
}

private fun DiagnosticSeverity.logLevel(): LogLevel = when (this) {
    DiagnosticSeverity.INFO -> LogLevel.INFO
    DiagnosticSeverity.WARN -> LogLevel.WARNING
    DiagnosticSeverity.ERROR -> LogLevel.ERROR
    DiagnosticSeverity.FATAL -> LogLevel.FATAL
}

private fun DiagnosticEvent.logEntry() = LogEntry(
    id = eventId,
    timeMs = wallTimeMs,
    process = process,
    source = source.logSource(),
    level = severity.logLevel(),
    code = code,
    operation = operation,
    stage = stage,
    engine = context.engine,
    launchId = context.launchId,
    attempt = context.attempt,
    operationId = context.operationId,
    versionCode = appVersionCode,
    repetitions = repeatCount,
    status = details.status,
    count = details.count,
    exceptionType = details.exceptionType,
    frames = details.frames,
)

internal object DiagnosticArchive {
    private const val ROWS_LIMIT = 3 * 1024 * 1024
    private const val ZIP_LIMIT = 4 * 1024 * 1024

    fun write(output: OutputStream, rows: Sequence<String>, manifest: JSONObject, limited: Boolean) {
        var bytes = 0
        var count = 0
        var truncated = limited
        ZipOutputStream(BoundedZipOutput(output)).use { zip ->
            zip.putNextEntry(ZipEntry("events.jsonl"))
            for (row in rows) {
                val encoded = row.toByteArray(Charsets.UTF_8)
                if (bytes + encoded.size + 1 > ROWS_LIMIT) {
                    truncated = true
                    break
                }
                zip.write(encoded)
                zip.write('\n'.code)
                bytes += encoded.size + 1
                count++
            }
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.put("eventCount", count).put("truncated", truncated).toString().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }

    private class BoundedZipOutput(private val target: OutputStream) : OutputStream() {
        private var bytes = 0

        override fun write(value: Int) {
            reserve(1)
            target.write(value)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            reserve(length)
            target.write(buffer, offset, length)
        }

        override fun close() = target.close()

        private fun reserve(length: Int) {
            if (length > ZIP_LIMIT - bytes) throw IOException("Diagnostic ZIP size limit")
            bytes += length
        }
    }
}
