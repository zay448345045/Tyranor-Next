package com.core.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.PriorityQueue
import java.util.UUID

internal class DiagnosticStore(private val root: File) {
    data class Control(
        val generation: String,
        val clearedWallTimeMs: Long = 0,
        val clearedElapsedNs: Long? = null,
        val boot: Int? = null,
        val excludedExitIds: Set<String> = emptySet(),
    ) {
        fun accepts(generation: String?, boot: Int?, eventElapsedNs: Long?): Boolean =
            this.generation == generation || clearedWallTimeMs == 0L ||
                (boot != null && this.boot != null && (boot > this.boot ||
                    (boot == this.boot && eventElapsedNs != null && clearedElapsedNs != null && eventElapsedNs > clearedElapsedNs)))
    }

    data class Pending(val event: DiagnosticEvent, val generation: String?)
    data class Commit(val generation: String, val accepted: Int)

    private val controlFile = File(root, "control.json")
    private val eventsDir = File(root, "events")
    private val systemDir = File(root, "system")
    private val emergencyDir = File(root, "emergency")

    fun control(): Control = locked { readOrCreateControl() }

    fun append(process: String, boot: Int?, pending: List<Pending>, now: Long): Commit = locked {
        val control = readOrCreateControl()
        val accepted = pending.filter { control.accepts(it.generation, boot, it.event.elapsedTimeNs) }
        val dir = File(eventsDir, process.takeIf(::validProcess) ?: UNKNOWN)
        val count = writeSegments(dir, control, accepted.map(Pending::event), now, PROCESS_QUOTA)
        Commit(control.generation, count)
    }

    fun importExits(generation: String, candidates: List<DiagnosticEvent>, now: Long) = locked {
        val control = readOrCreateControl()
        if (control.generation != generation) return@locked
        val known = segmentFiles(systemDir, control, now).flatMap { readEvents(it).map(DiagnosticEvent::eventId) }.toHashSet()
        val fresh = candidates.filter { it.wallTimeMs >= now - RETENTION_MS && it.eventId !in control.excludedExitIds && known.add(it.eventId) }
        writeSegments(systemDir, control, fresh, now, SYSTEM_QUOTA)
    }

    fun clear(wallTimeMs: Long, elapsedNs: Long, boot: Int?, exitIds: Set<String>): String {
        val control = locked {
            val next = Control(newId(), wallTimeMs, elapsedNs, boot, exitIds.asSequence()
                .filter { it.startsWith("exit:") && it.length <= 90 }.take(128).toSet())
            writeControl(next)
            pruneAllSegments(next, wallTimeMs)
            next
        }
        pruneEmergency(wallTimeMs)
        return control.generation
    }

    fun writeEmergency(process: String, pending: Pending, boot: Int?, termination: Boolean = false): Boolean {
        val bucket = process.takeIf(::validProcess) ?: UNKNOWN
        return emergencyLock(bucket) {
            val control = readControl() ?: return@emergencyLock false
            if (!control.accepts(pending.generation, boot, pending.event.elapsedTimeNs)) return@emergencyLock false
            val encoded = DiagnosticCodec.encode(pending.event).toByteArray(Charsets.UTF_8)
            if (encoded.size + 1 > DiagnosticCodec.MAX_RECORD_BYTES) return@emergencyLock false
            val slots = emergencySlots(bucket, termination)
            val target = slots.firstOrNull { !it.exists() } ?: slots.minBy(File::lastModified)
            atomicWrite(target, File(emergencyDir, "$bucket.part"), control.generation.toByteArray() + '\n'.code.toByte() + encoded)
            true
        } ?: false
    }

