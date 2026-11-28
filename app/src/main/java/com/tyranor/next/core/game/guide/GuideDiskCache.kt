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

    fun read(key: String): String? = synchronized(fileLock) {
        val file = File(dir, "$key.json")
        if (file.exists()) return@synchronized file.readOrNull()
        val legacy = File(legacyDir, file.name)
        val data = legacy.readOrNull() ?: return@synchronized null
        if (write(key, data)) legacy.delete()
        data
    }

    fun write(key: String, data: String): Boolean = synchronized(fileLock) {
        if (!dir.isDirectory && !dir.mkdirs()) return@synchronized false
        var temp: File? = null
        try {
            val staged = File.createTempFile("response_", ".tmp", dir)
            temp = staged
            staged.writeText(data)
            Files.move(staged.toPath(), File(dir, "$key.json").toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            true
        } catch (_: IOException) {
            false
        } finally {
            temp?.delete()
        }
    }

    /** Decide from a consistent snapshot, including entries that have yet to migrate. */
    fun removeEntries(
        select: (Map<String, String>) -> Set<String>,
        afterRemove: () -> Unit,
    ) = synchronized(fileLock) {
        val files = legacyDir.entries() + dir.entries()
        val removed = select(files.mapValues { (_, file) -> file.readText() })
        for (key in removed) {
            Files.deleteIfExists(File(legacyDir, "$key.json").toPath())
            Files.deleteIfExists(File(dir, "$key.json").toPath())
        }
        if (removed.isNotEmpty()) afterRemove()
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
    }

    private companion object {
        val fileLock = Any()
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
