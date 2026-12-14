package com.tyranor.next.core.settings

import com.tyranor.next.core.game.storage.GameOverrideEntity
import com.tyranor.next.core.game.storage.GameOverridePartitions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 单游戏设置页现在用一次 `load` 得到的快照逐字段取值（`strFrom` / `boolFrom` /
 * `graphicsOverrideFrom` / `winlatorModeFrom` / `onsOverrideFrom`），不再每字段各读一次库。
 *
 * 这里守住「新的快照取值」与「原来的逐字段读取」等价：原 `getStr`/`getBool` 是
 * `load()` 之后 `overrideStr`/`overrideBool`，而 `load()` 每次都从分区行重新 `assemble`
 * 一遍 JSON。因此下列断言对同一行比较「每次重新 assemble 后逐字段取值」（原路径）与
 * 「一次 assemble 的快照逐字段取值」（新路径），逐字段相等。
 */
class PerGameSettingsSnapshotTest {

    /** 页面会读的全部键：字符串与布尔两种口径都按同一批键比较（另一种口径自然为 null）。 */
    private val snapshotKeys: List<String> = listOf(
        PerGameSettingsStore.F_SYSTEMNNN_FULLSCREEN,
        PerGameSettingsStore.F_SYSTEMNNN_READING_SIZE,
        PerGameSettingsStore.F_SYSTEMNNN_EXE_ANALYSIS,
        PerGameSettingsStore.F_SYSTEMNNN_DEBUG_MODE,
        PerGameSettingsStore.F_ENGINE_VERSION,
        PerGameSettingsStore.F_ENGINE_KERNEL,
        PerGameSettingsStore.F_SCOPED_SAVE_DIR,
        PerGameSettingsStore.F_SKIP_STARTUP_DIALOGS,
        PerGameSettingsStore.F_PATCH_OVERLAY_MODE,
        PerGameSettingsStore.F_DEFAULT_FONT,
        PerGameSettingsStore.F_FORCE_DEFAULT_FONT,
        PerGameSettingsStore.F_ART_KERNEL,
        PerGameSettingsStore.F_ART_VERSION,
        PerGameSettingsStore.F_ART_PATCH,
        PerGameSettingsStore.F_ART_RESOLUTION,
        PerGameSettingsStore.F_ART_SIDE_CUT,
        PerGameSettingsStore.F_ART_SURFACE_CACHE_SIZE,
        PerGameSettingsStore.F_ART_FONT_CACHE_SIZE,
        PerGameSettingsStore.F_ART_POWER_SAVING,
        PerGameSettingsStore.F_RENPY_VERSION,
        PerGameSettingsStore.F_SIGLUS_LANGUAGE,
        PerGameSettingsStore.F_FB_NLS,
        PerGameSettingsStore.F_FVP_NLS,
        PerGameSettingsStore.F_ETHORNELL_NLS,
        PerGameSettingsStore.F_ETHORNELL_FONT,
        PerGameSettingsStore.F_CMVS_FONT,
        PerGameSettingsStore.F_CMVS_PROFILE,
        PerGameSettingsStore.F_FVP_SYSTEM_FONT,
        PerGameSettingsStore.F_FVP_TEXT_HIDPI,
        PerGameSettingsStore.F_PPSSPP_VERSION,
        PerGameSettingsStore.F_WEB_SHELL_PORT,
        PerGameSettingsStore.F_FVP_FONT,
        PerGameSettingsStore.F_XSYS35_SCOPED_SAVE_DIR,
        PerGameSettingsStore.F_XSYS35_RENDERER,
        PerGameSettingsStore.F_XSYS35_INTEGER_SCALE,
        PerGameSettingsStore.F_XSYS35_MUTE_UNFOCUS,
        PerGameSettingsStore.F_XSYS4_SCOPED_SAVE_DIR,
        PerGameSettingsStore.F_XSYS4_ENCODING,
        PerGameSettingsStore.F_XSYS4_FONT_GOTHIC_PATH,
        PerGameSettingsStore.F_XSYS4_FONT_MINCHO_PATH,
        PerGameSettingsStore.F_XSYS4_JOYPAD,
        PerGameSettingsStore.F_XSYS4_MSGSKIP_DELAY,
        PerGameSettingsStore.F_WINLATOR_CONTAINER_ID,
        PerGameSettingsStore.F_WINLATOR_CONTAINER_NAME,
        PerGameSettingsStore.F_WINLATOR_GRAPHICS_DRIVER,
        PerGameSettingsStore.F_WINLATOR_DXWRAPPER,
        PerGameSettingsStore.F_WINLATOR_SCREEN_SIZE,
        PerGameSettingsStore.F_WINLATOR_LC_ALL,
        PerGameSettingsStore.F_WINLATOR_TZ,
        PerGameSettingsStore.F_WINLATOR_BOX64_PRESET,
        PerGameSettingsStore.F_WINLATOR_SAVE,
        PerGameSettingsStore.F_TY_EXTERNAL,
        PerGameSettingsStore.F_TY_SCOPED,
        PerGameSettingsStore.F_RPG_MAKER_MOD_ENABLED,
        PerGameSettingsStore.F_RPG_LEGACY_RENDERER,
        PerGameSettingsStore.F_RPG_SAVE_INTEROP,
        PerGameSettingsStore.F_RPG_MV_VERSION,
        PerGameSettingsStore.F_RPG_MZ_VERSION,
        PerGameSettingsStore.F_RPG_EFFEKSEER_MODE,
        PerGameSettingsStore.F_RPG_AUDIO_STREAMING,
        PerGameSettingsStore.F_INPUT_PAD_ENABLED,
        PerGameSettingsStore.F_INPUT_GAMEPAD_ENABLED,
        PerGameSettingsStore.F_RPG_USE_RUBY18,
        PerGameSettingsStore.F_RPG_CHEATS,
        PerGameSettingsStore.F_RENPY_HW_VIDEO,
        PerGameSettingsStore.F_RUFFLE_BACKEND,
        PerGameSettingsStore.F_IMPACTO_LOG_LEVEL,
        PerGameSettingsStore.F_EASYRPG_ENCODING,
        PerGameSettingsStore.F_YURIS_FPS,
        PerGameSettingsStore.F_YURIS_FONT_FILE,
        PerGameSettingsStore.F_YURIS_COMPAT_MODE,
        PerGameSettingsStore.F_YURIS_FONT_LOCK,
    ) + PerGameSettingsStore.KR_FIELDS

