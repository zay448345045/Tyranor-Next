package com.tyranor.next.core.engine.external

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.save.GameSaveManager
import com.tyranor.next.core.game.scan.EngineScanner
import com.tyranor.next.core.game.storage.GameOverridePartitions
import com.tyranor.next.core.settings.MinoriSettings
import com.tyranor.next.core.settings.PerGameSettingsStore
import com.tyranor.next.ui.settings.EngineSettingsKind
import com.tyranor.next.ui.settings.engineSettingsKindOf
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MinoriExternalEngineModuleTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun registersModuleWithPublishedHostContract() {
        val module = MinoriExternalEngineModule
        assertSame(module, ExternalEngineModuleRegistry.moduleForEngine(EngineType.MINORI))
        assertSame(module, ExternalEngineModuleRegistry.moduleForAlias("internal.minori"))
        assertSame(module, ExternalEngineModuleRegistry.moduleForAlias("external.minori"))
        assertSame(module, ExternalEngineModuleRegistry.moduleForAlias("com.tyranor.next.minori"))
        assertTrue(ExternalEngineModuleRegistry.isExternalEngine(EngineType.MINORI))
        assertTrue(ExternalEngineModuleRegistry.isRegisteredPackage("com.tyranor.next.minori"))
        assertEquals(EngineSettingsKind.MINORI, engineSettingsKindOf(EngineType.MINORI))

        assertEquals("com.tyranor.next.minori", module.packageName)
        assertEquals("com.tyranor.next.minori.action.RUN", module.action)
        assertEquals("com.tyranor.next.minori.MinoriLaunchActivity", MinoriHostContract.LAUNCH_ACTIVITY)
        assertEquals(2L, module.minimumVersionCode)
        assertEquals(ExternalEngineErrorCode.PACKAGE_OUTDATED, ExternalEngineLauncher.versionCodeError(1L, module))
        assertNull(ExternalEngineLauncher.versionCodeError(2L, module))
        assertEquals(
            "https://github.com/SIRENA-Core/Tyranor-Next-Minori/releases/latest/download/Tyranor-Next-Minori.apk",
            module.installUrl,
        )
        val release = JSONObject("""{"tag_name":"v0.1.0","assets":[{"name":"Tyranor-Next-Minori.apk"}]}""")
        assertEquals("0.1.0", ExternalEngineUpdateChecker.versionFromRelease(module.updateSource, release))
        assertNull(ExternalEngineUpdateChecker.versionFromRelease(module.updateSource, JSONObject("""{"message":"Not Found"}""")))
        assertFalse(GameSaveManager.supportsFileSaves(EngineType.MINORI, 36))
    }

    @Test
    fun validatesSharedAbsolutePathAndRejectsRestrictedDirectories() {
        val module = MinoriExternalEngineModule
        assertTrue(module.isValidGameDirectory("/storage/emulated/0/TYN-Minori/eden"))
        assertFalse(module.isValidGameDirectory(""))
        assertFalse(module.isValidGameDirectory("/"))
        assertFalse(module.isValidGameDirectory("content://example/tree/path"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/../eden"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/./eden"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/eden\u0000"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/eden\n"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/Android/data"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/android/DATA/com.tyranor.next.minori/files"))
        assertFalse(module.isValidGameDirectory("/storage/emulated/0/ANDROID/Obb/com.tyranor.next.minori"))

        assertEquals("/", module.normalizeGameDirectory("///"))
        assertEquals("C:\\", module.normalizeGameDirectory("C:\\\\\\"))
        assertEquals("/storage/emulated/0/eden ", module.normalizeGameDirectory("/storage/emulated/0/eden ///"))
    }

    @Test
    fun launchesAnyMinoriTitleWithStandardExtrasAndNoTitleSpecificData() {
        // 已知前缀、体验版前缀、未收录前缀：主 App 都按同一协议交给宿主解析。
        listOf("eden_main" to 0xAA, "yorino_bugbug" to 0x00, "unreleased" to 0x55).forEach { (prefix, xorKey) ->
            val dir = temporaryFolder.newFolder("game_$prefix")
            listOf("scr.paz", "bg.paz", "sys.paz").forEach { name ->
                dir.resolve(name).writeBytes(syntheticV1Paz(prefix, xorKey, indexSize = 64, bodyBytes = 64))
            }
            assertNull(MinoriExternalEngineModule.validateGameDirectoryForLaunch(dir.path))

            val spec = MinoriExternalEngineModule.buildLaunchIntentSpec(request(dir.path, title = prefix), "ja")
            assertEquals("com.tyranor.next.minori.action.RUN", spec.action)
            assertEquals("com.tyranor.next.minori", spec.packageName)
            assertEquals("com.tyranor.next.minori.MinoriLaunchActivity", spec.launchActivity)
            assertEquals(
                setOf(
                    "PROTOCOL_VERSION", "ENGINE", "GAME_ID", "GAME_NAME", "GAME_DIR", "SETTINGS_JSON", "LOCALE",
                ).map { "com.tyranor.next.extra.$it" }.toSet() +
                    setOf("GAME_DIR", "LANGUAGE").map { "com.tyranor.next.minori.extra.$it" },
                spec.extras.keys,
            )
            assertEquals(1, spec.extras["com.tyranor.next.extra.PROTOCOL_VERSION"])
            assertEquals("minori", spec.extras["com.tyranor.next.extra.ENGINE"])
            assertEquals(dir.path, spec.extras["com.tyranor.next.extra.GAME_ID"])
            assertEquals(prefix, spec.extras["com.tyranor.next.extra.GAME_NAME"])
            assertEquals(dir.canonicalFile.path, spec.extras["com.tyranor.next.extra.GAME_DIR"])
            assertEquals("ja", spec.extras["com.tyranor.next.extra.LOCALE"])
            assertEquals(dir.canonicalFile.path, spec.extras["com.tyranor.next.minori.extra.GAME_DIR"])
            assertEquals("auto", spec.extras["com.tyranor.next.minori.extra.LANGUAGE"])
        }
    }

    @Test
    fun settingsJsonSendsOnlyLanguageByDefaultAndEveryExplicitField() {
        val dir = temporaryFolder.newFolder("settings")
        fun json(settings: MinoriSettings): JSONObject {
            val extras = MinoriExternalEngineModule.buildLaunchIntentSpec(request(dir.path), "zh-CN", settings).extras
            val parsed = JSONObject(extras.getValue("com.tyranor.next.extra.SETTINGS_JSON") as String)
            // 旧宿主读取的语言 extra 与 JSON 保持一致。
            assertEquals(parsed.getString("gameLanguage"), extras["com.tyranor.next.minori.extra.LANGUAGE"])
            return parsed
        }

        // 未设置的字段不下发，宿主沿用游戏内的现值。
        val defaults = json(MinoriSettings())
        assertEquals(1, defaults.length())
        assertEquals("auto", defaults.getString("gameLanguage"))

        val full = json(
            MinoriSettings(
                gameLanguage = "ja", textSpeed = 0, readTextSpeed = 100, autoSpeed = 40,
                bgmVolume = 0, voiceVolume = 70, seVolume = 100, stopVoiceOnAdvance = false,
                screenEffects = true, spriteAnimation = false, quickBar = false,
            ),
        )
        assertEquals(11, full.length())
        assertEquals("ja", full.getString("gameLanguage"))
        assertEquals(0, full.getInt("textSpeed"))
        assertEquals(100, full.getInt("readTextSpeed"))
        assertEquals(0, full.getInt("bgmVolume"))
        assertFalse(full.getBoolean("quickBar"))
    }

    @Test
    fun overridesRoundTripThroughGameStorageAndFollowGlobalPerField() {
        val overrides = JSONObject(
            """{"gameLanguage":"zh-CN","textSpeed":80,"bgmVolume":250,"quickBar":false,"seVolume":null}""",
        )
        val blob = JSONObject().put(GameOverridePartitions.KEY_MINORI_SETTINGS, overrides)
        val reassembled = GameOverridePartitions.assemble(GameOverridePartitions.split("game", blob, 1L))
        val global = MinoriSettings.Defaults.copy(textSpeed = 10, seVolume = 30, quickBar = true)
        val resolved = PerGameSettingsStore.toMinoriOverride(reassembled).withFallback(global)

        assertEquals("zh-CN", resolved.gameLanguage)
        assertEquals(80, resolved.textSpeed)
        assertEquals(100, resolved.bgmVolume)
        assertEquals(30, resolved.seVolume)
        assertEquals(false, resolved.quickBar)
        assertNull(resolved.voiceVolume)
        assertEquals(0, MinoriSettings().toJson().length())
    }

    @Test
    fun corruptedAndUnknownStoredValuesAreIgnored() {
        assertEquals(MinoriSettings(), MinoriSettings.fromStoredJson("{broken"))
        assertEquals(
            MinoriSettings(autoSpeed = 0),
            MinoriSettings.fromStoredJson("""{"gameLanguage":"fr","textSpeed":"fast","autoSpeed":-5,"quickBar":"no"}"""),
        )
        assertEquals(MinoriSettings.Defaults, MinoriSettings.fromStoredJson(null).withFallback(MinoriSettings.Defaults))
    }

    @Test
    fun rejectsInvalidLaunchDirectories() {
        val regularFile = temporaryFolder.newFile("not_a_dir.paz")
        listOf(
            "",
            regularFile.path,
            temporaryFolder.root.resolve("does_not_exist").path,
            "/storage/emulated/0/Android/data/foo",
        ).forEach { path ->
            assertEquals(
                ExternalEngineErrorCode.INVALID_GAME_PATH,
                MinoriExternalEngineModule.validateGameDirectoryForLaunch(path)?.error,
            )
        }
    }

    @Test
    fun trimsAndTruncatesGameName() {
        val dir = temporaryFolder.newFolder("titles")
        val long = MinoriExternalEngineModule.buildLaunchIntentSpec(
            request("${dir.path}/", "  ${"e".repeat(250)}  "), "zh-CN",
        )
        assertEquals("e".repeat(200), long.extras["com.tyranor.next.extra.GAME_NAME"])
        assertEquals(dir.canonicalFile.path, long.extras["com.tyranor.next.extra.GAME_DIR"])
    }

    private fun request(path: String, title: String = "") = ExternalEngineLaunchRequest(
        game = ScanGame(
            title = title,
            uri = path,
            engine = EngineType.MINORI,
            launchTarget = EngineScanner.LAUNCH_TARGET_GAME_DIR,
            externalModuleAlias = MinoriExternalEngineModule.defaultAlias,
        ),
        gameDirectoryPath = path,
    )

    private fun syntheticV1Paz(prefix: String, xorKey: Int, indexSize: Int, bodyBytes: Int): ByteArray {
        val header = ByteArray(36)
        val prefixBytes = prefix.toByteArray(Charsets.US_ASCII)
        System.arraycopy(prefixBytes, 0, header, 0, minOf(prefixBytes.size, 31))
        header[32] = (indexSize and 0xFF).toByte()
        header[33] = ((indexSize ushr 8) and 0xFF).toByte()
        header[34] = ((indexSize ushr 16) and 0xFF).toByte()
        header[35] = ((indexSize ushr 24) and 0xFF).toByte()
        for (i in header.indices) {
            header[i] = ((header[i].toInt() and 0xFF) xor xorKey).toByte()
        }
        return header + ByteArray(bodyBytes)
    }
}
