package com.tyranor.next.core.engine.external

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/**
 * YU-RIS 单游戏翻译文件的导入 / 导出。
 *
 * 每部作品的文本表各不相同，翻译只对单个游戏生效：导入的文件按游戏 id 的 SHA-256
 * 分目录放在 `filesDir/yuris/translate/<hash>/`（游戏 id 是 uri 一类长串，不能直接当目录名），
 * 启动时由 [YurisHostFiles.prepareTranslate] 复制成宿主固定读取的
 * `<GAME_DIR>/tyranor/translate.json`。
 * 导出走宿主 `ACTION_EXPORT_TRANSLATION`，由内核 `nativeExportText` 生成空白模板。
 * 术语：用户导入的叫「翻译文件」（任意文件名），导出产物叫「翻译模板」。
 */
object YurisTranslationFiles {
    /** 导入上限：整份读进内存做 JSON 校验，超过就不收。 */
    private const val MAX_BYTES = 16L * 1024 * 1024

    /** 翻译文件格式标识，与宿主导出的模板一致；改格式必须两端同步。 */
    private const val SCHEMA = "yuris-translate-1"

    /** 导入文件扩展名（小写比较）；新导入文件沿用该扩展名。 */
    private const val DOT_JSON = ".json"

    /** 导出默认文件名的标题长度上限（码点数）。 */
    private const val MAX_NAME_CODE_POINTS = 80

    /** 导入文件基础名的长度上限（码点数）。 */
    private const val MAX_IMPORT_BASE_CODE_POINTS = 64

    /** 时间戳后缀「.<13位毫秒>.json」的字节数（纯 ASCII；+1 后仍为 13 位量级）。 */
    private const val STAMP_SUFFIX_BYTES = 19

    /** 原子抢占暂存文件名的重试次数：候选名冲突（时钟回拨 / 同毫秒）时顺延。 */
    private const val STAMP_CLAIM_ATTEMPTS = 16

    /** ext4 / f2fs 单个文件名的字节上限（NAME_MAX）。 */
    private const val MAX_FILENAME_BYTES = 255

    /** 导出默认名固定后缀（纯 ASCII，字节数等于字符数）。 */
    private const val EXPORT_NAME_SUFFIX = "-translate.json"

    /** 按码点截断到 [max] 个字符，不劈开代理对（扩展汉字 / emoji）。 */
    private fun takeCodePoints(s: String, max: Int): String {
        val count = s.codePointCount(0, s.length)
        if (count <= max) return s
        return s.substring(0, s.offsetByCodePoints(0, max))
    }

