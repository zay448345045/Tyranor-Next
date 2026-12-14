package com.tyranor.next.core.diagnostics

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.RequiresApi
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.core.diagnostics.DiagnosticCode
import com.core.diagnostics.DiagnosticContext
import com.core.diagnostics.DiagnosticDetails
import com.core.diagnostics.DiagnosticSource
import com.core.diagnostics.Diagnostics
import com.tyranor.next.BuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiagnosticExportDeviceTest {
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun exportsThroughDocumentProviderAndClearPreservesDeliveredCopy() = runBlocking {
        withProvider { fixture ->
            val ready = prepare(fixture)

            assertEquals(LogExportResult.SAVED, DiagnosticLogRepository.deliver(fixture.context, ready.ticket, fixture.uri))
            assertEquals(1, fixture.opened)
            ZipFile(fixture.target).use { archive ->
                val events = archive.getInputStream(archive.getEntry("events.jsonl")).bufferedReader().use { it.readText() }
                val manifest = archive.getInputStream(archive.getEntry("manifest.json")).bufferedReader().use { it.readText() }
                assertEquals("SYSTEM_DIAGNOSTIC_TEST", JSONObject(events.trim()).getString("code"))
                assertEquals(1, JSONObject(manifest).getInt("eventCount"))
            }

            DiagnosticLogRepository.clear(fixture.context)
            assertTrue(DiagnosticLogRepository.page(fixture.context, LogFilter(), null, refresh = false).entries.isEmpty())
            assertTrue(fixture.target.isFile)
            assertEquals(0, fixture.deleted)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun providerFailureDeletesOwnDocumentOrReportsIncompleteFile() = runBlocking {
        withProvider { fixture ->
            fixture.failOpen = true
            val first = prepare(fixture)
            assertEquals(LogExportResult.FAILED, DiagnosticLogRepository.deliver(fixture.context, first.ticket, fixture.uri))
            assertFalse(fixture.target.exists())

            fixture.target.createNewFile()
            fixture.failDelete = true
            val second = prepare(fixture)
            assertEquals(LogExportResult.PARTIAL, DiagnosticLogRepository.deliver(fixture.context, second.ticket, fixture.uri))
            assertTrue(fixture.target.isFile)
            assertEquals(2, fixture.deleted)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun clearInvalidatesPendingTicketAndStaleCallbackCannotDeleteUnownedDocument() = runBlocking {
        withProvider { fixture ->
            val ready = prepare(fixture)
            DiagnosticLogRepository.clear(fixture.context)

            assertEquals(LogExportResult.EXPIRED, DiagnosticLogRepository.deliver(fixture.context, ready.ticket, fixture.uri))
            assertFalse(fixture.target.exists())
            assertEquals(0, fixture.opened)
            assertEquals(1, fixture.deleted)

            fixture.target.createNewFile()
            assertEquals(LogExportResult.EXPIRED, DiagnosticLogRepository.deliver(fixture.context, ready.ticket, fixture.uri))
            assertTrue(fixture.target.isFile)
            assertEquals(1, fixture.deleted)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun cancelledPickerReleasesPendingAndAllowsAnotherExport() = runBlocking {
        withProvider { fixture ->
            val first = prepare(fixture)
            assertEquals(LogExportPreparation.Busy, DiagnosticLogRepository.prepare(fixture.context, LogFilter()))

            assertEquals(LogExportResult.CANCELLED, DiagnosticLogRepository.deliver(fixture.context, first.ticket, null))
            assertFalse(fixture.staged.exists())
            assertEquals(0, fixture.opened)
            assertEquals(0, fixture.deleted)
            assertTrue(fixture.target.isFile)

            val second = prepare(fixture)
            assertNotEquals(first.ticket, second.ticket)
            assertEquals(LogExportResult.SAVED, DiagnosticLogRepository.deliver(fixture.context, second.ticket, fixture.uri))
            assertEquals(1, fixture.opened)
            assertEquals(0, fixture.deleted)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun wrongTicketCannotConsumePendingOrDeleteItsDocument() = runBlocking {
        withProvider { fixture ->
            val ready = prepare(fixture)
            val stagedBytes = fixture.staged.readBytes()
            val documentBytes = "Unowned picker callback must not touch this document".toByteArray()
            fixture.target.writeBytes(documentBytes)
            val wrongTicket = UUID.randomUUID().toString()

            assertEquals(LogExportResult.EXPIRED, DiagnosticLogRepository.deliver(fixture.context, wrongTicket, fixture.uri))
            assertEquals(LogExportResult.CANCELLED, DiagnosticLogRepository.deliver(fixture.context, wrongTicket, null))
            assertEquals(0, fixture.opened)
            assertEquals(0, fixture.deleted)
            assertTrue(documentBytes.contentEquals(fixture.target.readBytes()))
            assertTrue(stagedBytes.contentEquals(fixture.staged.readBytes()))
            assertEquals(LogExportPreparation.Busy, DiagnosticLogRepository.prepare(fixture.context, LogFilter()))

            assertEquals(LogExportResult.SAVED, DiagnosticLogRepository.deliver(fixture.context, ready.ticket, fixture.uri))
            assertTrue(stagedBytes.contentEquals(fixture.target.readBytes()))
            assertFalse(fixture.staged.exists())
            assertEquals(1, fixture.opened)
            assertEquals(0, fixture.deleted)
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun clearDuringDeliveryRejectsOldDataAndDeletesDocumentBeforeCompleting() = runBlocking {
        withProvider { fixture ->
            val ready = prepare(fixture)
            val generation = Diagnostics.generation(fixture.context)
            val gate = fixture.blockWrites()
            coroutineScope {
                val delivery = async(Dispatchers.IO) {
                    DiagnosticLogRepository.deliver(fixture.context, ready.ticket, fixture.uri)
                }
                try {
                    assertTrue("Delivery never reached the document write", gate.entered.await(10, TimeUnit.SECONDS))
                    assertTrue("The document must contain a partial write", fixture.target.length() > 0)
                    assertFalse(delivery.isCompleted)
                    // clear increments its epoch before dispatching to IO and waiting for the delivery lock.
                    val clearing = async(start = CoroutineStart.UNDISPATCHED) {
                        DiagnosticLogRepository.clear(fixture.context)
                        assertEquals("Clear completed before the owned document was deleted", 1, fixture.deleted)
                        assertFalse(fixture.target.exists())
                        assertFalse(fixture.staged.exists())
                        assertTrue(DiagnosticLogRepository.page(fixture.context, LogFilter(), null, refresh = false).entries.isEmpty())
                    }
                    assertFalse("Clear must wait for the active write", clearing.isCompleted)
                    assertEquals(generation, Diagnostics.generation(fixture.context))
                    gate.release.countDown()

                    withTimeout(15_000) {
                        assertEquals(LogExportResult.FAILED, delivery.await())
                        clearing.await()
                    }
                    assertFalse("Delivery failed because the fixture timed out, not because of clear", gate.timedOut)
                    assertNotEquals(generation, Diagnostics.generation(fixture.context))
                    assertEquals(LogExportPreparation.Empty, DiagnosticLogRepository.prepare(fixture.context, LogFilter()))
                    assertEquals(1, fixture.opened)
                } finally {
                    // Also unblock the provider when an assertion fails; no timing sleeps or stranded writer.
                    gate.release.countDown()
                }
            }
        }
    }

    /** Real process-local asynchronous collection, not a process-crash or system-exit simulation. */
    @Test
    @SdkSuppress(minSdkVersion = 26)
    fun recordsPersistAsynchronouslyWithWhitelistAndLaunchPagination() = runBlocking {
        val app = isolatedApp()
        val keepArgument = InstrumentationRegistry.getArguments().getString("diagnostics_ui_fixture")
        require(keepArgument == null || keepArgument == "true" || keepArgument == "false")
        val keepFixture = keepArgument == "true"
        var verified = false
        try {
            // Application already installed Diagnostics against this exact noBackupFilesDir.
            DiagnosticLogRepository.clear(app)
            val launchId = UUID.randomUUID().toString()
            val otherLaunchId = UUID.randomUUID().toString()
            val operationIds = List(61) { UUID.randomUUID().toString() }
            val countCode = DiagnosticCode("APP_DIAGNOSTIC_COUNT_TEST", DiagnosticSource.APP, "DIAGNOSTICS", "COUNT")
            for (count in listOf(2, 3, 5)) {
                Diagnostics.record(countCode, details = DiagnosticDetails(count = count))
            }
            val code = DiagnosticCode("APP_DIAGNOSTIC_DEVICE_TEST", DiagnosticSource.APP, "DIAGNOSTICS", "COLLECT")
            val fakePassword = "fixture-password-never-persist"
            val fakePath = "/storage/emulated/0/diagnostic-private-fixture/game.ks"
            val failure = IllegalStateException("password=$fakePassword path=$fakePath").apply {
                stackTrace = arrayOf(
                    StackTraceElement("com.tyranor.next.core.diagnostics.DiagnosticExportDeviceTest", "fixtureFailure", fakePath, 42),
                    StackTraceElement("untrusted.fixture.Secret", "leak", fakePassword, 7),
                )
            }
            operationIds.forEachIndexed { index, operationId ->
                Diagnostics.record(
                    code,
                    DiagnosticContext(
                        engine = if (index == 0) fakePath else "TYRANO",
                        launchId = if (index < 55) launchId else otherLaunchId,
                        attempt = if (index == 0) -1 else 1,
                        operationId = operationId,
                    ),
                    if (index == 0) DiagnosticDetails.fromException(failure) else DiagnosticDetails(status = index, count = 1),
                )
            }
            // Poll persisted snapshots with a deadline; record() intentionally has no synchronous flush.
            val snapshot = withTimeout(15_000) {
                var current = withContext(Dispatchers.IO) { Diagnostics.snapshot(app, 100) { it.code == code.id } }
                while (current.incomplete || current.events.size != operationIds.size) {
                    delay(50)
                    current = withContext(Dispatchers.IO) { Diagnostics.snapshot(app, 100) { it.code == code.id } }
                }
                current
            }
            assertFalse(snapshot.limited)
            val countEvents = withContext(Dispatchers.IO) { Diagnostics.snapshot(app, 10) { it.code == countCode.id } }.events
            assertEquals(listOf(2, 3, 5), countEvents.map { it.details.count }.sortedBy { it })
            assertTrue(countEvents.all { it.repeatCount == 1 })
            assertEquals(operationIds.toSet(), snapshot.events.map { it.context.operationId }.toSet())
            assertTrue(snapshot.events.all {
                it.appVersionCode == BuildConfig.VERSION_CODE.toLong() && it.pid == android.os.Process.myPid() &&
                    it.processInstanceId != null && it.sequence != null && it.repeatCount == 1
            })
            val sanitized = snapshot.events.single { it.context.operationId == operationIds.first() }
            assertNull(sanitized.context.engine)
            assertNull(sanitized.context.attempt)
            assertEquals("java.lang.IllegalStateException", sanitized.details.exceptionType)
            assertEquals(
                listOf("com.tyranor.next.core.diagnostics.DiagnosticExportDeviceTest.fixtureFailure:42"),
                sanitized.details.frames,
            )
            // Read actual persisted rows too: decoding must not hide a leak already written to disk.
            val persisted = withContext(Dispatchers.IO) {
                File(app.noBackupFilesDir, "diagnostics/events").walkTopDown()
                    .filter { it.isFile && it.extension == "jsonl" }
                    .flatMap { it.readLines().asSequence() }.filter(String::isNotBlank).toList()
            }
            assertTrue(persisted.isNotEmpty())
            val rawText = persisted.joinToString("\n")
            assertFalse(rawText.contains(fakePassword))
            assertFalse(rawText.contains("diagnostic-private-fixture"))
            assertFalse(rawText.contains("untrusted.fixture.Secret"))
            val rows = persisted.map(::JSONObject).filter { it.optString("code") == code.id }
            assertEquals(snapshot.events.map { it.eventId }.toSet(), rows.map { it.getString("eventId") }.toSet())
            assertTrue(rows.all { !it.has("message") && !it.getJSONObject("details").has("message") })

            val filter = LogFilter().forLaunch(launchId)
            val first = DiagnosticLogRepository.page(app, filter, null, refresh = false)
            assertEquals(50, first.entries.size)
            assertNotNull(first.next)
            val second = DiagnosticLogRepository.page(app, filter, first.next, refresh = false)
            assertEquals(5, second.entries.size)
            assertNull(second.next)
            assertEquals(first.generation, second.generation)
            assertEquals(snapshot.generation, first.generation)
            val entries = first.entries + second.entries
            assertEquals(55, entries.map { it.id }.toSet().size)
            assertEquals(operationIds.take(55).toSet(), entries.map { it.operationId }.toSet())
            assertTrue(entries.all { it.launchId == launchId && it.code == code.id })
            val other = DiagnosticLogRepository.page(app, LogFilter().forLaunch(otherLaunchId), null, refresh = false)
            assertEquals(operationIds.drop(55).toSet(), other.entries.map { it.operationId }.toSet())
            assertNull(other.next)
            assertTrue(DiagnosticLogRepository.page(app, LogFilter().forLaunch(UUID.randomUUID().toString()), null, refresh = false).entries.isEmpty())
            verified = true
        } finally {
            // Only the dedicated package's diagnostics are touched; leave verified events solely for opt-in UI review.
            if (!keepFixture || !verified) DiagnosticLogRepository.clear(app)
        }
    }

    private fun isolatedApp(): Context = InstrumentationRegistry.getInstrumentation().targetContext.also {
        assertEquals("Use the dedicated diagnostics application ID", "com.tyranor.next.diagnosticstest", it.packageName)
    }

    @RequiresApi(29)
    private suspend fun prepare(fixture: ProviderFixture): LogExportPreparation.Ready =
        DiagnosticLogRepository.prepare(fixture.context, LogFilter()) as LogExportPreparation.Ready

    @RequiresApi(29)
    private suspend fun withProvider(test: suspend (ProviderFixture) -> Unit) {
        val app = isolatedApp()
        val root = Files.createTempDirectory(app.cacheDir.toPath(), "diagnostic-export-test-").toFile()
        val fixture = ProviderFixture(app, root)
        try {
            val event = Diagnostics.systemExit(
                eventId = "exit:${UUID.randomUUID()}",
                timestamp = System.currentTimeMillis(),
                process = "main",
                pid = android.os.Process.myPid(),
                code = DiagnosticCode("SYSTEM_DIAGNOSTIC_TEST", DiagnosticSource.SYSTEM, "DIAGNOSTICS", "EXPORT"),
                context = DiagnosticContext(),
                details = DiagnosticDetails(),
                instance = null,
            )
            Diagnostics.importExits(fixture.context, Diagnostics.generation(fixture.context), listOf(event))
            test(fixture)
        } finally {
            try {
                DiagnosticLogRepository.clear(fixture.context)
            } finally {
                try {
                    fixture.close()
                } finally {
                    root.deleteRecursively()
                }
            }
        }
    }

    @RequiresApi(29)
    private class ProviderFixture(private val app: Context, root: File) : AutoCloseable {
        private val authority = "${app.packageName}.diagnostics.test"
        private val documentId = "selected"
        val target = File(root, "selected.zip").apply { createNewFile() }
        val uri = DocumentsContract.buildDocumentUri(authority, documentId)
        val staged = File(root, "no_backup/diagnostics/export/export.zip")
        private var writeGate: DocumentWriteGate? = null

        fun blockWrites(): DocumentWriteGate = DocumentWriteGate(app, target).also { writeGate = it }

        override fun close() {
            writeGate?.close()
        }

        var failOpen = false
        var failDelete = false
        var opened = 0
        var deleted = 0
        private val provider = object : DocumentsProvider() {
            override fun onCreate() = true

            override fun queryRoots(projection: Array<out String>?): Cursor = error("Unexpected roots query")

            override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor =
                error("Unexpected document query")

            override fun queryChildDocuments(
                parentDocumentId: String,
                projection: Array<out String>?,
                sortOrder: String?,
            ): Cursor = error("Unexpected children query")

            override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
                assertEquals(this@ProviderFixture.documentId, documentId)
                opened++
                if (failOpen) throw FileNotFoundException("Fixture refused to open output")
                return writeGate?.open() ?: ParcelFileDescriptor.open(target, ParcelFileDescriptor.parseMode(mode))
            }

            override fun deleteDocument(documentId: String) {
                assertEquals(this@ProviderFixture.documentId, documentId)
                deleted++
                if (failDelete || !target.delete()) throw FileNotFoundException("Fixture refused to delete output")
            }
        }.apply {
            attachInfo(app, ProviderInfo().apply {
                this.authority = this@ProviderFixture.authority
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.MANAGE_DOCUMENTS
                writePermission = Manifest.permission.MANAGE_DOCUMENTS
            })
        }
        val context = object : ContextWrapper(app) {
            private val resolver = ContentResolver.wrap(provider)

            override fun getNoBackupFilesDir(): File = File(root, "no_backup")

            override fun getContentResolver(): ContentResolver = resolver
        }
    }

    /** A real output descriptor whose first write stays in flight until the test starts clear(). */
    @RequiresApi(26)
    private class DocumentWriteGate(private val app: Context, private val target: File) : AutoCloseable {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var timedOut = false
            private set
        private val closed = CountDownLatch(1)
        private val worker = HandlerThread("DiagnosticDocumentWriter").apply { start() }
        private var descriptor: ParcelFileDescriptor? = null

        fun open(): ParcelFileDescriptor {
            check(descriptor == null)
            val file = RandomAccessFile(target, "rw")
            try {
                file.setLength(0)
                val callback = object : ProxyFileDescriptorCallback() {
                    override fun onGetSize(): Long = file.length()

                    override fun onWrite(offset: Long, size: Int, data: ByteArray): Int {
                        file.seek(offset)
                        file.write(data, 0, size)
                        entered.countDown()
                        if (!release.await(15, TimeUnit.SECONDS)) {
                            timedOut = true
                            throw ErrnoException("Diagnostic fixture write timed out", OsConstants.ETIMEDOUT)
                        }
                        return size
                    }

                    override fun onFsync() = file.fd.sync()

                    override fun onRelease() {
                        try {
                            file.close()
                        } finally {
                            closed.countDown()
                        }
                    }
                }
                return requireNotNull(app.getSystemService(StorageManager::class.java))
                    .openProxyFileDescriptor(ParcelFileDescriptor.MODE_WRITE_ONLY, callback, Handler(worker.looper))
                    .also { descriptor = it }
            } catch (failure: Throwable) {
                file.close()
                throw failure
            }
        }

        override fun close() {
            release.countDown()
            try {
                descriptor?.let {
                    it.close()
                    assertTrue("Provider descriptor was not released", closed.await(10, TimeUnit.SECONDS))
                }
            } finally {
                worker.quitSafely()
                worker.join(10_000)
                assertFalse("Provider callback thread was not stopped", worker.isAlive)
            }
        }
    }
}
