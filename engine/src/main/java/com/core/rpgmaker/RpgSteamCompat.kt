package com.core.rpgmaker

import java.io.File

/**
 * RPG Maker MV/MZ 的「Steam 客户端兼容」会话参数（纯逻辑，无 Android 依赖，可 JVM 单测）。
 *
 * 兼容层本体是 `assets/rpgmaker/__steam_compat.js`，只在用户显式打开
 * 「Steam 客户端兼容」时注入（经 [com.core.engine.LaunchContract.RPG_STEAM_COMPAT] 下发）。
 * 这里只承担两件事：
 *
 * 1. 从游戏根 `steam_appid.txt` 解析 App ID——兼容模块的 `getAppId()` 用它回答，
 *    缺省为 0（不宜编造一个 App ID：部分作品会拿它与自己的 `isSubscribedApp(appId)`
 *    比对，编造值会让判断看起来更「真」却仍然是错的）；
 * 2. 生成 `window.__tyranorSteam={appId:'…'}` 会话配置脚本，注入位置在兼容层之前。
 *
 * 不支持 `steamworks.js`（Archeia / ceifa 那套 API）——与 greenworks 不同形，
 * 伪造成本与风险都不对等，见 `__steam_compat.js` 头注释。
 */
internal object RpgSteamCompat {

    /** 兼容层读取的会话配置全局名。 */
    const val SESSION_GLOBAL = "__tyranorSteam"

    /** App ID 文件名（游戏根，与桌面 Steam 版布局一致）。 */
    const val APP_ID_FILE = "steam_appid.txt"

    /** `steam_appid.txt` 允许的最大位数（Steam App ID 远小于 10 位，留出余量）。 */
    private const val MAX_APP_ID_DIGITS = 10

    /** 读取上限：正常文件只有一行数字；过大的文件不可能是真 ID，直接跳过免得做无谓解析。 */
    private const val MAX_APP_ID_FILE_BYTES = 64L

    /**
     * 读取 `<游戏根>/steam_appid.txt` 里的 App ID。
     *
     * [gameRoot] 是**游戏根**而不是 `index.html` 所在的 `www/`：桌面版把该文件放在根目录，
     * 传错目录只会拿到 null（退化成 `getAppId()` 为 0），不会误读其它文件。
     * 文件缺失、超过 [MAX_APP_ID_FILE_BYTES]、不是普通文件或读取失败一律返回 null。
     *
     * 编码按 BOM 判定：Windows 上用 `>` 重定向生成的文件常是带 BOM 的 UTF-16LE，
     * 一律按 UTF-8 解会得到含 NUL 的乱码并整体判脏（App ID 静默丢失）。
     */
    fun readAppIdFromDir(gameRoot: File?): String? {
        if (gameRoot == null) return null
        return try {
            val file = File(gameRoot, APP_ID_FILE)
            if (file.isFile && file.length() in 1L..MAX_APP_ID_FILE_BYTES) {
                parseAppId(decodeText(file.readBytes()))
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 按 BOM 解码：UTF-16LE / UTF-16BE / 其余按 UTF-8（BOM 由 `parseAppId` 再剥一次）。 */
    private fun decodeText(bytes: ByteArray): String = when {
        bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
            String(bytes, 3, bytes.size - 3, Charsets.UTF_8)

        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)

        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
            String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)

        else -> String(bytes, Charsets.UTF_8)
    }

    /**
     * 解析 `steam_appid.txt` 的内容。
     *
     * 真实文件是「一行纯数字」，但用户复制来的副本可能带 BOM、首尾空白、CRLF，
     * 甚至被塞进注释或附加行。规则取第一条**非空行**去掉首尾空白后必须全是数字，
     * 否则整体判为不可用（返回 null）——宁可 `getAppId()` 为 0，也不要下发半个数字。
     */
    fun parseAppId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        for (line in raw.lines()) {
            val trimmed = line.trim().trimStart('\uFEFF').trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.length > MAX_APP_ID_DIGITS) return null
            if (trimmed.any { it !in '0'..'9' }) return null
            return trimmed
        }
        return null
    }

    /**
     * 会话配置脚本（放进 earlyHtml，早于兼容层本体）。
     *
     * 只写数字字符串：`parseAppId` 已把非法值折成 null，这里再做一次白名单过滤，
     * 保证拼接进 `<script>` 的内容永不来自文件原文（`steam_appid.txt` 属游戏可写区域）。
     */
    fun sessionConfigScript(appId: String?): String {
        val safe = appId?.trim()?.takeIf { it.isNotEmpty() && it.all { ch -> ch in '0'..'9' } }.orEmpty()
        return "<script>window.$SESSION_GLOBAL={appId:'$safe'};</script>"
    }
}
