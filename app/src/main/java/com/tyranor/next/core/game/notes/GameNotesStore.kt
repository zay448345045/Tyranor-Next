package com.tyranor.next.core.game.notes

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 一本书的「书笺」：玩家自己写的心得 [text]（[updatedAt] 为最后编辑时间，0 = 从没写过），
 * 以及在攻略里标记为「已达成」的结局（攻略 id → 结局 key）。
 */
data class GameNotes(
    val text: String = "",
    val updatedAt: Long = 0L,
    val reachedEndings: Map<String, Set<String>> = emptyMap(),
) {
    fun reached(walkthroughId: String): Set<String> = reachedEndings[walkthroughId].orEmpty()
}

/**
 * 书笺只存在本机：`filesDir/game_notes/<游戏 URI 摘要>.json`，按游戏 URI 区分。
 * 同一目录重新加回游戏库时还能找回已有的书笺。写入在 IO 线程串行落盘
 * （先写临时文件再替换），界面上的修改立即反映在 [observe] 的流里，不等落盘。
 */
object GameNotesStore {
    private const val TAG = "GameNotes"
    private const val DIR = "game_notes"
    /** 书笺正文长度上限（字符）。 */
    const val MAX_TEXT_CHARS = 20_000

    private val states = ConcurrentHashMap<String, GameNotesState>()
    private val writeLock = Mutex()
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun stateOf(uri: String) = states.getOrPut(uri, ::GameNotesState)

    /** 这本书的书笺：第一次订阅时在 IO 线程读盘，之后跟随修改即时更新。 */
    fun observe(context: Context, gameUri: String): Flow<GameNotes> = flow {
        val state = stateOf(gameUri)
        if (state.notes.value == null || state.failure.value != null) {
            withContext(Dispatchers.IO) {
                writeLock.withLock { flush(context.applicationContext, gameUri, state) }
            }
        }
        emitAll(state.notes.filterNotNull())
    }

    fun observeFailure(gameUri: String): StateFlow<GameNotesFailure?> = stateOf(gameUri).failure

    fun retry(context: Context, gameUri: String) {
        val app = context.applicationContext
        val state = stateOf(gameUri)
        writer.launch {
            writeLock.withLock { flush(app, gameUri, state) }
        }
    }

    /** 改写心得正文（超长部分截掉）；与上次相同时什么都不做。 */
    fun submitText(context: Context, gameUri: String, text: String) {
        val clipped = if (text.length > MAX_TEXT_CHARS) text.take(MAX_TEXT_CHARS) else text
        update(context, gameUri) { current ->
            if (current.text == clipped) null else current.copy(text = clipped, updatedAt = System.currentTimeMillis())
        }
    }

    /** 切换攻略里某个结局的「已达成」标记。 */
    fun toggleEnding(context: Context, gameUri: String, walkthroughId: String, endingKey: String) {
        update(context, gameUri) { current ->
            current.copy(reachedEndings = toggledEndings(current.reachedEndings, walkthroughId, endingKey))
        }
    }

    /**
     * 已读进内存时当场改状态（界面立即看到），再排队把**最新**状态落盘；还没读过时先在写入队列里读盘再改。
     * 只在主线程调用（界面事件），写盘在内部 IO 队列里串行。
     */
    private fun update(context: Context, gameUri: String, transform: (GameNotes) -> GameNotes?) {
        val state = stateOf(gameUri)
        if (state.update(transform) || state.failure.value != null) retry(context, gameUri)
    }

