package com.tyranor.next.core.settings

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * YU-RIS 外置宿主设置的键 / 默认值 / 覆盖解析 / 三级合并回归。
 * 键名同时锚定全局 prefs（EngineSettingsStore）与单游戏覆盖键（PerGameSettingsStore）。
 */
class YurisSettingsKeysTest {

    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun perGameKeysShareGlobalLiterals() {
        val pairs = listOf(
            EngineSettingsStore.KEY_YURIS_FPS to PerGameSettingsStore.F_YURIS_FPS,
            EngineSettingsStore.KEY_YURIS_BACKEND to PerGameSettingsStore.F_YURIS_BACKEND,
            EngineSettingsStore.KEY_YURIS_GPU_BACKEND to PerGameSettingsStore.F_YURIS_GPU_BACKEND,
            EngineSettingsStore.KEY_YURIS_MOVIE_BACKEND to PerGameSettingsStore.F_YURIS_MOVIE_BACKEND,
            EngineSettingsStore.KEY_YURIS_SAVE_CODEC to PerGameSettingsStore.F_YURIS_SAVE_CODEC,
            EngineSettingsStore.KEY_YURIS_PATCH to PerGameSettingsStore.F_YURIS_PATCH,
            EngineSettingsStore.KEY_YURIS_FONT_FILE to PerGameSettingsStore.F_YURIS_FONT_FILE,
            EngineSettingsStore.KEY_YURIS_COMPAT_MODE to PerGameSettingsStore.F_YURIS_COMPAT_MODE,
            EngineSettingsStore.KEY_YURIS_FONT_LOCK to PerGameSettingsStore.F_YURIS_FONT_LOCK,
            EngineSettingsStore.KEY_YURIS_SHOW_FPS to PerGameSettingsStore.F_YURIS_SHOW_FPS,
            EngineSettingsStore.KEY_YURIS_SHOW_VERSION to PerGameSettingsStore.F_YURIS_SHOW_VERSION,
            EngineSettingsStore.KEY_YURIS_BILINEAR_SCALE to PerGameSettingsStore.F_YURIS_BILINEAR_SCALE,
            EngineSettingsStore.KEY_YURIS_FONT_FALLBACK to PerGameSettingsStore.F_YURIS_FONT_FALLBACK,
            EngineSettingsStore.KEY_YURIS_PREFETCH to PerGameSettingsStore.F_YURIS_PREFETCH,
            EngineSettingsStore.KEY_YURIS_SNAPSHOT_DEFER to PerGameSettingsStore.F_YURIS_SNAPSHOT_DEFER,
            EngineSettingsStore.KEY_YURIS_DEBUG_LOG to PerGameSettingsStore.F_YURIS_DEBUG_LOG,
            EngineSettingsStore.KEY_YURIS_MOUSE_MODE to PerGameSettingsStore.F_YURIS_MOUSE_MODE,
            EngineSettingsStore.KEY_YURIS_AUDIO to PerGameSettingsStore.F_YURIS_AUDIO,
        )
        pairs.forEach { (global, perGame) -> assertEquals(global, perGame) }
        pairs.forEach { (global, _) -> assertTrue(global, global.startsWith("yuris_")) }
        assertEquals(18, pairs.map { it.first }.toSet().size)
    }

    @Test
    fun defaultsMatchFrozenContract() {
        val d = EngineSettingsStore.Yuris()
        assertEquals(60, d.fps)
        assertEquals("wgpu", d.backend)
        assertEquals("auto", d.gpuBackend)
        assertEquals("auto", d.movieBackend)
        assertEquals("auto", d.saveCodec)
        assertEquals("auto", d.patch)
        assertEquals("auto", d.compatMode)
        assertTrue(d.fontLock)
        assertEquals("", d.fontFile)
        assertTrue(d.showFps)
        assertTrue(d.showVersion)
        assertTrue(d.bilinearScale)
        assertFalse(d.fontFallback)
        assertFalse(d.prefetch)
        assertFalse(d.snapshotDefer)
        assertFalse(d.debugLog)
        assertFalse(d.mouseMode)
        assertTrue(d.audio)
    }

