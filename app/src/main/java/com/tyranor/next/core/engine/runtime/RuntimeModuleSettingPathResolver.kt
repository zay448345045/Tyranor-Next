package com.tyranor.next.core.engine.runtime

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import bridge.PrimaryStorageRoot
import com.tyranor.next.core.game.model.GamePathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
        // A provider can keep a binder call blocked after the picker leaves. Bound each authority
        // to one such call and let the caller stop waiting without holding up other providers.
        val query = queryScope.async { mutex.withLock { read() } }
        return try {
            withTimeoutOrNull(PATH_TIMEOUT_MS) { query.await() }
        } finally {
            query.cancel()
        }
    }

    suspend fun resolveLocalPath(context: Context, uriText: String): String? {
        val uri = Uri.parse(uriText)
        val app = context.applicationContext
        val path = GamePathUtils.safUriToPath(uriText)?.takeIf { it.startsWith('/') } ?: run {
            val authority = uri.authority?.takeIf { it.isNotEmpty() && uri.scheme == "content" } ?: return null
            val documentUri = if (DocumentsContract.isTreeUri(uri) && uri.pathSegments.size == 2) {
                DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
            } else uri
            queryProvider(authority) {
                val mediaUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && authority == MEDIA_DOCUMENTS_AUTHORITY) {
                    resolveMediaUri(app, documentUri)
                } else null
                mediaUri?.let { GamePathUtils.resolveLocalPath(app, it.toString()) }
                    ?: GamePathUtils.resolveLocalPath(app, documentUri.toString())
            }
        } ?: return null
        val mapped = if (uri.scheme == "content" && uri.authority == EXTERNAL_STORAGE_AUTHORITY &&
            (path == DOCUMENTS_ALIAS || path.startsWith("$DOCUMENTS_ALIAS/"))
        ) {
            "${PrimaryStorageRoot.get()}/${Environment.DIRECTORY_DOCUMENTS}" +
                path.removePrefix(DOCUMENTS_ALIAS)
        } else path
        val normalized = normalize(mapped) ?: return null
        return withContext(Dispatchers.IO) {
            val shared = sharedTarget(File(normalized), sharedVolumes(app)) ?: return@withContext null
            normalize(shared.path)
        }
    }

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
                resolver.releasePersistableUriPermission(documentUri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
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

    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"
    private const val MEDIA_DOCUMENTS_AUTHORITY = "com.android.providers.media.documents"
    private const val DOCUMENTS_ALIAS = "/storage/home"
    private const val PATH_TIMEOUT_MS = 5_000L
}
