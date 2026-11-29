package com.tyranor.next.core.cover

import java.io.File

internal fun guideImageDir(filesDir: File): File = File(filesDir, "book_guide_images")

internal fun guideImageFileName(url: String): String = "guide_${stableKey(url)}.jpg"

/** Last access is stored in the file's modification time, so eviction survives a restart. */
internal class GuideImageCache(
    private val dir: File,
    private val maxBytes: Long = 256L * 1024 * 1024,
) {
    fun touch(file: File, now: Long = System.currentTimeMillis()) {
        file.setLastModified(now)
    }

    /** Called under the download cache's file lock after publishing a completed image. */
    fun prune(recent: File) {
        val images = dir.listFiles { file -> file.isFile && file.extension == "jpg" } ?: return
        var total = images.sumOf { it.length() }
        if (total <= maxBytes) return
        val oldestFirst = images.sortedWith(compareBy<File> { it == recent }.thenBy { it.lastModified() }.thenBy { it.name })
        for (file in oldestFirst) {
            if (total <= maxBytes) return
            val size = file.length()
            if (file.delete()) total -= size
        }
    }
}