    @Test
    fun emptyRowReadsAsFollowGlobal() {
        val snapshot = GameOverridePartitions.assemble(row())

        snapshotKeys.forEach { key ->
            assertNull("str $key", PerGameSettingsStore.strFrom(snapshot, key))
            assertNull("bool $key", PerGameSettingsStore.boolFrom(snapshot, key))
        }
        assertEquals(PerGameSettingsStore.WINLATOR_MODE_GLOBAL, PerGameSettingsStore.winlatorModeFrom(snapshot))
        assertNull(PerGameSettingsStore.onsOverrideFrom(snapshot))
        assertNull(PerGameSettingsStore.toRenPyOverride(snapshot))
        assertNull(PerGameSettingsStore.toRpgMakerOverride(snapshot))
        GraphicsFamily.entries.forEach { family ->
            assertEquals(GraphicsOverride(), PerGameSettingsStore.graphicsOverrideFrom(snapshot, family))
        }
    }

    @Test
    fun system4AdvancedOverridesAreReadFromTheSettingsSnapshot() {
        val advanced = Xs4AdvancedSettings(
            gothicIndex = 2,
            fontScale = 1.25f,
            proportional = false,
            saveFormat = "json",
            messageDelay = 0,
            echoMessage = true,
        )
        val blob = JSONObject().put(PerGameSettingsStore.XSYS4_ADVANCED_KEY, advanced.encode())
        val snapshot = GameOverridePartitions.assemble(GameOverridePartitions.split("game", blob, updatedAt = 1L))

        assertEquals(advanced, PerGameSettingsStore.xs4AdvancedFrom(snapshot))
        assertEquals(Xs4AdvancedSettings(), PerGameSettingsStore.xs4AdvancedFrom(JSONObject()))
    }

    @Test
    fun snapshotMatchesPerFieldAssemblyForEveryField() {
        assertSameReads(row())
        assertSameReads(fullyPopulatedRow())
        assertSameReads(row(tyrano = JSONObject().put(PerGameSettingsStore.F_ENGINE_VERSION, "1.3.4").toString()))
        assertSameReads(row(kr = JSONObject().put(PerGameSettingsStore.F_RENDERER, "software").toString()))
        assertSameReads(row(ons = JSONObject().put(PerGameSettingsStore.ONS_KEY, JSONObject().put("encoding", "utf8")).toString()))
        assertSameReads(
            row(
                tyrano = JSONObject()
                    .put(PerGameSettingsStore.F_WINLATOR_MODE, PerGameSettingsStore.WINLATOR_MODE_CUSTOM)
                    .toString(),
            ),
        )
    }

