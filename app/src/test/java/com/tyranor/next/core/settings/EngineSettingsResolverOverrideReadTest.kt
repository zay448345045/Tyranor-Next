package com.tyranor.next.core.settings

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 单游戏覆盖 JSON 键读取回归（PR #183 二轮审查非阻塞项）：JSONObject.NULL 与缺键同义
 * （=跟随全局）。optString/optBoolean 对 NULL 会产出 "null" 字符串 / false 默认值，
 * 若不先排除会把「未设置」误判成「有覆盖」，进而把错误值按 game scope 落盘引擎 XML。
 */
class EngineSettingsResolverOverrideReadTest {

    @Test
    fun `json null reads as absent override`() {
        val override = JSONObject("{\"${PerGameSettingsStore.F_DEFAULT_FONT}\": null}")
        assertNull(overrideStr(override, PerGameSettingsStore.F_DEFAULT_FONT))
        assertNull(overrideBool(override, PerGameSettingsStore.F_FORCE_DEFAULT_FONT))
    }

    @Test
    fun `missing key reads as null`() {
        val override = JSONObject("{}")
        assertNull(overrideStr(override, PerGameSettingsStore.F_DEFAULT_FONT))
        assertNull(overrideBool(override, PerGameSettingsStore.F_FORCE_DEFAULT_FONT))
    }

    @Test
    fun `present values read through including empty string`() {
        // 空串是合法覆盖（=内置字体，game scope 空 Item），不得被吞成 null
        val override = JSONObject(
            "{\"${PerGameSettingsStore.F_DEFAULT_FONT}\": \"\", \"other\": \"value\"}",
        )
        assertEquals("", overrideStr(override, PerGameSettingsStore.F_DEFAULT_FONT))
        assertEquals("value", overrideStr(override, "other"))
        val bools = JSONObject(
            "{\"${PerGameSettingsStore.F_FORCE_DEFAULT_FONT}\": true, \"off\": false}",
        )
        assertEquals(true, overrideBool(bools, PerGameSettingsStore.F_FORCE_DEFAULT_FONT))
        assertEquals(false, overrideBool(bools, "off"))
    }

    @Test
    fun `sena settings merge per-game overrides over validated global defaults`() {
        // 全局 prefs 键与单游戏覆盖键共用同一字面量。
        assertEquals("sena_nls", EngineSettingsStore.KEY_SENA_NLS)
        assertEquals("sena_lang", EngineSettingsStore.KEY_SENA_LANG)
        assertEquals("sena_integer_scale", EngineSettingsStore.KEY_SENA_INTEGER_SCALE)
        assertEquals("sena_debug", EngineSettingsStore.KEY_SENA_DEBUG)
        assertEquals(EngineSettingsStore.KEY_SENA_NLS, PerGameSettingsStore.F_SENA_NLS)
        assertEquals(EngineSettingsStore.KEY_SENA_LANG, PerGameSettingsStore.F_SENA_LANG)
        assertEquals(EngineSettingsStore.KEY_SENA_INTEGER_SCALE, PerGameSettingsStore.F_SENA_INTEGER_SCALE)
        assertEquals(EngineSettingsStore.KEY_SENA_DEBUG, PerGameSettingsStore.F_SENA_DEBUG)

        // 只接受上游真实支持的取值，默认 sjis / jp。
        assertEquals(listOf("sjis", "gbk", "utf8"), EngineSettingsStore.SENA_NLS_VALUES.toList())
        assertEquals(listOf("jp", "cn", "tc"), EngineSettingsStore.SENA_LANG_VALUES.toList())
        assertEquals("sjis", EngineSettingsStore.normalizeSenaNls(null))
        assertEquals("gbk", EngineSettingsStore.normalizeSenaNls(" GBK "))
        assertEquals("sjis", EngineSettingsStore.normalizeSenaNls("auto"))
        assertEquals("jp", EngineSettingsStore.normalizeSenaLang(null))
        assertEquals("tc", EngineSettingsStore.normalizeSenaLang(" TC "))
        assertEquals("jp", EngineSettingsStore.normalizeSenaLang("zh-CN"))

        val override = JSONObject()
            .put(PerGameSettingsStore.F_SENA_NLS, "gbk")
            .put(PerGameSettingsStore.F_SENA_LANG, "cn")
            .put(PerGameSettingsStore.F_SENA_INTEGER_SCALE, true)

        // 单游戏覆盖优先；缺键或非法值回退到已校验的全局值/默认值。
        assertEquals(
            "gbk",
            EffectiveEngineSettings.resolveAllowed(
                overrideStr(override, PerGameSettingsStore.F_SENA_NLS), "sjis",
                EngineSettingsStore.SENA_NLS_VALUES, EngineSettingsStore.SENA_NLS_SJIS,
            ),
        )
        assertEquals(
            "cn",
            EffectiveEngineSettings.resolveAllowed(
                overrideStr(override, PerGameSettingsStore.F_SENA_LANG), "jp",
                EngineSettingsStore.SENA_LANG_VALUES, EngineSettingsStore.SENA_LANG_JP,
            ),
        )
        assertEquals(
            "gbk",
            EffectiveEngineSettings.resolveAllowed(
                "bogus", "gbk",
                EngineSettingsStore.SENA_NLS_VALUES, EngineSettingsStore.SENA_NLS_SJIS,
            ),
        )
        assertEquals(
            "sjis",
            EffectiveEngineSettings.resolveAllowed(
                null, "unsupported",
                EngineSettingsStore.SENA_NLS_VALUES, EngineSettingsStore.SENA_NLS_SJIS,
            ),
        )
        assertTrue(
            EffectiveEngineSettings.resolveBool(
                overrideBool(override, PerGameSettingsStore.F_SENA_INTEGER_SCALE), false,
            ),
        )
        assertNull(overrideBool(override, PerGameSettingsStore.F_SENA_DEBUG))
        assertEquals(
            false,
            EffectiveEngineSettings.resolveBool(
                overrideBool(override, PerGameSettingsStore.F_SENA_DEBUG), false,
            ),
        )
    }
}
