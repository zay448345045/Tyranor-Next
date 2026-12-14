package com.core.rpgmaker

import java.io.File
import java.nio.charset.StandardCharsets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Steam 兼容会话的参数解析：`steam_appid.txt` 的 App ID 与下发的会话配置脚本。
 *
 * 兼容层本体（`__steam_compat.js`）的运行时行为由
 * `engine/src/test/js/rpg-steam-compat.harness.js` 覆盖；这里只钉住三件容易被改坏的事：
 * 1. App ID 必须整体有效才算数（宁可 0 也不要半个数字）；
 * 2. 拼进 `<script>` 的内容只能来自白名单字符——`steam_appid.txt` 在游戏可写目录里；
 * 3. Kotlin 写出的全局名/键名与资产读的必须是同一组字面量（JS 不参与编译，改名是静默失效）。
 */
class RpgSteamCompatTest {

    private fun asset(name: String): String {
        val file = File("src/main/assets/$name")
        assertTrue("$name 必须存在（engine 模块工作目录是 engine/）", file.isFile)
        return file.readText(StandardCharsets.UTF_8)
    }

    @Test
    fun parsesPlainAppIdFromFile() {
        assertEquals("2961460", RpgSteamCompat.parseAppId("2961460"))
        assertEquals("2961460", RpgSteamCompat.parseAppId("2961460\r\n"))
        assertEquals("2961460", RpgSteamCompat.parseAppId("  2961460 \n"))
    }

    /** 用户从别处复制来的副本常带 BOM 或前置空行；只跳过空行，不跳过「有效行之后的杂项」。 */
    @Test
    fun skipsBomAndLeadingBlankLines() {
        assertEquals("480", RpgSteamCompat.parseAppId("\uFEFF480"))
        assertEquals("480", RpgSteamCompat.parseAppId("\n\n480\n"))
        assertEquals("480", RpgSteamCompat.parseAppId("\uFEFF\r\n480\r\n"))
    }

    @Test
    fun rejectsMalformedContent() {
        assertNull(RpgSteamCompat.parseAppId(null))
        assertNull(RpgSteamCompat.parseAppId(""))
        assertNull(RpgSteamCompat.parseAppId("   \n\t "))
        assertNull(RpgSteamCompat.parseAppId("29 61460"))
        assertNull(RpgSteamCompat.parseAppId("appid=2961460"))
        assertNull(RpgSteamCompat.parseAppId("-2961460"))
        assertNull(RpgSteamCompat.parseAppId("0x2D3F14"))
        assertNull(RpgSteamCompat.parseAppId("２９６１４６０"))
    }

    /** 超过 Steam App ID 的实际位宽一律判脏，避免把注释块里的长串数字当 ID。 */
    @Test
    fun rejectsOverlongNumbers() {
        assertNull(RpgSteamCompat.parseAppId("12345678901"))
    }

    @Test
    fun sessionConfigCarriesTheAppId() {
        assertEquals(
            "<script>window.__tyranorSteam={appId:'2961460'};</script>",
            RpgSteamCompat.sessionConfigScript("2961460"),
        )
    }

    /** 缺 App ID 时仍然下发对象（兼容层据 `appId` 决定 `getAppId()`，不能缺键）。 */
    @Test
    fun sessionConfigWithoutAppIdEmitsEmptyString() {
        assertEquals(
            "<script>window.__tyranorSteam={appId:''};</script>",
            RpgSteamCompat.sessionConfigScript(null),
        )
        assertEquals(
            "<script>window.__tyranorSteam={appId:''};</script>",
            RpgSteamCompat.sessionConfigScript("  "),
        )
    }

    /** 绕过 [parseAppId] 直接喂原文（未来新增调用方）时，非数字必须被丢弃。 */
    @Test
    fun sessionConfigNeverEmbedsNonDigits() {
        assertEquals(
            "<script>window.__tyranorSteam={appId:''};</script>",
            RpgSteamCompat.sessionConfigScript("2961460';alert(1)//"),
        )
        assertEquals(
            "<script>window.__tyranorSteam={appId:'480'};</script>",
            RpgSteamCompat.sessionConfigScript("480"),
        )
    }

    @Test
    fun sessionGlobalNameIsTheOneTheAssetReads() {
        assertEquals("__tyranorSteam", RpgSteamCompat.SESSION_GLOBAL)
    }

