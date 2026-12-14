package com.core.rpgmaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `</head>` 前兼容层片段的拼装顺序（[buildRpgEarlyHtml]）。
 *
 * 这里守护的是**静默失败**：顺序错了不会有任何异常，只会让会话配置读不到
 * （`getAppId()` 变 0）、渲染器归属判断退化，或者哨兵漏检某个脚本。
 * 资产本身的契约（脚本内容、标记名）由 `RpgMakerMzAssetsTest` / `RpgSteamCompatTest` 覆盖。
 */
class RpgMakerEarlyHtmlTest {

    private val sessionConfig = "<script>window.__tyranorRpg={engine:'MV',version:'v2'};</script>"
    private val steamConfig = "<script>window.__tyranorSteam={appId:'2961460'};</script>"
    private val scripts = listOf(
        NWJS_POLYFILL_RESOURCE_KEY to "window.__tyranorNwPolyfill",
        NWJS_POLYFILL_V1_RESOURCE_KEY to "window.__tyranorNwPolyfillV1",
        NWJS_POLYFILL_V2_RESOURCE_KEY to "window.__tyranorNwPolyfillV2",
        STEAM_COMPAT_RESOURCE_KEY to "window.__tyranorSteamCompatReady",
    )

    @Test
    fun sessionConfigsPrecedeTheScriptsThatReadThem() {
        val html = buildRpgEarlyHtml(sessionConfig, "", steamConfig, scripts)
        // 分开断言：只写 `a < b` 时，两者都缺失（-1 < -1 为 false 还好）或前一个缺失
        // （-1 < index）都会误判通过，这正是本用例要守的静默失败。
        val engineAt = html.indexOf("__tyranorRpg")
        val firstScriptAt = html.indexOf("<script src=")
        assertTrue("会话版本配置必须存在", engineAt >= 0)
        assertTrue("外链脚本必须存在", firstScriptAt >= 0)
        assertTrue("会话版本配置必须先于外链脚本", engineAt < firstScriptAt)

        val steamCfgAt = html.indexOf("__tyranorSteam={appId")
        val steamScriptAt = html.indexOf("/__tyranor__/steam_compat.js")
        assertTrue("Steam 会话配置必须存在", steamCfgAt >= 0)
        assertTrue("Steam 兼容层外链必须存在", steamScriptAt >= 0)
        assertTrue("Steam 会话配置必须先于兼容层脚本（否则 getAppId() 恒 0）", steamCfgAt < steamScriptAt)
    }

    /** 顺序即执行顺序：base 必须最先，Steam 兼容层排在最后（require 拦截要包在 v2 外层）。 */
    @Test
    fun scriptsKeepTheirRegistrationOrder() {
        val html = buildRpgEarlyHtml(sessionConfig, "", steamConfig, scripts)
        val order = scripts.map { html.indexOf("/__tyranor__/${it.first.substringAfterLast('/')}") }
        assertTrue("四个外链都要出现", order.all { it >= 0 })
        assertTrue("外链必须按注册顺序排列", order == order.sorted())
        val lastTagAt = html.lastIndexOf("<script src=")
        assertTrue("必须至少写出一个外链", lastTagAt >= 0)
        val lastTag = html.substring(lastTagAt)
        assertTrue("最后一个外链必须是 Steam 兼容层", lastTag.contains("/__tyranor__/steam_compat.js'"))
        // 总数与逐 key 都要看：总数抓「多出一个未注册 URL」，逐 key 抓「漏一个 + 重复一个」。
        assertEquals("外链总数必须等于脚本数", scripts.size, Regex("/__tyranor__/").findAll(html).count())
        scripts.forEach { (key, _) ->
            assertEquals(
                "每个脚本只能出现一次外链：$key",
                1,
                Regex("/" + Regex.escape(key)).findAll(html).count(),
            )
        }
    }