    @Test
    fun jsonNullReadsAsFollowGlobalLikeAMissingKey() {
        val blob = JSONObject()
            .put(PerGameSettingsStore.F_RENDERER, JSONObject.NULL)
            .put(PerGameSettingsStore.F_OGL_ACCURATE_RENDER, JSONObject.NULL)
        val snapshot = GameOverridePartitions.assemble(row(tyrano = blob.toString()))

        assertNull(PerGameSettingsStore.strFrom(snapshot, PerGameSettingsStore.F_RENDERER))
        assertNull(PerGameSettingsStore.boolFrom(snapshot, PerGameSettingsStore.F_OGL_ACCURATE_RENDER))
        assertEquals(
            overrideStr(GameOverridePartitions.assemble(row(tyrano = blob.toString())), PerGameSettingsStore.F_RENDERER),
            PerGameSettingsStore.strFrom(snapshot, PerGameSettingsStore.F_RENDERER),
        )
    }

    @Test
    fun missingFieldsDoNotLeakFromOtherPartitions() {
        val snapshot = GameOverridePartitions.assemble(
            row(
                tyrano = JSONObject()
                    .put(PerGameSettingsStore.F_SIGLUS_LANGUAGE, "ja")
                    .put(PerGameSettingsStore.F_WEB_SHELL_PORT, "8080")
                    .toString(),
            ),
        )

        assertEquals("ja", PerGameSettingsStore.strFrom(snapshot, PerGameSettingsStore.F_SIGLUS_LANGUAGE))
        assertEquals("8080", PerGameSettingsStore.strFrom(snapshot, PerGameSettingsStore.F_WEB_SHELL_PORT))
        assertNull(PerGameSettingsStore.strFrom(snapshot, PerGameSettingsStore.F_FVP_NLS))
        assertSameReads(
            row(
                tyrano = JSONObject()
                    .put(PerGameSettingsStore.F_SIGLUS_LANGUAGE, "ja")
                    .put(PerGameSettingsStore.F_WEB_SHELL_PORT, "8080")
                    .toString(),
            ),
        )
    }

    @Test
    fun invalidPartitionJsonIsIgnoredByBothPaths() {
        val corrupt = row(kr = "{not json", tyrano = JSONObject().put(PerGameSettingsStore.F_RPG_DEBUG, true).toString())
        val snapshot = GameOverridePartitions.assemble(corrupt)

        assertNull(PerGameSettingsStore.strFrom(snapshot, PerGameSettingsStore.F_ENGINE_KERNEL))
        assertEquals(true, PerGameSettingsStore.boolFrom(snapshot, PerGameSettingsStore.F_RPG_DEBUG))
        assertSameReads(corrupt)
    }

    @Test
    fun winlatorModeInferenceIsUnchangedBySnapshotRead() {
        // 1.61 旧数据的三种判定：显式模式、六个旧参数全空 = 跟随容器、任一当前字段有值 = 自定义
        val rows = listOf(
            row(tyrano = JSONObject().put(PerGameSettingsStore.F_WINLATOR_MODE, "custom").toString()),
            row(
                tyrano = JSONObject()
                    .put(PerGameSettingsStore.F_WINLATOR_GRAPHICS_DRIVER, "")
                    .put(PerGameSettingsStore.F_WINLATOR_DXWRAPPER, "")
                    .put(PerGameSettingsStore.F_WINLATOR_SCREEN_SIZE, "")
                    .put(PerGameSettingsStore.F_WINLATOR_LC_ALL, "")
                    .put(PerGameSettingsStore.F_WINLATOR_TZ, "")
                    .put(PerGameSettingsStore.F_WINLATOR_BOX64_PRESET, "")
                    .toString(),
            ),
            row(tyrano = JSONObject().put(PerGameSettingsStore.F_WINLATOR_TZ, "Asia/Tokyo").toString()),
            row(tyrano = JSONObject().put(PerGameSettingsStore.F_WINLATOR_CONTAINER_NAME, "Box64").toString()),
            row(tyrano = JSONObject().put(PerGameSettingsStore.F_WINLATOR_SAVE, true).toString()),
            row(tyrano = JSONObject().put(PerGameSettingsStore.F_WINLATOR_MODE, "unknown-mode").toString()),
        )

        rows.forEach { row ->
            val snapshot = GameOverridePartitions.assemble(row)
            assertEquals(
                PerGameSettingsStore.inferWinlatorMode(GameOverridePartitions.assemble(row)),
                PerGameSettingsStore.winlatorModeFrom(snapshot),
            )
        }
    }

