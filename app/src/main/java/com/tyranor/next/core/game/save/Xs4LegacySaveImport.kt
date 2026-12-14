package com.tyranor.next.core.game.save

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.tyranor.next.core.game.model.Xs4Ini
import com.tyranor.next.core.game.model.Xs4Paths
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.security.MessageDigest

/** Imports the save container inside the original Android shell's .xsystem4/<GameName>. */
internal object Xs4LegacySaveImport {
    data class Result(val copied: Int, val conflicts: Int)

    fun importDiscovered(context: Context, target: File, ini: File?, checkCancelled: () -> Unit): Result? {
        val config = readIni(ini)
        val gameName = config?.gameName?.takeIf(::safeSegment) ?: return null
        val folder = saveFolder(config)
        val source = context.getExternalFilesDirs(null).filterNotNull().mapNotNull { appFiles ->
            val androidData = appFiles.parentFile?.parentFile ?: return@mapNotNull null
            val oldRoot = File(androidData, "io.github.kichikuou.xsystem4/files/.xsystem4")
            val candidate = File(File(oldRoot, gameName), folder)
            try {
                if (!candidate.isDirectory || !candidate.canRead()) return@mapNotNull null
                val checked = SavePathSafety.requireSafeRoot(candidate, androidData)
                checked.takeIf { it.list() != null }
            } catch (_: GameSaveException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }.distinct().singleOrNull() ?: return null
        if (source == target || source.toPath().startsWith(target.toPath()) ||
            target.toPath().startsWith(source.toPath())) return null
        val key = MessageDigest.getInstance("SHA-256")
            .digest("${source.path}\u0000${target.path}".toByteArray())
            .joinToString("") { "%02x".format(it) }
        val migrations = context.getSharedPreferences("xsys4_legacy_save_import", Context.MODE_PRIVATE)
        if (migrations.getBoolean(key, false)) return null
        val result = importKnownDirectory(source, target, checkCancelled)
        if (result.copied + result.conflicts == 0) return null
        if (!migrations.edit().putBoolean(key, true).commit()) {
            throw GameSaveException(SaveErrorCode.SAVE_DIR_UNAVAILABLE)
        }
        return result
    }

    fun importSelected(context: Context, tree: Uri, target: File, ini: File?, checkCancelled: () -> Unit): Result {
        val config = readIni(ini)
        val root = DocumentFile.fromTreeUri(context, tree)?.takeIf { it.isDirectory && it.canRead() }
            ?: throw GameSaveException(SaveErrorCode.RESOLVE_SAVE_DIR_FAILED)
        val segments = saveFolder(config).split('/').filter { it.isNotEmpty() && it != "." }
        fun knownSaveDirectory(): DocumentFile? {
            var directory = root
            for (name in segments) {
                directory = directory.listFiles().singleOrNull { it.name.equals(name, true) && it.isDirectory }
                    ?: return null
            }
            return directory
        }
        val selected = knownSaveDirectory() ?: root.takeIf { it.name.equals(segments.last(), true) }
            ?: return Result(0, 0)
        return importFiles(DocumentEntry(context, selected), target, checkCancelled)
    }

    internal fun importKnownDirectory(source: File, target: File, checkCancelled: () -> Unit = {}): Result =
        importFiles(LocalEntry(source, source), target, checkCancelled)

    private fun readIni(ini: File?): Xs4Ini.Values? = ini?.inputStream()?.use {
        Xs4Ini.parse(readPrefix(it, Xs4Ini.HEAD_BYTES))
    }

    private fun saveFolder(config: Xs4Ini.Values?): String = Xs4Paths.sanitizeSaveFolder(config?.saveFolder)

    private fun safeSegment(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." &&
            name.none { it == '/' || it == '\\' || Character.isISOControl(it) }

    private interface Entry {
        val name: String?
        val identity: String
        val directory: Boolean
        fun children(): List<Entry>
        fun open(): InputStream
    }

    private class LocalEntry(val file: File, val root: File) : Entry {
        override val name get() = file.name
        override val identity get() = file.path
        override val directory get() = Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)
        override fun children(): List<Entry> {
            SavePathSafety.requireSafeRoot(file, root)
            return file.listFiles()?.filter { !Files.isSymbolicLink(it.toPath()) }
                ?.map { LocalEntry(it, root) }
                ?: throw GameSaveException(SaveErrorCode.RESOLVE_SAVE_DIR_FAILED)
        }
        override fun open(): InputStream = SavePathSafety.requireSafeFile(root, file).inputStream()
    }

    private class DocumentEntry(val context: Context, val file: DocumentFile) : Entry {
        override val name get() = file.name
        override val identity get() = file.uri.toString()
        override val directory get() = file.isDirectory
        override fun children(): List<Entry> = file.listFiles().map { DocumentEntry(context, it) }
        override fun open(): InputStream = context.contentResolver.openInputStream(file.uri)
            ?: throw GameSaveException(SaveErrorCode.RESOLVE_SAVE_DIR_FAILED)
    }

    private fun importFiles(source: Entry, target: File, checkCancelled: () -> Unit): Result {
        var copied = 0
        var conflicts = 0
        val pending = ArrayDeque<Pair<Entry, File>>()
        val visited = mutableSetOf<String>()
        pending.addLast(source to target)
        while (pending.isNotEmpty()) {
            checkCancelled()
            val (entry, destination) = pending.removeLast()
            if (entry.directory) {
                if (!visited.add(entry.identity)) continue
                if (Files.exists(destination.toPath(), NOFOLLOW_LINKS) &&
                    !Files.isDirectory(destination.toPath(), NOFOLLOW_LINKS)) {
                    conflicts++
                    continue
                }
                for (child in entry.children()) {
                    val name = child.name?.takeIf(::safeSegment) ?: continue
                    if (name.startsWith(".tyranor_resource_")) continue
                    pending.addLast(child to File(destination, name))
                }
                continue
            }
            if (Files.exists(destination.toPath(), NOFOLLOW_LINKS)) {
                conflicts++
                continue
            }
            val parent = destination.parentFile ?: throw GameSaveException(SaveErrorCode.SAVE_DIR_UNAVAILABLE)
            SavePathSafety.requireSafeRoot(parent, target)
            if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                throw GameSaveException(SaveErrorCode.CREATE_SAVE_DIR)
            }
            // Save snapshots ignore this staging name even if the process stops mid-copy.
            val staged = File.createTempFile(".tyranor_resource_", ".tmp", parent)
            try {
                entry.open().use { input ->
                    FileOutputStream(staged).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            checkCancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > 0) output.write(buffer, 0, count)
                            else {
                                val byte = input.read()
                                if (byte < 0) break
                                output.write(byte)
                            }
                        }
                        output.fd.sync()
                    }
                }
                checkCancelled()
                try {
                    Files.move(staged.toPath(), destination.toPath())
                    copied++
                } catch (_: FileAlreadyExistsException) {
                    conflicts++
                }
            } finally {
                Files.deleteIfExists(staged.toPath())
            }
        }
        return Result(copied, conflicts)
    }

    private fun readPrefix(input: InputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(bytes, read, length - read)
            if (count <= 0) break
            read += count
        }
        return bytes.copyOf(read)
    }
}
