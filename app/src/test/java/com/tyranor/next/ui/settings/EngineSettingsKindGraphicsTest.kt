package com.tyranor.next.ui.settings

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.settings.GraphicsFamily
import com.tyranor.next.core.settings.graphicsFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * 全局设置页与单游戏设置页各自投影「引擎 → 滤镜族」时的交叉校验。
 *
 * 两处映射分居 core（`EngineType.graphicsFamily()`，供单游戏设置页投影）与 ui
 * （`EngineSettingsKind.graphicsFamily()`，供全局设置页投影），分层方向不允许合并成一个函数；
 * 本测试保证它们对每个引擎给出同一答案，避免「全局页有卡片、单游戏页没卡片」的静默分歧。
 */
class EngineSettingsKindGraphicsTest {

    @Test
    fun godotVersionsHaveSeparateGlobalSettingsDestinations() {
        assertEquals(EngineSettingsKind.GODOT3, engineSettingsKindOf(EngineType.GODOT3))
        assertEquals(EngineSettingsKind.GODOT4, engineSettingsKindOf(EngineType.GODOT4))
    }

    @Test
    fun softpalHasASettingsEntryButNoFilterFamily() {
        // SoftPAL 需要全局/单游戏设置入口，但目前没有接入滤镜链：两侧都必须是 null，
        // 不能给全局页凭空多出滤镜卡片。
        assertEquals(EngineSettingsKind.SOFTPAL, engineSettingsKindOf(EngineType.SOFTPAL))
        assertNull(EngineSettingsKind.SOFTPAL.graphicsFamily())
        assertNull(EngineType.SOFTPAL.graphicsFamily())
    }

    @Test
    fun uiProjectionMatchesCoreMappingForEveryEngine() {
        for (engine in EngineType.entries) {
            val kind = engineSettingsKindOf(engine)
            val viaKind = kind?.graphicsFamily()
            val viaEngine = engine.graphicsFamily()
            assertEquals(
                "graphics family disagrees for $engine (kind=$kind)",
                viaEngine,
                viaKind,
            )
        }
    }

    /**
     * 没有全局设置入口的引擎也不得凭空产生滤镜族。
     *
     * <p>覆盖全部「无设置入口」的引擎，而不是只点两个：判据是单向蕴含
     * 「`engineSettingsKindOf == null` ⇒ `graphicsFamily() == null`」（反向不成立——
     * TYRANO / RENPY 等有设置入口但确实没有滤镜族），避免漏掉
     * `NINTENDO_SWITCH` / `RUNTIME_MODULE` / `PC` 等同为 null 的分支（R18-25）。</p>
     */
    @Test
    fun enginesWithoutSettingsKindHaveNoGraphicsFamily() {
        var familyless = 0
        for (engine in EngineType.entries) {
            val kind = engineSettingsKindOf(engine)
            val family = engine.graphicsFamily()
            if (kind == null) {
                familyless++
                assertNull("$engine has no settings entry, so it must have no graphics family", family)
            }
            if (family != null) {
                // 反向不成立的那一半：有滤镜族就必然有设置入口（否则单游戏页有卡片、
                // 全局页却没有入口）。
                assertNotNull("$engine has a graphics family but no settings entry", kind)
            }
        }
        // 至少确认那几个已知无设置入口的引擎确实落在这个分支里，防止判据被改成恒真。
        // （`PC` 有设置入口 —— WINLATOR —— 只是没有滤镜族，不在此列。）
        for (engine in listOf(EngineType.UNKNOWN, EngineType.ANDROID_APP,
                EngineType.NINTENDO_SWITCH, EngineType.RUNTIME_MODULE)) {
            assertNull("$engine must remain familyless", engineSettingsKindOf(engine))
            assertNull("$engine must remain familyless", engine.graphicsFamily())
        }
        // 有设置入口但确实没有滤镜族的引擎：它们不进 familyless 计数，但族必须为空。
        for (engine in listOf(EngineType.PC, EngineType.TYRANO, EngineType.RENPY)) {
            assertNotNull("$engine keeps a settings entry", engineSettingsKindOf(engine))
            assertNull("$engine has no graphics family", engine.graphicsFamily())
        }
        assertTrue("expected at least one familyless engine", familyless > 0)
    }

