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

    data class Removal(val entries: Set<String>, val images: Set<String>, val deferred: Set<String> = emptySet())

    fun hasPendingCleanup(): Boolean = pendingImagesFile.exists()

    /** Journal entries and images before deleting either. Old journals contain only image names. */
    fun cleanup(
        select: (Map<String, String?>, Set<String>) -> Removal,
        checkActive: () -> Unit = {},
        cleanImages: (Set<String>, Map<String, String?>) -> Set<String>,
    ) = synchronized(fileLock) {
        val lines = if (Files.notExists(pendingImagesFile.toPath())) emptyList() else pendingImagesFile.readLines()
        val previous = lines.filterTo(HashSet(), imageFileName::matches)
        val previousEntries = lines.mapNotNullTo(LinkedHashSet()) {
            it.takeIf { line -> line.startsWith("entry:") }?.removePrefix("entry:")?.takeIf(entryKey::matches)
        }
        val files = legacyDir.entries() + dir.entries()
        val entries = files.mapValues { (_, file) ->
            checkActive()
            file.readOrNull()
        }
        val removal = select(entries, previousEntries)
        val removed = removal.entries
        val pending = previous + removal.images
        val pendingEntries = removed + removal.deferred
        checkActive()
        if (pending != previous || pendingEntries != previousEntries) savePendingCleanup(pendingEntries, pending)
        for (key in removed) {
            checkActive()
            Files.deleteIfExists(File(legacyDir, "$key.json").toPath())
            Files.deleteIfExists(File(dir, "$key.json").toPath())
        }
        val deferredImages = if (pending.isNotEmpty()) {
            checkActive()
            cleanImages(pending, entries - removed)
        } else emptySet()
        if (deferredImages != pending || removed.isNotEmpty()) savePendingCleanup(removal.deferred, deferredImages)
    }

    private fun savePendingCleanup(entries: Set<String>, images: Set<String>) {
        if (entries.isEmpty() && images.isEmpty()) Files.deleteIfExists(pendingImagesFile.toPath())
        else replace(pendingImagesFile, (entries.map { "entry:$it" } + images).joinToString("\n"))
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
        val entryKey = Regex("(?:work_|walkthroughs_|walkthrough_|character_|vndb_v)[0-9]{1,20}")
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
