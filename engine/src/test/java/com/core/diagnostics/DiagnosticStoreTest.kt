package com.core.diagnostics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.Executors

class DiagnosticStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun clearRejectsOldBuffersButAdmitsEventsAfterTheSameBootCutoff() {
        val root = temporary.newFolder()
        val writer = DiagnosticStore(root)
        val reader = DiagnosticStore(root)
        val now = System.currentTimeMillis()
        val previous = writer.control().generation
        writer.append("rpgmaker", 7, listOf(pending(previous, 1, now, 100)), now)
        val current = reader.clear(now, 200, 7, setOf("exit:abc"))
        writer.append("rpgmaker", 7, listOf(pending(previous, 2, now, 150), pending(previous, 3, now, 250)), now)
        writer.append("rpgmaker", null, listOf(pending(previous, 4, now, 300)), now)
        reader.importExits(previous, listOf(event(5, now, 400)), now)
        reader.importExits(current, listOf(event(6, now, 400).copy(eventId = "exit:abc")), now)
        assertEquals(listOf(3L), reader.snapshot(50, now) { true }.events.map(DiagnosticEvent::sequence))
    }

    @Test fun concurrentWritersRespectSharedQuotaAcrossProcessInstances() {
        val root = temporary.newFolder()
        val a = DiagnosticStore(root)
        val b = DiagnosticStore(root)
        val now = System.currentTimeMillis()
        val generation = a.control().generation
        val workers = Executors.newFixedThreadPool(2)
        try {
            val writes = listOf(a, b).mapIndexed { index, writer ->
                workers.submit {
                    repeat(35) { batch ->
                        val start = 100_000L * index + 100 * batch
                        writer.append("rpgmaker", 7, List(100) { pending(generation, start + it, now, 300) }, now)
                    }
                }
            }
            writes.forEach { it.get() }
        } finally {
            workers.shutdownNow()
        }
        val files = File(root, "events/rpgmaker").listFiles().orEmpty()
        assertTrue(files.sumOf(File::length) in 1..(1024L * 1024))
        assertFalse(files.any { it.name.endsWith(".part") })
        val snapshot = a.snapshot(5, now) { true }
        assertEquals(5, snapshot.events.size)
        assertTrue(snapshot.limited)
        assertFalse(snapshot.incomplete)
    }

    @Test fun snapshotReportsSegmentsRemovedDuringTheRead() {
        val root = temporary.newFolder()
        val store = DiagnosticStore(root)
        val now = System.currentTimeMillis()
        val generation = store.control().generation
        store.append("rpgmaker", 7, listOf(pending(generation, 1, now, 100)), now)
        store.append("rpgmaker", 7, listOf(pending(generation, 2, now, 200)), now)
        var first = true
        val snapshot = store.snapshot(50, now) {
            if (first) {
                first = false
                File(root, "events/rpgmaker").listFiles().orEmpty().forEach { file -> assertTrue(file.delete()) }
            }
            true
        }
        assertTrue(snapshot.incomplete)
        assertEquals(1, snapshot.events.size)
    }

    @Test fun processSummaryAllowsUnownedCrashesWithoutInventingALaunch() {
        val summary = Diagnostics.parseProcessSummary("v1:$instance:$instance:".toByteArray())!!
        assertEquals(instance, summary.processInstanceId)
        assertEquals(instance, summary.generation)
        assertNull(summary.launchId)
        assertNull(Diagnostics.parseProcessSummary("v1:invalid:$instance:".toByteArray()))
    }

    @Test fun emergencyAndNormalDeliveryOfTheSameEventAppearOnce() {
        val store = DiagnosticStore(temporary.newFolder())
        val now = System.currentTimeMillis()
        val generation = store.control().generation
        store.prepareEmergency()
        val failure = pending(generation, 1, now, 300)
        store.append("rpgmaker", 7, listOf(failure), now)
        assertTrue(store.writeEmergency("rpgmaker", failure, 7))
        assertEquals(listOf(failure.event.eventId), store.snapshot(50, now) { true }.events.map(DiagnosticEvent::eventId))
    }

    @Test fun encodeAndDecodeKeepOnlyStructuredFieldsAndSafeFrames() {
        val error = IllegalStateException("SYNTHETIC_PASSWORD").apply {
            stackTrace = arrayOf(StackTraceElement("com.core.diagnostics.DiagnosticStoreTest", "fixture", "/sdcard/private", 42))
        }
        val original = event(1, 1, 1).copy(details = DiagnosticDetails.fromException(error))
        val json = JSONObject(DiagnosticCodec.encode(original))
        assertFalse(json.toString().contains("SYNTHETIC_PASSWORD"))
        assertFalse(json.toString().contains("/sdcard/private"))
        json.put("token", "SYNTHETIC_TOKEN")
        json.put("launchId", "content://private")
        json.getJSONObject("details").getJSONArray("frames").put("SECRET.ACCOUNT")
        val decoded = DiagnosticCodec.decode(json.toString())!!
        assertNull(decoded.context.launchId)
        assertEquals(listOf("com.core.diagnostics.DiagnosticStoreTest.fixture:42"), decoded.details.frames)
        assertFalse(DiagnosticCodec.encode(decoded).contains("SYNTHETIC_TOKEN"))
    }

    @Test fun processBucketsAgreeWithTheEngineManifest() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val declared = Regex("android:process=\":([^\"]+)\"").findAll(manifest).map { it.groupValues[1] }.toSet()
        assertEquals(declared + "main" + "unknown", DiagnosticStore.PROCESSES)
        assertEquals(22, DiagnosticStore.PROCESSES.size)
    }

    private fun pending(generation: String, sequence: Long, now: Long, time: Long) =
        DiagnosticStore.Pending(event(sequence, now, time), generation)

    private fun event(sequence: Long, now: Long, time: Long) = DiagnosticEvent(
        eventId = "${instance}:$sequence", wallTimeMs = now, process = "rpgmaker", source = DiagnosticSource.ENGINE,
        operation = "PLAYER", stage = "STARTUP", severity = DiagnosticSeverity.ERROR, code = "ENGINE_TEST_FAILURE",
        context = DiagnosticContext(engine = "RPG_MV"), details = DiagnosticDetails(status = 404), repeatCount = 1,
        appVersionCode = 1, processInstanceId = instance, pid = 10, elapsedTimeNs = time, sequence = sequence,
    )

    private companion object {
        const val instance = "13bb30c7-19ac-4174-887b-0c02001a39fc"
    }
}
