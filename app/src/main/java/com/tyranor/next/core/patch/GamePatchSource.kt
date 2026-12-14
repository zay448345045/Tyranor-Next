package com.tyranor.next.core.patch

import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_EMPTY
import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_INVALID
import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_NAME_ENCODING
import com.tyranor.next.core.patch.GamePatchErrorCode.IO
import com.tyranor.next.core.patch.GamePatchErrorCode.NOT_ENOUGH_SPACE
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_NAME_ILLEGAL
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_TOO_MANY_FILES
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_TOO_LARGE
import com.tyranor.next.core.patch.GamePatchErrorCode.UNSAFE_PATH
import kotlinx.coroutines.CancellationException
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * 补丁包里的一个待写入文件：[path] 为包内相对路径，[size] 是条目声明的长度，
 * [crc32] 是条目记录的校验值（长度相同但内容被改动的条目只能靠它发现，-1 表示来源没有校验值），
 * [open] 每次调用返回一条新的输入流（保持最后一位，调用方可写尾随 lambda）。
 */
internal class GamePatchFileEntry(
    val path: String,
    val size: Long,
    val crc32: Long = -1L,
    val open: () -> InputStream,
)

/**
 * 读完的补丁包：只含会写进游戏目录的文件；[skipped] 是被忽略的条目数
 * （压缩包外层的说明文档、可执行文件、存档等）。用完必须 [close]。
 */
internal class GamePatchSource(
    val name: String,
    val entries: List<GamePatchFileEntry>,
    val skipped: Int,
    private val release: () -> Unit = {},
) : Closeable {
    override fun close() = release()
}

/**
 * 把用户选中的压缩包（仅 ZIP）或文件夹读成 [GamePatchSource]；只读不改，安装前的预演与确认都基于它的结果。
 * 哪些条目不装、条目名按什么编码解，规则与 AliceHub 相同（见 [GamePatchPaths]）。
 */
internal object GamePatchSourceReader {
    /** [displayName] 是用户看到的补丁包名：暂存目录被统一命名，不能直接拿目录名当补丁名。 */
    fun read(input: File, profile: GamePatchProfile, displayName: String? = null): GamePatchSource =
        if (input.isDirectory) readDirectory(input, profile, displayName) else readZip(input, profile, displayName)

    /** [name] 为 null 表示条目名的编码解不出；[parts] 为 null 表示名字解不出或路径不合法。 */
    private class Candidate(
        val name: String?,
        /** 条目在来源里的原始写法：编码解不出时只有它能指向具体条目，用于报错定位。 */
        val rawName: String,
        /** 条目名是绝对路径或含 `..`：不论是不是资源文件都整体拒绝。 */
        val escape: Boolean,
        val parts: List<String>?,
        val size: Long,
        val anchor: Boolean,
        val open: () -> InputStream,
        /** 条目记录的 CRC32；目录来源没有校验值，用 -1 表示未知。 */
        val crc32: Long,
    )

