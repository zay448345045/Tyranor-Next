package com.tyranor.next.core.settings

import com.tyranor.next.core.game.storage.GameOverridePartitions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GodotSettingsTest {
    @Test
    fun explicitFalseSurvivesPerGameStorageAndMissingFieldsInherit() {
        val global = GodotSettings(diagonalMovement = true, hideGamepad = true, hapticFeedback = false)
        val overrides = GodotSettings(hideGamepad = false, hapticFeedback = true)
        val blob = JSONObject().put(GameOverridePartitions.KEY_GODOT_SETTINGS, overrides.toJson())
        val row = GameOverridePartitions.split("godot-game", blob, updatedAt = 0)
        val stored = GameOverridePartitions.assemble(row)
        val restored = PerGameSettingsStore.toGodotOverride(stored)

        assertEquals(overrides, restored)
        assertEquals(
            GodotSettings(diagonalMovement = true, hideGamepad = false, hapticFeedback = true),
            restored.withFallback(global),
        )
        assertFalse(restored.copy(hideGamepad = null).toJson().has("hideGamepad"))
    }

    @Test
    fun missingAndMalformedValuesInheritDefaults() {
        val defaults = GodotSettings.Defaults
        assertEquals(defaults, GodotSettings.fromStoredJson(null).withFallback(defaults))
        assertEquals(defaults, GodotSettings.fromStoredJson("{broken").withFallback(defaults))
        assertEquals(
            defaults,
            GodotSettings.fromStoredJson("""{"diagonalMovement":"true","hideGamepad":null}""").withFallback(defaults),
        )
    }
}