    /**
     * 每个设置种类要么有滤镜族、要么被显式列入「无族」白名单，二者皆非即失败。
     * 交叉校验 `viaKind == viaEngine` 在两边同为 null 时会空过，这里补上（R18-3）。
     */
    @Test
    fun everySettingsKindIsEitherMappedOrExplicitlyFamilyless() {
        val withFamily = mapOf(
            EngineSettingsKind.KRKR to GraphicsFamily.KR,
            EngineSettingsKind.ARTEMIS to GraphicsFamily.ARTEMIS,
            EngineSettingsKind.SIGLUS to GraphicsFamily.SIGLUS,
            EngineSettingsKind.FRAMEBUFFER to GraphicsFamily.SIGLUS,
            EngineSettingsKind.ONS to GraphicsFamily.ONS,
        )
        val noFamily = setOf(
            EngineSettingsKind.RPG_MAKER, EngineSettingsKind.TYRANO, EngineSettingsKind.RENPY,
            EngineSettingsKind.RUFFLE, EngineSettingsKind.IMPACTO, EngineSettingsKind.EASYRPG, EngineSettingsKind.SHIINARIO, EngineSettingsKind.AGE, EngineSettingsKind.MINORI, EngineSettingsKind.FVP,
            EngineSettingsKind.ETHORNELL, EngineSettingsKind.CMVS, EngineSettingsKind.SYSTEMNNN,
            EngineSettingsKind.SOFTPAL,
            EngineSettingsKind.XSYS35, EngineSettingsKind.XSYS4, EngineSettingsKind.PPSSPP,
            EngineSettingsKind.YURIS, EngineSettingsKind.WINLATOR,
            EngineSettingsKind.GODOT3, EngineSettingsKind.GODOT4,
        )
        for (kind in EngineSettingsKind.entries) {
            val family = kind.graphicsFamily()
            when {
                withFamily.containsKey(kind) ->
                    assertEquals("Unexpected graphics family for $kind", withFamily.getValue(kind), family)
                kind in noFamily ->
                    assertNull("Settings kind $kind is allow-listed as having no graphics family", family)
                else ->
                    fail("Settings kind $kind is neither mapped to a graphics family nor allow-listed as having none")
            }
        }
    }

    /**
     * RealLive / AVG32 / UK2 与 Siglus 必须落在同一个滤镜族，也就是同一套存储键
     * （共用 `libsiglus.so`，见 `GraphicsFamily.SIGLUS` 的 KDoc）。
     *
     * <p>断言的是「同一族 ⇒ 同一 `preferenceKey`/`overrideKey`」这个可观察后果，
     * 而不是把 `when` 分支的字面复述再写一遍（R18-25）。</p>
     */
    @Test
    fun framebufferEnginesShareSiglusFamilyAndStorageKeys() {
        for (engine in listOf(EngineType.REALLIVE, EngineType.AVG32, EngineType.UK2)) {
            assertEquals(EngineSettingsKind.FRAMEBUFFER, engineSettingsKindOf(engine))
        }
        assertEquals(EngineSettingsKind.SIGLUS, engineSettingsKindOf(EngineType.SIGLUS))

        val siglus = EngineSettingsKind.SIGLUS.graphicsFamily()
        val framebuffer = EngineSettingsKind.FRAMEBUFFER.graphicsFamily()
        assertEquals(siglus, framebuffer)
        assertEquals(GraphicsFamily.SIGLUS, siglus)
        // 落盘键必须一致，否则两页会读写不同的偏好分区。
        assertEquals(siglus!!.preferenceKey, framebuffer!!.preferenceKey)
        assertEquals(siglus.overrideKey, framebuffer.overrideKey)
        assertEquals("siglus_graphics_v1", siglus.preferenceKey)

        // 单游戏页一侧（core 映射）也必须落到同一个族与同一套键。
        for (engine in listOf(EngineType.SIGLUS, EngineType.REALLIVE, EngineType.AVG32, EngineType.UK2)) {
            assertEquals(engine.toString(), GraphicsFamily.SIGLUS, engine.graphicsFamily())
        }
    }
}
