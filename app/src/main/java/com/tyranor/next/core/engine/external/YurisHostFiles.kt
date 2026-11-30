package com.tyranor.next.core.engine.external

import android.util.Log
import java.io.File

/**
 * 把主 App 私有目录里的字体 / 翻译文件准备到宿主可读的位置。
 *
 * 宿主是独立 APK，读不到主 App 的 `filesDir`（应用私有目录从来不跨应用可读，
 * 与 Android 11 分区存储无关），所以启动前复制到游戏目录：
 * 字体放 `fonts/tyranor/` 并沿用原文件名，路径经 `SETTINGS` 的 `font_file` 指过去；
 * 翻译固定写成 `tyranor/translate.json`——宿主只认这一个固定路径。
 * 已经在游戏目录内的文件直接复用，不再复制。
 */
internal object YurisHostFiles {
    private const val TAG = "yu-host-files"

    fun fontTarget(gameDir: String, source: String): String? {
        if (source.isBlank()) return null
        val src = File(source)
        if (isInside(src, File(gameDir))) return src.absolutePath
        val name = src.name.ifBlank { "font.ttf" }
        return File(File(gameDir, "fonts/tyranor"), name).absolutePath
    }

    /** 宿主固定读取 `<GAME_DIR>/tyranor/translate.json`，因此这里丢弃源文件名。 */
    fun translateTarget(gameDir: String, source: String): String? {
        if (source.isBlank()) return null
        val src = File(source)
        if (isInside(src, File(gameDir))) return src.absolutePath
        return File(File(gameDir, "tyranor"), "translate.json").absolutePath
    }

    fun prepareFont(gameDir: String, source: String): Boolean =
        prepare(gameDir, source, fontTarget(gameDir, source))

    fun prepareTranslate(gameDir: String, source: String): Boolean =
        prepare(gameDir, source, translateTarget(gameDir, source))

    private fun prepare(gameDir: String, source: String, target: String?): Boolean {
        if (source.isBlank()) return true
        if (target.isNullOrBlank()) return false
        val src = File(source)
        val dest = File(target)
        if (!src.isFile) return false
        return try {
            // canonicalPath 是文件系统查询、可抛 IOException：必须在 try 内，
            // 让失败走 false / PREPARE_FAILED，而不是向上冒未处理异常。
            if (src.canonicalPath == dest.canonicalPath) return true
            // 长度与修改时间都一致才跳过复制：字体 / 翻译文件可达十几 MB，每次启动整份重写太贵；
            // 只比长度会把「同长度的内容改写」当成没变（翻译微调常只改几个字）。
            // 已知残留：mtime 粒度粗的文件系统（如 FAT 的 2s）上，同长度且恰好落在同一粒度桶里的
            // 改写仍会被当成没变——源是导入时落盘的（mtime 必然刷新），要命中得在同一粒度桶内
            // 二次导入同长度文件，概率极低，比「只比长度」严格得多。
            // 复制后把目标 mtime 回写成源的（setLastModified 失败只是退化为每次启动都重拷，不影响正确性）。
            if (dest.isFile &&
                dest.length() == src.length() &&
                dest.lastModified() == src.lastModified()
            ) {
                return true
            }
            dest.parentFile?.mkdirs()
            val tmp = File(dest.parentFile, dest.name + ".tmp")
            src.copyTo(tmp, overwrite = true)
            tmp.setLastModified(src.lastModified())
            if (tmp.renameTo(dest)) {
                true
            } else {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
                dest.setLastModified(src.lastModified())
                true
            }
        } catch (error: Exception) {
            Log.w(TAG, "copy failed: $source -> $target", error)
            false
        }
    }

    private fun isInside(file: File, dir: File): Boolean = try {
        val filePath = file.canonicalPath
        val dirPath = dir.canonicalPath.trimEnd(File.separatorChar) + File.separator
        filePath.startsWith(dirPath)
    } catch (_: Exception) {
        false
    }
}