    /** 哨兵由实际注入的脚本标记拼成：漏一个标记，缺脚本就变成静默降级。 */
    @Test
    fun sentinelCoversEveryInjectedScript() {
        val html = buildRpgEarlyHtml(sessionConfig, "", steamConfig, scripts)
        // 断言整条表达式而不是若干子串：只查子串时「基座标记齐全、steam 标记出现在别处」
        // 也能通过，而漏掉某个 && 项正是要防的静默降级。
        assertTrue(
            "哨兵必须由四个标记按注入顺序拼成",
            html.contains(
                "if(!(window.__tyranorNwPolyfill&&window.__tyranorNwPolyfillV1" +
                    "&&window.__tyranorNwPolyfillV2&&window.__tyranorSteamCompatReady))",
            ),
        )
        assertTrue(html.contains("console.error('[tyranor] nw.js compat layer incomplete')"))
    }

    /** v1 资产可选：缺失时哨兵只含实际注入的标记，不得硬编码四项误报「半套」。 */
    @Test
    fun sentinelOnlyCoversScriptsThatWereActuallyInjected() {
        val withoutV1 = scripts.filterNot { it.first.contains("_v1") }
        val html = buildRpgEarlyHtml(sessionConfig, "", steamConfig, withoutV1)
        assertTrue("哨兵含 base/v2/steam", html.contains("window.__tyranorNwPolyfill&&window.__tyranorNwPolyfillV2"))
        assertTrue(
            "v1 未注入时哨兵不得要求 v1 标记",
            !html.contains("window.__tyranorNwPolyfillV1"),
        )
    }

    /** 键已含 `__tyranor__/` 前缀，不得再拼一层（历史 bug：404）。 */
    @Test
    fun resourceUrlIsNotDoublePrefixed() {
        val html = buildRpgEarlyHtml(sessionConfig, "", steamConfig, scripts)
        assertFalse(html.contains("/__tyranor__/__tyranor__/"))
        assertTrue(html.contains("src='/__tyranor__/steam_compat.js'"))
    }

    /** 没有兼容层资产（base 缺失或 v0 会话）时整段为空，不留下孤立的会话配置脚本。 */
    @Test
    fun noScriptsMeansNoFragmentAtAll() {
        assertTrue(buildRpgEarlyHtml(sessionConfig, "", steamConfig, emptyList()).isEmpty())
    }

    /** MZ 的 Effekseer 闸门必须早于所有外链脚本（它要在 effekseer.min.js 之前生效）。 */
    @Test
    fun effekseerStubStaysBeforeEveryExternalScript() {
        val stub = "<script>window.__tyranorRpgEpub={effekseer:'off'};</script>"
        val html = buildRpgEarlyHtml(sessionConfig, stub, steamConfig, scripts)
        val stubAt = html.indexOf("__tyranorRpgEpub")
        val firstSrc = html.indexOf("<script src=")
        assertTrue("Effekseer 闸门必须存在", stubAt >= 0)
        assertTrue("外链脚本必须存在", firstSrc >= 0)
        assertTrue("Effekseer 闸门必须先于所有外链", stubAt < firstSrc)
    }

    /**
     * 纯函数的契约：`steamSessionConfig` 非空但脚本里没有 steam 时，仍会原样拼进去。
     * 调用方必须成对传入（`RpgMakerActivity` 的做法）；这条用例把契约钉住，
     * 避免后续有人把它当「函数会自己清理孤儿配置」。
     */
    @Test
    fun orphanSteamConfigIsTheCallersResponsibility() {
        val html = buildRpgEarlyHtml(sessionConfig, "", steamConfig, scripts.dropLast(1))
        assertTrue("纯函数不清理孤儿配置", html.contains("__tyranorSteam={appId"))
        assertTrue("没有 steam 脚本时不生成对应外链", !html.contains("/__tyranor__/steam_compat.js"))
    }

    /** 开关关闭时不会出现 Steam 段（脚本列表里没有它，配置也不该被拼进去）。 */
    @Test
    fun steamBlocksAreAbsentWhenTheScriptIsNotInjected() {
        val html = buildRpgEarlyHtml(sessionConfig, "", "", scripts.dropLast(1))
        assertFalse(html.contains("steam_compat.js"))
        assertFalse(html.contains("__tyranorSteam"))
        assertTrue(html.contains("window.__tyranorNwPolyfillV2"))
    }
}
