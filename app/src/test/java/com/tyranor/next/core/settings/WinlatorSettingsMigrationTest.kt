package com.tyranor.next.core.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.settings.EngineSettingsStore.KEY_WINLATOR_BOX64_PRESET
import com.tyranor.next.core.settings.EngineSettingsStore.KEY_WINLATOR_CONTAINER_ID
import com.tyranor.next.core.settings.EngineSettingsStore.KEY_WINLATOR_CONTAINER_NAME
import com.tyranor.next.core.settings.EngineSettingsStore.KEY_WINLATOR_GRAPHICS_DRIVER
import com.tyranor.next.core.settings.EngineSettingsStore.KEY_WINLATOR_SCREEN_SIZE
import com.tyranor.next.core.settings.EngineSettingsStore.Winlator
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class WinlatorSettingsMigrationTest {
    @Test
    fun readingRendersContainerDefaultsWithoutMigrating() {
        val prefs = legacyPreferences()
        val before = prefs.values.toMap()

        // 读取路径不再写盘（它会在组合期被调用）：旧键仍在时三个同名键按容器默认值渲染，
        // 其它字段照常读
        assertEquals(Winlator(containerId = 3), EngineSettingsStore.loadWinlator(prefs.context))
        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)
    }

    @Test
    fun retryingASaveMigratesWithoutRestoringLegacyValues() {
        var failSave = true
        val prefs = legacyPreferences {
            if (failSave) error("Winlator save failed")
        }
        val draft = EngineSettingsStore.loadWinlator(prefs.context).copy(containerName = "Updated container")

        val before = prefs.values.toMap()
        assertThrows(IllegalStateException::class.java) { EngineSettingsStore.saveWinlator(prefs.context, draft) }
        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)

        failSave = false
        EngineSettingsStore.saveWinlator(prefs.context, draft)

        assertEquals(1, prefs.appliedEdits)
        assertFalse(prefs.values.containsKey("winlator_exec_args"))
        assertFalse(prefs.values.containsKey("winlator_legacy_keys_cleaned"))
        assertFalse(prefs.values.containsKey("winlator_legacy_keys_cleaned_v2"))
        assertEquals(3, prefs.values["winlator_legacy_clean_version"])
        assertEquals(3, prefs.values[KEY_WINLATOR_CONTAINER_ID])
        assertEquals("Updated container", prefs.values[KEY_WINLATOR_CONTAINER_NAME])
        assertEquals("", prefs.values[KEY_WINLATOR_GRAPHICS_DRIVER])
        assertEquals("", prefs.values[KEY_WINLATOR_SCREEN_SIZE])
        assertEquals("", prefs.values[KEY_WINLATOR_BOX64_PRESET])
    }

    @Test
    fun migrationOnSavePropagatesCancellation() {
        val cancellation = CancellationException("Winlator cleanup cancelled")
        val prefs = legacyPreferences { throw cancellation }
        val before = prefs.values.toMap()

        val thrown = assertThrows(CancellationException::class.java) {
            EngineSettingsStore.saveWinlator(prefs.context, Winlator())
        }

        assertSame(cancellation, thrown)
        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)
    }

    @Test
    fun firstSaveMigratesBeforeWritingKeysSharedWithTheLegacyImplementation() {
        val prefs = legacyPreferences()
        val saved = Winlator(graphicsDriver = "turnip,zink", screenSize = "1280x720", box64Preset = "CUSTOM-1")

        EngineSettingsStore.saveWinlator(prefs.context, saved)
        assertEquals(1, prefs.appliedEdits)
        assertFalse(prefs.values.containsKey("winlator_exec_args"))
        assertEquals(3, prefs.values["winlator_legacy_clean_version"])

        assertEquals(saved, EngineSettingsStore.loadWinlator(prefs.context))
        assertEquals(1, prefs.appliedEdits)
    }

    @Test
    fun readingAnotherEngineDoesNotMigrateWinlatorPreferences() {
        val prefs = legacyPreferences()
        val before = prefs.values.toMap()

        EngineSettingsStore.getKrEngineVersion(prefs.context)

        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)
    }

    @Test
    fun resolverLoadsWinlatorPreferencesOnlyForWinlatorTargets() {
        val prefs = legacyPreferences()
        val before = prefs.values.toMap()
        // A blank URI selects the no-override path without opening the Room database.
        val psp = ScanGame(title = "PSP game", uri = "", engine = EngineType.PSP, launchTarget = "")
        val yuris = psp.copy(title = "YU-RIS game", engine = EngineType.YURIS)

        assertEquals(Winlator(), EngineSettingsResolver.resolve(prefs.context, psp, gameDir = null).winlator)
        assertEquals(Winlator(), EngineSettingsResolver.resolve(prefs.context, yuris, gameDir = null).winlator)
        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)

        // Winlator 目标读到同一份值；读取路径已不写盘（旧键随首次保存清理）
        val pc = psp.copy(title = "PC game", engine = EngineType.PC)
        assertEquals(Winlator(containerId = 3), EngineSettingsResolver.resolve(prefs.context, pc, gameDir = null).winlator)
        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)
    }

    private fun legacyPreferences(beforeApply: () -> Unit = {}) = TestPreferences(
        mutableMapOf(
            KEY_WINLATOR_CONTAINER_ID to 3,
            KEY_WINLATOR_GRAPHICS_DRIVER to "turnip,zink",
            KEY_WINLATOR_SCREEN_SIZE to "1280x720",
            KEY_WINLATOR_BOX64_PRESET to "CUSTOM-2",
            "winlator_exec_args" to "-legacy",
            "winlator_legacy_keys_cleaned" to true,
            "winlator_legacy_keys_cleaned_v2" to true,
            "winlator_legacy_clean_version" to 2,
        ),
        beforeApply,
    )

    private class TestPreferences(
        val values: MutableMap<String, Any>,
        private val beforeApply: () -> Unit,
    ) {
        var appliedEdits = 0
            private set

        private val preferences = proxy<SharedPreferences> { method, args ->
            when (method) {
                "getInt", "getString", "getBoolean" -> values[args[0] as String] ?: args[1]
                "getAll" -> values.toMap()
                "edit" -> editor()
                else -> error(method)
            }
        }

        val context: Context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = preferences
        }

        private fun editor(): SharedPreferences.Editor {
            val edits = mutableMapOf<String, Any?>()
            lateinit var editor: SharedPreferences.Editor
            editor = proxy { method, args ->
                when (method) {
                    "putInt", "putString", "putBoolean" -> editor.also { edits[args[0] as String] = args[1] }
                    "remove" -> editor.also { edits[args[0] as String] = null }
                    "apply" -> {
                        beforeApply()
                        for ((key, value) in edits) {
                            if (value == null) values.remove(key) else values[key] = value
                        }
                        appliedEdits++
                    }
                    else -> error(method)
                }
            }
            return editor
        }

        private inline fun <reified T> proxy(crossinline invoke: (String, Array<out Any?>) -> Any?): T =
            T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
                invoke(method.name, args ?: emptyArray())
            })
    }
}