    @Test
    fun allowListsAndNormalizersEnforceFrozenContract() {
        assertEquals(listOf("wgpu", "soft"), EngineSettingsStore.YURIS_BACKENDS.toList())
        assertEquals(listOf("auto", "gles", "vulkan"), EngineSettingsStore.YURIS_GPU_BACKENDS.toList())
        assertEquals(listOf("auto", "media", "ffmpeg", "builtin"), EngineSettingsStore.YURIS_MOVIE_BACKENDS.toList())
        assertEquals(listOf("auto", "zlib", "snappy"), EngineSettingsStore.YURIS_SAVE_CODECS.toList())
        assertEquals(
            listOf("auto", "original", "gbk", "big5", "cp949", "cp1252", "tunnel", "utf8"),
            EngineSettingsStore.YURIS_PATCHES.toList(),
        )
        assertEquals(listOf("auto", "strict", "loose"), EngineSettingsStore.YURIS_COMPAT_MODES.toList())
        assertEquals(30..120, EngineSettingsStore.YURIS_FPS_RANGE)

        assertEquals("soft", EngineSettingsStore.normalizeYurisBackend(" SOFT "))
        assertEquals("wgpu", EngineSettingsStore.normalizeYurisBackend("metal"))
        assertEquals("vulkan", EngineSettingsStore.normalizeYurisGpuBackend(" Vulkan "))
        assertEquals("auto", EngineSettingsStore.normalizeYurisGpuBackend("dx12"))
        assertEquals("auto", EngineSettingsStore.normalizeYurisMovieBackend(" EXTERNAL "))
        assertEquals("media", EngineSettingsStore.normalizeYurisMovieBackend(" MEDIA "))
        assertEquals("ffmpeg", EngineSettingsStore.normalizeYurisMovieBackend("ffmpeg"))
        assertEquals("snappy", EngineSettingsStore.normalizeYurisSaveCodec(" SNAPPY "))
        assertEquals("auto", EngineSettingsStore.normalizeYurisSaveCodec("lz4"))
        assertEquals("gbk", EngineSettingsStore.normalizeYurisPatch(" GBK "))
        assertEquals("utf8", EngineSettingsStore.normalizeYurisPatch(" UTF8 "))
        assertEquals("auto", EngineSettingsStore.normalizeYurisPatch("euc-jp"))
        assertEquals("strict", EngineSettingsStore.normalizeYurisCompatMode(" STRICT "))
        assertEquals("loose", EngineSettingsStore.normalizeYurisCompatMode("loose"))
        assertEquals("auto", EngineSettingsStore.normalizeYurisCompatMode("hard"))
        assertEquals(120, EngineSettingsStore.normalizeYurisFps(120))
        assertEquals(60, EngineSettingsStore.normalizeYurisFps(0))
        assertEquals(60, EngineSettingsStore.normalizeYurisFps(20))
        assertEquals(60, EngineSettingsStore.normalizeYurisFps(null))
        assertEquals("", EngineSettingsStore.normalizeYurisPath("   "))
        assertEquals("/sdcard/fonts/a.ttf", EngineSettingsStore.normalizeYurisPath("  /sdcard/fonts/a.ttf  "))
        val max = EngineSettingsStore.YURIS_FONT_MAX_LENGTH
        val truncated = EngineSettingsStore.normalizeYurisPath("a".repeat(max - 1) + "\uD83D\uDE00")
        assertEquals(max - 1, truncated.length)
        assertFalse(truncated.last().isHighSurrogate())
    }

