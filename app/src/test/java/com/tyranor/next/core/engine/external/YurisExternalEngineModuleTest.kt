package com.tyranor.next.core.engine.external

import com.tyranor.next.R
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.settings.EngineSettingsStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class YurisExternalEngineModuleTest {
    @Test
    fun registeredAsTheExternalModuleForYuris() {
        assertSame(YurisExternalEngineModule, ExternalEngineModuleRegistry.moduleForEngine(EngineType.YURIS))
        assertSame(YurisExternalEngineModule, ExternalEngineModuleRegistry.resolveModule(EngineType.YURIS))
        assertSame(YurisExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("internal.yuris"))
        assertSame(YurisExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias("external.yuris"))
        assertSame(YurisExternalEngineModule, ExternalEngineModuleRegistry.moduleForAlias(YurisHostContract.PACKAGE))
        assertTrue(ExternalEngineModuleRegistry.isExternalEngine(EngineType.YURIS))
    }

    @Test
    fun protocolConstantsMatchFrozenContract() {
        assertEquals("yuris", YurisExternalEngineModule.id)
        assertEquals("YU-RIS", YurisExternalEngineModule.displayName)
        assertEquals("com.tyranor.next.yuris", YurisExternalEngineModule.packageName)
        assertEquals("com.tyranor.next.yuris.action.RUN", YurisExternalEngineModule.action)
        assertEquals("internal.yuris", YurisExternalEngineModule.defaultAlias)
        assertEquals(setOf("external.yuris"), YurisExternalEngineModule.supportedAliases)
        // 4 = 协议最低要求（内核 v0.5.5 起才有 movie_backend 与翻译导出），
        // 不是宿主当前版本：宿主发版递增自己的 versionCode，这里只在契约破坏时改。
        assertEquals(4, YurisHostContract.VERSION_CODE)
        assertEquals(4L, YurisExternalEngineModule.minimumVersionCode)
        assertEquals(
            ExternalEngineReleaseSource("SIRENA-Core/Tyranor-Next-YU-RIS", "yuris-host-"),
            YurisExternalEngineModule.updateSource,
        )
        assertEquals(
            "https://github.com/SIRENA-Core/Tyranor-Next-YU-RIS/releases/latest/download/Tyranor-Next-YU-RIS.apk",
            YurisExternalEngineModule.installUrl,
        )
        listOf(
            YurisHostContract.ACTION_RUN,
            YurisHostContract.EXTRA_GAME_DIR,
            YurisHostContract.EXTRA_TITLE,
            YurisHostContract.EXTRA_SETTINGS,
        ).forEach { assertTrue(it, it.startsWith(YurisHostContract.PACKAGE + ".")) }
        assertTrue(YurisExternalEngineModule.requiresGameDirectoryPath)
        assertFalse(YurisExternalEngineModule.launchEntryIsFile)
    }

    @Test
    fun settingsJsonCarriesEngineDefaultsWhenNothingIsResolved() {
        val json = JSONObject(YurisExternalEngineModule.buildSettingsJson(null))
        assertEquals(
            setOf(
                "fps", "backend", "gpu_backend", "movie_backend", "save_codec", "patch",
                "font_file", "translate", "show_fps", "show_version",
                "bilinear_scale", "font_fallback", "prefetch", "snapshot_defer",
                "debug_log", "mouse_mode", "audio",
            ),
            json.keys().asSequence().toSet(),
        )
        assertEquals(60, json.getInt("fps"))
        assertEquals("wgpu", json.getString("backend"))
        assertEquals("auto", json.getString("gpu_backend"))
        assertEquals("auto", json.getString("movie_backend"))
        assertEquals("auto", json.getString("save_codec"))
        assertEquals("auto", json.getString("patch"))
        assertEquals("", json.getString("font_file"))
        assertEquals("", json.getString("translate"))
        assertTrue(json.getBoolean("show_fps"))
        assertTrue(json.getBoolean("show_version"))
        assertTrue(json.getBoolean("bilinear_scale"))
        assertFalse(json.getBoolean("font_fallback"))
        assertFalse(json.getBoolean("prefetch"))
        assertFalse(json.getBoolean("snapshot_defer"))
        assertFalse(json.getBoolean("debug_log"))
        assertFalse(json.getBoolean("mouse_mode"))
        assertTrue(json.getBoolean("audio"))
    }

    @Test
    fun settingsJsonReflectsResolvedSettingsAndNormalizesInvalidValues() {
        val json = JSONObject(
            YurisExternalEngineModule.buildSettingsJson(
                EngineSettingsStore.Yuris(
                    fps = 120,
                    backend = " SOFT ",
                    gpuBackend = " VULKAN ",
                    movieBackend = " FFMPEG ",
                    saveCodec = " SNAPPY ",
                    patch = " GBK ",
                    fontFile = "  /sdcard/fonts/msgothic.ttc  ",
                    translate = true,
                    translateFile = "  /sdcard/translate.json  ",
                    showFps = true,
                    showVersion = true,
                    bilinearScale = false,
                    fontFallback = true,
                    prefetch = true,
                    snapshotDefer = true,
                    debugLog = true,
                    mouseMode = true,
                    audio = false,
                ),
            ),
        )
        assertEquals(120, json.getInt("fps"))
        assertEquals("soft", json.getString("backend"))
        assertEquals("vulkan", json.getString("gpu_backend"))
        assertEquals("ffmpeg", json.getString("movie_backend"))
        assertEquals("snappy", json.getString("save_codec"))
        assertEquals("gbk", json.getString("patch"))
        assertEquals("/sdcard/fonts/msgothic.ttc", json.getString("font_file"))
        assertEquals("/sdcard/translate.json", json.getString("translate"))
        assertTrue(json.getBoolean("show_fps"))
        assertTrue(json.getBoolean("show_version"))
        assertFalse(json.getBoolean("bilinear_scale"))
        assertTrue(json.getBoolean("font_fallback"))
        assertTrue(json.getBoolean("prefetch"))
        assertTrue(json.getBoolean("snapshot_defer"))
        assertTrue(json.getBoolean("debug_log"))
        assertTrue(json.getBoolean("mouse_mode"))
        assertFalse(json.getBoolean("audio"))

        val clamped = JSONObject(
            YurisExternalEngineModule.buildSettingsJson(
                EngineSettingsStore.Yuris(
                    fps = 999,
                    backend = "metal",
                    gpuBackend = "dx12",
                    movieBackend = "ffmpeg",
                    saveCodec = "lz4",
                    patch = "euc-jp",
                ),
            ),
        )
        assertEquals(60, clamped.getInt("fps"))
        assertEquals("wgpu", clamped.getString("backend"))
        assertEquals("auto", clamped.getString("gpu_backend"))
        assertEquals("ffmpeg", clamped.getString("movie_backend"))
        assertEquals("auto", clamped.getString("save_codec"))
        assertEquals("auto", clamped.getString("patch"))
    }

    @Test
    fun validatesAbsoluteDirectoryAndResolvesFolderAndTitle() {
        // 用宿主文件系统的绝对路径，保证 JVM 测试在 Windows / Linux 上都能验证 isAbsolute。
        val absoluteDir = java.io.File("build/tmp/Game").absolutePath
        assertNull(YurisExternalEngineModule.validateGameDirectoryPath(absoluteDir))
        assertEquals(
            ExternalEngineErrorCode.INVALID_GAME_PATH,
            YurisExternalEngineModule.validateGameDirectoryPath("relative/path")?.error,
        )
        assertEquals(
            ExternalEngineErrorCode.INVALID_GAME_PATH,
            YurisExternalEngineModule.validateGameDirectoryPath("   ")?.error,
        )

        val request = ExternalEngineLaunchRequest(
            game = ScanGame(
                title = "",
                uri = "file://$absoluteDir",
                engine = EngineType.YURIS,
                launchTarget = "DIR",
            ),
            gameDirectoryPath = " $absoluteDir/ ",
        )
        val folder = YurisExternalEngineModule.resolveLaunchFolder(request)
        assertEquals(absoluteDir, folder)
        assertEquals("Game", YurisExternalEngineModule.resolveLaunchTitle(request, folder))

        val explicitTitleRequest = request.copy(game = request.game.copy(title = "ゆりす"))
        assertEquals("ゆりす", YurisExternalEngineModule.resolveLaunchTitle(explicitTitleRequest, folder))
    }

    @Test
    fun minimumVersionCodeIsWiredThroughLauncherCheck() {
        // 与 ShiinaRio 测试同款接线断言：模块级 minimumVersionCode 真的被启动校验消费。
        // 4 = 协议最低要求（内核 v0.5.5 起才有 movie_backend 与翻译导出），低于它必须判过期。
        assertEquals(
            ExternalEngineErrorCode.PACKAGE_OUTDATED,
            ExternalEngineLauncher.versionCodeError(3L, YurisExternalEngineModule),
        )
        assertNull(ExternalEngineLauncher.versionCodeError(4L, YurisExternalEngineModule))
    }

    @Test
    fun stagingNothingIsAllowedToLaunch() {
        assertNull(
            YurisExternalEngineModule.stageHostFiles(
                java.io.File("build/tmp/Game").absolutePath,
                EngineSettingsStore.Yuris(fontFile = "", translateFile = ""),
            ),
        )
        // 开了翻译但没有文件：设置层不会出现这种组合（UI 导入即开启），
        // 这里仍要求它不炸、照常放行，与 mergeYuris 的清零语义一致。
        assertNull(
            YurisExternalEngineModule.stageHostFiles(
                java.io.File("build/tmp/Game").absolutePath,
                EngineSettingsStore.Yuris(translate = true, translateFile = ""),
            ),
        )
    }

    @Test
    fun missingFontFileAbortsLaunchAsPrepareFailed() {
        val gameDir = tempDir("font-fail")
        val result = YurisExternalEngineModule.stageHostFiles(
            gameDir,
            EngineSettingsStore.Yuris(fontFile = java.io.File(gameDir, "ghost.ttf").absolutePath),
        )
        assertEquals(ExternalEngineErrorCode.PREPARE_FAILED, result?.error)
        assertEquals(R.string.engine_settings_yuris_font_prepare_failed, result?.messageRes)
    }

    @Test
    fun missingTranslateFileAbortsLaunchAsPrepareFailed() {
        val gameDir = tempDir("translate-fail")
        val result = YurisExternalEngineModule.stageHostFiles(
            gameDir,
            EngineSettingsStore.Yuris(translate = true, translateFile = java.io.File(gameDir, "ghost.json").absolutePath),
        )
        assertEquals(ExternalEngineErrorCode.PREPARE_FAILED, result?.error)
        assertEquals(R.string.engine_settings_yuris_translate_prepare_failed, result?.messageRes)
    }

    /** TemporaryFolder 规则按字段声明，这里用 build/tmp 下的独立目录保持同类测试的轻量写法。 */
    private fun tempDir(name: String): String =
        java.io.File("build/tmp/yuris-module-test/$name").apply { mkdirs() }.absolutePath
}