    fun snapshot(limit: Int, now: Long, predicate: (DiagnosticEvent) -> Boolean): DiagnosticSnapshot {
        val (control, files) = locked {
            val current = readOrCreateControl()
            pruneAllSegments(current, now)
            current to (bucketDirs().flatMap { segmentFiles(it, current, now) } + segmentFiles(systemDir, current, now))
        }
        val size = limit.coerceIn(1, 4096)
        val newest = PriorityQueue(size, EVENT_ORDER)
        val selected = HashSet<String>()
        var dropped = 0L
        var limited = false
        var incomplete = false
        fun accept(event: DiagnosticEvent) {
            if (event.code == DROPPED_CODE) {
                dropped += event.details.count?.coerceAtLeast(0) ?: 0
                return
            }
            if (event.eventId in selected || !predicate(event)) return
            if (newest.size < size) {
                newest.add(event)
                selected.add(event.eventId)
            }
            else {
                limited = true
                if (EVENT_ORDER.compare(event, newest.peek()) > 0) {
                    selected.remove(newest.remove().eventId)
                    newest.add(event)
                    selected.add(event.eventId)
                }
            }
        }
        for (file in files) {
            val events = readEvents(file)
            if (events.isEmpty() && !file.exists()) incomplete = true
            events.forEach(::accept)
        }
        for (process in PROCESSES) {
            for (file in emergencySlots(process, false) + emergencySlots(process, true)) {
                val content = readSmall(file, DiagnosticCodec.MAX_RECORD_BYTES + 64) ?: continue
                if (content.substringBefore('\n') == control.generation) {
                    DiagnosticCodec.decode(content.substringAfter('\n', ""))
                        ?.takeIf { it.wallTimeMs >= now - RETENTION_MS }?.let(::accept)
                }
            }
        }
        pruneEmergency(now)
        if (readControl()?.generation != control.generation) throw IOException("Diagnostic snapshot changed")
        return DiagnosticSnapshot(control.generation, newest.sortedWith(EVENT_ORDER.reversed()), dropped, limited, incomplete)
    }

    private fun writeSegments(dir: File, control: Control, events: List<DiagnosticEvent>, now: Long, quota: Long): Int {
        if (events.isEmpty()) return 0
        ensureDirectory(dir)
        val partial = File(dir, "segment.part")
        pruneSegments(dir, control, now)
        val previous = ArrayDeque(segmentFiles(dir, control, now).sortedBy(File::lastModified))
        var used = dir.listFiles().orEmpty().sumOf(File::length)
        var written = 0
        val batch = ArrayList<ByteArray>()
        var bytes = 0
        fun commit() {
            if (batch.isEmpty()) return
            while (used + bytes > quota || previous.size >= MAX_SEGMENTS) {
                val oldest = previous.removeFirstOrNull() ?: throw IOException("Diagnostic quota unavailable")
                val length = oldest.length()
                if (!oldest.delete()) throw IOException("Could not rotate diagnostics")
                used -= length
            }
            val target = File(dir, "${control.generation}-${newId()}.jsonl")
            atomicWrite(target, partial, sync = false) { output -> batch.forEach(output::write) }
            previous.addLast(target)
            used += bytes
            written += batch.size
            batch.clear()
            bytes = 0
        }
        for (event in events) {
            val row = (DiagnosticCodec.encode(event) + '\n').toByteArray(Charsets.UTF_8)
            if (row.size > DiagnosticCodec.MAX_RECORD_BYTES) continue
            if (bytes + row.size > SEGMENT_BYTES) commit()
            batch.add(row)
            bytes += row.size
        }
        commit()
        return written
    }

    private fun pruneAllSegments(control: Control, now: Long) {
        bucketDirs().forEach { pruneSegments(it, control, now) }
        pruneSegments(systemDir, control, now)
    }

    private fun pruneSegments(dir: File, control: Control, now: Long) {
        dir.listFiles()?.forEach {
            if (!validSegment(it, control, now)) it.delete()
        }
    }

    private fun bucketDirs(): List<File> = eventsDir.listFiles().orEmpty().filter { it.isDirectory && validProcess(it.name) }

    private fun segmentFiles(dir: File, control: Control, now: Long): List<File> =
        dir.listFiles().orEmpty().filter { validSegment(it, control, now) }

    private fun validSegment(file: File, control: Control, now: Long): Boolean =
        file.isFile && file.name.startsWith("${control.generation}-") && file.extension == "jsonl" &&
            file.length() in 1L..SEGMENT_BYTES.toLong() && file.lastModified() >= now - RETENTION_MS

    private fun readEvents(file: File): List<DiagnosticEvent> = readSmall(file, SEGMENT_BYTES)?.lineSequence()
        ?.filter { it.isNotEmpty() && it.length <= DiagnosticCodec.MAX_RECORD_BYTES }
        ?.mapNotNull(DiagnosticCodec::decode)?.toList().orEmpty()

    private fun readOrCreateControl(): Control = readControl() ?: Control(newId()).also(::writeControl)

    private fun readControl(): Control? {
        if (!controlFile.exists()) return null
        val content = readSmall(controlFile, 32 * 1024) ?: throw IOException("Diagnostic control unavailable")
        return try {
            val json = JSONObject(content)
            val generation = json.optString("generation").diagnosticId() ?: throw IOException("Invalid diagnostic generation")
            val exitIds = json.optJSONArray("excludedExitIds") ?: JSONArray()
            Control(generation, json.getLong("clearedWallTimeMs"), json.optionalLong("clearedElapsedNs"),
                json.optionalLong("boot")?.toInt(), (0 until minOf(128, exitIds.length())).map { exitIds.getString(it) }.toSet())
        } catch (failure: org.json.JSONException) {
            throw IOException("Invalid diagnostic control", failure)
        }
    }

