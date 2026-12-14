package com.tyranor.next.core.settings

import com.tyranor.next.core.game.storage.GameOverridePartitions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgeSettingsTest {
    @Test
    fun serializedDefaultsMatchTheHostProtocol() {
        val json = AgeSettings.Defaults.toJson()

        assertEquals(6, json.length())
        assertEquals("gl", json.getString("renderBackend"))
        assertEquals("auto", json.getString("chineseText"))
        assertEquals("", json.getString("language"))
        assertTrue(json.getBoolean("noMods"))
        assertFalse(json.getBoolean("allowBmpAsAgf"))
        assertTrue(json.getBoolean("touchControls"))
    }

    @Test
    fun overridesRoundTripThroughGameStorageAndFollowGlobalPerField() {
        val overrides = JSONObject(
            """{"renderBackend":"cpu","chineseText":"true","language":"zh_TW","noMods":false,"allowBmpAsAgf":true,"touchControls":null}""",
        )
        val blob = JSONObject().put(GameOverridePartitions.KEY_AGE_SETTINGS, overrides)
        val reassembled = GameOverridePartitions.assemble(GameOverridePartitions.split("game", blob, 1L))
        val global = AgeSettings.Defaults.copy(touchControls = false, language = "ja")
        val resolved = PerGameSettingsStore.toAgeOverride(reassembled).withFallback(global)

        assertEquals("software", resolved.renderBackend)
        assertEquals("on", resolved.chineseText)
        assertEquals("zh-hant", resolved.language)
        assertEquals(false, resolved.noMods)
        assertEquals(true, resolved.allowBmpAsAgf)
        assertEquals(false, resolved.touchControls)
        assertEquals(0, AgeSettings().toJson().length())
    }

    @Test
    fun corruptedAndUnknownValuesFallBackWithoutCrashing() {
        val defaults = AgeSettings.Defaults
        assertEquals(defaults, AgeSettings.fromStoredJson(null).withFallback(defaults))
        assertEquals(defaults, AgeSettings.fromStoredJson("{broken").withFallback(defaults))
        assertEquals(
            defaults.copy(renderBackend = "software", chineseText = "off", language = "zh-hans"),
            AgeSettings.fromStoredJson("""{"renderBackend":"SOFTWARE","chineseText":false,"language":"zh-CN","noMods":"bad"}""")
                .withFallback(defaults),
        )
        assertEquals(
            "zh-hant",
            AgeSettings.fromStoredJson("""{"language":"zh-Hant-TW"}""").language,
        )
        assertEquals(
            "zh-hans",
            AgeSettings.fromStoredJson("""{"language":"zh-Hans-CN"}""").language,
        )
    }
}
