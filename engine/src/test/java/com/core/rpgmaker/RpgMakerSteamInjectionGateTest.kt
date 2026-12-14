package com.core.rpgmaker

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Steam 兼容层的注入前提（[shouldInjectSteamCompat]）。
 *
 * 这条不变量的代价不对称：漏注入只是「开关开了没效果」，误注入却会在**降级构建**
 * （v2 垫片资产缺失）里只装 base+v1 却广播「这是桌面环境」——插件走进桌面 fs 分支
 * 却拿到空桩，正是 v1 被排除的原因。所以要求 base 与 v2 垫片**都确实已加入注入列表**，
 * 而不只是「会话版本是 v2」。
 *
 * 四个资源键都在文件级 `internal`：测试用这些常量锚定，改名会编译失败，而不是继续用同串通过。
 */
class RpgMakerSteamInjectionGateTest {

    private val basePolyfill = NWJS_POLYFILL_RESOURCE_KEY
    private val v1Polyfill = NWJS_POLYFILL_V1_RESOURCE_KEY
    private val v2Polyfill = NWJS_POLYFILL_V2_RESOURCE_KEY

    @Test
    fun injectsForV2SessionWhenTheV2ShimIsActuallyPresent() {
        assertTrue(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf(basePolyfill, v1Polyfill, v2Polyfill),
            ),
        )
        // v1 不是隐含前提：v2 会话在 v1 资产缺失时同样要注入。
        assertTrue(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf(basePolyfill, v2Polyfill),
            ),
        )
    }

    /** v2 垫片资产缺失（打包回归）：只剩 base+v1，此时不得广播桌面环境。 */
    @Test
    fun skipsWhenTheV2ShimAssetIsMissing() {
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf(basePolyfill, v1Polyfill),
            ),
        )
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf(basePolyfill),
            ),
        )
    }

    /**
     * 只有 v2 键、没有 base：当前调用方不可达（base 缺失时整组被放弃），
     * 但前提本身应当自洽——没有 base 的 require 拦截就没有替身可言。
     */
    @Test
    fun skipsWhenTheBasePolyfillIsMissing() {
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf(v2Polyfill),
            ),
        )
    }

    @Test
    fun skipsWhenBasePolyfillsWereAbandoned() {
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = emptyList(),
            ),
        )
    }

    /** 键必须精确匹配：`...v2.js.map` 之类的同前缀资源不算 v2 垫片。 */
    @Test
    fun requiresExactResourceKeys() {
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf(basePolyfill, "$v2Polyfill.map"),
            ),
        )
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = true,
                polyfillResourceKeys = listOf("$basePolyfill.map", v1Polyfill, v2Polyfill),
            ),
        )
    }

    /** v1 会话没有真 fs 桥，即使开关打开也不注入。 */
    @Test
    fun skipsForV1Sessions() {
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = true,
                v2Session = false,
                polyfillResourceKeys = listOf(basePolyfill, v1Polyfill, v2Polyfill),
            ),
        )
    }

    @Test
    fun skipsWhenTheSwitchIsOff() {
        assertFalse(
            shouldInjectSteamCompat(
                steamEnabled = false,
                v2Session = true,
                polyfillResourceKeys = listOf(basePolyfill, v1Polyfill, v2Polyfill),
            ),
        )
    }
}