    private fun writeControl(control: Control) {
        val bytes = JSONObject().apply {
            put("generation", control.generation)
            put("clearedWallTimeMs", control.clearedWallTimeMs)
            put("clearedElapsedNs", control.clearedElapsedNs?.toString())
            put("boot", control.boot)
            put("excludedExitIds", JSONArray(control.excludedExitIds.toList()))
        }.toString().toByteArray(Charsets.UTF_8)
        atomicWrite(controlFile, File(root, "control.part"), sync = true) { it.write(bytes) }
    }

    private fun emergencySlots(process: String, termination: Boolean): List<File> {
        val prefix = if (termination) "$process-exit" else process
        return listOf(File(emergencyDir, "$prefix-0.jsonl"), File(emergencyDir, "$prefix-1.jsonl"))
    }

    private fun header(file: File): String? = readSmall(file, DiagnosticCodec.MAX_RECORD_BYTES + 64)?.substringBefore('\n')

    private fun pruneEmergency(now: Long) {
        for (process in PROCESSES) {
            val slots = emergencySlots(process, false) + emergencySlots(process, true)
            val partial = File(emergencyDir, "$process.part")
            if (slots.none(File::exists) && !partial.exists()) continue
            runCatching {
                emergencyLock(process) {
                    val active = readControl() ?: return@emergencyLock
                    slots.filter { it.exists() && (it.lastModified() < now - RETENTION_MS || header(it) != active.generation) }
                        .forEach(File::delete)
                    partial.delete()
                }
            }
        }
    }

    private fun <T> emergencyLock(process: String, block: () -> T): T? {
        if (!emergencyDir.isDirectory) return null
        return RandomAccessFile(File(emergencyDir, "$process.lock"), "rw").use { lockFile ->
            val lock = try {
                lockFile.channel.tryLock()
            } catch (_: java.nio.channels.OverlappingFileLockException) {
                null
            }
            lock?.use { block() }
        }
    }

    fun prepareEmergency() = ensureDirectory(emergencyDir)

    private fun <T> locked(block: () -> T): T = synchronized(processLock) {
        ensureDirectory(root)
        RandomAccessFile(File(root, "writer.lock"), "rw").use { lockFile ->
            lockFile.channel.lock().use { block() }
        }
    }

    private fun ensureDirectory(dir: File) {
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Diagnostic directory unavailable")
    }

    private fun readSmall(file: File, limit: Int): String? = try {
        if (file.length() !in 1L..limit.toLong()) null else file.inputStream().use {
            val buffer = ByteArray(limit + 1)
            var size = 0
            while (size < buffer.size) {
                val read = it.read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
            if (size > limit) null else String(buffer, 0, size, Charsets.UTF_8)
        }
    } catch (_: IOException) {
        null
    }

    private fun atomicWrite(target: File, part: File, data: ByteArray) = atomicWrite(target, part, sync = false) { it.write(data) }

    private fun atomicWrite(target: File, part: File, sync: Boolean, write: (FileOutputStream) -> Unit) {
        try {
            FileOutputStream(part).use {
                write(it)
                if (sync) it.fd.sync()
            }
            Files.move(part.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            part.delete()
        }
    }

    companion object {
        private const val PROCESS_QUOTA = 1024L * 1024
        private const val SYSTEM_QUOTA = 2 * PROCESS_QUOTA
        private const val SEGMENT_BYTES = 64 * 1024
        private const val MAX_SEGMENTS = 128
        internal const val RETENTION_MS = 7 * 24 * 60 * 60 * 1000L
        internal const val DROPPED_CODE = "DIAGNOSTICS_EVENTS_DROPPED"
        internal const val UNKNOWN = "unknown"
        private val processLock = Any()
        val PROCESSES = setOf(
            "main", "kirikiri2", "krkrsdl3", "tyrano", "rpgmaker", "artemis", "artemis.compat", "artemis.v6",
            "artemis.clean", "siglus", "ethornell", "cmvs", "fvp", "sena", "fbgames", "xsys35", "xsys4",
            "xsys4audit", "systemnnn", "systemnnn_validator", "ons", UNKNOWN,
        )
        private val EVENT_ORDER = compareBy(DiagnosticEvent::wallTimeMs, DiagnosticEvent::eventId)

        fun validProcess(process: String): Boolean = process in PROCESSES
        fun newId() = UUID.randomUUID().toString()
    }
}
