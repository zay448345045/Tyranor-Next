package com.tyranor.next.core.game.model

import com.tyranor.next.core.engine.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 游戏页排序 / 过滤的纯函数回归（issue #118）。
 *
 * 只断言行为：排序结果顺序、过滤命中集、以及「无过滤时返回原引用」这个被调用方依赖的前提。
 */
class GameFilteringTest {
    private val krkrA = game("A 游戏", EngineType.KIRIKIRI, openTime = 0)
    private val krkrB = game("B 游戏", EngineType.KIRIKIRI, openTime = 300)
    private val onsC = game("C 游戏", EngineType.ONS, openTime = 100)

    @Test
    fun engineFilterExpiresOnlyAfterLibraryConfirmsItsAbsence() {
        val conditions = GameLibraryConditions(engineFilter = EngineType.KIRIKIRI.name)
        val otherEngines = setOf(EngineType.ONS)
        assertFalse(conditions.isEngineFilterMissing(otherEngines, null))
        assertFalse(conditions.isEngineFilterMissing(otherEngines, otherEngines + EngineType.KIRIKIRI))
        assertFalse(conditions.isEngineFilterMissing(otherEngines + EngineType.KIRIKIRI, otherEngines))
        assertTrue(conditions.isEngineFilterMissing(otherEngines, otherEngines))
        assertFalse(GameLibraryConditions().isEngineFilterMissing(emptySet(), emptySet()))
    }

    @Test
    fun alphaSortsByTitle() {
        val sorted = sortGames(listOf(onsC, krkrB, krkrA), GameFilterOptions.GAME_SORT_ALPHA)

        assertEquals(listOf("A 游戏", "B 游戏", "C 游戏"), sorted.map { it.title })
    }

    @Test
    fun engineSortGroupsByEngineOrderThenTitle() {
        val onsA = game("A ONS", EngineType.ONS, openTime = 0)
        val krkrZ = game("Z Kirikiri", EngineType.KIRIKIRI, openTime = 0)
        val sorted = sortGames(listOf(krkrZ, onsA, krkrB), GameFilterOptions.GAME_SORT_ENGINE)

        assertEquals(listOf(krkrB, krkrZ, onsA), sorted)
    }

    @Test
    fun bracketTagSortGroupsBothBracketStylesAndLeavesUntaggedLast() {
        val untagged = game("A 游戏", EngineType.KIRIKIRI, openTime = 0)
        val laterTag = game("[Beta] A", EngineType.KIRIKIRI, openTime = 0)
        val firstTag = game("【alpha】 Z", EngineType.ONS, openTime = 0)
        val sorted = sortGames(listOf(laterTag, untagged, firstTag), GameFilterOptions.GAME_SORT_BRACKET_TAG)

        assertEquals(listOf(firstTag, laterTag, untagged), sorted)
    }

    @Test
    fun recentSortPutsNeverPlayedLast() {
        val sorted = sortGames(listOf(krkrA, onsC, krkrB), GameFilterOptions.GAME_SORT_RECENT)

        // openTime 300 > 100 > 0；未游玩（0）自然落到末尾
        assertEquals(listOf("B 游戏", "C 游戏", "A 游戏"), sorted.map { it.title })
    }

    @Test
    fun recentSortTieBreaksByTitleWhenOpenTimeIsEqual() {
        val earlier = game("Z 游戏", EngineType.KIRIKIRI, openTime = 500)
        val later = game("Y 游戏", EngineType.KIRIKIRI, openTime = 500)

        val sorted = sortGames(listOf(earlier, later), GameFilterOptions.GAME_SORT_RECENT)

        assertEquals(listOf("Y 游戏", "Z 游戏"), sorted.map { it.title })
    }

    @Test
    fun unknownSortModeFallsBackToAlpha() {
        val sorted = sortGames(listOf(onsC, krkrA), "bogus")

        assertEquals(listOf("A 游戏", "C 游戏"), sorted.map { it.title })
    }

