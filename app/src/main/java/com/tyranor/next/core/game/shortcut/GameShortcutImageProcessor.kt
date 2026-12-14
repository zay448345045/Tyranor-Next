package com.tyranor.next.core.game.shortcut

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlin.math.max

private const val CROP_SOURCE_MAX_DIMENSION_PX = 2048

/** Decodes an image for the crop editor, including EXIF orientation correction. */
internal fun decodeCropBitmap(context: Context, uri: Uri): Bitmap? {
    var decoded: Bitmap? = null
    var oriented: Bitmap? = null
    var returned = false
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openShortcutCropInputStream(context, uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val maxDimension = max(bounds.outWidth, bounds.outHeight)
        var sampleSize = 1
        while (maxDimension / sampleSize > CROP_SOURCE_MAX_DIMENSION_PX && sampleSize < (1 shl 30)) {
            sampleSize = sampleSize shl 1
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        decoded = openShortcutCropInputStream(context, uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: return null
        oriented = applyShortcutCropExifOrientation(context, uri, decoded)
        returned = true
        oriented
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } finally {
        if (!returned && oriented != null && !oriented.isRecycled) oriented.recycle()
        if (decoded != null && decoded !== oriented && !decoded.isRecycled) decoded.recycle()
    }
}

internal enum class CropDestination(val prefix: String) {
    Shortcut("shortcut_crop_"),
    Background("background_crop_");

    fun directory(context: Context): File = when (this) {
        Shortcut -> context.cacheDir
        Background -> File(context.filesDir, "background_images")
    }
}

/** Writes the selected crop as a private PNG. */
internal fun writeCropBitmap(
    context: Context,
    bitmap: Bitmap,
    transform: CropTransform,
    metrics: CropImageMetrics,
    destination: CropDestination,
    sourceUri: Uri,
): Uri? {
    val sourceRect = cropSourceRect(transform, metrics) ?: return null
    var outputFile: File? = null
    var committed = false
    return try {
        val region = if (destination == CropDestination.Background) {
            decodeBackgroundRegion(context, sourceUri, bitmap, sourceRect)
        } else null
        val cropped = region ?: Bitmap.createBitmap(
            bitmap,
            sourceRect.left,
            sourceRect.top,
            sourceRect.width,
            sourceRect.height,
        )
        try {
            val directory = destination.directory(context)
            if (destination == CropDestination.Shortcut) clearPreviousShortcutCropFiles(directory)
            directory.mkdirs()
            outputFile = File.createTempFile(destination.prefix, ".png", directory)
            FileOutputStream(outputFile).use { output ->
                check(cropped.compress(Bitmap.CompressFormat.PNG, 100, output))
            }
            val resultUri = Uri.fromFile(outputFile)
            committed = true
            resultUri
        } finally {
            if (cropped !== bitmap) cropped.recycle()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } finally {
        if (!committed) outputFile?.delete()
    }
}

/** Deletes one generated crop file after it has been consumed by ShortcutManager. */
internal fun deleteShortcutCropBitmap(context: Context, uri: Uri?) {
    if (uri?.scheme != "file") return
    val file = uri.path?.let(::File) ?: return
    deleteCropFile(context, file, CropDestination.Shortcut)
}

/** Retires a replaced crop or releases the document grant of a legacy background. */
internal fun releaseBackgroundImage(context: Context, uri: Uri) {
    when (uri.scheme) {
        "file" -> uri.path?.let { deleteCropFile(context, File(it), CropDestination.Background) }
        "content" -> runCatching {
            context.contentResolver.releasePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
    }
}

/** Snapshot before the first Activity can write a new crop. */
internal fun orphanBackgroundCropsAtStartup(context: Context, selectedUris: List<String>): List<Uri> {
    return CropDestination.Background.directory(context).listFiles().orEmpty()
        .filter { it.name.startsWith(CropDestination.Background.prefix) && it.extension == "png" }
        .map(Uri::fromFile)
        .filterNot { it.toString() in selectedUris }
}

private fun deleteCropFile(context: Context, file: File, destination: CropDestination) {
    val directory = runCatching { destination.directory(context).canonicalFile }.getOrNull() ?: return
    val cropFile = runCatching { file.canonicalFile }.getOrNull() ?: return
    if (cropFile.parentFile == directory && cropFile.name.startsWith(destination.prefix) && cropFile.extension == "png") {
        runCatching { cropFile.delete() }
    }
}

/** Opens a crop source through ContentResolver and falls back to its local file path for file/empty schemes. */
private fun openShortcutCropInputStream(context: Context, uri: Uri): InputStream? {
    val resolverStream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
    if (resolverStream != null) return resolverStream
    val scheme = uri.scheme
    if (!scheme.equals("file", ignoreCase = true) && !scheme.isNullOrBlank()) return null
    val path = uri.path?.takeIf { it.isNotBlank() } ?: return null
    return runCatching { File(path).inputStream() }.getOrNull()
}

/** Applies the source photo's EXIF orientation without changing the crop math contract. */
private fun applyShortcutCropExifOrientation(context: Context, uri: Uri, bitmap: Bitmap): Bitmap {
    return orientCropBitmap(bitmap, cropOrientationMatrix(context, uri))
}

private fun cropOrientationMatrix(context: Context, uri: Uri): Matrix {
    val orientation = try {
        openShortcutCropInputStream(context, uri)?.use { input ->
            ExifInterface(input).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        } ?: ExifInterface.ORIENTATION_NORMAL
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }
    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
        }
    }
    return matrix
}

private fun orientCropBitmap(bitmap: Bitmap, matrix: Matrix): Bitmap {
    if (matrix.isIdentity) return bitmap
    val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (transformed !== bitmap && !bitmap.isRecycled) {
        bitmap.recycle()
    }
    return transformed
}

/** Deletes only PNGs generated by the shortcut cropper, leaving unrelated cache files intact. */
private fun clearPreviousShortcutCropFiles(cacheDir: File) {
    cacheDir.listFiles { file ->
        file.isFile && file.name.startsWith("shortcut_crop_") && file.name.endsWith(".png")
    }?.forEach { file ->
        runCatching { file.delete() }
    }
}

/** Only decode the selected pixels. Unsupported providers/formats keep the preview fallback. */
@Suppress("DEPRECATION") // Stream overload available on API 26.
private fun decodeBackgroundRegion(
    context: Context,
    uri: Uri,
    preview: Bitmap,
    crop: CropSourceRect,
): Bitmap? {
    var region: Bitmap? = null
    try {
        val matrix = cropOrientationMatrix(context, uri)
        val decoder = openShortcutCropInputStream(context, uri)?.use {
            BitmapRegionDecoder.newInstance(it, false)
        } ?: return null
        try {
            // The preview is upright. Map its normalized crop back to encoded coordinates.
            val bounds = RectF(0f, 0f, decoder.width.toFloat(), decoder.height.toFloat())
            matrix.mapRect(bounds)
            val x = bounds.width() / preview.width
            val y = bounds.height() / preview.height
            val area = RectF(
                bounds.left + crop.left * x, bounds.top + crop.top * y,
                bounds.left + (crop.left + crop.width) * x, bounds.top + (crop.top + crop.height) * y,
            )
            val inverse = Matrix()
            if (!matrix.invert(inverse)) return null
            inverse.mapRect(area)
            val rect = Rect()
            area.round(rect)
            if (!rect.intersect(0, 0, decoder.width, decoder.height)) return null
            val edge = context.resources.displayMetrics.run { maxOf(widthPixels, heightPixels, 1) }
            val bytes = backgroundCropBudget() / (if (matrix.isIdentity) 1 else 2)
            val options = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = backgroundRegionSample(rect.width(), rect.height(), edge, bytes / 4)
            }
            region = decoder.decodeRegion(rect, options) ?: return null
            if (region.byteCount > bytes) return null
        } finally {
            decoder.recycle()
        }
        return orientCropBitmap(region, matrix).also { region = null }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    } catch (_: OutOfMemoryError) {
        return null
    } finally {
        region?.recycle()
    }
}

internal fun backgroundCropBudget(): Long =
    (Runtime.getRuntime().maxMemory() / 8).coerceIn(16L shl 20, 64L shl 20)

/** A single crop must also cover the screen after its short side becomes the wide axis. */
internal fun backgroundRegionSample(width: Int, height: Int, screenLongEdge: Int, maxPixels: Long): Int {
    var sample = 1
    while (sample < (1 shl 30)) {
        val w = (width.toLong() + sample - 1) / sample
        val h = (height.toLong() + sample - 1) / sample
        if (w * h <= maxPixels && minOf(width, height) / sample / 2 < screenLongEdge) break
        sample *= 2
    }
    return sample
}
