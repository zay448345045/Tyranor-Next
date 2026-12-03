package com.tyranor.next.core.engine.runtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import bridge.PrimaryStorageRoot
import com.tyranor.next.core.game.model.GamePathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Resolves SAF picker results into paths accepted by runtime-module FILE/FOLDER settings. */
object RuntimeModuleSettingPathResolver {

    private val queryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val providerQueries = ConcurrentHashMap<String, Mutex>()

    internal suspend fun queryProvider(authority: String, read: suspend () -> String?): String? {
        val mutex = providerQueries.computeIfAbsent(authority) { Mutex() }
        // A provider can keep a binder call blocked after the picker leaves. Do not queue behind
        // that call: each worker tries the mutex before entering provider code, so later requests
        // for the same authority fail fast until the original call returns. The worker owns the
        // lock acquisition so cancellation before it starts cannot leak a caller-held lock.
        val query = queryScope.async {
            if (!mutex.tryLock()) return@async null
            try {
                read()
            } finally {
                mutex.unlock()
            }
        }
        return try {
            withTimeoutOrNull(PATH_TIMEOUT_MS) { query.await() }
        } finally {
            query.cancel()
        }
    }

    suspend fun resolveLocalPath(context: Context, uriText: String): String? = try {
        val uri = Uri.parse(uriText)
        val app = context.applicationContext
        val homePath = if (uri.scheme == "content" && uri.authority == EXTERNAL_STORAGE_AUTHORITY) {
            externalStorageHomePath(uri)
        } else null
        val path = homePath?.takeIf { it.startsWith('/') }
            ?: GamePathUtils.safUriToPath(uriText)?.takeIf { it.startsWith('/') } ?: run {
            val authority = uri.authority?.takeIf { it.isNotEmpty() && uri.scheme == "content" } ?: return null
            val documentUri = if (DocumentsContract.isTreeUri(uri) && uri.pathSegments.size == 2) {
                DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            } else uri
            queryProvider(authority) {
                val mediaUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && authority == MEDIA_DOCUMENTS_AUTHORITY) {
                    resolveMediaUri(app, documentUri)
                } else null
                mediaUri?.let { GamePathUtils.resolveLocalPath(app, it.toString()) }
                    ?: GamePathUtils.resolveLocalPath(app, documentUri.toString())
            }
        } ?: return null
        val normalized = normalize(path) ?: return null
        withContext(Dispatchers.IO) {
            val shared = sharedTarget(File(normalized), sharedVolumes(app)) ?: return@withContext null
            normalize(shared.path)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun resolveMediaUri(context: Context, documentUri: Uri): Uri? {
        val resolver = context.contentResolver
        val alreadyHasReadGrant = resolver.persistedUriPermissions.any {
            it.uri == documentUri && it.isReadPermission
        }
        val acquiredReadGrant = if (alreadyHasReadGrant) false else try {
            resolver.takePersistableUriPermission(documentUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (_: SecurityException) {
            false
        }
        return try {
            MediaStore.getMediaUri(context, documentUri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            null
        } finally {
            if (acquiredReadGrant) {
                try {
                    resolver.releasePersistableUriPermission(documentUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    // A provider may revoke the temporary grant while it is being released.
                    // The path result must remain governed by the conversion above.
                }
            }
        }
    }

    private fun sharedVolumes(context: Context): List<File> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.getSystemService(StorageManager::class.java)?.storageVolumes?.forEach { volume ->
                if (isMounted(volume.state)) volume.directory?.let(::add)
            }
        } else {
            if (isMounted(Environment.getExternalStorageState())) add(Environment.getExternalStorageDirectory())
            // Before API 30 StorageVolume has no public directory; the SDK gives us app directories per volume.
            val suffix = "/Android/data/${context.packageName}/files"
            context.getExternalFilesDirs(null).filterNotNull().forEach { files ->
                if (files.path.endsWith(suffix) && isMounted(Environment.getExternalStorageState(files))) {
                    add(File(files.path.removeSuffix(suffix)))
                }
            }
        }
    }

    private fun isMounted(state: String): Boolean =
        state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY

    internal fun sharedTarget(file: File, volumes: List<File>): File? {
        val target = file.realPathOrNull() ?: return null
        val root = volumes.firstNotNullOfOrNull { volume -> volume.realPathOrNull()?.takeIf(target::startsWith) }
            ?: return null
        val segments = root.relativize(target)
        if (segments.nameCount >= 2 && segments.getName(0).toString().equals("Android", ignoreCase = true)) {
            val area = segments.getName(1).toString()
            if (area.equals("data", ignoreCase = true) || area.equals("obb", ignoreCase = true)) return null
        }
        return target.toFile()
    }

    private fun File.realPathOrNull(): Path? = try {
        toPath().toRealPath()
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    internal fun normalize(path: String?): String? {
        val absolutePath = path?.takeIf { it.startsWith('/') } ?: return null
        if (absolutePath == "/") return absolutePath
        val trimmed = absolutePath.trimEnd('/').takeIf { it.isNotEmpty() } ?: return null
        // The public entry point must not hand back a path that the settings parser would reject
        // later: apply the same structural rules here instead of relying on a downstream check.
        return trimmed.takeIf {
            it.length <= RuntimeModuleSettingsParser.MAX_PATH_LENGTH && RuntimeModuleSettingsParser.isValidPathShape(it)
        }
    }

    private fun externalStorageHomePath(uri: Uri): String? {
        val documentId = try {
            if (uri.pathSegments.size == 2 && uri.pathSegments.first() == "tree") {
                DocumentsContract.getTreeDocumentId(uri)
            } else {
                DocumentsContract.getDocumentId(uri)
            }
        } catch (_: IllegalArgumentException) {
            return null
        }
        return homeDocumentIdToPath(documentId, PrimaryStorageRoot.get())
    }

    internal fun homeDocumentIdToPath(documentId: String, primaryRoot: String): String? {
        val separator = documentId.indexOf(':')
        val volume = if (separator >= 0) documentId.substring(0, separator) else documentId
        if (!volume.equals("home", ignoreCase = true)) return null
        val relative = if (separator >= 0) documentId.substring(separator + 1) else ""
        val primaryDocumentId = if (relative.isEmpty()) "primary:Documents" else "primary:Documents/$relative"
        return GamePathUtils.documentIdToPath(primaryDocumentId, primaryRoot)
    }

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val MEDIA_DOCUMENTS_AUTHORITY = "com.android.providers.media.documents"
    private const val PATH_TIMEOUT_MS = 5_000L
}
