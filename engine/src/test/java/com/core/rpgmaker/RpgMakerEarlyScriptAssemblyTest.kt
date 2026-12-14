package com.core.rpgmaker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 装配顺序（[assembleEarlyScripts]）：Steam 兼容层必须排在**所有** polyfill 之后。
 *
 * `assembleEarlyScripts` 本身此前没有覆盖：`buildRpgEarlyHtml` 只忠实反映传入的列表，
 * HTML 层由 `RpgMakerEarlyHtmlTest` 端到端校验。v2 垫片会重写 `window.require`，
 * 兼容层排到前面就会被静默覆盖，`require('greenworks')` 拿不到替身。
 */
class RpgMakerEarlyScriptAssemblyTest {

    private val base = PolyfillScript(NWJS_POLYFILL_RESOURCE_KEY, "window.__tyranorNwPolyfill", ByteArray(0))
    private val v2 = PolyfillScript(NWJS_POLYFILL_V2_RESOURCE_KEY, "window.__tyranorNwPolyfillV2", ByteArray(0))
    private val steam = PolyfillScript(STEAM_COMPAT_RESOURCE_KEY, "window.__tyranorSteamCompatReady", ByteArray(0))

    @Test
    fun steamScriptIsAppendedAfterEveryPolyfill() {
        val keys = assembleEarlyScripts(listOf(base, v2), steam).map { it.resourceKey }
        assertEquals(
            listOf(NWJS_POLYFILL_RESOURCE_KEY, NWJS_POLYFILL_V2_RESOURCE_KEY, STEAM_COMPAT_RESOURCE_KEY),
            keys,
        )
    }

    /** 装配结果直接喂给 HTML 拼装：steam 会话配置须在其外链之前，且外链在最后。 */
    @Test
    fun assembledSteamScriptEndsUpLastInTheEarlyHtml() {
        val steamConfig = "<script>window.__tyranorSteam={appId:'480'};</script>"
        val html = buildRpgEarlyHtml(
            "",
            "",
            steamConfig,
            assembleEarlyScripts(listOf(base, v2), steam).map { it.resourceKey to it.flag },
        )
        val cfgAt = html.indexOf("__tyranorSteam={appId")
        val srcAt = html.indexOf("/__tyranor__/steam_compat.js")
        val lastTagAt = html.lastIndexOf("<script src=")
        assertTrue("必须至少有一个外链", lastTagAt >= 0)
        assertTrue("steam 外链必须是最后一个外链", html.substring(lastTagAt).contains("steam_compat.js"))
        assertTrue("Steam 会话配置必须存在", cfgAt >= 0)
        assertTrue("Steam 外链必须存在", srcAt >= 0)
        assertTrue("配置必须先于外链", cfgAt < srcAt)
    }

    @Test
    fun absentSteamScriptLeavesThePolyfillOrderUntouched() {
        val keys = assembleEarlyScripts(listOf(base, v2), null).map { it.resourceKey }
        assertEquals(listOf(NWJS_POLYFILL_RESOURCE_KEY, NWJS_POLYFILL_V2_RESOURCE_KEY), keys)
    }
}
