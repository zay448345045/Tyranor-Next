package com.core.diagnostics

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class DiagnosticExitState(val generation: String, val clearedWallTimeMs: Long)

data class DiagnosticProcessSummary(val processInstanceId: String, val generation: String, val launchId: String?)

/** Process-local entry point for the app and the built-in engine hosts. */
object Diagnostics {
    private const val QUEUE_LIMIT = 128
    private const val BATCH_DELAY_MS = 750L
    private const val REPEAT_WINDOW_NS = 10_000_000_000L

    @Volatile private var runtime: Runtime? = null

    @JvmStatic @Synchronized fun install(application: Application, appVersionCode: Long) {
        if (runtime != null) return
        val installed = Runtime(application, appVersionCode)
        runtime = installed
        Thread.getDefaultUncaughtExceptionHandler()?.let { previous ->
            Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
                try {
                    installed.recordCrash(failure)
                } finally {
                    previous.uncaughtException(thread, failure)
                }
            }
        }
        installed.prepare()
    }

    @JvmStatic @JvmOverloads fun record(
        code: DiagnosticCode,
        context: DiagnosticContext = DiagnosticContext(),
        details: DiagnosticDetails = DiagnosticDetails(),
    ) {
        try {
            if (code.valid()) runtime?.offer(code, context.sanitized(), details)
        } catch (_: RuntimeException) {
            // Diagnostics must never change the originating failure or user interaction.
        }
    }

    @JvmStatic fun bindHost(context: DiagnosticContext) {
        runtime?.bind(context.sanitized())
    }

    @JvmStatic fun recordTermination(context: DiagnosticContext, reason: DiagnosticTermination) {
        runtime?.termination(context.sanitized(), reason)
    }

    fun generation(context: Context): String = store(context).control().generation

    @JvmOverloads fun snapshot(context: Context, limit: Int, predicate: (DiagnosticEvent) -> Boolean = { true }): DiagnosticSnapshot {
        val result = store(context).snapshot(limit, System.currentTimeMillis(), predicate)
        return result.copy(dropped = result.dropped + (runtime?.unwrittenDrops() ?: 0))
    }

    fun encode(event: DiagnosticEvent): String = DiagnosticCodec.encode(event)

    fun clear(context: Context, excludedExitIds: Set<String>) {
        val generation = store(context).clear(System.currentTimeMillis(), SystemClock.elapsedRealtimeNanos(), bootCount(context), excludedExitIds)
        runtime?.cleared(generation)
    }

    fun exitState(context: Context): DiagnosticExitState = store(context).control().let {
        DiagnosticExitState(it.generation, it.clearedWallTimeMs)
    }

    fun parseProcessSummary(bytes: ByteArray?): DiagnosticProcessSummary? {
        if (bytes == null || bytes.size !in 76..128) return null
        val parts = bytes.toString(Charsets.UTF_8).split(':')
        if (parts.size != 4 || parts[0] != "v1") return null
        return DiagnosticProcessSummary(parts[1].diagnosticId() ?: return null, parts[2].diagnosticId() ?: return null, parts[3].diagnosticId())
    }

    fun importExits(context: Context, generation: String, events: List<DiagnosticEvent>) {
        store(context).importExits(generation, events, System.currentTimeMillis())
    }

    fun systemExit(
        eventId: String,
        timestamp: Long,
        process: String,
        pid: Int,
        code: DiagnosticCode,
        context: DiagnosticContext,
        details: DiagnosticDetails,
        instance: String?,
    ) = DiagnosticEvent(eventId, timestamp, process, code.source, code.operation, code.stage, code.severity,
        code.id, context.sanitized(), details, 1, null, instance, pid, null, null)

    fun processBucket(packageName: String, processName: String?): String {
        if (processName == packageName) return "main"
        val suffix = processName?.takeIf { it.startsWith("$packageName:") }?.substringAfter(':')
        return suffix?.takeIf(DiagnosticStore::validProcess) ?: DiagnosticStore.UNKNOWN
    }

    private fun store(context: Context) = DiagnosticStore(File(context.noBackupFilesDir, "diagnostics"))

    private fun bootCount(context: Context): Int? = runCatching {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    }.getOrNull()

    private data class GroupKey(val code: String, val context: DiagnosticContext, val status: Int?, val count: Int?, val type: String?, val generation: String?)

    private class Group(val deadline: Long, var pending: DiagnosticStore.Pending? = null, var count: Int = 0)

    private class Runtime(private val application: Application, private val version: Long) {
        private val worker = ScheduledThreadPoolExecutor(1) { runnable -> Thread(runnable, "Diagnostics").apply { isDaemon = true } }
        private val monitor = Any()
        private val instance = DiagnosticStore.newId()
        private val pid = Process.myPid()
        private val sequence = AtomicLong()
        private val dropped = AtomicLong()
        private val handlingCrash = AtomicBoolean()
        private val queue = ArrayDeque<DiagnosticStore.Pending>()
        private val groups = LinkedHashMap<GroupKey, Group>()
        private var flushScheduled = false
        private var publishedSummary: String? = null
        @Volatile private var process = DiagnosticStore.UNKNOWN
        @Volatile private var generation: String? = null
        @Volatile private var boot: Int? = null
        @Volatile private var storage: DiagnosticStore? = null
        @Volatile private var owner = DiagnosticContext()

        fun prepare() {
            worker.execute {
                process = processBucket(application.packageName, currentProcessName())
                boot = bootCount(application)
                runCatching { getStore().prepareEmergency() }
                publishSummary()
            }
        }

        private fun currentProcessName(): String? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Application.getProcessName()
            else application.getSystemService(ActivityManager::class.java)?.runningAppProcesses
                ?.firstOrNull { it.pid == pid }?.processName
        }.getOrNull()

        private fun getStore(): DiagnosticStore {
            storage?.let { return it }
            return store(application).also {
                val current = it.control().generation
                synchronized(monitor) {
                    if (generation == null) generation = current
                    storage = it
                }
            }
        }

        fun bind(context: DiagnosticContext) {
            if (owner == context) return
            owner = context
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) worker.execute(::publishSummary)
        }

        fun cleared(next: String) {
            synchronized(monitor) {
                generation = next
                dropped.set(0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) worker.execute(::publishSummary)
        }

        private fun publishSummary() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            val current = generation ?: return
            val summary = "v1:$instance:$current:${owner.launchId.orEmpty()}"
            if (summary == publishedSummary) return
            runCatching {
                application.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(summary.toByteArray(Charsets.UTF_8))
                publishedSummary = summary
            }
        }

        fun offer(code: DiagnosticCode, context: DiagnosticContext, details: DiagnosticDetails) = synchronized(monitor) {
            val time = SystemClock.elapsedRealtimeNanos()
            val groupKey = GroupKey(code.id, context, details.status, details.count, details.exceptionType, generation)
            val group = groups[groupKey]
            if (group != null && time < group.deadline) {
                if (group.pending == null) group.pending = pending(code, context, details, time)
                group.count = (group.count + 1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            } else {
                if (group != null) finishGroup(group)
                if (groups.size >= QUEUE_LIMIT) {
                    val oldest = groups.entries.iterator().next()
                    finishGroup(oldest.value)
                    groups.remove(oldest.key)
                }
                groups[groupKey] = Group(time + REPEAT_WINDOW_NS)
                enqueue(pending(code, context, details, time))
            }
            schedule(BATCH_DELAY_MS)
        }

        private fun pending(code: DiagnosticCode, context: DiagnosticContext, details: DiagnosticDetails, time: Long): DiagnosticStore.Pending {
            val order = sequence.incrementAndGet()
            return DiagnosticStore.Pending(DiagnosticEvent("$instance:$order", System.currentTimeMillis(), process,
                code.source, code.operation, code.stage, code.severity, code.id, context, details, 1, version,
                instance, pid, time, order), generation)
        }

        private fun enqueue(value: DiagnosticStore.Pending) {
            if (queue.size == QUEUE_LIMIT) {
                val weakest = queue.indexOfFirst { it.event.severity < value.event.severity }
                if (weakest < 0) {
                    dropped.addAndGet(value.event.repeatCount.toLong())
                    return
                }
                dropped.addAndGet(queue.removeAt(weakest).event.repeatCount.toLong())
            }
            queue.addLast(value)
        }

        private fun finishGroup(group: Group) {
            group.pending?.let { enqueue(it.copy(event = it.event.copy(repeatCount = group.count))) }
        }

        private fun schedule(delayMs: Long) {
            if (flushScheduled) return
            flushScheduled = true
            worker.schedule(::flush, delayMs, TimeUnit.MILLISECONDS)
        }

        private fun flush() {
            val batch = synchronized(monitor) {
                flushScheduled = false
                val now = SystemClock.elapsedRealtimeNanos()
                val iterator = groups.entries.iterator()
                while (iterator.hasNext()) {
                    val group = iterator.next().value
                    if (group.deadline <= now) {
                        finishGroup(group)
                        iterator.remove()
                    }
                }
                val pending = queue.mapTo(ArrayList(queue.size)) {
                    if (it.event.process == DiagnosticStore.UNKNOWN && process != DiagnosticStore.UNKNOWN) {
                        it.copy(event = it.event.copy(process = process))
                    } else it
                }
                queue.clear()
                val next = groups.values.filter { it.count > 0 }.minOfOrNull(Group::deadline)
                if (next != null) schedule(TimeUnit.NANOSECONDS.toMillis(next - now).coerceIn(1, BATCH_DELAY_MS))
                pending
            }
            if (batch.isEmpty()) return
            val droppedCount = dropped.getAndSet(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            if (droppedCount > 0) batch.add(pending(DROPPED, DiagnosticContext(), DiagnosticDetails(count = droppedCount), SystemClock.elapsedRealtimeNanos()))
            val target = runCatching { getStore() }.getOrNull()
            val expectedGeneration = generation
            val commit = runCatching { target?.append(process, boot, batch, System.currentTimeMillis()) }.getOrNull()
            if (commit == null) {
                dropped.addAndGet(batch.size - (if (droppedCount > 0) 1L else 0L) + droppedCount)
            } else {
                val changed = synchronized(monitor) {
                    if (generation == expectedGeneration && generation != commit.generation) {
                        generation = commit.generation
                        true
                    } else false
                }
                if (changed) publishSummary()
            }
        }

        fun unwrittenDrops(): Long = dropped.get()

        fun recordCrash(failure: Throwable) {
            if (!handlingCrash.compareAndSet(false, true)) return
            runCatching {
                val target = storage ?: return
                target.writeEmergency(process, pending(JVM_CRASH, owner, DiagnosticDetails.fromException(failure), SystemClock.elapsedRealtimeNanos()), boot)
            }
        }

        fun termination(context: DiagnosticContext, reason: DiagnosticTermination) {
            val severity = if (reason == DiagnosticTermination.WATCHDOG) DiagnosticSeverity.ERROR else DiagnosticSeverity.INFO
            val code = DiagnosticCode("ENGINE_EXIT_${reason.name}", DiagnosticSource.ENGINE, "PLAYER", "EXIT", severity)
            val value = pending(code, context, DiagnosticDetails(), SystemClock.elapsedRealtimeNanos())
            // This path precedes a host's existing immediate kill. The regular queue may never run.
            val terminal = if (reason == DiagnosticTermination.STARTUP_FAILED) synchronized(monitor) {
                queue.lastOrNull { it.event.severity == DiagnosticSeverity.ERROR && it.event.context == context }
            } else null
            val stored = runCatching {
                val target = storage ?: return@runCatching false
                if (terminal != null && target.writeEmergency(process, terminal, boot)) {
                    synchronized(monitor) { queue.remove(terminal) }
                }
                target.writeEmergency(process, value, boot, termination = true)
            }.getOrDefault(false)
            if (!stored) synchronized(monitor) { enqueue(value); schedule(BATCH_DELAY_MS) }
        }
    }

    private val DROPPED = DiagnosticCode(DiagnosticStore.DROPPED_CODE, DiagnosticSource.SYSTEM, "DIAGNOSTICS", "QUEUE", DiagnosticSeverity.WARN)
    private val JVM_CRASH = DiagnosticCode("JVM_UNCAUGHT_EXCEPTION", DiagnosticSource.SYSTEM, "PROCESS", "CRASH", DiagnosticSeverity.FATAL)
}
