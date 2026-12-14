package com.tyranor.next.core.game.scan

import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.Charset
import java.util.Locale

/**
 * Eushully AGE（OpenMaidEngine 外置宿主 APK）游戏目录识别与 SYS4INI.BIN 头部解析。
 *
 * 读取顺序与 `ImpactoHostProfiles` / `ShiinaRioGameCatalog` 相同：
 * 优先从已安装的宿主 APK 读取随包资产 `assets/tyn/profiles.json`（宿主新增 profile 时，
 * 本 App 无需发版即可匹配到具体 `profileId`）；宿主未安装或读取失败时，回退内置的 13 个
 * 默认 profile 身份表。扫描器只读宿主资产，不执行宿主任何代码，不依赖 `external` 包。
 */
internal class AgeGameCatalog private constructor(
    private val profileIds: Set<String>,
    private val identityMap: Map<IdentityKey, String>,
) {
    data class CatalogHeader(
        val catalogRevision: String,
        val title: String,
    )

    internal data class IdentityKey(
        val catalogRevision: String,
        val title: String,
    )

    fun containsProfile(profileId: String?): Boolean {
        val clean = normalizeProfileId(profileId) ?: return false
        return clean in profileIds
    }

    /**
     * 按 `(catalogRevision, title)` 精确匹配已登记 profile。
     * 与 OpenMaidEngine 上游约定一致：仅当目录版本与标题同时匹配唯一 profile 时返回，
     * 不对标题不同的改版或同版本未知作品硬猜 profile。
     */
    fun match(header: CatalogHeader?): String? {
        if (header == null) return null
        val rev = header.catalogRevision.trim()
        val title = header.title.trim()
        if (rev.isEmpty() || title.isEmpty()) return null
        return identityMap[IdentityKey(rev, title)]
    }

    fun isEmpty(): Boolean = profileIds.isEmpty()

    companion object {
        /** 与 `AgeHostContract.PACKAGE` 同值；保持扫描层与 external 层解耦。 */
        const val HOST_PACKAGE = "com.tyranor.next.age"
        const val ASSET_PATH = "tyn/profiles.json"
        const val CATALOG_FILE_NAME = "SYS4INI.BIN"

        private const val TAG = "AgeGameCatalog"
        private const val HEADER_MAGIC = "S4IC"
        private const val MAGIC_BYTES = 8
        private const val TITLE_BYTES = 256
        internal const val HEADER_READ_BYTES = MAGIC_BYTES + TITLE_BYTES
        private const val MAX_JSON_BYTES = 256 * 1024
        private val PROFILE_ID_REGEX = Regex("^[a-z0-9_-]{1,64}$")

        private val CP932: Charset = runCatching { Charset.forName("MS932") }
            .getOrElse { Charset.forName("Shift_JIS") }

        private val BUILTIN_IDENTITIES: List<Pair<IdentityKey, String>> = listOf(
            IdentityKey("S4IC450", "\u5929\u7d50\u3044\u30ad\u30e3\u30c3\u30b9\u30eb\u30de\u30a4\u30b9\u30bf\u30fc") to "amayui", // 天結いキャッスルマイスター
            IdentityKey("S4IC438", "\u5275\u523b\u306e\u30a2\u30c6\u30ea\u30a2\u30eb") to "arterial", // 創刻のアテリアル
            IdentityKey("S4IC415", "\u6226\u5973\u795eZERO") to "bg0", // 戦女神ZERO
            IdentityKey("S4IC472", "\u5c01\u7dd8\u306e\u30b0\u30e9\u30bb\u30b9\u30bf") to "fuukan", // 封緘のグラセスタ
            IdentityKey("S4IC422", "\u59eb\u72e9\u308a\u30c0\u30f3\u30b8\u30e7\u30f3\u30de\u30a4\u30b9\u30bf\u30fc") to "himegari", // 姫狩りダンジョンマイスター
            IdentityKey("S4IC433", "\u795e\u63a1\u308a\u30a2\u30eb\u30b1\u30df\u30fc\u30de\u30a4\u30b9\u30bf\u30fc") to "kamidori", // 神採りアルケミーマイスター
            IdentityKey("S4IC443", "\u9b54\u5c0e\u5de7\u6bbb \uff5e\u95c7\u306e\u6708\u5973\u795e\u306f\u5c0e\u56fd\u3067\u8a60\u3046\uff5e") to "koukaku", // 魔導巧殻 ～闇の月女神は導国で詠う～
            IdentityKey("S4IC485", "\u5929\u7d50\u3044\u30e9\u30d3\u30ea\u30f3\u30b9\u30de\u30a4\u30b9\u30bf\u30fc") to "labyrinth", // 天結いラビリンスマイスター
            IdentityKey("S4IC445", "\u5929\u79e4\u306eLa DEA\u3002 \uff5e\u6226\u5973\u795eMEMORIA\uff5e") to "ladea", // 天秤のLa DEA。 ～戦女神MEMORIA～
            IdentityKey("S4IC446", "\ufa19\u306e\u30e9\u30d7\u30bd\u30c7\u30a3") to "rhapsody", // 神のラプソディ
            IdentityKey("S4IC448", "\u73ca\u6d77\u738b\u306e\u5186\u74b0") to "sankai", // 珊海王の円環
            IdentityKey("S4IC482", "\u5929\u51a5\u306e\u30b3\u30f3\u30ad\u30b9\u30bf") to "tenmei", // 天冥のコンキスタ
            IdentityKey("S4IC424", "\u6226\u5973\u795eVERITA") to "verita", // 戦女神VERITA
        )

        val BUILTIN: AgeGameCatalog = AgeGameCatalog(
            profileIds = BUILTIN_IDENTITIES.mapTo(LinkedHashSet()) { it.second },
            identityMap = BUILTIN_IDENTITIES.toMap(),
        )

        val EMPTY = AgeGameCatalog(emptySet(), emptyMap())

        fun normalizeProfileId(raw: String?): String? {
            val clean = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            return clean.takeIf { it.isNotEmpty() && it != "dir" && PROFILE_ID_REGEX.matches(it) }
        }

        /**
         * 解析 `SYS4INI.BIN` 文件头：`[0..8)` 为 ASCII `S4IC...`（首个 `\0` 截断并去除尾部空格），
         * `[8..264)` 为 CP932 零结尾作品标题。要求完整 264 字节标识头且魔数为 `S4IC<版本>`。
         */
        fun parseCatalogHeader(head: ByteArray?): CatalogHeader? {
            if (head == null || head.size < HEADER_READ_BYTES) return null
            if (head[0] != 'S'.code.toByte() ||
                head[1] != '4'.code.toByte() ||
                head[2] != 'I'.code.toByte() ||
                head[3] != 'C'.code.toByte()
            ) {
                return null
            }
            var magicLen = 0
            while (magicLen < MAGIC_BYTES && head[magicLen] != 0.toByte()) {
                magicLen++
            }
            while (magicLen > 0 && head[magicLen - 1] == ' '.code.toByte()) {
                magicLen--
            }
            for (i in 0 until magicLen) {
                val c = head[i].toInt() and 0xFF
                if (c < 0x20 || c > 0x7E) return null
            }
            val catalogRevision = String(head, 0, magicLen, Charsets.US_ASCII)
            if (catalogRevision.length <= HEADER_MAGIC.length || !catalogRevision.startsWith(HEADER_MAGIC)) {
                return null
            }
            for (i in HEADER_MAGIC.length until catalogRevision.length) {
                val ch = catalogRevision[i]
                if (!ch.isLetterOrDigit()) return null
            }

            val titleLimit = minOf(head.size, HEADER_READ_BYTES)
            var titleEnd = MAGIC_BYTES
            while (titleEnd < titleLimit && head[titleEnd] != 0.toByte()) {
                titleEnd++
            }
            val title = if (titleEnd > MAGIC_BYTES) {
                String(head, MAGIC_BYTES, titleEnd - MAGIC_BYTES, CP932).trim()
            } else {
                ""
            }
            return CatalogHeader(catalogRevision = catalogRevision, title = title)
        }

        /** 从游戏根目录读取 `SYS4INI.BIN`（大小写不敏感）前 264 字节并解析目录头。 */
        fun probeDirectory(dir: File): CatalogHeader? {
            if (!dir.isDirectory) return null
            val ini = dir.listFiles()?.firstOrNull {
                it.isFile && it.name.equals(CATALOG_FILE_NAME, ignoreCase = true)
            } ?: return null
            return try {
                ini.inputStream().use { input ->
                    val buf = ByteArray(HEADER_READ_BYTES)
                    var read = 0
                    while (read < buf.size) {
                        val n = input.read(buf, read, buf.size - read)
                        if (n <= 0) break
                        read += n
                    }
                    parseCatalogHeader(if (read == buf.size) buf else buf.copyOf(read))
                }
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            }
        }

        fun load(context: Context): AgeGameCatalog = try {
            val resources = context.packageManager.getResourcesForApplication(HOST_PACKAGE)
            resources.assets.open(ASSET_PATH).use { input ->
                val buffer = ByteArray(MAX_JSON_BYTES + 1)
                var total = 0
                while (total < buffer.size) {
                    val n = input.read(buffer, total, buffer.size - total)
                    if (n < 0) break
                    total += n
                }
                if (total > MAX_JSON_BYTES) {
                    Log.w(TAG, "ignoring oversized $ASSET_PATH from the host")
                    return BUILTIN
                }
                val parsed = parse(String(buffer, 0, total, Charsets.UTF_8))
                if (parsed.isEmpty()) BUILTIN else parsed
            }
        } catch (_: PackageManager.NameNotFoundException) {
            BUILTIN
        } catch (_: FileNotFoundException) {
            BUILTIN
        } catch (e: IOException) {
            Log.w(TAG, "cannot read $ASSET_PATH from the host", e)
            BUILTIN
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot read $ASSET_PATH from the host", e)
            BUILTIN
        }

        internal fun parse(text: String): AgeGameCatalog = try {
            val root = JSONObject(text)
            if (root.optInt("schemaVersion", 1) != 1) return EMPTY
            if (root.optString("engine", "age") != "age") return EMPTY
            val profileIds = LinkedHashSet<String>()
            val identities = LinkedHashMap<IdentityKey, String>()
            val ambiguousKeys = HashSet<IdentityKey>()

            fun registerIdentity(revision: String, title: String, profileId: String) {
                val rev = revision.trim()
                val cleanTitle = title.trim()
                if (rev.isEmpty() || cleanTitle.isEmpty()) return
                val key = IdentityKey(rev, cleanTitle)
                val existing = identities[key]
                if (existing != null && existing != profileId) {
                    ambiguousKeys.add(key)
                    identities.remove(key)
                } else if (key !in ambiguousKeys) {
                    identities[key] = profileId
                }
            }

            val profiles = root.optJSONArray("profiles")
            if (profiles != null) {
                for (i in 0 until profiles.length()) {
                    val profile = profiles.optJSONObject(i) ?: continue
                    val id = normalizeProfileId(profile.optString("id", "")) ?: continue
                    profileIds.add(id)
                    val catalogIds = profile.optJSONArray("catalogIdentities") ?: continue
                    for (j in 0 until catalogIds.length()) {
                        val item = catalogIds.optJSONObject(j) ?: continue
                        registerIdentity(
                            item.optString("catalogRevision", ""),
                            item.optString("title", ""),
                            id,
                        )
                    }
                }
            }

            val revMap = root.optJSONObject("catalogRevisionMap")
            if (revMap != null) {
                val keys = revMap.keys()
                while (keys.hasNext()) {
                    val rev = keys.next()
                    val list = revMap.optJSONArray(rev) ?: continue
                    for (i in 0 until list.length()) {
                        val item = list.optJSONObject(i) ?: continue
                        val id = normalizeProfileId(item.optString("profileId", "")) ?: continue
                        profileIds.add(id)
                        registerIdentity(rev, item.optString("title", ""), id)
                    }
                }
            }

            if (profileIds.isEmpty()) EMPTY else AgeGameCatalog(profileIds, identities)
        } catch (_: JSONException) {
            EMPTY
        }
    }
}
