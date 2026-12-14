package com.tyranor.next.core.game.storage

import com.tyranor.next.core.settings.PerGameSettingsStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** YU-RIS 单游戏覆盖键的分区回归：必须显式归入 tyrano 分区，且 split → assemble 无损。 */
class YurisOverridePartitionsTest {

    @Test
    fun yurisOverrideKeysArePartitionedIntoTyrano() {
        val pairs = listOf(
            PerGameSettingsStore.F_YURIS_FPS to GameOverridePartitions.KEY_YURIS_FPS,
            PerGameSettingsStore.F_YURIS_BACKEND to GameOverridePartitions.KEY_YURIS_BACKEND,
            PerGameSettingsStore.F_YURIS_GPU_BACKEND to GameOverridePartitions.KEY_YURIS_GPU_BACKEND,
            PerGameSettingsStore.F_YURIS_MOVIE_BACKEND to GameOverridePartitions.KEY_YURIS_MOVIE_BACKEND,
            PerGameSettingsStore.F_YURIS_SAVE_CODEC to GameOverridePartitions.KEY_YURIS_SAVE_CODEC,
            PerGameSettingsStore.F_YURIS_PATCH to GameOverridePartitions.KEY_YURIS_PATCH,
            PerGameSettingsStore.F_YURIS_FONT_FILE to GameOverridePartitions.KEY_YURIS_FONT_FILE,
            PerGameSettingsStore.F_YURIS_COMPAT_MODE to GameOverridePartitions.KEY_YURIS_COMPAT_MODE,
            PerGameSettingsStore.F_YURIS_FONT_LOCK to GameOverridePartitions.KEY_YURIS_FONT_LOCK,
            PerGameSettingsStore.F_YURIS_SHOW_FPS to GameOverridePartitions.KEY_YURIS_SHOW_FPS,
            PerGameSettingsStore.F_YURIS_SHOW_VERSION to GameOverridePartitions.KEY_YURIS_SHOW_VERSION,
            PerGameSettingsStore.F_YURIS_BILINEAR_SCALE to GameOverridePartitions.KEY_YURIS_BILINEAR_SCALE,
            PerGameSettingsStore.F_YURIS_FONT_FALLBACK to GameOverridePartitions.KEY_YURIS_FONT_FALLBACK,
            PerGameSettingsStore.F_YURIS_PREFETCH to GameOverridePartitions.KEY_YURIS_PREFETCH,
            PerGameSettingsStore.F_YURIS_SNAPSHOT_DEFER to GameOverridePartitions.KEY_YURIS_SNAPSHOT_DEFER,
            PerGameSettingsStore.F_YURIS_DEBUG_LOG to GameOverridePartitions.KEY_YURIS_DEBUG_LOG,
            PerGameSettingsStore.F_YURIS_MOUSE_MODE to GameOverridePartitions.KEY_YURIS_MOUSE_MODE,
            PerGameSettingsStore.F_YURIS_AUDIO to GameOverridePartitions.KEY_YURIS_AUDIO,
        )
        pairs.forEach { (perGame, partition) ->
            assertEquals(perGame, partition)
            assertTrue(
                "$partition 必须显式属于 tyrano 分区",
                partition in GameOverridePartitions.TYRANO_KEYS,
            )
        }
        assertEquals(18, pairs.map { it.first }.toSet().size)
    }

    @Test
    fun yurisOverridesRoundTripLosslessly() {
        val blob = JSONObject().apply {
            put(PerGameSettingsStore.F_YURIS_FPS, "120")
            put(PerGameSettingsStore.F_YURIS_BACKEND, "soft")
            put(PerGameSettingsStore.F_YURIS_SHOW_FPS, true)
            put(PerGameSettingsStore.F_YURIS_SHOW_VERSION, false)
            put(PerGameSettingsStore.F_YURIS_AUDIO, false)
            put(PerGameSettingsStore.F_YURIS_FONT_FILE, "/sdcard/font.ttf")
            put(PerGameSettingsStore.F_YURIS_COMPAT_MODE, "loose")
            put(PerGameSettingsStore.F_YURIS_FONT_LOCK, false)
        }
        val row = GameOverridePartitions.split("/games/yuris", blob, 1L)
        val restored = GameOverridePartitions.assemble(row)

        assertEquals(blob.length(), restored.length())
        for (key in blob.keys()) {
            assertEquals("键 $key", blob.get(key), restored.get(key))
        }
        val tyrano = JSONObject(row.tyranoJson!!)
        assertTrue(tyrano.has(PerGameSettingsStore.F_YURIS_FPS))
        assertTrue(tyrano.has(PerGameSettingsStore.F_YURIS_SHOW_FPS))
        assertTrue(tyrano.has(PerGameSettingsStore.F_YURIS_AUDIO))
        assertTrue(tyrano.has(PerGameSettingsStore.F_YURIS_FONT_FILE))
        assertTrue(tyrano.has(PerGameSettingsStore.F_YURIS_COMPAT_MODE))
        assertTrue(tyrano.has(PerGameSettingsStore.F_YURIS_FONT_LOCK))
    }
}