    private fun readZip(file: File, profile: GamePatchProfile, displayName: String?): GamePatchSource {
        val zip = try {
            // 一律用 ISO-8859-1 打开：打了 UTF-8 标记的条目仍按 UTF-8 解，没打标记的条目名逐字节原样取回
            // （桌面 JDK 21 起按 UTF-8 打开遇到后一种条目会直接报 bad entry name）
            ZipFile(file, Charsets.ISO_8859_1)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            throw GamePatchException(ARCHIVE_INVALID, cause = failure)
        } catch (failure: IllegalArgumentException) {
            throw GamePatchException(ARCHIVE_INVALID, cause = failure)
        }
        var handedOver = false
        try {
            // 恶意 / 异常补丁包可以让条目数无限膨胀：边枚举边计数，超限立刻停，
            // 不能先 toList() 再判——那时内存已经被吃掉了
            val allEntries = ArrayList<ZipEntry>()
            try {
                for (entry in zip.entries()) {
                    allEntries += entry
                    if (allEntries.size > MAX_ENTRIES) throw GamePatchException(PATCH_TOO_MANY_FILES, allEntries.size.toString())
                }
            } catch (failure: GamePatchException) {
                // 条目数超限是自己抛的类型化异常：它同样继承 IOException，
                // 若被下面的通用捕获拦下，错误码会被改写成「压缩包损坏」，用户看不到「文件过多」。
                throw failure
            } catch (failure: IOException) {
                // 中央目录自相矛盾 / 条目头损坏会在枚举中途抛 ZipException：那是 IOException，
                // 不包成 GamePatchException 就会绕过 core→ui 的错误码协议，退化成一句通用 IO
                throw GamePatchException(ARCHIVE_INVALID, cause = failure)
            }
            val utf8Flags = readUtf8Flags(file, allEntries)
            val entries = allEntries.filterNot { it.isDirectory }
            // 同名 ZipEntry 必须整包拒绝：同一个 `ZipEntry.name` 可以对应两份不同字节的条目
            // （UTF-8 标志与非标志各一份），而 `ZipFile.getInputStream` 按已解码名字定位，
            // 延迟打开时两个流可能读到同一个条目的内容——装进游戏的字节就不是声明的那份了。
            val seenNames = HashSet<String>(entries.size)
            entries.forEach { entry ->
                if (!seenNames.add(entry.name)) throw GamePatchException(ARCHIVE_INVALID, entry.name)
            }
            var declared = 0L
            entries.forEach { entry ->
                // size 为 -1 表示长度未知（规范上 CEN 恒已知）。未知长度会让写入阶段跳过所有边界检查，
                // 这里一律按损坏包拒绝，不留「校验缺失即静默放行」的口子
                if (entry.size < 0 || entry.size > MAX_ENTRY_BYTES) {
                    throw GamePatchException(ARCHIVE_INVALID, entry.name)
                }
                if (entry.size > 0) declared += entry.size
            }
            if (declared > MAX_TOTAL_BYTES) throw GamePatchException(PATCH_TOO_LARGE, declared.toString())
            val candidates = entries.map { entry ->
                val name = decodeName(entry.name, utf8Flags[entry.name]?.removeFirstOrNull() ?: false)
                // 名字太长与「无关文件」分开判：超长段会让 segments() 返回 null，若按未锚点跳过，
                // 缺资源的补丁会报安装成功。这里直接归入 rejected，走整体拒绝。
                val overlong = name != null && GamePatchPaths.hasOverlongSegment(name)
                val rejected = name != null &&
                    (overlong || GamePatchPaths.escapesRoot(name) || GamePatchPaths.exceedsDepth(name))
                Candidate(
                    name = name,
                    rawName = entry.name,
                    escape = rejected,
                    parts = if (name == null || rejected) null else GamePatchPaths.segments(name),
                    size = entry.size,
                    // 扩展名是 ASCII，直接在原始字节上判断
                    anchor = GamePatchPaths.extension(entry.name) in profile.anchorExtensions,
                    crc32 = entry.crc,
                    open = { zip.getInputStream(entry) ?: throw GamePatchException(ARCHIVE_INVALID, entry.name) },
                )
            }
            val source = assemble(displayName ?: file.name, candidates, profile, release = zip::close)
            handedOver = true
            return source
        } finally {
            if (!handedOver) zip.close()
        }
    }

    private val SJIS: Charset = Charset.forName("windows-31j")
    private val GBK: Charset = Charset.forName("GBK")
    private val CP1252: Charset = Charset.forName("windows-1252")

    /**
     * 判定一个条目名的编码并解成文字，解不出返回 null。没有高位字节、或除了 Latin-1 区还夹着别的文字的，
     * 是已经解好的名字（后者只能来自打了 UTF-8 标记的条目）；其余把 0x80..0xFF 的字符当原始字节，
     * 同一串字节按 UTF-8 / Shift-JIS（含 NEC / IBM 扩展，即 CP932）/ GBK / Windows-1252 各解一遍交给 [GamePatchPaths.decodeName]。
     */
    private fun decodeName(name: String, utf8Confirmed: Boolean): String? {
        if (utf8Confirmed) return name
        if (name.none { it.code in 0x80..0xFF } || name.any { it.code > 0xFF }) return name
        val bytes = name.toByteArray(Charsets.ISO_8859_1)
        return GamePatchPaths.decodeName(
            raw = name,
            utf8 = String(bytes, Charsets.UTF_8),
            sjis = String(bytes, SJIS),
            gbk = String(bytes, GBK),
            cp1252 = String(bytes, CP1252),
        )
    }

