package com.tyranor.next.core.game.notes

import android.content.Context
import android.util.Log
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * 一本书的「手记」：玩家自己写的心得 [text]（[updatedAt] 为最后编辑时间，0 = 从没写过），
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
 * 手记只存在本机：`filesDir/game_notes/<游戏 URI 摘要>.json`，按游戏 URI 区分。删除游戏时**不**清理——
 * 手记是玩家自己写的东西，同一目录重新加回游戏库时还能找回来。写入经内部单线程队列串行落盘
 * （先写临时文件再替换），界面上的修改立即反映在 [observe] 的流里，不等落盘。
 */
object GameNotesStore {
    private const val TAG = "GameNotes"
    private const val DIR = "game_notes"
    /** 手记长度上限（字符）：足够写长篇心得，又不会把一本书的文件撑到不合理的大小。 */
    const val MAX_TEXT_CHARS = 20_000

    private val states = ConcurrentHashMap<String, MutableStateFlow<GameNotes?>>()
    private val writeLock = Mutex()
    private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun stateOf(uri: String) = states.getOrPut(uri) { MutableStateFlow(null) }

    /** 这本书的手记：第一次订阅时在 IO 线程读盘，之后跟随修改即时更新。 */
    fun observe(context: Context, gameUri: String): Flow<GameNotes> = flow {
        val state = stateOf(gameUri)
        if (state.value == null) {
            val loaded = withContext(Dispatchers.IO) { read(context.applicationContext, gameUri) }
            state.compareAndSet(null, loaded)
        }
        emitAll(state.filterNotNull())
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
        val app = context.applicationContext
        val state = stateOf(gameUri)
        val current = state.value
        if (current != null) {
            state.value = transform(current) ?: return
            writer.launch { writeLock.withLock { state.value?.let { write(app, gameUri, it) } } }
            return
        }
        writer.launch {
            writeLock.withLock {
                val base = state.value ?: read(app, gameUri).also { state.compareAndSet(null, it) }
                val next = transform(state.value ?: base) ?: return@withLock
                state.value = next
                write(app, gameUri, next)
            }
        }
    }

    private fun file(context: Context, gameUri: String): File =
        File(File(context.filesDir, DIR), "${digest(gameUri)}.json")

    private fun read(context: Context, gameUri: String): GameNotes = runCatching {
        val file = file(context, gameUri)
        if (!file.isFile) return GameNotes()
        GameNotesCodec.decode(JSONObject(file.readText(StandardCharsets.UTF_8)), gameUri) ?: GameNotes()
    }.getOrElse {
        Log.w(TAG, "read failed", it)
        GameNotes()
    }

    private fun write(context: Context, gameUri: String, notes: GameNotes) {
        runCatching {
            val file = file(context, gameUri)
            val dir = file.parentFile ?: return
            if (!dir.isDirectory && !dir.mkdirs()) return
            if (notes.text.isEmpty() && notes.reachedEndings.isEmpty()) {
                file.delete()
                return
            }
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(GameNotesCodec.encode(notes, gameUri).toString(), StandardCharsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.delete()
                if (!tmp.renameTo(file)) tmp.delete()
            }
        }.onFailure { Log.w(TAG, "write failed", it) }
    }

    private fun digest(value: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(StandardCharsets.UTF_8))
        return bytes.take(16).joinToString("") { "%02x".format(it) }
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

/** 手记文件的编解码（纯函数，JVM 可测）。文件里记着游戏 URI，摘要撞车时不会读到别人的手记。 */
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
