package com.tyranor.next.core.game.guide

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.tyranor.next.core.game.model.GamePathUtils
import com.tyranor.next.core.game.model.ScanGame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 玩家导入的一份 txt 攻略：游戏目录里的哪个文件（相对路径）、原文件大小、识别出的编码、导入时间、读到第几页，
 * 以及解析好的 [document]。
 */
data class LocalGuide(
    val fileName: String,
    val sourceBytes: Long,
    val charset: String,
    val importedAt: Long,
    val page: Int,
    val document: LocalGuideDocument,
    internal val bodyExtension: String = "txt",
)

/** 游戏目录里的一个 txt：[size] 为负数表示未知，[locator] 是绝对路径或 SAF 文档 URI。 */
data class LocalGuideCandidate(
    val relativePath: String,
    val size: Long,
    internal val locator: String,
) {
    /** 太大（超过 [LocalGuideStore.MAX_BYTES]）或空文件不能导入。 */
    val tooLarge: Boolean get() = size > LocalGuideStore.MAX_BYTES
    val empty: Boolean get() = size == 0L
}

/** 导入失败的原因（界面按它给文案）。 */
enum class LocalGuideError { TOO_LARGE, EMPTY, NOT_TEXT, UNREADABLE }

sealed interface LocalGuideImport {
    data class Success(val guide: LocalGuide) : LocalGuideImport
    data class Failure(val error: LocalGuideError) : LocalGuideImport
}

/** [LocalGuideStore.observe] 的值：[guide] 为 null 表示这本书没有导入攻略。 */
data class LocalGuideSlot(val guide: LocalGuide?)

/**
 * 「攻略」栏里玩家自己导入的 txt：信息源没有攻略时，可以从游戏目录（及其下 [MAX_DEPTH] 层子文件夹）挑一个 txt。
 * 超过 [MAX_BYTES] 的不收（txt 攻略通常几十到两三百 KB，更大的多半不是攻略，读进来也翻不动）。
 *
 * 导入时把 UTF-8 正文写入备用文件，再原子替换 JSON 元数据以提交新副本。
 * 原文件之后改动或删除都不影响；副本按游戏 URI 区分，移除库条目后删除。
 */
object LocalGuideStore {
    private const val TAG = "LocalGuide"

    /** 单个 txt 的上限：512 KB。 */
    const val MAX_BYTES = 512L * 1024L

    /** 往下找几层子文件夹、最多看多少个目录项、最多列多少个 txt（防止在巨大的素材目录里打转）。 */
    private const val MAX_DEPTH = 2
    private const val MAX_VISITED = 600
    private const val MAX_CANDIDATES = 80

    private val states = ConcurrentHashMap<String, MutableStateFlow<LocalGuideSlot?>>()
    private val writeLock = Mutex()
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun stateOf(uri: String) = states.getOrPut(uri) { MutableStateFlow(null) }

    /** 这本书导入的攻略：第一次订阅时在 IO 线程读盘并解析，之后跟随导入 / 移除 / 翻页即时更新。 */
    fun observe(context: Context, gameUri: String): Flow<LocalGuideSlot> = flow {
        val state = stateOf(gameUri)
        if (state.value == null) {
            withContext(Dispatchers.IO) {
                writeLock.withLock {
                    if (state.value == null) {
                        state.compareAndSet(null, LocalGuideSlot(read(context.applicationContext, gameUri)))
                    }
                }
            }
        }
        emitAll(state.filterNotNull())
    }

