package com.tyranor.next.core.patch

import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.Locale

/** 安装记录里的一个文件：[path] 是相对游戏根、已按磁盘真实大小写解析过的路径；[size] 为 -1 表示未知。 */
data class GamePatchFile(val path: String, val original: Boolean, val size: Long)

/** 覆盖层在安装记录中的状态；[INSTALLING] / [REMOVING] 是中途状态，进程中断后由恢复流程收尾。 */
enum class GamePatchState { INSTALLING, INSTALLED, REMOVING }

/**
 * 游戏目录上当前生效的一份补丁（与 AliceHub 相同，一个游戏同一时刻只有一份覆盖）。
 * [installedAt] 为 0、[createdDirs] 为 null 表示记录由 AliceHub 写入。
 */
data class GamePatchRecord(
    val name: String,
    /** 记录里的 version 字段：AliceHub 把它当版本串显示，这里放补丁名（超长部分截断）。 */
    val version: String,
    val id: Int,
    val base: Int,
    val installedAt: Long,
    val state: GamePatchState,
    val files: List<GamePatchFile>,
    /** 安装时新建的目录（相对路径，深的在前），卸载后为空则删除。 */
    val createdDirs: List<String>?,
    val totalBytes: Long,
) {
    val replacedCount: Int get() = files.count { it.original }
    val addedCount: Int get() = files.count { !it.original }
}

/**
 * 安装记录（账本）的读写。文件名与标准字段和 AliceHub 完全一致，两边写下的记录可以互相还原；
 * 本应用自己的运行状态放在 AliceHub 会忽略的 `tyranor` 扩展键里。
 *
 * 标准部分：`{"version": 补丁名, "id": 0, "base": 0, "files": [{"path", "original"}]}`。
 *
 * 扩展键带一个 [OWN_SIGNATURE] 签名（标准部分的摘要）：AliceHub 卸载时会重写账本、保留未知键，
 * 若它把补丁换成另一份，陈旧的 `tyranor.state` 就会被当成当前状态而触发错误的回滚。
 * 签名对不上说明标准部分已不是我们写下的那一份，此时整块扩展键作废、按 AliceHub 记录处理。
 *
 * 这是**一致性标记，不是完整性校验**：没有密钥，任何能写账本的一方都能自己算出同一个值。
 * 它要解决的问题是「这份扩展键是不是配这份标准字段」，不是防篡改。
 */
internal object GamePatchLedgerCodec {
    /** AliceHub 用 96 字节的缓冲保存版本串，超出部分在它那边会被截断。 */
    private const val VERSION_MAX_BYTES = 95

    /** AliceHub 的账本上限（`mods.h` 的 `MODS_MAX_MANIFEST`）：写得比它大，它就读不了这份记录。 */
    private const val MAX_LEDGER_BYTES = 1024L * 1024

    /**
     * 给状态迁移留的余量。安装写 `INSTALLING`、卸载写 `REMOVING`，都比 `INSTALLED` 长，`installedAt`
     * 与 `sizes` 的数字位数也会变。贴着 1 MiB 的账本如果按满格写入，下一次改状态就会超限，
     * 于是「装完卸不掉」。安装时按这个余量收紧，卸载与它对称。
     */
    private const val STATE_HEADROOM_BYTES = 512L

    /** `tyranor` 扩展键里的签名键名，见类注释。 */
    private const val OWN_SIGNATURE = "signature"

