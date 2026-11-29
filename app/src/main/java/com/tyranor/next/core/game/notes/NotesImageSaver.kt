package com.tyranor.next.core.game.notes

import android.Manifest
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 导出失败的原因（界面按它给文案）。 */
enum class NotesImageError { PERMISSION, WRITE }

sealed interface NotesImageResult {
    /** 存进了相册的 [folder]（如 `Pictures/Tyranor Next`）。 */
    data class Saved(val count: Int, val folder: String) : NotesImageResult

    /** 写进了分享用的临时文件，[uris] 交给系统分享面板。 */
    data class Shared(val uris: List<Uri>) : NotesImageResult
    data class Failed(val error: NotesImageError) : NotesImageResult
}

/**
 * 书笺分享图的落地：存进相册（Android 10+ 走 MediaStore，不要权限；更早的系统要存储权限）或写成分享用的临时文件
 * （`cacheDir/notes_share/` 下按批次隔离，经 FileProvider 交给系统分享面板）。
 * 图一张一张画、一张一张写，写完就回收，长书笺分成多张时也不会同时占着好几张大图的内存。
 */
object NotesImageSaver {
    private const val TAG = "NotesImage"

    /** 相册里的文件夹名。 */
    const val FOLDER = "Tyranor Next"
    private const val SHARE_DIR = "notes_share"
    private const val SHARE_BATCH_PREFIX = "batch_"
    private const val SHARE_RETENTION_MILLIS = 24 * 60 * 60 * 1_000L
    private val legacyPublishLock = Any()

    suspend fun saveToGallery(
        context: Context,
        baseName: String,
        count: Int,
        render: (Int) -> Bitmap,
    ): NotesImageResult = withContext(Dispatchers.IO + NonCancellable) {
        val app = context.applicationContext
        val stamp = timestamp()
        val name = safeFileName(baseName)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext NotesImageResult.Failed(NotesImageError.PERMISSION)
        }
        try {
            require(count > 0)
            val names = List(count) { fileName(name, stamp, it, count) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveMediaStore(app, names, render)
            } else {
                saveLegacy(app, names, render)
            }
            NotesImageResult.Saved(count, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "save failed", e)
            NotesImageResult.Failed(if (e is SecurityException) NotesImageError.PERMISSION else NotesImageError.WRITE)
        }
    }

    suspend fun writeForShare(
        context: Context,
        baseName: String,
        count: Int,
        render: (Int) -> Bitmap,
    ): NotesImageResult = withContext(Dispatchers.IO + NonCancellable) {
        val app = context.applicationContext
        val dir = File(app.cacheDir, SHARE_DIR)
        var batch: File? = null
        var completed = false
        try {
            require(count > 0)
            Files.createDirectories(dir.toPath())
            pruneShares(dir)
            val output = Files.createTempDirectory(dir.toPath(), SHARE_BATCH_PREFIX).toFile()
            batch = output
            val stamp = timestamp()
            val name = safeFileName(baseName)
            val uris = ArrayList<Uri>(count)
            for (index in 0 until count) {
                val file = File(output, fileName(name, stamp, index, count))
                renderPage(index, render) { bitmap ->
                    file.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
                }
                uris += FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            }
            output.setLastModified(System.currentTimeMillis())
            completed = true
            NotesImageResult.Shared(uris)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "share write failed", e)
            NotesImageResult.Failed(NotesImageError.WRITE)
        } finally {
            if (!completed) batch?.let { cleanUp { it.deleteRecursively() } }
        }
    }

    private fun pruneShares(dir: File) {
        val cutoff = System.currentTimeMillis() - SHARE_RETENTION_MILLIS
        for (file in dir.listFiles().orEmpty()) {
            if (file.lastModified() >= cutoff) continue
            if (file.name.startsWith(SHARE_BATCH_PREFIX) || file.isFile && file.extension == "png") {
                cleanUp { file.deleteRecursively() }
            }
        }
    }

    private fun saveMediaStore(context: Context, names: List<String>, render: (Int) -> Bitmap) {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val created = ArrayList<Uri>(names.size)
        var completed = false
        try {
            for ((index, name) in names.withIndex()) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values) ?: error("insert failed")
                created += uri
                renderPage(index, render) { bitmap ->
                    resolver.openOutputStream(uri)?.use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
                        ?: error("no output stream")
                }
            }
            val publish = created.mapTo(ArrayList(created.size)) { uri ->
                ContentProviderOperation.newUpdate(uri)
                    .withValue(MediaStore.Images.Media.IS_PENDING, 0)
                    .withExpectedCount(1)
                    .build()
            }
            resolver.applyBatch(MediaStore.AUTHORITY, publish)
            completed = true
        } finally {
            if (!completed) created.forEach { cleanUp { resolver.delete(it, null, null) } }
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacy(context: Context, names: List<String>, render: (Int) -> Bitmap) {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
        Files.createDirectories(dir.toPath())
        val staged = ArrayList<File>(names.size)
        val published = ArrayList<File>(names.size)
        var completed = false
        try {
            for (index in names.indices) {
                val temp = File.createTempFile(".notes_export_", ".tmp", dir)
                staged += temp
                renderPage(index, render) { bitmap ->
                    temp.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
                }
            }
            synchronized(legacyPublishLock) {
                for ((index, temp) in staged.withIndex()) {
                    val target = File(dir, names[index])
                    Files.move(temp.toPath(), target.toPath())
                    published += target
                }
            }
            val paths = published.map { it.absolutePath }.toTypedArray()
            MediaScannerConnection.scanFile(context, paths, Array(paths.size) { "image/png" }, null)
            completed = true
        } finally {
            staged.forEach { cleanUp { Files.deleteIfExists(it.toPath()) } }
            if (!completed) published.forEach { cleanUp { Files.deleteIfExists(it.toPath()) } }
        }
    }

    private inline fun renderPage(index: Int, render: (Int) -> Bitmap, write: (Bitmap) -> Unit) {
        val bitmap = render(index)
        try {
            write(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    private inline fun cleanUp(remove: () -> Unit) {
        try {
            remove()
        } catch (failure: Exception) {
            Log.w(TAG, "export cleanup failed", failure)
        }
    }

    private fun timestamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())

    /** 多张时序号补零（_01 … _10），在相册与文件管理器里按顺序排。 */
    private fun fileName(name: String, stamp: String, index: Int, count: Int): String =
        if (count <= 1) "${name}_$stamp.png" else "${name}_${stamp}_${(index + 1).toString().padStart(count.toString().length.coerceAtLeast(2), '0')}.png"
}

/** 文件名里不能有的字符换成下划线，去掉首尾的点和空白，最长 40 个字；什么都不剩时用 `notes`。 */
internal fun safeFileName(raw: String): String =
    raw.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .trim().trim('.').trim()
        .take(40)
        .ifEmpty { "notes" }
