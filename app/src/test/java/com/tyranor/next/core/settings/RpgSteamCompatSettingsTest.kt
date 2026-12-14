package com.tyranor.next.core.settings

import com.tyranor.next.core.game.storage.GameOverridePartitions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「Steam 客户端兼容」设置里本开关特有的两件事：默认关，以及「显式 false」经分区往返后
 * 仍是 false（被吞成 null 就变成「跟随全局」，等于用户关不掉）。
 *
 * 三处键字面量锚定与 TYRANO_KEYS 登记由 `GameOverridePartitionsTest` 统一守护，这里不重复。
 *
 * 行为边界（由 engine 模块覆盖，这里不重复）：
 * - 兼容层本体与时序：`engine/src/test/js/rpg-steam-compat.harness.js`；
 * - App ID 解析、会话脚本拼装与 earlyHtml 顺序：`com.core.rpgmaker.RpgSteamCompatTest`
 *   与 `com.core.rpgmaker.RpgMakerEarlyHtmlTest`；
 * - 三级合并规则本身：`EffectiveEngineSettingsTest` / `MzSettingsKeysTest` 已覆盖，
 *   本开关与它们共用 `resolveBool`，不再重复断言。
 */
class RpgSteamCompatSettingsTest {

    /** 用户旧设置靠这个字面量生效：三处常量一起改名而字面量失配时，这里必须报警。 */
    @Test
    fun keyLiteralStaysStable() {
        assertEquals("rpg_steam_compat", EngineSettingsStore.KEY_RPG_STEAM_COMPAT)
    }

    @Test
    fun defaultIsOff() {
        assertFalse(EngineSettingsStore.RPG_STEAM_COMPAT_DEFAULT)
    }

    @Test
    fun explicitFalseSurvivesThePartitionRoundTrip() {
        val stored = GameOverridePartitions.assemble(
            GameOverridePartitions.split(
                "game://rpg",
                JSONObject().put(PerGameSettingsStore.F_RPG_STEAM_COMPAT, false),
                1L,
            ),
        )
        assertEquals(false, overrideBool(stored, PerGameSettingsStore.F_RPG_STEAM_COMPAT))
        // 未设置 = 跟随全局（不能读成 false）
        val empty = GameOverridePartitions.assemble(
            GameOverridePartitions.split("game://rpg", JSONObject(), 1L),
        )
        assertNull(overrideBool(empty, PerGameSettingsStore.F_RPG_STEAM_COMPAT))
    }
}