    /** 对同一行比较「每次重新 assemble 逐字段取值」与「一次 assemble 的快照逐字段取值」。 */
    private fun assertSameReads(row: GameOverrideEntity) {
        val snapshot = GameOverridePartitions.assemble(row)
        snapshotKeys.forEach { key ->
            assertEquals(
                "str $key",
                overrideStr(GameOverridePartitions.assemble(row), key),
                PerGameSettingsStore.strFrom(snapshot, key),
            )
            assertEquals(
                "bool $key",
                overrideBool(GameOverridePartitions.assemble(row), key),
                PerGameSettingsStore.boolFrom(snapshot, key),
            )
        }
        val perField = GameOverridePartitions.assemble(row)
        assertEquals(
            PerGameSettingsStore.toRenPyOverride(perField),
            PerGameSettingsStore.toRenPyOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toRenPy86Override(perField),
            PerGameSettingsStore.toRenPy86Override(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toRpgMakerOverride(perField),
            PerGameSettingsStore.toRpgMakerOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toYurisOverride(perField),
            PerGameSettingsStore.toYurisOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toRuffleOverride(perField),
            PerGameSettingsStore.toRuffleOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toImpactoOverride(perField),
            PerGameSettingsStore.toImpactoOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toEasyRpgOverride(perField),
            PerGameSettingsStore.toEasyRpgOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toGodotOverride(perField),
            PerGameSettingsStore.toGodotOverride(snapshot),
        )
        assertEquals(
            PerGameSettingsStore.toShiinaRioOverride(perField),
            PerGameSettingsStore.toShiinaRioOverride(snapshot),
        )
        GraphicsFamily.entries.forEach { family ->
            assertEquals(
                "graphics $family",
                GraphicsSettingsCodec.readOverride(GameOverridePartitions.assemble(row), family),
                PerGameSettingsStore.graphicsOverrideFrom(snapshot, family),
            )
        }
        assertEquals(
            PerGameSettingsStore.inferWinlatorMode(GameOverridePartitions.assemble(row)),
            PerGameSettingsStore.winlatorModeFrom(snapshot),
        )
        assertEquals(
            (GameOverridePartitions.assemble(row).takeIf { it.has(PerGameSettingsStore.ONS_KEY) }
                ?.optJSONObject(PerGameSettingsStore.ONS_KEY))?.toString(),
            PerGameSettingsStore.onsOverrideFrom(snapshot)?.toString(),
        )
    }

    private fun fullyPopulatedRow(): GameOverrideEntity = row(
        kr = JSONObject()
            .put(PerGameSettingsStore.F_ENGINE_VERSION, "1.3.4")
            .put(PerGameSettingsStore.F_ENGINE_KERNEL, EngineSettingsStore.KERNEL_KIRIKIRI2)
            .put(PerGameSettingsStore.F_SCOPED_SAVE_DIR, true)
            .put(PerGameSettingsStore.F_RENDERER, "software")
            .put(PerGameSettingsStore.F_OGL_ACCURATE_RENDER, "1")
            .put(PerGameSettingsStore.F_FPS_LIMIT, "60")
            .toString(),
        artemis = JSONObject()
            .put(PerGameSettingsStore.F_ART_KERNEL, EngineSettingsStore.ART_KERNEL_CLEAN)
            .put(PerGameSettingsStore.F_ART_RESOLUTION, "1280x720")
            .toString(),
        tyrano = JSONObject()
            .put(PerGameSettingsStore.F_TY_EXTERNAL, true)
            .put(PerGameSettingsStore.F_RPG_DEBUG, false)
            .put(PerGameSettingsStore.F_WINLATOR_MODE, PerGameSettingsStore.WINLATOR_MODE_CONTAINER)
            .put(PerGameSettingsStore.F_WINLATOR_CONTAINER_ID, 7)
            .put(PerGameSettingsStore.F_INPUT_PAD_ENABLED, true)
            .put(PerGameSettingsStore.F_SIGLUS_LANGUAGE, "ja")
            .put(PerGameSettingsStore.F_IMPACTO_LOG_LEVEL, " Info ")
            .toString(),
        renpy = JSONObject()
            .put(PerGameSettingsStore.F_RENPY_VERSION, EngineSettingsStore.RENPY_86)
            .put(PerGameSettingsStore.F_RENPY_CHEATS, true)
            .toString(),
        ons = JSONObject()
            .put(PerGameSettingsStore.ONS_KEY, JSONObject().put("encoding", "sjis").put("sharpness", true))
            .toString(),
        touchpad = JSONObject()
            .put(PerGameSettingsStore.F_INPUT_PROFILE_ID, "profile-1")
            .toString(),
    )

    private fun row(
        kr: String? = null,
        artemis: String? = null,
        tyrano: String? = null,
        renpy: String? = null,
        ons: String? = null,
        touchpad: String? = null,
    ): GameOverrideEntity = GameOverrideEntity(
        gameUri = "/games/a",
        krJson = kr,
        artemisJson = artemis,
        onsJson = ons,
        tyranoJson = tyrano,
        renpyJson = renpy,
        touchpadJson = touchpad,
        updatedAt = 1L,
    )
}
