package com.tyranor.next.core.settings

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ren'Py 8.6 运行时设置的键 / 默认值 / 覆盖解析 / 合并回归。
 * 键名同时锚定全局 prefs（EngineSettingsStore）与单游戏覆盖键（PerGameSettingsStore），
 * 且不能与 JoiPlay 插件的 renpy_* 键重名。
 */
class RenPy86SettingsKeysTest {

    @Test
    fun perGameKeysShareGlobalLiterals() {
        val pairs = listOf(
            EngineSettingsStore.KEY_RENPY86_HW_VIDEO to PerGameSettingsStore.F_RENPY86_HW_VIDEO,
            EngineSettingsStore.KEY_RENPY86_AUTOSAVE to PerGameSettingsStore.F_RENPY86_AUTOSAVE,
            EngineSettingsStore.KEY_RENPY86_PHONE_SMALL_VARIANT to PerGameSettingsStore.F_RENPY86_PHONE_SMALL_VARIANT,
            EngineSettingsStore.KEY_RENPY86_VSYNC to PerGameSettingsStore.F_RENPY86_VSYNC,
            EngineSettingsStore.KEY_RENPY86_LESS_MEMORY to PerGameSettingsStore.F_RENPY86_LESS_MEMORY,
            EngineSettingsStore.KEY_RENPY86_LESS_UPDATES to PerGameSettingsStore.F_RENPY86_LESS_UPDATES,
            EngineSettingsStore.KEY_RENPY86_RECOMPILE to PerGameSettingsStore.F_RENPY86_RECOMPILE,
            EngineSettingsStore.KEY_RENPY86_VIRTUAL_KEYS to PerGameSettingsStore.F_RENPY86_VIRTUAL_KEYS,
            EngineSettingsStore.KEY_RENPY86_GAMEPAD to PerGameSettingsStore.F_RENPY86_GAMEPAD,
            EngineSettingsStore.KEY_RENPY86_UPDATE_CHECK to PerGameSettingsStore.F_RENPY86_UPDATE_CHECK,
        )
        pairs.forEach { (global, perGame) -> assertEquals(global, perGame) }
        pairs.forEach { (global, _) -> assertTrue(global, global.startsWith("renpy86_")) }
        assertEquals(10, pairs.map { it.first }.toSet().size)
    }

    @Test
    fun defaultsMatchTheRuntimeDefaults() {
        val d = EngineSettingsStore.RenPy86()
        assertEquals("game", d.hwVideo)
        assertEquals("game", d.autosave)
        assertFalse(d.phoneSmallVariant)
        assertTrue(d.vsync)
        assertFalse(d.lessMemory)
        assertFalse(d.lessUpdates)
        assertFalse(d.recompile)
        assertTrue(d.virtualKeys)
        assertTrue(d.gamepad)
        assertTrue(d.updateCheck)
    }

    @Test
    fun triStateNormalizerFallsBackToFollowGame() {
        assertEquals(listOf("game", "on", "off"), EngineSettingsStore.RENPY86_TRISTATE.toList())
        assertEquals("on", EngineSettingsStore.normalizeRenPy86TriState(" ON "))
        assertEquals("game", EngineSettingsStore.normalizeRenPy86TriState("maybe"))
        assertEquals("game", EngineSettingsStore.normalizeRenPy86TriState(null))
    }

    @Test
    fun overrideParsesOnlyPresentFields() {
        val json = JSONObject()
            .put(PerGameSettingsStore.F_RENPY86_AUTOSAVE, "off")
            .put(PerGameSettingsStore.F_RENPY86_VIRTUAL_KEYS, false)
            // JoiPlay 插件的同名开关不影响 8.6
            .put(PerGameSettingsStore.F_RENPY_VSYNC, false)
        val override = PerGameSettingsStore.toRenPy86Override(json)!!
        assertEquals("off", override.autosave)
        assertEquals(false, override.virtualKeys)
        assertNull(override.hwVideo)
        assertNull(override.vsync)
        assertNull(PerGameSettingsStore.toRenPy86Override(JSONObject().put(PerGameSettingsStore.F_RENPY_VSYNC, false)))
        assertNull(PerGameSettingsStore.toRenPy86Override(null))
    }

    @Test
    fun mergeAppliesOverridesAndRejectsInvalidTriState() {
        val global = EngineSettingsStore.RenPy86(hwVideo = "on", gamepad = false)
        assertSame(global, EffectiveEngineSettings.mergeRenPy86(global, null))
        val merged = EffectiveEngineSettings.mergeRenPy86(
            global,
            RenPy86Override(hwVideo = "bogus", autosave = "off", gamepad = true, updateCheck = false),
        )
        assertEquals("on", merged.hwVideo)
        assertEquals("off", merged.autosave)
        assertTrue(merged.gamepad)
        assertFalse(merged.updateCheck)
        assertTrue(merged.vsync)
    }
}
