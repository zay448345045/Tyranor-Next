package com.tyranor.next.core.game.guide

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Stores one response per entry and promotes legacy files on first access. */
internal class GuideDiskCache(filesDir: File, cacheDir: File) {
    private val dir = File(filesDir, "book_guide/v2")
    private val legacyDir = File(cacheDir, "book_guide/v2")
    private val pendingImagesFile = File(dir, "image_cleanup.pending")

    fun read(key: String): String? = synchronized(fileLock) {
        val file = File(dir, "$key.json")
        if (file.exists()) return@synchronized file.readOrNull()
        val legacy = File(legacyDir, file.name)
        val data = legacy.readOrNull() ?: return@synchronized null
        if (write(key, data)) legacy.delete()
        data
    }

    fun write(key: String, data: String): Boolean = synchronized(fileLock) {
        try {
            replace(File(dir, "$key.json"), data)
            true
        } catch (_: IOException) {
            false
        }
    }

    private fun replace(target: File, data: String) {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create guide cache: $dir")
        var temp: File? = null
        try {
            val staged = File.createTempFile("response_", ".tmp", dir)
            temp = staged
            staged.writeText(data)
            Files.move(staged.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temp?.delete()
        }
    }

    data class Removal(val entries: Set<String>, val images: Set<String>)

    /** Journal image candidates before deleting entries. [cleanImages] returns any deferred candidates. */
    fun cleanup(
        select: ((Map<String, String?>) -> Removal)? = null,
        checkActive: () -> Unit = {},
        cleanImages: (Set<String>, Map<String, String?>) -> Set<String>,
    ) = synchronized(fileLock) {
        val previous = if (Files.notExists(pendingImagesFile.toPath())) emptySet() else
            pendingImagesFile.readLines().filterTo(HashSet(), imageFileName::matches)
        if (select == null && previous.isEmpty()) return@synchronized
        val files = legacyDir.entries() + dir.entries()
        val entries = files.mapValues { (_, file) ->
            checkActive()
            file.readOrNull()
        }
        val removal = select?.invoke(entries)
        val removed = removal?.entries.orEmpty()
        val pending = previous + removal?.images.orEmpty()
        checkActive()
        if (pending != previous) savePendingImages(pending)
        for (key in removed) {
            checkActive()
            Files.deleteIfExists(File(legacyDir, "$key.json").toPath())
            Files.deleteIfExists(File(dir, "$key.json").toPath())
        }
        if (pending.isNotEmpty()) {
            checkActive()
            val deferred = cleanImages(pending, entries - removed)
            if (deferred != pending) savePendingImages(deferred)
        }
    }

    private fun savePendingImages(images: Set<String>) {
        if (images.isEmpty()) Files.deleteIfExists(pendingImagesFile.toPath())
        else replace(pendingImagesFile, images.joinToString("\n"))
    }

    private fun File.entries(): Map<String, File> {
        if (!exists()) return emptyMap()
        val files = listFiles { file -> file.isFile && file.extension == "json" }
            ?: throw IOException("Cannot list guide cache: $path")
        return files.associateBy { it.nameWithoutExtension }
    }

    private fun File.readOrNull(): String? = try {
        if (isFile) readText() else null
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private companion object {
        val fileLock = Any()
        val imageFileName = Regex("guide_[a-f0-9]{16}\\.jpg")
    }
}

/** Load an entry on an IO thread. A refresh goes straight to the source. */
internal fun <T : Any> loadGuideEntry(
    refresh: Boolean,
    cached: () -> T?,
    fetch: () -> GuideResult<T>,
): GuideResult<T> {
    if (!refresh) cached()?.let { return GuideResult.Success(it) }
    return fetch()
}
