package com.tyranor.next.core.engine.external

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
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

    /** 导出默认文件名的标题长度上限（码点数）。 */
    private const val MAX_NAME_CODE_POINTS = 80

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
     * 把用户选择的翻译文件（任意文件名，须为 `.json`）复制到
     * `filesDir/yuris/translate/<game-hash>/`，保留原文件名以便设置页显示来源。
     *
     * 所有失败路径（超限、格式不符、IO 异常、取消）都会删除已写入的半截文件，
     * 不在私有目录留垃圾；取消原样抛出（不属于失败）。
     */
    suspend fun importToPrivate(context: Context, gameId: String, uri: Uri): TranslationImport =
        withContext(Dispatchers.IO) {
            // dest 提到 try 外：每条失败路径都经 finally 清理，成功时 accepted 已置位跳过。
            val name = displayName(context, uri).substringAfterLast('/').substringAfterLast('\\')
            val dir = File(context.filesDir, "yuris/translate/${gameHash(gameId)}")
            val dest = File(dir, name)
            var accepted = false
            try {
                if (!name.endsWith(".json", ignoreCase = true)) {
                    return@withContext TranslationImport.InvalidFormat
                }
                if (!dir.exists() && !dir.mkdirs()) return@withContext TranslationImport.Failed
                // 边写边限长：先整份复制再查大小会让超大文件把应用私有目录写满。
                val written = context.contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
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
                val root = JSONObject(dest.readText())
                if (root.optString("schema") != SCHEMA) {
                    return@withContext TranslationImport.InvalidFormat
                }
                accepted = true
                TranslationImport.Success(dest.absolutePath)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                TranslationImport.Failed
            } finally {
                if (!accepted) dest.delete()
            }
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
        // 按码点截断：直接 take(80) 会把落在边界上的代理对劈成孤立代理
        // （扩展汉字 / emoji 标题），系统拒绝创建这样的文件名。
        val codePointCount = base.codePointCount(0, base.length)
        val endIndex = base.offsetByCodePoints(0, minOf(codePointCount, MAX_NAME_CODE_POINTS))
        return base.substring(0, endIndex) + "-translate.json"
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
