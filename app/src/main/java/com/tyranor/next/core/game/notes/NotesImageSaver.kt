package com.tyranor.next.core.game.notes

import android.Manifest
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
 * （`cacheDir/notes_share/`，经 FileProvider 交给系统分享面板，每次分享前清掉上一次的）。
 * 图一张一张画、一张一张写，写完就回收，长书笺分成多张时也不会同时占着好几张大图的内存。
 */
object NotesImageSaver {
    private const val TAG = "NotesImage"

    /** 相册里的文件夹名。 */
    const val FOLDER = "Tyranor Next"
    private const val SHARE_DIR = "notes_share"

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
        var written = 0
        try {
            for (index in 0 until count) {
                val bitmap = render(index)
                try {
                    val file = fileName(name, stamp, index, count)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) writeMediaStore(app, file, bitmap) else writeLegacy(app, file, bitmap)
                } finally {
                    bitmap.recycle()
                }
                written++
            }
            NotesImageResult.Saved(written, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "save failed after $written", e)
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
        try {
            dir.listFiles()?.forEach { it.delete() }
            if (!dir.isDirectory && !dir.mkdirs()) return@withContext NotesImageResult.Failed(NotesImageError.WRITE)
            val stamp = timestamp()
            val name = safeFileName(baseName)
            val uris = ArrayList<Uri>(count)
            for (index in 0 until count) {
                val bitmap = render(index)
                val file = File(dir, fileName(name, stamp, index, count))
                try {
                    file.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
                } finally {
                    bitmap.recycle()
                }
                uris += FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            }
            NotesImageResult.Shared(uris)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "share write failed", e)
            NotesImageResult.Failed(NotesImageError.WRITE)
        }
    }

    private fun writeMediaStore(context: Context, file: String, bitmap: Bitmap) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, file)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: error("insert failed")
        try {
            resolver.openOutputStream(uri)?.use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
                ?: error("no output stream")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun writeLegacy(context: Context, file: String, bitmap: Bitmap) {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) error("mkdirs failed")
        val target = File(dir, file)
        target.outputStream().use { out -> check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) }
        MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf("image/png"), null)
    }

    private fun timestamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())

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
