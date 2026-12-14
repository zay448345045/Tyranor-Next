package com.tyranor.next.core.diagnostics

import com.core.diagnostics.DiagnosticSnapshot
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class DiagnosticArchiveTest {
    @Test
    fun writesFixedEntriesAndCompleteUtf8Records() {
        val records = listOf("""{"code":"FIRST","value":"é"}""", """{"code":"SECOND"}""")
        val archive = write(records.asSequence())

        assertEquals(setOf("events.jsonl", "manifest.json"), archive.keys)
        assertEquals(records.joinToString("\n", postfix = "\n"), archive.getValue("events.jsonl"))
        val manifest = JSONObject(archive.getValue("manifest.json"))
        assertEquals(records.size, manifest.getInt("eventCount"))
        assertFalse(manifest.getBoolean("truncated"))
    }

    @Test
    fun recordLimitKeepsWholeRowsAndReportsActualCount() {
        val row = """{"code":"${"A".repeat(4_000)}"}"""
        val archive = write(generateSequence { row }.take(1_000))

        val records = archive.getValue("events.jsonl").lineSequence().filter(String::isNotEmpty).toList()
        assertTrue(records.isNotEmpty())
        assertTrue(records.size < 1_000)
        assertTrue(records.all { it == row })
        val manifest = JSONObject(archive.getValue("manifest.json"))
        assertEquals(records.size, manifest.getInt("eventCount"))
        assertTrue(manifest.getBoolean("truncated"))
    }

    @Test
    fun snapshotLimitIsVisibleEvenIfEveryLoadedRowFits() {
        val archive = write(sequenceOf("{}"), limited = true)

        val manifest = JSONObject(archive.getValue("manifest.json"))
        assertEquals(1, manifest.getInt("eventCount"))
        assertTrue(manifest.getBoolean("truncated"))
    }

    @Test
    fun archivePropagatesWriteAndCloseFailures() {
        for (failOnClose in listOf(false, true)) {
            val expected = IOException("Document provider failed")
            val output = object : java.io.OutputStream() {
                override fun write(value: Int) {
                    if (!failOnClose) throw expected
                }

                override fun close() {
                    if (failOnClose) throw expected
                }
            }
            val actual = assertThrows(IOException::class.java) {
                DiagnosticArchive.write(output, sequenceOf("{}"), JSONObject(), limited = false)
            }
            assertSame(expected, actual)
        }
    }

    @Test
    fun retriesAnIncompletePageBeforeReturningTheNewGeneration() {
        var reads = 0
        val complete = DiagnosticSnapshot("new", emptyList(), 0, limited = false)
        val actual = readCompleteDiagnosticSnapshot {
            reads++
            if (reads == 1) complete.copy(generation = "old", incomplete = true) else complete
        }
        assertSame(complete, actual)
        assertEquals(2, reads)
    }

    @Test
    fun persistentRotationIsAReadFailureNotAnEmptyPage() {
        var reads = 0
        assertThrows(IOException::class.java) {
            readCompleteDiagnosticSnapshot {
                reads++
                DiagnosticSnapshot("generation", emptyList(), 0, limited = false, incomplete = true)
            }
        }
        assertEquals(2, reads)
    }

    @Test
    fun retriesGenerationChangeButPreservesPersistentReadFailure() {
        var reads = 0
        val expected = IOException("Storage unavailable")
        val actual = assertThrows(IOException::class.java) {
            readCompleteDiagnosticSnapshot {
                reads++
                throw expected
            }
        }
        assertSame(expected, actual)
        assertEquals(2, reads)
    }

    @Test
    fun snapshotCancellationDoesNotRetry() {
        var reads = 0
        val expected = kotlinx.coroutines.CancellationException()
        val actual = assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            readCompleteDiagnosticSnapshot {
                reads++
                throw expected
            }
        }
        assertSame(expected, actual)
        assertEquals(1, reads)
    }

    private fun write(rows: Sequence<String>, limited: Boolean = false): Map<String, String> {
        val output = ByteArrayOutputStream()
        DiagnosticArchive.write(output, rows, JSONObject().put("schemaVersion", 1), limited)
        assertTrue(output.size() <= 4 * 1024 * 1024)
        return ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            buildMap {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    put(entry.name, zip.readBytes().decodeToString())
                }
            }
        }
    }
}