    /** 按 UTF-8 字节数把 [s] 截到 [maxBytes] 内，逐码点回退，不劈开代理对。 */
    private fun takeUtf8BytesWithin(s: String, maxBytes: Int): String {
        var end = s.length
        var bytes = s.toByteArray(Charsets.UTF_8).size
        while (bytes > maxBytes && end > 0) {
            val codePoint = s.codePointBefore(end)
            bytes -= when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint < 0x10000 -> 3
                else -> 4
            }
            end -= Character.charCount(codePoint)
        }
        return s.substring(0, end)
    }

    /**
     * 导入结果按失败原因分型：UI 按类型映射文案（超限 / 格式无效 / 读取失败是三种
     * 用户需要区别对待的情况），成功携带私有目录内的文件绝对路径。
     */
    sealed interface TranslationImport {
        data class Success(val path: String) : TranslationImport

        /** 不是 `.json`、JSON 解析失败或 [SCHEMA] 不符。 */
        data object InvalidFormat : TranslationImport

        /** 超过 [MAX_BYTES]。 */
        data object TooLarge : TranslationImport

        /** 读取 / 写入等 IO 失败。 */
        data object Failed : TranslationImport
    }

    /**
     * 把用户选择的翻译文件（任意文件名，须为 `.json`）导入到
     * `filesDir/yuris/translate/<game-hash>/`。详见 [importTo]。
     */
    suspend fun importToPrivate(context: Context, gameId: String, uri: Uri): TranslationImport =
        importTo(
            dir = File(context.filesDir, "yuris/translate/${gameHash(gameId)}"),
            displayName = { displayName(context, uri) },
            openInput = { context.contentResolver.openInputStream(uri) },
        )

    /**
     * 把翻译文件导入到 [dir]。同名旧导入**不会被覆盖**：新文件经原子创建
     * （`createNewFile`，见 [claimUniqueStagingFile]）落到带时间戳的独立路径，
     * 正在被现有配置引用的旧翻译在校验失败 / 取消 / 放弃保存时都原样保留。
     *
     * 所有失败路径——超限、格式不符、IO 异常、取消（含成功结果在 `withContext`
     * 返回调度阶段被取消丢弃）——都只删除本次导入创建的文件；取消原样抛出。
     *
     * [displayName] / [openInput] 是测试缝：JVM 回归注入假来源，不依赖 Android Context。
     */
    internal suspend fun importTo(
        dir: File,
        displayName: () -> String?,
        openInput: () -> InputStream?,
    ): TranslationImport {
        // created 提到 withContext 外：成功结果被取消丢弃时（coroutines 1.10.2 的
        // withContext 会在返回调度阶段抛取消并丢掉结果），外层 catch 负责清掉本次文件。
        var created: File? = null
        try {
            return withContext(Dispatchers.IO) {
                val name = (displayName() ?: "translate.json")
                    .substringAfterLast('/').substringAfterLast('\\')
                if (!name.endsWith(".json", ignoreCase = true)) {
                    return@withContext TranslationImport.InvalidFormat
                }
                if (!dir.exists() && !dir.mkdirs()) return@withContext TranslationImport.Failed
                // 空基础名的兜底在 claimUniqueStagingFile 内（naming 归它所有）。
                val base = name.substring(0, name.length - DOT_JSON.length)
                val staging = claimUniqueStagingFile(dir, base, System.currentTimeMillis())
                    ?: return@withContext TranslationImport.Failed
                created = staging
                var accepted = false
                try {
                    // 边写边限长：先整份复制再查大小会让超大文件把应用私有目录写满；
                    // 循环内检查取消，长复制不至于无视取消请求跑完。
                    val written = openInput()?.use { input ->
                        staging.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                total += read
                                if (total > MAX_BYTES) return@withContext TranslationImport.TooLarge
                                output.write(buffer, 0, read)
                            }
                            total
                        }
                    } ?: return@withContext TranslationImport.Failed
                    if (written <= 0L) return@withContext TranslationImport.InvalidFormat
                    val root = try {
                        JSONObject(staging.readText())
                    } catch (_: JSONException) {
                        // 解析失败属于格式问题，按 InvalidFormat 分类，不落 IO 失败。
                        return@withContext TranslationImport.InvalidFormat
                    }
                    if (root.optString("schema") != SCHEMA) {
                        return@withContext TranslationImport.InvalidFormat
                    }
                    accepted = true
                    TranslationImport.Success(staging.absolutePath)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    TranslationImport.Failed
                } finally {
                    if (!accepted) staging.delete()
                }
            }
        } catch (cancelled: CancellationException) {
            created?.delete()
            throw cancelled
        }
    }

    /**
     * 在 [dir] 内原子抢占一个唯一的暂存文件名 `<基础名>.<毫秒>.json`。
     *
     * `createNewFile` 是原子创建：目标已存在即失败并换下一个候选（时间戳 +1，
     * 恒为 13 位十进制数字），因此时钟回拨或同毫秒并发都不会覆盖任何既有文件。
     * 基础名先按码点限长，再按 ext4 的 255 字节预算截断——为时间戳后缀（19 个
     * ASCII 字节）预留，剩余预算按 UTF-8 字节数逐码点回退，不劈开代理对。
     * 目录不可写等 IO 失败返回 null。
     */
    internal fun claimUniqueStagingFile(dir: File, baseName: String, firstStamp: Long): File? {
        var stamp = firstStamp
        repeat(STAMP_CLAIM_ATTEMPTS) {
            val candidate = File(
                dir,
                "${takeUtf8BytesWithin(takeCodePoints(baseName.ifBlank { "translate" }, MAX_IMPORT_BASE_CODE_POINTS), MAX_FILENAME_BYTES - STAMP_SUFFIX_BYTES)}.$stamp$DOT_JSON",
            )
            try {
                if (candidate.createNewFile()) return candidate
            } catch (_: java.io.IOException) {
                return null
            }
            stamp = maxOf(stamp + 1, System.currentTimeMillis())
        }
        return null
    }

    /**
     * 显式组件启动宿主导出（与 `ACTION_RUN` 共用 [YurisHostContract.LAUNCH_ACTIVITY]）。
     * gameDir 必须是宿主可读的真实路径；结果以 `EXTRA_EXPORT_PATH` /
     * `EXTRA_EXPORT_ERROR`（错误码）回传。
     */
    fun exportIntent(gameDir: String): Intent =
        Intent(YurisHostContract.ACTION_EXPORT_TRANSLATION).apply {
            component = ComponentName(YurisHostContract.PACKAGE, YurisHostContract.LAUNCH_ACTIVITY)
            putExtra(YurisHostContract.EXTRA_GAME_DIR, gameDir)
        }

    /**
     * 已安装宿主且 versionCode 达到导出协议要求。
     *
     * 导出与 `SETTINGS` 新键同在 v4 引入，所以复用 [YurisHostContract.VERSION_CODE]；
     * 若日后只为启动协议抬高该值，导出要改用独立常量，免得连带逼用户升级。
     */
    @Suppress("DEPRECATION")
    fun hostSupportsExport(context: Context): Boolean = try {
        val info = context.packageManager.getPackageInfo(YurisHostContract.PACKAGE, 0)
        val installedVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }
        installedVersionCode >= YurisHostContract.VERSION_CODE
    } catch (_: Exception) {
        false
    }

    /**
     * 校验宿主回传的导出路径确在协议定义的导出目录 `<GAME_DIR>/tyranor/export/` 内
     * 且为普通文件。宿主回传路径不可信（纵深防御：包名可能被侧载冒牌 APK 抢占），
     * 复制前必须规范化解符号链接并确认落在导出目录内，否则拒绝复制。
     */
    fun isProtocolExportPath(exportedPath: String, gameDir: String): Boolean = try {
        val exported = File(exportedPath).canonicalFile
        val exportRoot = File(File(gameDir, "tyranor"), "export").canonicalFile
        exported.isFile && exported.path.startsWith(exportRoot.path + File.separator)
    } catch (_: Exception) {
        false
    }

    /** 把宿主导出的文件复制到用户在 SAF 中选择的目标；源缺失或写失败都返回 false，异常只记日志。 */
    fun copyToUri(context: Context, sourcePath: String, target: Uri): Boolean = try {
        val source = File(sourcePath)
        if (!source.isFile) {
            false
        } else {
            context.contentResolver.openOutputStream(target)?.use { output ->
                source.inputStream().use { input -> input.copyTo(output) }
            } != null
        }
    } catch (error: Exception) {
        android.util.Log.w("yu-translate", "copy to $target failed", error)
        false
    }

    fun exportDefaultName(title: String): String {
        val base = title.trim()
            .ifBlank { "yuris" }
            .replace(Regex("""[\\/:*?"<>|]+"""), "_")
        // 先按码点限长（直接 take(80) 会把边界上的代理对劈成孤立代理），
        // 再按 ext4 的 255 字节预算截断（80 个 emoji 已 320 字节）。
        val bounded = takeUtf8BytesWithin(
            takeCodePoints(base, MAX_NAME_CODE_POINTS),
            MAX_FILENAME_BYTES - EXPORT_NAME_SUFFIX.length,
        )
        return bounded + EXPORT_NAME_SUFFIX
    }

    private fun displayName(context: Context, uri: Uri): String = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    } catch (_: Exception) {
        null
    } ?: uri.lastPathSegment ?: "translate.json"

    private fun gameHash(gameId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(gameId.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