    /**
     * `ZipEntry` 不公开通用标志位。从中央目录逐条读取 EFS(0x800)，按文件名队列保留重复名顺序；
     * 目录项也进入名称队列；文件候选按名称消费时不会造成序号错位。结构异常、伪 EOCD、超大 CEN
     * 与 ZIP64 sentinel 一律 fail closed。
     */
    private fun readUtf8Flags(file: File, entries: List<ZipEntry>): Map<String, ArrayDeque<Boolean>> {
        val flags = LinkedHashMap<String, ArrayDeque<Boolean>>(entries.size)
        try {
            RandomAccessFile(file, "r").use { channel ->
                val length = channel.length()
                val tailSize = minOf(length, EOCD_SCAN_BYTES.toLong()).toInt()
                if (tailSize < EOCD_SIZE) throw GamePatchException(ARCHIVE_INVALID)
                val tail = ByteArray(tailSize)
                channel.seek(length - tailSize)
                channel.readFully(tail)
                var eocd = -1
                var pos = tailSize - EOCD_SIZE
                while (pos >= 0) {
                    if (readIntLE(tail, pos) == EOCD_SIGNATURE) {
                        val commentSize = readShortLE(tail, pos + 20)
                        if (pos + EOCD_SIZE + commentSize == tailSize) { eocd = pos; break }
                    }
                    pos--
                }
                if (eocd < 0) throw GamePatchException(ARCHIVE_INVALID)
                val cenSize = readIntLE(tail, eocd + 12).toLong() and 0xFFFFFFFFL
                val cenOffset = readIntLE(tail, eocd + 16).toLong() and 0xFFFFFFFFL
                val diskNumber = readShortLE(tail, eocd + 4)
                val cenDisk = readShortLE(tail, eocd + 6)
                val diskEntries = readShortLE(tail, eocd + 8)
                val entryCount = readShortLE(tail, eocd + 10)
                if (diskNumber != 0 || cenDisk != 0 || diskEntries != entryCount ||
                    cenSize == ZIP32_SENTINEL || cenOffset == ZIP32_SENTINEL || entryCount == ZIP16_SENTINEL
                ) throw GamePatchException(ARCHIVE_INVALID)
                // 合法空包：ZipFile 能正常打开、零条目，交给 assemble() 报 ARCHIVE_EMPTY，不在这里报损坏。
                if (entryCount == 0 && cenSize == 0L) {
                    if (entries.isNotEmpty()) throw GamePatchException(ARCHIVE_INVALID)
                    return flags
                }
                if (cenSize <= 0L || cenSize > MAX_CEN_BYTES) throw GamePatchException(ARCHIVE_INVALID)
                // EOCD 里的偏移是相对「归档起点」的；归档带前导字节（自解压等）时 ZipFile 会自行补上这段。
                // 用 EOCD 的实际文件位置反推差值，避免把合法归档误判成损坏。
                val eocdFilePos = length - tailSize + eocd
                val delta = eocdFilePos - cenSize - cenOffset
                val cenStart = cenOffset + delta
                if (delta < 0 || cenStart < 0 || cenStart + cenSize > length) {
                    throw GamePatchException(ARCHIVE_INVALID)
                }

                channel.seek(cenStart)
                val header = ByteArray(CEN_HEADER_SIZE)
                var consumed = 0L
                repeat(entryCount) {
                    if (consumed + CEN_HEADER_SIZE > cenSize) throw GamePatchException(ARCHIVE_INVALID)
                    channel.readFully(header)
                    if (readIntLE(header, 0) != CEN_SIGNATURE) throw GamePatchException(ARCHIVE_INVALID)
                    val generalPurpose = readShortLE(header, 8)
                    val nameSize = readShortLE(header, 28)
                    val extraSize = readShortLE(header, 30)
                    val commentSize = readShortLE(header, 32)
                    val variableSize = nameSize + extraSize + commentSize
                    consumed += CEN_HEADER_SIZE + variableSize
                    if (consumed > cenSize) throw GamePatchException(ARCHIVE_INVALID)
                    val nameBytes = ByteArray(nameSize)
                    channel.readFully(nameBytes)
                    val name = if (generalPurpose and UTF8_FLAG != 0) {
                        String(nameBytes, Charsets.UTF_8)
                    } else {
                        String(nameBytes, Charsets.ISO_8859_1)
                    }
                    flags.getOrPut(name) { ArrayDeque() }.addLast(generalPurpose and UTF8_FLAG != 0)
                    skipFully(channel, extraSize + commentSize)
                }
                if (consumed != cenSize || entries.any { flags[it.name].isNullOrEmpty() }) {
                    throw GamePatchException(ARCHIVE_INVALID)
                }
            }
        } catch (failure: GamePatchException) {
            throw failure
        } catch (failure: IOException) {
            throw GamePatchException(ARCHIVE_INVALID, cause = failure)
        }
        return flags
    }