    @Test
    fun noFilterReturnsTheSameListInstance() {
        // 无过滤时返回原引用，调用方不必复制列表；别改成总返回新列表
        val games = listOf(krkrA, onsC)

        val filtered = filterGames(
            games,
            GameFilterOptions.GAME_FILTER_ENGINE_ALL,
            GameFilterOptions.GAME_FILTER_PLAYED_ALL,
        )

        assertSame(games, filtered)
    }

    @Test
    fun engineFilterKeepsOnlyThatEngine() {
        val filtered = filterGames(
            listOf(krkrA, onsC, krkrB),
            EngineType.KIRIKIRI.name,
            GameFilterOptions.GAME_FILTER_PLAYED_ALL,
        )

        assertEquals(listOf("A 游戏", "B 游戏"), filtered.map { it.title })
    }

    @Test
    fun playedFilterUsesOpenTime() {
        val noOpenTime = game("未记录", EngineType.ONS, openTime = -1)
        val games = listOf(krkrA, onsC, noOpenTime, krkrB)
        val played = filterGames(
            games,
            GameFilterOptions.GAME_FILTER_ENGINE_ALL,
            GameFilterOptions.GAME_FILTER_PLAYED_ONLY,
        )
        val unplayed = filterGames(
            games,
            GameFilterOptions.GAME_FILTER_ENGINE_ALL,
            GameFilterOptions.GAME_FILTER_PLAYED_NONE,
        )

        assertEquals(listOf("C 游戏", "B 游戏"), played.map { it.title })
        assertEquals(listOf(krkrA, noOpenTime), unplayed)
    }

    @Test
    fun filtersCombine() {
        val filtered = filterGames(
            listOf(krkrA, onsC, krkrB),
            EngineType.KIRIKIRI.name,
            GameFilterOptions.GAME_FILTER_PLAYED_ONLY,
        )

        assertEquals(listOf("B 游戏"), filtered.map { it.title })
    }

    @Test
    fun filterPreservesInputOrder() {
        // 无搜索时调用方直接复用过滤结果、不再二次排序，前提是 filter 保序
        val sorted = sortGames(listOf(krkrA, onsC, krkrB), GameFilterOptions.GAME_SORT_RECENT)
        val filtered = filterGames(
            sorted,
            EngineType.KIRIKIRI.name,
            GameFilterOptions.GAME_FILTER_PLAYED_ALL,
        )

        assertEquals(listOf("B 游戏", "A 游戏"), filtered.map { it.title })
    }

    @Test
    fun sortKeepsInputOrderForEqualKeysInEveryMode() {
        // 预计算键后仍须保持稳定排序：键相同的游戏按输入顺序排列，两种输入顺序都成立。
        val first = game("Same", EngineType.KIRIKIRI, openTime = 500)
        val second = game("same", EngineType.KIRIKIRI, openTime = 500)
        val modes = listOf(
            GameFilterOptions.GAME_SORT_ALPHA,
            GameFilterOptions.GAME_SORT_BRACKET_TAG,
            GameFilterOptions.GAME_SORT_ENGINE,
            GameFilterOptions.GAME_SORT_RECENT,
        )

        modes.forEach { mode ->
            assertEquals(mode, listOf(first, second), sortGames(listOf(first, second), mode))
            assertEquals(mode, listOf(second, first), sortGames(listOf(second, first), mode))
        }
    }

    @Test
    fun sortMatchesPerComparisonReferenceForTrickyTitles() {
        val games = listOf(
            game("【汉化】Fate", EngineType.KIRIKIRI, openTime = 300),
            game("[KRKR] fate", EngineType.KIRIKIRI, openTime = 300),
            game("【】A", EngineType.ONS, openTime = 0),
            game("【   】B", EngineType.ONS, openTime = 0),
            game("C", EngineType.UNKNOWN, openTime = 500),
            game("  alpha  ", EngineType.KIRIKIRI, openTime = 500),
            game("ALPHA", EngineType.TYRANO, openTime = 100),
            game("İstanbul", EngineType.ONS, openTime = 100),
            game("I", EngineType.UNKNOWN, openTime = 0),
            game("i", EngineType.UNKNOWN, openTime = 0),
        )

        listOf(
            GameFilterOptions.GAME_SORT_ALPHA,
            GameFilterOptions.GAME_SORT_BRACKET_TAG,
            GameFilterOptions.GAME_SORT_ENGINE,
            GameFilterOptions.GAME_SORT_RECENT,
        ).forEach { mode ->
            assertEquals(mode, referenceSort(games, mode), sortGames(games, mode))
        }
    }