    private fun flush(context: Context, gameUri: String, state: GameNotesState) {
        if (state.notes.value == null) {
            val loaded = try {
                read(context, gameUri)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "read failed", e)
                state.failure.value = GameNotesFailure.Read
                return
            }
            state.initialize(loaded)
        }
        val current = checkNotNull(state.notes.value)
        if (current != state.persisted) {
            try {
                write(context, gameUri, current)
                state.persisted = current
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "write failed", e)
                state.failure.value = GameNotesFailure.Write
                return
            }
        }
        state.failure.value = null
    }

    private fun file(context: Context, gameUri: String): File =
        File(File(context.filesDir, DIR), "${digest(gameUri)}.json")

    private fun read(context: Context, gameUri: String): GameNotes {
        val bytes = try {
            Files.readAllBytes(file(context, gameUri).toPath())
        } catch (_: NoSuchFileException) {
            return GameNotes()
        }
        return GameNotesCodec.decode(JSONObject(String(bytes, StandardCharsets.UTF_8)), gameUri)
            ?: throw IOException("Book notes URI does not match")
    }

    private fun write(context: Context, gameUri: String, notes: GameNotes) {
        val file = file(context, gameUri)
        if (notes.text.isEmpty() && notes.reachedEndings.isEmpty()) {
            Files.deleteIfExists(file.toPath())
            return
        }
        val dir = checkNotNull(file.parentFile)
        Files.createDirectories(dir.toPath())
        val tmp = File(dir, "${file.name}.tmp")
        try {
            tmp.writeText(GameNotesCodec.encode(notes, gameUri).toString(), StandardCharsets.UTF_8)
            Files.move(tmp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }

    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        return bytes.take(16).joinToString("") { "%02x".format(it) }
    }
}

enum class GameNotesFailure { Read, Write }

/** 冷启动时先按提交顺序合并待处理的编辑，再发布第一份状态。 */
internal class GameNotesState {
    private val state = MutableStateFlow<GameNotes?>(null)
    val notes: StateFlow<GameNotes?> = state
    val failure = MutableStateFlow<GameNotesFailure?>(null)
    // 只在 GameNotesStore 的 IO 锁内读写。
    var persisted: GameNotes? = null
    private val pending = mutableListOf<(GameNotes) -> GameNotes?>()

    @Synchronized
    fun update(transform: (GameNotes) -> GameNotes?): Boolean {
        val current = state.value
        if (current == null) {
            pending.add(transform)
            return pending.size == 1
        }
        state.value = transform(current) ?: return false
        return true
    }

    @Synchronized
    fun initialize(loaded: GameNotes) {
        if (state.value != null) return
        persisted = loaded
        state.value = pending.fold(loaded) { current, transform -> transform(current) ?: current }
        pending.clear()
    }
}

/** 结局标记切换（纯函数）：已有则去掉，没有则加上；某篇攻略一个都不剩时整条移除。 */
internal fun toggledEndings(
    current: Map<String, Set<String>>,
    walkthroughId: String,
    endingKey: String,
): Map<String, Set<String>> {
    val set = current[walkthroughId].orEmpty()
    val next = if (endingKey in set) set - endingKey else set + endingKey
    return if (next.isEmpty()) current - walkthroughId else current + (walkthroughId to next)
}

/** 书笺文件的编解码（纯函数，JVM 可测）。解码时核对文件里的游戏 URI。 */
internal object GameNotesCodec {
    private const val VERSION = 1

    fun encode(notes: GameNotes, gameUri: String): JSONObject = JSONObject()
        .put("version", VERSION)
        .put("uri", gameUri)
        .put("text", notes.text)
        .put("updated_at", notes.updatedAt)
        .put(
            "reached_endings",
            JSONObject().apply {
                notes.reachedEndings.toSortedMap().forEach { (id, keys) -> put(id, JSONArray(keys.sorted())) }
            },
        )

    fun decode(o: JSONObject, gameUri: String): GameNotes? {
        if (o.optString("uri", "") != gameUri) return null
        val endings = LinkedHashMap<String, Set<String>>()
        o.optJSONObject("reached_endings")?.let { map ->
            for (id in map.keys()) {
                val array = map.optJSONArray(id) ?: continue
                val keys = (0 until array.length()).mapNotNull { array.optString(it, "").takeIf(String::isNotBlank) }.toSet()
                if (keys.isNotEmpty()) endings[id] = keys
            }
        }
        return GameNotes(
            text = o.optString("text", ""),
            updatedAt = o.optLong("updated_at", 0L),
            reachedEndings = endings,
        )
    }
}