    /** 列出游戏目录里的 txt（攻略字样的排前面）；目录读不到时为空。 */
    suspend fun findCandidates(context: Context, game: ScanGame): List<LocalGuideCandidate> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val found = directoryOf(app, game)?.let { listFiles(it) } ?: listSaf(app, game.uri)
        sortCandidates(found).take(MAX_CANDIDATES)
    }

    /** 读入、识别编码、解析并保存；成功后 [observe] 立即换成新的攻略（从第一页读起）。 */
    suspend fun import(context: Context, gameUri: String, candidate: LocalGuideCandidate): LocalGuideImport =
        withContext(Dispatchers.IO) {
            if (candidate.tooLarge) return@withContext LocalGuideImport.Failure(LocalGuideError.TOO_LARGE)
            val app = context.applicationContext
            val bytes = try {
                open(app, candidate.locator)?.use { readCapped(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "read failed", e)
                null
            } ?: return@withContext LocalGuideImport.Failure(LocalGuideError.UNREADABLE)
            if (bytes.size > MAX_BYTES) return@withContext LocalGuideImport.Failure(LocalGuideError.TOO_LARGE)
            if (bytes.isEmpty()) return@withContext LocalGuideImport.Failure(LocalGuideError.EMPTY)
            val decoded = LocalGuideText.decode(bytes) ?: return@withContext LocalGuideImport.Failure(LocalGuideError.NOT_TEXT)
            val guide = LocalGuide(
                fileName = candidate.relativePath,
                sourceBytes = bytes.size.toLong(),
                charset = decoded.charset,
                importedAt = System.currentTimeMillis(),
                page = 0,
                document = LocalGuideText.layout(decoded.text),
            )
            val saved = writeLock.withLock {
                write(app, gameUri, guide, decoded.text)?.also { committed ->
                    stateOf(gameUri).value = LocalGuideSlot(committed)
                }
            }
            if (saved == null) return@withContext LocalGuideImport.Failure(LocalGuideError.UNREADABLE)
            LocalGuideImport.Success(saved)
        }

    /** 移除导入的攻略（只删本机副本，游戏目录里的原文件不动）。 */
    suspend fun remove(context: Context, gameUri: String): Boolean = withContext(Dispatchers.IO) {
        var removed = false
        attemptBookCleanup({ Log.w(TAG, "Could not remove imported guide", it) }) {
            removeAndWait(context, gameUri, ::reportBodyCleanupFailure)
            removed = true
        }
        removed
    }

    internal suspend fun removeAndWait(
        context: Context,
        gameUri: String,
        report: (Exception) -> Unit,
        commit: (() -> Unit) -> Unit = { it() },
    ) {
        writeLock.withLock {
            commit {
                val filesDir = context.applicationContext.filesDir
                // 元数据决定哪份正文会在重启后打开，删除它才算提交移除。
                Files.deleteIfExists(localGuideFile(filesDir, gameUri, "json").toPath())
                stateOf(gameUri).value = LocalGuideSlot(null)
                removeUncommittedBodies(filesDir, gameUri, report)
            }
        }
    }

    private fun reportBodyCleanupFailure(failure: Exception) {
        Log.w(TAG, "Could not clean up uncommitted guide body", failure)
    }

    /** 记下读到第几页：界面立即翻过去，落盘排在写入队列里（只改小小的 .json）。 */
    fun rememberPage(context: Context, gameUri: String, page: Int) {
        val state = stateOf(gameUri)
        val current = state.value?.guide ?: return
        val clamped = page.coerceIn(0, (current.document.pages.size - 1).coerceAtLeast(0))
        if (clamped == current.page) return
        val next = current.copy(page = clamped)
        if (!state.compareAndSet(LocalGuideSlot(current), LocalGuideSlot(next))) return
        val app = context.applicationContext
        writer.launch {
            writeLock.withLock {
                // 落盘前确认还是同一份攻略（期间被移除 / 换掉就不写）
                val latest = state.value?.guide ?: return@withLock
                if (latest.importedAt != next.importedAt) return@withLock
                attemptBookCleanup({ Log.w(TAG, "Page write failed", it) }) { writeMeta(app, gameUri, latest) }
            }
        }
    }

    // ---- 游戏目录 ----

    private fun directoryOf(context: Context, game: ScanGame): File? {
        val path = GamePathUtils.resolveLocalPath(context, game.uri.trim()) ?: return null
        val file = File(path)
        val dir = if (file.isFile) file.parentFile else file
        return dir?.takeIf { runCatching { it.isDirectory && it.listFiles() != null }.getOrDefault(false) }
    }

    private fun listFiles(root: File): List<LocalGuideCandidate> {
        val out = ArrayList<LocalGuideCandidate>()
        var visited = 0
        fun walk(dir: File, prefix: String, depth: Int) {
            val children = runCatching { dir.listFiles() }.getOrNull() ?: return
            for (child in children.sortedBy { it.name.lowercase(Locale.ROOT) }) {
                if (++visited > MAX_VISITED) return
                val name = child.name
                if (name.startsWith('.')) continue
                if (child.isDirectory) {
                    if (depth < MAX_DEPTH) walk(child, "$prefix$name/", depth + 1)
                } else if (isTxt(name)) {
                    out += LocalGuideCandidate("$prefix$name", child.length(), child.absolutePath)
                }
            }
        }
        walk(root, "", 0)
        return out
    }

    /** 拿不到真实路径（SD 卡、未授予所有文件访问）时经 SAF 逐层查子项。 */
    private fun listSaf(context: Context, uriText: String): List<LocalGuideCandidate> {
        val uri = runCatching { Uri.parse(uriText.trim()) }.getOrNull() ?: return emptyList()
        if (!uri.scheme.equals("content", ignoreCase = true) || !DocumentsContract.isTreeUri(uri)) return emptyList()
        val rootId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
            ?: return emptyList()
        val out = ArrayList<LocalGuideCandidate>()
        var visited = 0
        fun walk(documentId: String, prefix: String, depth: Int) {
            val available = MAX_VISITED - visited
            if (available <= 0) return
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(uri, documentId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            val rows = ArrayList<Array<Any?>>()
            try {
                context.contentResolver.query(children, projection, null, null, null)?.use { cursor ->
                    while (rows.size < available && cursor.moveToNext()) {
                        rows += arrayOf(cursor.getString(0), cursor.getString(1), cursor.getString(2), if (cursor.isNull(3)) -1L else cursor.getLong(3))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "SAF query failed", failure)
            }
            for (row in rows.sortedBy { (it[1] as? String).orEmpty().lowercase(Locale.ROOT) }) {
                if (++visited > MAX_VISITED) return
                val id = row[0] as? String ?: continue
                val name = row[1] as? String ?: continue
                if (name.startsWith('.')) continue
                if (row[2] == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < MAX_DEPTH) walk(id, "$prefix$name/", depth + 1)
                } else if (isTxt(name)) {
                    val size = (row[3] as Long).takeIf { it > 0L } ?: -1L
                    out += LocalGuideCandidate("$prefix$name", size, DocumentsContract.buildDocumentUriUsingTree(uri, id).toString())
                }
            }
        }
        walk(rootId, "", 0)
        return out
    }

    private fun open(context: Context, locator: String): InputStream? =
        if (locator.startsWith('/')) {
            File(locator).inputStream()
        } else {
            context.contentResolver.openInputStream(Uri.parse(locator))
        }

    /** 最多读 [MAX_BYTES] + 1 个字节：目录里报的大小不准（SAF 有时报 0）时，靠这里拦住超大的文件。 */
    private fun readCapped(input: InputStream): ByteArray {
        val limit = MAX_BYTES.toInt() + 1
        val buffer = ByteArray(limit)
        var total = 0
        while (total < limit) {
            val read = input.read(buffer, total, limit - total)
            if (read < 0) break
            total += read
        }
        return buffer.copyOf(total)
    }

    private fun isTxt(name: String): Boolean = name.lowercase(Locale.ROOT).endsWith(".txt")

    // ---- 本机副本 ----

    private fun metaFile(context: Context, gameUri: String) = localGuideFile(context.filesDir, gameUri, "json")

    private fun readMeta(context: Context, gameUri: String): LocalGuideCodec.Info? {
        val meta = metaFile(context, gameUri)
        if (!meta.exists()) return null
        return LocalGuideCodec.decode(JSONObject(meta.readText(StandardCharsets.UTF_8)), gameUri)
    }

    private fun read(context: Context, gameUri: String): LocalGuide? = runCatching {
        if (Files.notExists(metaFile(context, gameUri).toPath())) {
            removeUncommittedBodies(context.filesDir, gameUri, ::reportBodyCleanupFailure)
            return null
        }
        val info = readMeta(context, gameUri) ?: return null
        val text = localGuideFile(context.filesDir, gameUri, info.bodyExtension)
        val document = LocalGuideText.layout(text.readText(StandardCharsets.UTF_8))
        LocalGuide(
            fileName = info.fileName,
            sourceBytes = info.sourceBytes,
            charset = info.charset,
            importedAt = info.importedAt,
            page = info.page.coerceIn(0, (document.pages.size - 1).coerceAtLeast(0)),
            document = document,
            bodyExtension = info.bodyExtension,
        )
    }.getOrElse {
        if (it is CancellationException || it !is Exception) throw it
        Log.w(TAG, "read failed", it)
        null
    }

    private fun write(context: Context, gameUri: String, guide: LocalGuide, text: String): LocalGuide? = runCatching {
        val folder = File(context.filesDir, LOCAL_GUIDE_DIR)
        if (!folder.isDirectory && !folder.mkdirs()) return null
        val active = try {
            readMeta(context, gameUri)?.bodyExtension
        } catch (_: JSONException) {
            null
        }
        val committed = guide.copy(bodyExtension = if (active == "txt") "alt.txt" else "txt")
        replace(localGuideFile(context.filesDir, gameUri, committed.bodyExtension), text)
        writeMeta(context, gameUri, committed)
        committed
    }.getOrElse {
        if (it is CancellationException || it !is Exception) throw it
        Log.w(TAG, "write failed", it)
        null
    }

    private fun writeMeta(context: Context, gameUri: String, guide: LocalGuide) {
        val info = LocalGuideCodec.Info(guide.fileName, guide.sourceBytes, guide.charset, guide.importedAt, guide.page, guide.bodyExtension)
        replace(metaFile(context, gameUri), LocalGuideCodec.encode(info, gameUri).toString())
    }

    private fun replace(target: File, text: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            tmp.writeText(text, StandardCharsets.UTF_8)
            Files.move(tmp.toPath(), target.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

}

private const val LOCAL_GUIDE_DIR = "game_guides"

internal fun localGuideFile(filesDir: File, gameUri: String, extension: String): File {
    val bytes = MessageDigest.getInstance("SHA-256").digest(gameUri.toByteArray(StandardCharsets.UTF_8))
    val key = bytes.take(16).joinToString("") { "%02x".format(it) }
    return File(File(filesDir, LOCAL_GUIDE_DIR), "$key.$extension")
}

private fun removeUncommittedBodies(filesDir: File, gameUri: String, report: (Exception) -> Unit) {
    for (extension in listOf("txt", "alt.txt", "txt.tmp", "alt.txt.tmp", "json.tmp")) {
        try {
            Files.deleteIfExists(localGuideFile(filesDir, gameUri, extension).toPath())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            report(failure)
        }
    }
}

/** 名字里像攻略的排前面（攻略 / 選択肢 / walkthrough / guide…），其余按路径；浅层的在前。 */
internal fun sortCandidates(candidates: List<LocalGuideCandidate>): List<LocalGuideCandidate> =
    candidates.sortedWith(
        compareByDescending<LocalGuideCandidate> { LocalGuideText.guideLikeName(it.relativePath) }
            .thenBy { it.relativePath.count { ch -> ch == '/' } }
            .thenBy { it.relativePath.lowercase(Locale.ROOT) },
    )

/** 攻略元数据文件的编解码（纯函数，JVM 可测）。文件里记着游戏 URI，摘要撞车时不会读到别人的攻略。 */
internal object LocalGuideCodec {
    private const val VERSION = 1

    data class Info(
        val fileName: String,
        val sourceBytes: Long,
        val charset: String,
        val importedAt: Long,
        val page: Int,
        val bodyExtension: String = "txt",
    )

    fun encode(info: Info, gameUri: String): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("uri", gameUri)
        .put("file", info.fileName)
        .put("bytes", info.sourceBytes)
        .put("charset", info.charset)
        .put("imported_at", info.importedAt)
        .put("page", info.page)
        .put("body", info.bodyExtension)

    fun decode(o: JSONObject, gameUri: String): Info? {
        if (o.optString("uri", "") != gameUri) return null
        val file = o.optString("file", "").takeIf { it.isNotBlank() } ?: return null
        val body = o.optString("body", "txt")
        if (body != "txt" && body != "alt.txt") return null
        return Info(
            fileName = file,
            sourceBytes = o.optLong("bytes", 0L),
            charset = o.optString("charset", "UTF-8"),
            importedAt = o.optLong("imported_at", 0L),
            page = o.optInt("page", 0).coerceAtLeast(0),
            bodyExtension = body,
        )
    }
}
