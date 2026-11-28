package com.tyranor.next.core.cover

import android.content.Context
import android.net.Uri
import androidx.annotation.VisibleForTesting
import com.tyranor.next.BuildConfig
import com.tyranor.next.core.net.optNonBlankString
import com.tyranor.next.core.settings.AppSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.MessageDigest

/**
 * 搜索失败：携带错误码而非文案。`detail` 只进异常 message 供日志排查，绝不直接展示；
 * 文案映射见 `ui/cover/CoverErrorMessages.kt`。
 */
internal class CoverSearchException(
    val error: CoverErrorCode,
    detail: String? = null,
) : RuntimeException(detail ?: error.name)

// 通用 HTTP 帮助函数（httpJsonResult/httpJson/RequestThrottle/urlEncode 等）已下沉
// `core/net`：auth/status/cover 三方共用，避免 auth 反向引用 cover 形成包级环。

internal object CoverImageCache {
    internal const val MAX_COVER_BYTES = 20L * 1024L * 1024L
    private const val MAX_CONCURRENT_DOWNLOADS = 4
    // 同步封面调用方可能在 Dispatchers.IO 上等待，共享网络任务使用独立的并行额度。
    private val downloads = InFlightCoverDownloads<ImageRequest>(
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(MAX_CONCURRENT_DOWNLOADS)),
        parallelism = MAX_CONCURRENT_DOWNLOADS,
    )
    private val cacheFileLock = Any()

    // Referer / Cookie 不同时，请求可能返回不同内容或被图床拒绝。
    private data class ImageRequest(val url: String, val referer: String?, val cookie: String?)

    private data class CacheFileVersion(val key: Any?, val size: Long, val modified: FileTime)

    @VisibleForTesting
    @Volatile
    internal var testDownloadResult: ((imageUrl: String) -> String?)? = null

    fun download(
        context: Context,
        imageUrl: String,
        prefix: String,
        source: String? = null,
        referer: String? = source?.let(::coverRefererForSource),
        cookie: String? = source?.let(::coverCookieForSource),
        persistent: Boolean = true,
        toUriString: (File) -> String = { Uri.fromFile(it).toString() },
    ): String? = runBlocking {
        downloadToCache(context, imageUrl, prefix, referer, cookie, persistent, toUriString = toUriString)
    }

    suspend fun awaitDownload(
        context: Context,
        imageUrl: String,
        prefix: String,
        source: String? = null,
        referer: String? = source?.let(::coverRefererForSource),
        cookie: String? = source?.let(::coverCookieForSource),
        persistent: Boolean = true,
        toUriString: (File) -> String = { Uri.fromFile(it).toString() },
    ): String? = withContext(Dispatchers.IO) {
        downloadToCache(context, imageUrl, prefix, referer, cookie, persistent, toUriString = toUriString)
    }

    private suspend fun downloadToCache(
        context: Context,
        imageUrl: String,
        prefix: String,
        referer: String?,
        cookie: String?,
        persistent: Boolean,
        guideImage: Boolean = false,
        toUriString: (File) -> String,
    ): String? {
        if (imageUrl.isBlank()) return null
        testDownloadResult?.let { stub ->
            check(BuildConfig.DEBUG) { "test stub must be null in release" }
            return stub(imageUrl)
        }
        val dir = if (guideImage) guideImageDir(context.applicationContext.filesDir) else coverCacheDir(context, persistent)
        if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return null
        val safePrefix = prefix.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val target = File(dir, if (guideImage) guideImageFileName(imageUrl) else "${safePrefix}_${stableKey(imageUrl)}.jpg")
        val guideCache = if (guideImage) GuideImageCache(dir) else null
        // Only completed images live in the persistent guide directory.
        val downloadDir = if (guideImage) context.applicationContext.cacheDir else dir
        val legacy = if (guideImage) File(coverCacheDir(context, persistent = false), target.name) else null
        val request = ImageRequest(imageUrl, referer, cookie)
        return downloads.load(
            key = request,
            cached = {
                if (guideCache == null) target.takeIf { it.isUsableCover() }
                else synchronized(cacheFileLock) {
                    val migrated = !target.isUsableCover() && legacy?.isUsableCover() == true &&
                        storeDownload(legacy, target, downloadDir) != null
                    target.takeIf { it.isUsableCover() }?.also {
                        guideCache.touch(it)
                        if (migrated) {
                            legacy.delete()
                            guideCache.prune(it)
                        }
                    }
                }
            },
            fetch = { fetchToTemp(request, downloadDir) },
            consume = { shared ->
                if (guideCache == null) storeDownload(shared, target, dir)
                else synchronized(cacheFileLock) {
                    storeDownload(shared, target, downloadDir)?.also {
                        guideCache.touch(it)
                        guideCache.prune(it)
                    }
                }
            },
        )?.let(toUriString)
    }

    suspend fun <T : Any> loadPreview(
        context: Context,
        imageUrl: String,
        prefix: String,
        decode: suspend (String) -> T?,
    ): T? = loadImage(context, imageUrl, prefix, guideImage = false, decode)

    suspend fun <T : Any> loadGuideImage(
        context: Context,
        imageUrl: String,
        decode: suspend (String) -> T?,
    ): T? = loadImage(context, imageUrl, "guide", guideImage = true, decode)

    private suspend fun <T : Any> loadImage(
        context: Context,
        imageUrl: String,
        prefix: String,
        guideImage: Boolean,
        decode: suspend (String) -> T?,
    ): T? = withContext(Dispatchers.IO) {
        val uri = downloadToCache(context, imageUrl, prefix, null, null, false, guideImage) { Uri.fromFile(it).toString() }
            ?: return@withContext null
        val dir = if (guideImage) guideImageDir(context.applicationContext.filesDir) else coverCacheDir(context, persistent = false)
        val file = uriPath(uri)?.let(::File)?.takeIf { it.parentFile == dir }
        val version = file?.cacheVersion()
        decode(uri) ?: run {
            if (file != null && version != null) {
                synchronized(cacheFileLock) {
                    // 同 URL 的另一档图片可能已删除旧文件并重下，保留后来写入的版本。
                    val current = file.cacheVersion()
                    val sameGuideFile = guideImage && version.key != null && current != null &&
                        current.key == version.key && current.size == version.size
                    if (current == version || sameGuideFile) {
                        file.delete()
                    }
                }
            }
            null
        }
    }

    private fun fetchToTemp(request: ImageRequest, dir: File): File? {
        var conn: HttpURLConnection? = null
        var tmp: File? = null
        return try {
            conn = (URL(request.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                setRequestProperty("User-Agent", "Mozilla/5.0")
                request.referer?.let { setRequestProperty("Referer", it) }
                request.cookie?.let { setRequestProperty("Cookie", it) }
            }
            if (conn.responseCode !in 200..299) return null
            val expectedLength = conn.contentLengthLong
            if (expectedLength > MAX_COVER_BYTES) return null
            val tempFile = File.createTempFile("cover_download_", ".tmp", dir)
            tmp = tempFile
            var total = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        total += read
                        if (total > MAX_COVER_BYTES) return null
                        output.write(buffer, 0, read)
                    }
                }
            }
            if (total <= 0L || (expectedLength >= 0L && total != expectedLength)) return null
            tmp = null
            tempFile
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
            tmp?.delete()
        }
    }

    private fun storeDownload(shared: File, target: File, stagingDir: File): File? {
        if (target.isUsableCover()) return target
        var tmp: File? = null
        return try {
            val copy = File.createTempFile(target.nameWithoutExtension, ".tmp", stagingDir)
            tmp = copy
            Files.copy(shared.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING)
            synchronized(cacheFileLock) { moveTempCover(copy, target) }
            target
        } catch (_: IOException) {
            target.takeIf { it.isUsableCover() }
        } finally {
            tmp?.delete()
        }
    }

    private fun File.cacheVersion(): CacheFileVersion? = try {
        val attrs = Files.readAttributes(toPath(), BasicFileAttributes::class.java)
        CacheFileVersion(attrs.fileKey(), attrs.size(), attrs.lastModifiedTime())
    } catch (_: IOException) {
        null
    }

    private fun File.isUsableCover(): Boolean = isFile && length() > 0L

    fun deleteCachedCover(context: Context, coverUri: String?, exceptUri: String? = null) {
        if (coverUri.isNullOrBlank() || coverUri == exceptUri) return
        val dir = coverCacheDir(context)
        val file = uriPath(coverUri)?.let(::File) ?: return
        val cachePath = runCatching { dir.canonicalPath }.getOrNull() ?: return
        val filePath = runCatching { file.canonicalPath }.getOrNull() ?: return
        val exceptPath = exceptUri?.let(::uriPath)?.let { runCatching { File(it).canonicalPath }.getOrNull() }
        val inCacheDir = filePath.startsWith("$cachePath${File.separator}")
        if (filePath != exceptPath && inCacheDir) {
            file.delete()
        }
    }

    private fun uriPath(uriString: String): String? {
        if (!uriString.startsWith("file:", ignoreCase = true)) return null
        return runCatching { URI(uriString).path }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: runCatching { Uri.parse(uriString).path }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    internal fun moveTempCover(source: File, target: File) {
        if (target.isUsableCover()) return
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: IOException) {
            if (target.isUsableCover()) return
            try {
                Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } catch (e: IOException) {
                if (!target.isUsableCover()) throw e
            }
        }
    }

    private fun coverCacheDir(context: Context, persistent: Boolean = true): File =
        if (persistent) {
            persistentCoverDir(context)
        } else {
            File(context.applicationContext.cacheDir, "covers_preview")
        }

    internal fun deleteGuideImages(filesDir: File, cacheDir: File, fileNames: Set<String>) = synchronized(cacheFileLock) {
        val dir = guideImageDir(filesDir)
        val legacy = File(cacheDir, "covers_preview")
        for (name in fileNames) {
            Files.deleteIfExists(File(legacy, name).toPath())
            Files.deleteIfExists(File(dir, name).toPath())
        }
    }
}