    /** 兼容层必须读 Kotlin 写的那组字面量；两份改名任何一边都不可编译发现。 */
    @Test
    fun assetReadsTheSessionGlobalAndKeysTheHostWrites() {
        val asset = asset("rpgmaker/__steam_compat.js")
        assertTrue(
            "资产必须读 window.${RpgSteamCompat.SESSION_GLOBAL}",
            asset.contains("window.${RpgSteamCompat.SESSION_GLOBAL}"),
        )
        assertTrue("资产读的键名必须与 sessionConfigScript 写的一致", asset.contains("cfg.appId"))
        // 必须锚定守卫语句本身：`window.__tyranorSteamCompatReady` 也含同名前缀，
        // 只用 contains("window.__tyranorSteamCompat") 会被它满足。
        assertTrue(
            "幂等守卫必须真的早退（否则会重复注册 load 监听与 60s 兜底）",
            asset.contains("if (window.__tyranorSteamCompat) return;"),
        )
        assertTrue(
            "就绪标记名必须与 RpgMakerActivity 注册的哨兵 flag 一致",
            asset.contains("window.__tyranorSteamCompatReady"),
        )
        // 门控前提与 fail-closed 的「代码形态」锚定：这类断言只防改名/误删，行为由
        // `rpg-steam-compat.harness.js` 兜底（那里会真的跑出 isNwjs/isLocalMode 的取值）。
        // 注意不能只断言出现 `TyranorFs` 字样——头注释里就有，整段检查被删掉也照样通过。
        assertTrue(
            "门控必须把真 fs 就绪作为前提（否则会广播一个只有空桩的桌面环境）",
            asset.contains("var gatingEnabled = requireWrapped && hasRealFs();"),
        )
        assertTrue(
            "真 fs 判定必须以 v2 垫片标记的取值为准（锚取值而不是名字，注释里也有该名字）",
            asset.contains("state.real === true"),
        )
        // 跨资产契约：v2 垫片必须真的写这个标记，否则本层永远看不到真 fs。
        val v2Polyfill = asset("rpgmaker/__nwjs_polyfill_v2.js")
        assertTrue(
            "v2 垫片必须在 fs 接桥之后写 __tyranorFsState.real",
            v2Polyfill.contains("window.__tyranorFsState = { baseDir: baseDir, dataDir: dataDir, real: true };"),
        )
        assertTrue(
            "钉不住存档模式时必须走 fail-closed（停止维持）而不是只告警",
            asset.contains("abortGating(\"StorageManager.isLocalMode 无法固定为 false\")"),
        )
        assertTrue(
            "会话配置脚本的形态必须与资产预期一致",
            RpgSteamCompat.sessionConfigScript("480")
                .contains("window.${RpgSteamCompat.SESSION_GLOBAL}={appId:'480'}"),
        )
    }

    @Test
    fun readsAppIdFromTheGameRootOnly() {
        val root = createTempDir()
        try {
            File(root, RpgSteamCompat.APP_ID_FILE).writeText("2961460\n")
            assertEquals("2961460", RpgSteamCompat.readAppIdFromDir(root))
            // 传错目录（www/ 之类）不能命中
            val www = File(root, "www").apply { mkdirs() }
            assertNull(RpgSteamCompat.readAppIdFromDir(www))
            assertNull(RpgSteamCompat.readAppIdFromDir(null))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun ignoresMissingEmptyOversizedOrDirectoryEntries() {
        val root = createTempDir()
        try {
            assertNull("缺失文件", RpgSteamCompat.readAppIdFromDir(root))
            File(root, RpgSteamCompat.APP_ID_FILE).writeText("")
            assertNull("0 字节", RpgSteamCompat.readAppIdFromDir(root))
            File(root, RpgSteamCompat.APP_ID_FILE).writeText("1".repeat(65))
            assertNull("超过读取上限", RpgSteamCompat.readAppIdFromDir(root))
            File(root, RpgSteamCompat.APP_ID_FILE).delete()
            assertTrue("同名目录不算文件", File(root, RpgSteamCompat.APP_ID_FILE).mkdirs())
            assertNull(RpgSteamCompat.readAppIdFromDir(root))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun readsAppIdFromFilesWithBomAndCrlf() {
        val root = createTempDir()
        try {
            File(root, RpgSteamCompat.APP_ID_FILE).writeBytes(
                "\uFEFF\r\n480\r\n".toByteArray(StandardCharsets.UTF_8),
            )
            assertEquals("480", RpgSteamCompat.readAppIdFromDir(root))
        } finally {
            root.deleteRecursively()
        }
    }

    /** Windows 上用 `>` 重定向生成的文本常是带 BOM 的 UTF-16LE：按 UTF-8 解会整体判脏。 */
    @Test
    fun readsAppIdFromUtf16Files() {
        val root = createTempDir()
        try {
            val bomLe = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
            File(root, RpgSteamCompat.APP_ID_FILE).writeBytes(
                bomLe + "2961460\r\n".toByteArray(StandardCharsets.UTF_16LE),
            )
            assertEquals("2961460", RpgSteamCompat.readAppIdFromDir(root))
            val bomBe = byteArrayOf(0xFE.toByte(), 0xFF.toByte())
            File(root, RpgSteamCompat.APP_ID_FILE).writeBytes(
                bomBe + "480".toByteArray(StandardCharsets.UTF_16BE),
            )
            assertEquals("480", RpgSteamCompat.readAppIdFromDir(root))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun createTempDir(): File = kotlin.io.path.createTempDirectory("steam-compat").toFile()
}
