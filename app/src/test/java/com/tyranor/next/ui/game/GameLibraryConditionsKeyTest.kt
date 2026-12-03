package com.tyranor.next.ui.game

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.GameFilterOptions
import com.tyranor.next.core.game.model.GameLibraryConditions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 游戏页用 `key(conditions)` 包住两个 Lazy 滚动状态：换排序 / 筛选时整批卡片的列表身份一起重来，
 * 不会让 `Modifier.animateItem()` 给几百张重排卡片同时起弹簧（复用同一个滚动状态时实测
 * P50 5→14~18 ms、卡顿率 12%→43%）。
 *
 * 所以条件对象必须是纯值类型：「条件没变、只是逐张封面 / 绑定落库」这类重组必须落到同一把钥匙上，
 * 不能因为换了实例就重建列表；而排序或筛选真的变了就必须换钥匙（回到顶部、不播飞动）。
 */
class GameLibraryConditionsKeyTest {
    private val default = GameLibraryConditions()

    @Test
    fun equalConditionsHaveEqualKeysAndHashCodes() {
        val copy = GameLibraryConditions(
            sortMode = default.sortMode,
            engineFilter = default.engineFilter,
            playedFilter = default.playedFilter,
        )

        assertEquals(default, copy)
        assertEquals(default.hashCode(), copy.hashCode())
    }

    @Test
    fun changingSortChangesTheConditionsKey() {
        assertNotEquals(default, default.copy(sortMode = GameFilterOptions.GAME_SORT_BRACKET_TAG))
        assertNotEquals(default, default.copy(sortMode = GameFilterOptions.GAME_SORT_RECENT))
    }

    @Test
    fun changingFiltersChangesTheConditionsKey() {
        assertNotEquals(default, default.copy(engineFilter = EngineType.KIRIKIRI.name))
        assertNotEquals(default, default.copy(playedFilter = GameFilterOptions.GAME_FILTER_PLAYED_ONLY))
    }
}