    @Test
    fun overrideParsingAndMergeFollowGlobalForMissingFields() {
        val global = EngineSettingsStore.Yuris(
            fps = 90,
            backend = "soft",
            patch = "original",
            showFps = true,
            showVersion = true,
            audio = false,
        )
        val override = PerGameSettingsStore.toYurisOverride(
            JSONObject()
                .put(PerGameSettingsStore.F_YURIS_FPS, " 120 ")
                .put(PerGameSettingsStore.F_YURIS_BACKEND, " WGPU ")
                .put(PerGameSettingsStore.F_YURIS_PATCH, " GBK ")
                .put(PerGameSettingsStore.F_YURIS_FONT_FILE, "  /sdcard/game.ttf  ")
                .put(PerGameSettingsStore.F_YURIS_COMPAT_MODE, " LOOSE ")
                .put(PerGameSettingsStore.F_YURIS_FONT_LOCK, false)
                .put(PerGameSettingsStore.F_YURIS_SHOW_FPS, false)
                .put(PerGameSettingsStore.F_YURIS_SHOW_VERSION, false),
        )
        assertTrue(override != null)
        val merged = EffectiveEngineSettings.mergeYuris(global, override)
        assertEquals(120, merged.fps)
        assertEquals("wgpu", merged.backend)
        assertEquals("gbk", merged.patch)
        assertEquals("/sdcard/game.ttf", merged.fontFile)
        assertEquals("loose", merged.compatMode)
        assertFalse(merged.fontLock)
        assertFalse(merged.showFps)
        assertFalse(merged.showVersion)
        // 未覆盖的字段继续跟随全局
        assertFalse(merged.audio)
        assertEquals(global.bilinearScale, merged.bilinearScale)
    }

    @Test
    fun nullOverrideFallsBackToGlobal() {
        val global = EngineSettingsStore.Yuris(fps = 75, backend = "soft", patch = "big5")
        assertEquals(global, EffectiveEngineSettings.mergeYuris(global, null))
        assertNull(PerGameSettingsStore.toYurisOverride(null))

        // 字体三态：空串 = 显式未选择（不落回全局），null = 跟随全局。
        val builtin = PerGameSettingsStore.toYurisOverride(
            JSONObject().put(PerGameSettingsStore.F_YURIS_FONT_FILE, ""),
        )
        assertEquals("", EffectiveEngineSettings.mergeYuris(global, builtin).fontFile)
        val follow = PerGameSettingsStore.toYurisOverride(
            JSONObject().put(PerGameSettingsStore.F_YURIS_FPS, "90"),
        )
        assertNull(follow?.fontFile)
        assertEquals(global.fontFile, EffectiveEngineSettings.mergeYuris(global, follow).fontFile)

        val invalid = PerGameSettingsStore.toYurisOverride(
            JSONObject()
                .put(PerGameSettingsStore.F_YURIS_FPS, "999")
                .put(PerGameSettingsStore.F_YURIS_BACKEND, "metal")
                .put(PerGameSettingsStore.F_YURIS_PATCH, "euc-jp"),
        )
        val merged = EffectiveEngineSettings.mergeYuris(global, invalid)
        assertEquals(75, merged.fps)
        assertEquals("soft", merged.backend)
        assertEquals("big5", merged.patch)
    }

    @Test
    fun legacyPrivateFontPathsAreSanitizedToNoFont() {
        val filesDir = temporary.newFolder("files")
        val fonts = java.io.File(filesDir, "fonts").apply { mkdirs() }
        val legacy = java.io.File(fonts, "simsun.ttc").absolutePath
        assertEquals("", EngineSettingsStore.sanitizeYurisFontPath(fonts, legacy))
        assertEquals("", EngineSettingsStore.sanitizeYurisFontPath(fonts, "  "))
        assertNull(EngineSettingsStore.sanitizeYurisFontPath(fonts, null))
        val shared = "/storage/emulated/0/krkr/simsun.ttc"
        assertEquals(shared, EngineSettingsStore.sanitizeYurisFontPath(fonts, shared))
    }
}