    @Test
    fun bracketSortTreatsEmptyAndWhitespaceOnlyTagsAsUntagged() {
        val tagged = game("【alpha】D", EngineType.KIRIKIRI, openTime = 0)
        val emptyTag = game("【】A", EngineType.KIRIKIRI, openTime = 0)
        val whitespaceTag = game("【   】B", EngineType.KIRIKIRI, openTime = 0)
        val untagged = game("C", EngineType.KIRIKIRI, openTime = 0)

        val sorted = sortGames(
            listOf(emptyTag, whitespaceTag, untagged, tagged),
            GameFilterOptions.GAME_SORT_BRACKET_TAG,
        )

        assertEquals(tagged, sorted.first())
        assertEquals(setOf(emptyTag, whitespaceTag, untagged), sorted.drop(1).toSet())
    }

    @Test
    fun titleSearchMatchesRawOrNormalizedTitleKey() {
        val title = "Fate/Stay Night"
        val titleKey = GameSortKeys.titleKey(title)
        val spacedTitle = "  Fate/Stay Night  "
        val spacedKey = GameSortKeys.titleKey(spacedTitle)

        assertTrue(matchesTitleSearch(title, "Stay", GameSortKeys.titleKey("Stay")) {
            error("A raw match does not need normalization")
        })
        // 原文大小写不命中时，仍按与 Room sort_title 相同的规范化键命中。
        assertTrue(matchesTitleSearch(title, "FATE/STAY", GameSortKeys.titleKey("FATE/STAY")) { titleKey })
        assertTrue(matchesTitleSearch(spacedTitle, "FATE", GameSortKeys.titleKey("FATE")) { spacedKey })
        // 非 ASCII 大小写与通配符按字面匹配。
        assertTrue(matchesTitleSearch("Über", "ÜBER", GameSortKeys.titleKey("ÜBER")) { GameSortKeys.titleKey("Über") })
        assertTrue(matchesTitleSearch("100% Orange", "%", "%") { GameSortKeys.titleKey("100% Orange") })
        assertFalse(matchesTitleSearch(title, "Tsukihime", GameSortKeys.titleKey("Tsukihime")) { titleKey })
    }

    /** 改造前的逐次比较实现，仅作为排序顺序的回归基准。 */
    private fun referenceSort(games: List<ScanGame>, sortMode: String): List<ScanGame> = when (sortMode) {
        GameFilterOptions.GAME_SORT_BRACKET_TAG -> games.sortedWith(
            compareBy<ScanGame> { GameSortKeys.bracketTag(it.title).isBlank() }
                .thenBy { GameSortKeys.tagKey(it.title) }
                .thenBy { GameSortKeys.titleKey(it.title) },
        )
        GameFilterOptions.GAME_SORT_ENGINE -> games.sortedWith(
            compareBy<ScanGame> { it.engine.ordinal }
                .thenBy { GameSortKeys.titleKey(it.title) },
        )
        GameFilterOptions.GAME_SORT_RECENT -> games.sortedWith(
            compareByDescending<ScanGame> { it.openTime }
                .thenBy { GameSortKeys.titleKey(it.title) },
        )
        else -> games.sortedBy { GameSortKeys.titleKey(it.title) }
    }

    private fun game(title: String, engine: EngineType, openTime: Long) = ScanGame(
        title = title,
        uri = "content://games/$title",
        engine = engine,
        launchTarget = "data.xp3",
        openTime = openTime,
    )
}