    private fun skipFully(file: RandomAccessFile, count: Int) {
        var remaining = count.toLong()
        while (remaining > 0) {
            val skipped = file.skipBytes(minOf(remaining, Int.MAX_VALUE.toLong()).toInt())
            if (skipped <= 0) throw GamePatchException(ARCHIVE_INVALID)
            remaining -= skipped
        }
    }

    private fun readIntLE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readShortLE(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    /**
     * 把解不出编码的原始条目名转成可读的定位信息：可打印 ASCII 原样保留，
     * 其余字符转 `\uXXXX`。用户据此能在包里找到那一条。
     */
    private fun describeName(raw: String): String {
        val builder = StringBuilder(minOf(raw.length * 6, 160))
        for (ch in raw) {
            if (ch.code in 0x20..0x7E) {
                builder.append(ch)
            } else {
                builder.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
            }
            if (builder.length >= 160) break
        }
        return builder.toString()
    }
    /** 名字里是否含控制字符（含 DEL）。这类名字既不能落盘，也不该被当成「无关文件」跳过。 */
    private fun hasControlCharacter(name: String): Boolean =
        name.any { it.code < 0x20 || it.code == 0x7F }

    private fun readDirectory(dir: File, profile: GamePatchProfile, displayName: String?): GamePatchSource {
        val root = dir.toPath()
        val candidates = ArrayList<Candidate>()
        var declared = 0L
        // `walkTopDown()` 在某个子目录列不出来时会静默跳过（共享存储上 EACCES/EIO 都可能），
        // 结果是「装了一半的补丁」却没有任何提示。用显式栈遍历，列不出来直接拒绝这一包。
        val pending = ArrayDeque<File>().apply { add(dir) }
        while (pending.isNotEmpty()) {
            val directory = pending.removeLast()
            val children = directory.listFiles() ?: throw GamePatchException(
                IO,
                relativeTo(root, directory) ?: directory.name,
            )
            children.forEach { item ->
            if (candidates.size > MAX_ENTRIES) throw GamePatchException(ARCHIVE_INVALID, candidates.size.toString())
            val name = root.relativize(item.toPath()).joinToString("/")
            // 文件夹里的符号链接不跟随：补丁包必须是一棵真实的文件树
            if (Files.isSymbolicLink(item.toPath())) throw GamePatchException(UNSAFE_PATH, name)
            if (item.isDirectory) {
                pending.add(item)
                return@forEach
            }
            if (item.isFile) {
                declared += item.length()
                if (declared > MAX_TOTAL_BYTES) throw GamePatchException(PATCH_TOO_LARGE, declared.toString())
            }
            // 文件名里带替换符说明它在磁盘上的原始字节不是合法 UTF-8，按这个名字也打不开那个文件
            val readable = GamePatchPaths.REPLACEMENT !in name
            candidates += Candidate(
                name = if (readable) name else null,
                rawName = name,
                // 目录来源里出现超深或超长路径同样整包拒绝，语义与 ZIP 一致。
                escape = readable &&
                    (GamePatchPaths.exceedsDepth(name) || GamePatchPaths.hasOverlongSegment(name)),
                parts = if (!readable ||
                    GamePatchPaths.exceedsDepth(name) ||
                    GamePatchPaths.hasOverlongSegment(name)
                ) {
                    null
                } else {
                    GamePatchPaths.segments(name)
                },
                size = item.length(),
                anchor = GamePatchPaths.extension(name) in profile.anchorExtensions,
                crc32 = -1L,
                open = { item.inputStream() },
            )
            }
        }
        return assemble(displayName ?: dir.name, candidates, profile, release = {})
    }

    private fun relativeTo(root: java.nio.file.Path, directory: File): String? = runCatching {
        root.relativize(directory.toPath()).toString().takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun assemble(
        name: String,
        candidates: List<Candidate>,
        profile: GamePatchProfile,
        release: () -> Unit,
    ): GamePatchSource {
        val kept = ArrayList<Pair<List<String>, Candidate>>()
        var skipped = 0
        for (candidate in candidates) {
            candidate.name?.let { if (candidate.escape) throw GamePatchException(UNSAFE_PATH, it) }
            // 含控制字符的名字先独立拒绝，**早于**锚点判断：它既不是「无关文件」，
            // 也不该因为不是锚点就被静默跳过——`.tbl` 这类资源被跳过会装出缺文件的补丁。
            // 放在这里还能让 ZIP 与真实目录两条来源走同一规则（真实目录会绕过暂存的名字检查）。
            candidate.name?.let { name ->
                if (hasControlCharacter(name)) throw GamePatchException(PATCH_NAME_ILLEGAL, name)
            }
            val parts = candidate.parts
            if (parts == null) {
                // 名字解不出或路径不合法时一律中止整包，不再区分是否锚点：
                // `.tbl`/`.dat` 这类非锚点资源被跳过，同样会装出「缺文件但报安装成功」的补丁。
                // 编码歧义（两种旧编码解出不同名字）由 decodeName 返回 null 表达，报编码错误；
                // 名字存在但路径不合法（含控制字符、超长等）报路径错误。
                throw if (candidate.name == null) {
                    GamePatchException(ARCHIVE_NAME_ENCODING, describeName(candidate.rawName))
                } else {
                    GamePatchException(UNSAFE_PATH, candidate.name)
                }
            } else if (!GamePatchPaths.isSkipped(parts, profile)) {
                kept += parts to candidate
            } else {
                skipped++
            }
        }
        val wrapper = GamePatchPaths.wrapperDirectory(kept.map { it.first }, profile)
        val entries = kept
            .filter { (parts, _) -> parts.size > wrapper.size && parts.subList(0, wrapper.size) == wrapper }
            .map { (parts, candidate) ->
                GamePatchFileEntry(
                    parts.subList(wrapper.size, parts.size).joinToString("/"),
                    candidate.size,
                    candidate.crc32,
                    candidate.open,
                )
            }
        if (entries.isEmpty()) throw GamePatchException(ARCHIVE_EMPTY)
        return GamePatchSource(name, entries, skipped + (kept.size - entries.size), release)
    }

    /** 条目数上限：远超正常补丁包的规模。 */
    private const val MAX_ENTRIES = 20_000

    /** ZIP32 中央目录扫描上限：拒绝攻击包触发大块分配，扫描按 header 流式进行。 */
    private const val MAX_CEN_BYTES = 16L * 1024 * 1024
    private const val EOCD_SCAN_BYTES = 65_535 + 22
    private const val EOCD_SIZE = 22
    private const val CEN_HEADER_SIZE = 46
    private const val EOCD_SIGNATURE = 0x06054B50
    private const val CEN_SIGNATURE = 0x02014B50
    private const val ZIP16_SENTINEL = 0xFFFF
    private const val ZIP32_SENTINEL = 0xFFFFFFFFL
    private const val UTF8_FLAG = 0x0800

    /** 单个条目的解压后上限：单个游戏资源极少超过 2 GiB。 */
    private const val MAX_ENTRY_BYTES = 2L * 1024 * 1024 * 1024

    /** 整包解压后上限：超过手机可用空间，按空间不足报出而不是写到一半失败。 */
    private const val MAX_TOTAL_BYTES = 64L * 1024 * 1024 * 1024
}
