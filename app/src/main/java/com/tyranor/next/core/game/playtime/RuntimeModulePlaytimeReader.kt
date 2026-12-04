package com.tyranor.next.core.game.playtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.Os
import android.system.OsConstants
import com.tyranor.next.core.engine.runtime.RuntimeModuleContract
import com.tyranor.next.core.game.save.SavePathSafety
import com.tyranor.next.core.game.save.SaveStorageRoots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

internal object RuntimeModulePlaytimeReader {
    private const val READ_TIMEOUT_MILLIS = 3_000L
    private val readers = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val readSlots = Semaphore(4)
    private val activeReads = ConcurrentHashMap.newKeySet<String>()
    private val providerRequests = ConcurrentHashMap<String, Mutex>()

    suspend fun read(context: Context, gameUri: String, packageName: String): ByteArray? {
        val fileName = RuntimeModuleContract.playtimeFileName(packageName) ?: return null
        val uri = Uri.parse(gameUri)
        if (uri.scheme != "content") return readWithDeadline(gameUri) { signal ->
            val path = if (gameUri.startsWith('/')) gameUri else uri.path?.takeIf { uri.scheme == "file" }
            path?.takeIf { it.startsWith('/') }?.let { readLocal(context, File(it), fileName, signal) }
        }
        val authority = uri.authority ?: return null
        // Serialize ordinary requests for one provider. If one outlives the deadline, the
        // isolated worker's gate keeps subsequent callers from entering that provider.
        return providerRequests.computeIfAbsent(authority) { Mutex() }.withLock {
            readWithDeadline(authority) { signal -> readDocument(context, uri, fileName, signal) }
        }
    }

    private suspend fun readWithDeadline(key: String, read: (CancellationSignal) -> ByteArray?): ByteArray? {
        val signal = CancellationSignal()
        // Some providers keep a Binder call blocked even after cancellation. Keep the slot owned
        // by the worker until it exits and let later reads of the same authority fail fast.
        val worker = readers.async {
            if (!activeReads.add(key)) return@async null
            try {
                if (!readSlots.tryAcquire()) return@async null
                try {
                    read(signal)
                } finally {
                    readSlots.release()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } finally {
                activeReads.remove(key)
            }
        }
        return try {
            withTimeoutOrNull(READ_TIMEOUT_MILLIS) { worker.await() }
        } finally {
            if (worker.isActive) {
                worker.cancel()
                readers.launch {
                    try {
                        signal.cancel()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // A failing provider must not turn a timed-out read into an app crash.
                    }
                }
            }
        }
    }

    private fun readDocument(
        context: Context,
        gameUri: Uri,
        fileName: String,
        signal: CancellationSignal,
    ): ByteArray? {
        if (!DocumentsContract.isTreeUri(gameUri)) return null
        val gameDocumentId = if (gameUri.pathSegments.size == 2) {
            DocumentsContract.getTreeDocumentId(gameUri)
        } else {
            DocumentsContract.getDocumentId(gameUri)
        }
        val resolver = context.contentResolver
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(gameUri, gameDocumentId)
        val projection = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val cursor = resolver.query(children, projection, null, null, null, signal) ?: return null
        val childId = cursor.use {
            val idColumn = it.getColumnIndexOrThrow(Document.COLUMN_DOCUMENT_ID)
            val nameColumn = it.getColumnIndexOrThrow(Document.COLUMN_DISPLAY_NAME)
            val typeColumn = it.getColumnIndexOrThrow(Document.COLUMN_MIME_TYPE)
            var match: String? = null
            while (it.moveToNext()) {
                signal.throwIfCanceled()
                if (it.getString(nameColumn) != fileName) continue
                if (match != null || it.getString(typeColumn) == Document.MIME_TYPE_DIR) return null
                match = it.getString(idColumn)?.takeIf { id -> id.isNotBlank() && id != gameDocumentId }
                    ?: return null
            }
            match
        } ?: return null
        val child = DocumentsContract.buildDocumentUriUsingTree(gameUri, childId)
        return resolver.openAssetFileDescriptor(child, "r", signal)?.use { descriptor ->
            if (descriptor.declaredLength > RUNTIME_MODULE_PLAYTIME_MAX_BYTES.toLong()) return null
            descriptor.createInputStream().use { readCapped(it, signal::throwIfCanceled) }
        }
    }

    private fun readLocal(
        context: Context,
        directory: File,
        fileName: String,
        signal: CancellationSignal,
    ): ByteArray? {
        val directoryPath = directory.absoluteFile.toPath()
        val storageRoot = SaveStorageRoots.forContext(context)
            .filter { directoryPath.startsWith(it.absoluteFile.toPath()) }
            .maxByOrNull { it.absoluteFile.toPath().nameCount } ?: return null
        val root = SavePathSafety.requireSafeRoot(directory, storageRoot)
        val file = SavePathSafety.requireSafeFile(root, File(root, fileName))
        val closeOnExec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) OsConstants.O_CLOEXEC else 0
        val descriptor = Os.open(
            file.path,
            OsConstants.O_RDONLY or closeOnExec or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK,
            0,
        )
        try {
            val status = Os.fstat(descriptor)
            if (!OsConstants.S_ISREG(status.st_mode) || status.st_size > RUNTIME_MODULE_PLAYTIME_MAX_BYTES) return null
            return ParcelFileDescriptor.dup(descriptor).use { pinned ->
                // Verify the opened inode is still at the checked canonical path. The final
                // component's no-follow flag alone cannot catch an ancestor replaced by a link.
                if (Os.readlink("/proc/self/fd/${pinned.fd}") != file.path) return null
                FileInputStream(descriptor).use { readCapped(it, signal::throwIfCanceled) }
            }
        } finally {
            if (descriptor.valid()) Os.close(descriptor)
        }
    }

    internal fun readCapped(input: InputStream, ensureActive: () -> Unit): ByteArray? {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            ensureActive()
            val remaining = RUNTIME_MODULE_PLAYTIME_MAX_BYTES - bytes.size()
            val count = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
            when {
                count < 0 -> return bytes.toByteArray()
                count > remaining -> return null
                count == 0 -> {
                    val next = input.read()
                    if (next < 0) return bytes.toByteArray()
                    if (remaining == 0) return null
                    bytes.write(next)
                }
                else -> bytes.write(buffer, 0, count)
            }
        }
    }
}
