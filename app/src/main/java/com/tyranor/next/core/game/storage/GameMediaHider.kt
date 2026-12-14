package com.tyranor.next.core.game.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.GamePathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

internal object GameMediaHider {
    data class Report(val hidden: Int, val failed: Int)

    private const val MARKER_NAME = MediaStore.MEDIA_IGNORE_FILENAME

    suspend fun hideLibrary(context: Context): Report = withContext(Dispatchers.IO) {
        var hidden = 0
        var failed = 0
        for (game in GameLibraryFacade.loadGames(context)) {
            ensureActive()
            if (game.engine == EngineType.ANDROID_APP) continue
            try {
                when (hideDirectory(context, game.uri)) {
                    true -> hidden++
                    false -> failed++
                    null -> Unit // 游戏库也收录单个 ROM / SWF 文件。
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w("GameMediaHider", "Could not create the media exclusion file", failure)
                failed++
            }
        }
        Report(hidden, failed)
    }

    /** null 表示游戏以文件入库，不能把文件所在的共享目录当作游戏目录。 */
    private fun hideDirectory(context: Context, uriText: String): Boolean? {
        val local = GamePathUtils.resolveLocalPath(context, uriText, allowOtherProviders = false)?.let(::File)
        if (local?.isFile == true) return null
        if (local?.isDirectory == true && writeLocalMarker(local)) return true

        val uri = Uri.parse(uriText)
        if (uri.scheme != "content" || !DocumentsContract.isTreeUri(uri)) return false
        val directory = DocumentFile.fromTreeUri(context, uri) ?: return false
        if (!directory.isDirectory) return if (directory.isFile) null else false

        findSafMarker(context, directory.uri)?.let { return it }
        val created = directory.createFile("application/octet-stream", MARKER_NAME) ?: return false
        val name = created.name
        if (name == MARKER_NAME) return true
        // 部分 provider 会自动加扩展名或重命名同名文件。无法读取名称时保留刚创建的文件。
        if (name != null) created.delete()
        return findSafMarker(context, directory.uri) == true
    }

    private fun findSafMarker(context: Context, directory: Uri): Boolean? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(
            directory,
            DocumentsContract.getDocumentId(directory),
        )
        val columns = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(0) == MARKER_NAME) {
                    val mimeType = cursor.getString(1)
                    return !mimeType.isNullOrEmpty() && mimeType != Document.MIME_TYPE_DIR
                }
            }
            return null
        }
        return false
    }

    private fun writeLocalMarker(directory: File): Boolean {
        val marker = File(directory, MARKER_NAME)
        return try {
            Files.isRegularFile(marker.toPath(), LinkOption.NOFOLLOW_LINKS) ||
                marker.createNewFile() || Files.isRegularFile(marker.toPath(), LinkOption.NOFOLLOW_LINKS)
        } catch (_: IOException) {
            false // 无法直接写入时仍可尝试已有的 SAF 授权。
        } catch (_: SecurityException) {
            false
        }
    }
}