/**
 * 持久封面目录（`filesDir/covers_remote`）：在线封面、自定义封面与 XSYS4 图标缓存共用。
 * [CoverImageCache.deleteCachedCover] 只在此目录内删除，凡写入此处的封面都由它统一回收。
 */
internal fun persistentCoverDir(context: Context): File =
    File(context.applicationContext.filesDir, "covers_remote")

internal fun cleanTitle(s: String): String {
    val localizedEditionWords = listOf(
        "\u6C49\u5316",
        "\u4E2D\u6587\u7248",
        "\u65E5\u6587\u7248",
        "\u4F53\u9A8C\u7248",
    ).joinToString("|")
    val cleaned = s.replace("""\[[^\]]*\]|【[^】]*】""".toRegex(), " ")
        .replace("[\\[\\]【】]".toRegex(), " ")
        .replace("[（）()].*".toRegex(), " ")
        // 英文版本词必须整词匹配，避免“Dispatch”命中“patch”被误截断（中文词无词边界）
        .replace("(?i)\\b(complete|trial|patch)\\b|$localizedEditionWords".toRegex(), " ")
        .replace('_', ' ')
        // 清理后可能留下连续空格（如 "Game Complete Edition"），统一折叠
        .replace("\\s+".toRegex(), " ")
        .trim()
    return cleaned.ifEmpty { s.trim() }
}