    /** 没有记录返回 null；文件存在但不是合法记录抛 [GamePatchErrorCode.LEDGER_CORRUPT]。 */
    fun read(file: File): GamePatchRecord? {
        // 只有确认路径不存在才算「没有记录」。路径存在但不是普通文件（例如被目录或悬空符号链接占住）时
        // 必须报错：返回 null 会让调用方按「未安装」删掉仍需要的进度日志，原文件只剩 `.vanilla.bak`
        // 却再没有人知道要还原它。
        val rawPath = file.toPath()
        if (!Files.exists(rawPath, NOFOLLOW_LINKS)) return null
        if (Files.isSymbolicLink(rawPath) || !file.isFile) throw corrupt()
        if (file.length() > MAX_LEDGER_BYTES) throw GamePatchException(GamePatchErrorCode.LEDGER_CORRUPT)
        val text = try {
            file.readText()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            throw GamePatchException(GamePatchErrorCode.IO, cause = failure)
        }
        val root = try {
            JSONObject(text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: JSONException) {
            throw GamePatchException(GamePatchErrorCode.LEDGER_CORRUPT, cause = failure)
        }
        val filesJson = root.optJSONArray("files") ?: throw corrupt()
        val version = root.opt("version") as? String ?: throw corrupt()
        // 标准字段必须合法，否则 AliceHub 也还原不了；tyranor 键是本应用私有的，读不懂就当 AliceHub 写的记录
        val own = (root.opt("tyranor") as? JSONObject)?.takeIf { it.opt(OWN_SIGNATURE) == standardSignature(root) }
        val sizes = own?.optJSONArray("sizes")
        val files = ArrayList<GamePatchFile>(filesJson.length())
        // 同一个落点出现两次（外部工具改过账本、或两套记录被拼起来）时，还原会对同一路径执行两次，
        // 第二次拿一个已被 rename 走的备份去比对，结果取决于顺序。宁可判损坏，交给「移除安装记录」。
        val seen = HashSet<String>(filesJson.length())
        for (index in 0 until filesJson.length()) {
            val entry = filesJson.optJSONObject(index) ?: throw corrupt()
            val path = entry.opt("path") as? String ?: throw corrupt()
            val original = entry.opt("original") as? Boolean ?: throw corrupt()
            // 反斜杠在别的工具写下时可能出现；按路径段的语义统一成正斜杠，避免在 Linux 上当成文件名里的字符
            val normalized = path.replace('\\', '/')
            if (GamePatchPaths.segments(normalized) == null) throw corrupt()
            // 与落点解析同规则：`matchExisting` 用 `equals(ignoreCase = true)`，只做 lowercase 会
            // 放过 `I.afa` 与 `ı.afa` 这类「解析到同一个文件」的两个条目，卸载时会先还原再删掉原件。
            if (!seen.add(ignoreCaseKey(normalized))) throw corrupt()
            // 旧记录（含 AliceHub 写的）没有 size，保持 -1 表示未知
            val size = sizes?.opt(index) as? Number
            files += GamePatchFile(normalized, original, size?.toLong() ?: (entry.opt("size") as? Number)?.toLong() ?: -1L)
        }
        // 清单内部不能互相踩：某个原文件的 `.vanilla.bak` 若同时被列为另一个补丁落点，
        // 卸载会先删掉这份备份再报 BACKUP_MISSING，原件就永久丢了。账本与进度日志本身也不能当落点，
        // 否则还原过程会覆盖自己的恢复依据。外部写的账本同样要过这一关。
        val normalizedPaths = files.mapTo(HashSet(files.size)) { ignoreCaseKey(it.path) }
        val reserved = setOf(
            GamePatchPaths.LEDGER_FILE.lowercase(Locale.ROOT),
            GamePatchPaths.JOURNAL_FILE.lowercase(Locale.ROOT),
        )
        if (normalizedPaths.any { it in reserved }) throw corrupt()
        val backupSuffix = GamePatchPaths.BACKUP_SUFFIX.lowercase(Locale.ROOT)
        if (files.any { entry ->
                val key = entry.path.lowercase(Locale.ROOT)
                key.endsWith(backupSuffix) && key.removeSuffix(backupSuffix) in normalizedPaths
            }
        ) {
            throw corrupt()
        }
        // 没有 `tyranor` 扩展时是标准 AliceHub 账本：它只在安装完成后写，按已安装处理。
        // 扩展存在却被签名认可、`state` 却缺失或读不懂，说明这份记录被改坏了；此时不能退回 INSTALLED，
        // 否则中断的安装会被当成「装好了」，回滚被跳过、进度日志被删掉。
        val state = if (own == null) {
            GamePatchState.INSTALLED
        } else {
            val name = own.opt("state") as? String ?: throw corrupt()
            runCatching { GamePatchState.valueOf(name) }.getOrNull() ?: throw corrupt()
        }
        // 扩展里出现 `createdDirs` 时必须是合法数组：读成 null 会让卸载改用「按 AliceHub 记录清理」
        // 那一套（删空父目录），把本应用记录过的、原本就存在的目录也一并删掉。
        val createdDirs = own?.takeIf { it.has("createdDirs") }?.let { extension ->
            val dirs = extension.optJSONArray("createdDirs") ?: throw corrupt()
            (0 until dirs.length()).map { index ->
                // 只接受字符串：`optString()` 会把数字 1 变成目录名 "1"，而 "1" 能通过路径校验，
                // 卸载时就会把游戏根目录下原本存在的空目录 `1` 当成补丁新建目录删掉。
                dirs.opt(index) as? String ?: throw corrupt()
            }.also { list ->
                // 非法目录名说明记录已损坏：静默当成「AliceHub 记录」会改用另一套清理策略，反而更危险
                if (list.any { GamePatchPaths.segments(it) == null }) throw corrupt()
            }
        }
        return GamePatchRecord(
            name = (own?.opt("name") as? String)?.takeIf { it.isNotEmpty() } ?: version,
            version = version,
            id = (root.opt("id") as? Number)?.toInt() ?: 0,
            base = (root.opt("base") as? Number)?.toInt() ?: 0,
            installedAt = (own?.opt("installedAt") as? Number)?.toLong() ?: 0L,
            state = state,
            files = files,
            createdDirs = createdDirs,
            totalBytes = (own?.opt("totalBytes") as? Number)?.toLong() ?: 0L,
        )
    }

    /** 原子写入（同目录临时文件 + 改名）；[record] 为 null 即删除记录。 */
    fun write(file: File, record: GamePatchRecord?) {
        if (record == null) {
            try {
                Files.deleteIfExists(file.toPath())
            } catch (failure: IOException) {
                throw GamePatchException(GamePatchErrorCode.IO, cause = failure)
            }
            return
        }
        val json = encode(record)
        // 超过 AliceHub 的上限就不写：装完却让它读不了记录，比提前拒绝更糟
        if (json.toByteArray(Charsets.UTF_8).size > MAX_LEDGER_BYTES - STATE_HEADROOM_BYTES) {
            throw GamePatchException(GamePatchErrorCode.PATCH_TOO_MANY_FILES, record.files.size.toString())
        }
        val parent = file.absoluteFile.parentFile ?: throw GamePatchException(GamePatchErrorCode.GAME_DIR_UNAVAILABLE)
        val temp = try {
            Files.createDirectories(parent.toPath())
            Files.createTempFile(parent.toPath(), ".tyranor-ledger-", ".tmp")
        } catch (failure: IOException) {
            throw GamePatchException(GamePatchErrorCode.IO, cause = failure)
        }
        try {
            // 记录是还原的唯一依据：写完必须 force 再改名，否则「rename 已生效、数据还在页缓存」
            // 的崩溃窗口会留下 0 字节或半截账本，files[] 全丢、原文件再也还原不回去
            FileChannel.open(temp, WRITE, TRUNCATE_EXISTING).use { channel ->
                val bytes = ByteBuffer.wrap(json.toByteArray(Charsets.UTF_8))
                while (bytes.hasRemaining()) channel.write(bytes)
                channel.force(true)
            }
            try {
                Files.move(temp, file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                // 只有跨文件系统（EXDEV）才会走到这里；同目录改名在 FUSE 上也是 rename。
                // 保留退化分支只为不把异常抛给调用方，记录本身仍是完整内容
                Files.move(temp, file.toPath(), REPLACE_EXISTING)
            }
        } catch (failure: IOException) {
            throw GamePatchException(GamePatchErrorCode.IO, cause = failure)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    /**
     * 预演阶段先按「写进账本会占多少字节」判一次：连即将创建的目录一起算进去。
     * 只在写盘时才发现超限，届时代理已落盘、目录已开始创建，只能整轮回滚。
     */
    fun ensureWithinAliceHubLimit(record: GamePatchRecord) {
        if (encode(record).toByteArray(Charsets.UTF_8).size > MAX_LEDGER_BYTES - STATE_HEADROOM_BYTES) {
            throw GamePatchException(GamePatchErrorCode.PATCH_TOO_MANY_FILES, record.files.size.toString())
        }
    }

    /** 把记录编码成最终写盘的 JSON 文本（标准字段在前、`tyranor` 扩展键在后）。 */
    private fun encode(record: GamePatchRecord): String {
        // 标准部分严格保持 AliceHub 的形状：files[] 里只有 path 与 original
        val files = JSONArray()
        record.files.forEach { entry ->
            files.put(JSONObject().put("path", entry.path).put("original", entry.original))
        }
        // 标准字段在前、扩展键在后：AliceHub 引擎侧有一个只认标准字段的手写解析器，先读到 files 才算数
        val standard = "{\"version\":${JSONObject.quote(truncateUtf8(record.version, VERSION_MAX_BYTES))}" +
            ",\"id\":${record.id},\"base\":${record.base},\"files\":$files}"
        val own = JSONObject()
            .put("name", record.name)
            .put("installedAt", record.installedAt)
            .put("state", record.state.name)
            .put("totalBytes", record.totalBytes)
            // 签名让「AliceHub 换掉补丁后留下的陈旧扩展键」失效，见类注释
            .put(OWN_SIGNATURE, signatureOf(standard))
        record.createdDirs?.let { dirs -> own.put("createdDirs", JSONArray(dirs)) }
        // 每个文件的大小是本应用自己的信息，放在不会影响 AliceHub 读取的扩展键里，与 files 同序
        own.put("sizes", JSONArray(record.files.map { it.size }))
        return standard.dropLast(1) + ",\"tyranor\":$own}"
    }

    /** 与 `String.equals(ignoreCase = true)` 同一等价类的键（先大写再小写往返折叠）。 */
    private fun ignoreCaseKey(path: String): String {
        val builder = StringBuilder(path.length)
        for (ch in path) builder.append(ch.uppercaseChar().lowercaseChar())
        return builder.toString()
    }

    private fun corrupt(): Nothing = throw GamePatchException(GamePatchErrorCode.LEDGER_CORRUPT)

    /**
     * 标准部分的摘要，写进 `tyranor.signature`。取标准字段重新拼一遍再摘要，而不是摘要整份文本：
     * AliceHub 重写时会保留未知键、并按它自己的顺序输出，摘要原文会在它只改一个字段时也全部失效。
     */
    private fun standardSignature(root: JSONObject): String? {
        val files = root.optJSONArray("files") ?: return null
        val version = root.opt("version") as? String ?: return null
        val normalized = JSONArray()
        for (index in 0 until files.length()) {
            val entry = files.optJSONObject(index) ?: return null
            val path = entry.opt("path") as? String ?: return null
            val original = entry.opt("original") as? Boolean ?: return null
            normalized.put(JSONObject().put("path", path).put("original", original))
        }
        val standard = "{\"version\":${JSONObject.quote(version)}" +
            ",\"id\":${(root.opt("id") as? Number)?.toInt() ?: 0}" +
            ",\"base\":${(root.opt("base") as? Number)?.toInt() ?: 0}" +
            ",\"files\":$normalized}"
        return signatureOf(standard)
    }

    private fun signatureOf(standard: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(standard.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }

    /** 按码点截到不超过 [maxBytes] 个 UTF-8 字节。 */
    private fun truncateUtf8(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        var index = 0
        var bytes = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val width = when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            if (bytes + width > maxBytes) break
            bytes += width
            index += Character.charCount(codePoint)
        }
        return text.substring(0, index)
    }
}
