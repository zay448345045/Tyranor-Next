package com.tyranor.next.core.engine.runtime

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.edit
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
    private val persistedGrantLock = Any()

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
                val mediaPath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && authority == MEDIA_DOCUMENTS_AUTHORITY) {
                    resolveMediaPath(app, documentUri)
                } else null
                mediaPath ?: GamePathUtils.resolveLocalPath(app, documentUri.toString())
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
    private fun resolveMediaPath(context: Context, documentUri: Uri): String? = synchronized(persistedGrantLock) {
        cleanupOwnedPersistedGrants(context)
        val resolver = context.contentResolver
        val ownsReadGrant = takeOwnedReadGrant(context, documentUri)
        try {
            val mediaUri = try {
                MediaStore.getMediaUri(context, documentUri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                null
            }
            resolveMediaDocumentPath(context, documentUri, mediaUri)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            null
        } finally {
            if (ownsReadGrant) releaseOwnedReadGrant(context, resolver, documentUri)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    internal fun resolveMediaDocumentPath(context: Context, documentUri: Uri, mediaUri: Uri?): String? {
        if (documentUri.scheme != "content" || documentUri.authority != MEDIA_DOCUMENTS_AUTHORITY) return null
        val mediaUriPath = mediaUri?.let { GamePathUtils.resolveLocalPath(context, it.toString()) }
        return mediaUriPath ?: resolveMediaDocumentRowPath(context, documentUri)
    }

    /** Resolves MediaDocumentsProvider IDs when its equivalent-URI call is denied by the provider. */
    @RequiresApi(Build.VERSION_CODES.Q)
    private fun resolveMediaDocumentRowPath(context: Context, documentUri: Uri): String? {
        val documentId = try {
            DocumentsContract.getDocumentId(documentUri)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val separator = documentId.indexOf(':')
        if (separator <= 0) return null
        val rowId = documentId.substring(separator + 1).toLongOrNull()?.takeIf { it > 0 } ?: return null
        val collection = when (documentId.substring(0, separator)) {
            "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            "document" -> MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            else -> return null
        }
        return GamePathUtils.resolveLocalPath(context, ContentUris.withAppendedId(collection, rowId).toString())
    }

    /** Retries cleanup for a grant this resolver persisted before the process stopped. */
    internal fun cleanupOwnedPersistedGrants(context: Context) = synchronized(persistedGrantLock) {
        val app = context.applicationContext
        val preferences = app.getSharedPreferences(PERSISTED_GRANT_PREFERENCES, Context.MODE_PRIVATE)
        val owned = preferences.getStringSet(PERSISTED_GRANT_URIS, emptySet()).orEmpty().toMutableSet()
        if (owned.isEmpty()) return@synchronized

        val resolver = app.contentResolver
        val remaining = owned.toMutableSet()
        owned.forEach { uriText ->
            val uri = Uri.parse(uriText)
            val hasReadGrant = resolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission
            }
            if (!hasReadGrant) {
                remaining.remove(uriText)
                return@forEach
            }
            try {
                resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                remaining.remove(uriText)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                // Keep ownership durable so a later startup or selection can retry.
            }
        }
        if (remaining != owned) {
            preferences.edit { putStringSet(PERSISTED_GRANT_URIS, remaining) }
        }
    }

    private fun takeOwnedReadGrant(context: Context, uri: Uri): Boolean {
        val resolver = context.contentResolver
        val uriText = uri.toString()
        val owned = ownedPersistedGrantUris(context)
        val alreadyHasReadGrant = resolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
        if (alreadyHasReadGrant) return uriText in owned

        owned += uriText
        if (!persistOwnedGrantUris(context, owned)) return false
        return try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            val persistedAfterFailure = resolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission
            }
            if (persistedAfterFailure) true else {
                owned -= uriText
                persistOwnedGrantUris(context, owned)
                false
            }
        }
    }

    private fun releaseOwnedReadGrant(context: Context, resolver: android.content.ContentResolver, uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            val owned = ownedPersistedGrantUris(context)
            owned -= uri.toString()
            persistOwnedGrantUris(context, owned)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: RuntimeException) {
            // Keep ownership durable; recovery will check whether the grant remains and retry if needed.
        }
    }

    private fun ownedPersistedGrantUris(context: Context): MutableSet<String> =
        context.applicationContext
            .getSharedPreferences(PERSISTED_GRANT_PREFERENCES, Context.MODE_PRIVATE)
            .getStringSet(PERSISTED_GRANT_URIS, emptySet())
            .orEmpty()
            .toMutableSet()

    @Suppress("ApplySharedPref", "UseKtx")
    private fun persistOwnedGrantUris(context: Context, uris: Set<String>): Boolean {
        // The ownership record must reach disk before takePersistableUriPermission can create a grant.
        return context.applicationContext
            .getSharedPreferences(PERSISTED_GRANT_PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(PERSISTED_GRANT_URIS, uris)
            .commit()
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

    internal fun matchesExpectedPathType(
        file: File,
        type: RuntimeModuleSettingItemSpec.Type,
    ): Boolean = when (type) {
        RuntimeModuleSettingItemSpec.Type.FILE -> file.isFile
        RuntimeModuleSettingItemSpec.Type.FOLDER -> file.isDirectory
        else -> false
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
    internal const val PERSISTED_GRANT_PREFERENCES = "runtime_module_setting_path_grants"
    internal const val PERSISTED_GRANT_URIS = "owned_media_document_uris"
}