internal fun stableKey(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-1").digest(value.toByteArray(StandardCharsets.UTF_8))
    return bytes.take(8).joinToString("") { "%02x".format(it) }
}

internal fun firstNonEmpty(a: String?, b: String?): String {
    return when {
        !a.isNullOrBlank() && a != "null" -> a
        !b.isNullOrBlank() && b != "null" -> b
        else -> ""
    }
}

internal fun detailText(vararg values: String?): String =
    values.filter { !it.isNullOrBlank() && it != "null" }.joinToString(" · ")

internal fun coverRefererForSource(source: String): String? = when (source) {
    AppSettingsStore.COVER_SOURCE_BANGUMI -> "https://bgm.tv/"
    AppSettingsStore.COVER_SOURCE_STEAM -> "https://store.steampowered.com/"
    AppSettingsStore.COVER_SOURCE_VNDB -> "https://vndb.org/"
    else -> null
}

internal fun coverCookieForSource(source: String): String? = when (source) {
    AppSettingsStore.COVER_SOURCE_VNDB -> "vndb_img=1; vndb_samesite=1"
    else -> null
}

internal fun encodeCoverSearchCandidate(candidate: CoverSearchCandidate): String =
    JSONObject()
        .put("source", candidate.source)
        .put("id", candidate.id)
        .put("title", candidate.title)
        .put("subtitle", candidate.subtitle)
        .put("detail", candidate.detail)
        .put("score", candidate.score)
        .put("coverUrl", candidate.coverUrl)
        .put("downloadUrl", candidate.downloadUrl)
        .put("vndbId", candidate.vndbId)
        .put("bangumiId", candidate.bangumiId)
        .put("hikarinagiId", candidate.hikarinagiId)
        .put("nextmoeId", candidate.nextmoeId)
        .put("metadataTitle", candidate.metadataTitle)
        .toString()

internal fun decodeCoverSearchCandidate(encoded: String): CoverSearchCandidate? = runCatching {
    val json = JSONObject(encoded)
    fun nonNullString(key: String): String =
        if (json.isNull(key)) "" else json.optString(key, "").takeUnless { it == "null" }.orEmpty()
    val source = json.optNonBlankString("source") ?: return@runCatching null
    val id = json.optNonBlankString("id") ?: return@runCatching null
    CoverSearchCandidate(
        source = source,
        id = id,
        title = nonNullString("title"),
        subtitle = nonNullString("subtitle"),
        detail = nonNullString("detail"),
        score = if (json.has("score") && !json.isNull("score")) json.optInt("score") else null,
        coverUrl = nonNullString("coverUrl"),
        downloadUrl = json.optNonBlankString("downloadUrl"),
        vndbId = json.optNonBlankString("vndbId"),
        bangumiId = json.optNonBlankString("bangumiId"),
        hikarinagiId = json.optNonBlankString("hikarinagiId"),
        nextmoeId = json.optNonBlankString("nextmoeId"),
        metadataTitle = json.optNonBlankString("metadataTitle"),
    )
}.getOrNull()
