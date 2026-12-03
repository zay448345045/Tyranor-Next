package com.tyranor.next.core.settings

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.tyranor.next.core.settings.EngineSettingsStore.Winlator
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WinlatorSettingsMigrationTest {
    @Test
    fun firstReadMigratesOnlyTheLegacyKeys() {
        val prefs = legacyPreferences()

        assertEquals(Winlator(containerId = 3), EngineSettingsStore.loadWinlator(prefs.context))
        assertFalse(prefs.values.containsKey("winlator_exec_args"))
        assertFalse(prefs.values.containsKey("winlator_legacy_keys_cleaned_v2"))
        assertEquals(3, prefs.values["winlator_legacy_clean_version"])
        assertEquals(1, prefs.appliedEdits)

        EngineSettingsStore.loadWinlator(prefs.context)
        EngineSettingsStore.cleanupLegacyWinlatorKeys(prefs.context)
        assertEquals(1, prefs.appliedEdits)
    }

    @Test
    fun readContinuesAfterCleanupFailsAndRetriesOnNextRead() {
        var failCleanup = true
        val prefs = legacyPreferences {
            if (failCleanup) error("Winlator cleanup failed")
        }
        val before = prefs.values.toMap()
        val expected = Winlator(
            containerId = 3,
            graphicsDriver = "turnip,zink",
            screenSize = "1280x720",
            box64Preset = "CUSTOM-2",
        )

        assertEquals(expected, EngineSettingsStore.loadWinlator(prefs.context))
        assertEquals(before, prefs.values)
        assertEquals(0, prefs.appliedEdits)

        failCleanup = false
        assertEquals(Winlator(containerId = 3), EngineSettingsStore.loadWinlator(prefs.context))
        assertEquals(3, prefs.values["winlator_legacy_clean_version"])
        assertEquals(1, prefs.appliedEdits)
    }

    @Test
    fun readPropagatesCleanupCancellation() {
        val cancellation = CancellationException("Winlator cleanup cancelled")
        val prefs = legacyPreferences { throw cancellation }
        val before = prefs.values.toMap()

        val thrown = assertThrows(CancellationException::class.java) {
            EngineSettingsStore.loadWinlator(prefs.context)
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
        assertEquals(2, prefs.appliedEdits)
        EngineSettingsStore.cleanupLegacyWinlatorKeys(prefs.context)
        assertEquals(saved, EngineSettingsStore.loadWinlator(prefs.context))
        assertFalse(prefs.values.containsKey("winlator_exec_args"))
        assertEquals(2, prefs.appliedEdits)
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
    fun savingWaitsForAnInFlightMigrationAndKeepsTheNewSettings() {
        val cleanupStarted = CountDownLatch(1)
        val finishCleanup = CountDownLatch(1)
        val saveStarted = CountDownLatch(1)
        val firstApply = AtomicBoolean(true)
        val prefs = legacyPreferences {
            if (firstApply.getAndSet(false)) {
                cleanupStarted.countDown()
                check(finishCleanup.await(5, SECONDS))
            }
        }
        val saved = Winlator(graphicsDriver = "turnip,zink", screenSize = "1280x720", box64Preset = "CUSTOM-1")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val loading = executor.submit<Winlator> { EngineSettingsStore.loadWinlator(prefs.context) }
            assertTrue(cleanupStarted.await(5, SECONDS))
            val saving = executor.submit {
                saveStarted.countDown()
                EngineSettingsStore.saveWinlator(prefs.context, saved)
            }
            assertTrue(saveStarted.await(5, SECONDS))
            assertThrows(TimeoutException::class.java) { saving.get(200, MILLISECONDS) }

            finishCleanup.countDown()
            assertEquals(Winlator(containerId = 3), loading.get(5, SECONDS))
            saving.get(5, SECONDS)
            assertEquals(saved, EngineSettingsStore.loadWinlator(prefs.context))
            assertEquals(2, prefs.appliedEdits)
        } finally {
            finishCleanup.countDown()
            executor.shutdownNow()
        }
    }

    private fun legacyPreferences(beforeApply: () -> Unit = {}) = TestPreferences(
        mutableMapOf(
            EngineSettingsStore.KEY_WINLATOR_CONTAINER_ID to 3,
            EngineSettingsStore.KEY_WINLATOR_GRAPHICS_DRIVER to "turnip,zink",
            EngineSettingsStore.KEY_WINLATOR_SCREEN_SIZE to "1280x720",
            EngineSettingsStore.KEY_WINLATOR_BOX64_PRESET to "CUSTOM-2",
            "winlator_exec_args" to "-legacy",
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
