package com.tyranor.next.ui.game

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.GameFilterOptions
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.model.sortGames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

/** 封面等非排序字段逐条更新时不得再整表重排；排序键变化与增删仍走完整排序。 */
class SortedGamesCacheTest {
    private var sortCalls = 0

    private fun cache(): SortedGamesCache {
        sortCalls = 0
        return SortedGamesCache { games, mode ->
            sortCalls++
            sortGames(games, mode)
        }
    }

    @Test
    fun coverOnlyUpdateKeepsPreviousOrderWithoutSortingAgain() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val c = game("C", "u:c")
        val cache = cache()

        val sorted = cache.sortedGames(listOf(c, a, b), GameFilterOptions.GAME_SORT_ALPHA)
        assertEquals(listOf("A", "B", "C"), sorted.map { it.title })

        val updatedB = b.copy(coverUri = "file:///covers/b.jpg", coverSource = "custom")
        val afterCover = cache.sortedGames(listOf(c, a, updatedB), GameFilterOptions.GAME_SORT_ALPHA)

        assertEquals(1, sortCalls)
        assertEquals(listOf("A", "B", "C"), afterCover.map { it.title })
        assertSame(updatedB, afterCover[1])
        assertNotSame(sorted, afterCover)
    }

    @Test
    fun titleChangeSortsAgain() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val c = game("C", "u:c")
        val cache = cache()
        cache.sortedGames(listOf(c, a, b), GameFilterOptions.GAME_SORT_ALPHA)

        val renamed = cache.sortedGames(
            listOf(c, a, b.copy(title = "Z")),
            GameFilterOptions.GAME_SORT_ALPHA,
        )
        assertEquals(2, sortCalls)
        assertEquals(listOf("A", "C", "Z"), renamed.map { it.title })
    }

    @Test
    fun engineChangeSortsAgain() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val cache = cache()

        val sorted = cache.sortedGames(listOf(b, a), GameFilterOptions.GAME_SORT_ENGINE)
        assertEquals(1, sortCalls)
        assertEquals(listOf("A", "B"), sorted.map { it.title })

        val reEngined = cache.sortedGames(
            listOf(b, a.copy(engine = EngineType.ONS)),
            GameFilterOptions.GAME_SORT_ENGINE,
        )
        assertEquals(2, sortCalls)
        assertEquals(listOf("B", "A"), reEngined.map { it.title })
    }

    @Test
    fun openTimeChangeSortsAgain() {
        val a = game("A", "u:a", openTime = 10L)
        val b = game("B", "u:b", openTime = 20L)
        val cache = cache()

        val old = cache.sortedGames(listOf(a, b), GameFilterOptions.GAME_SORT_RECENT)
        assertEquals(listOf("B", "A"), old.map { it.title })
        val bumped = cache.sortedGames(
            listOf(a.copy(openTime = 30L), b),
            GameFilterOptions.GAME_SORT_RECENT,
        )
        assertEquals(2, sortCalls)
        assertEquals(listOf("A", "B"), bumped.map { it.title })
    }

    @Test
    fun sameInputReusesTheCachedSortedList() {
        val cache = cache()
        val input = listOf(game("B", "u:b"), game("A", "u:a"))

        val first = cache.sortedGames(input, GameFilterOptions.GAME_SORT_ALPHA)
        val second = cache.sortedGames(input, GameFilterOptions.GAME_SORT_ALPHA)

        assertSame(first, second)
        assertEquals(1, sortCalls)
    }

    @Test
    fun reorderedInputSortsAgain() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val cache = cache()

        cache.sortedGames(listOf(b, a), GameFilterOptions.GAME_SORT_ALPHA)
        val after = cache.sortedGames(listOf(a, b), GameFilterOptions.GAME_SORT_ALPHA)

        assertEquals(2, sortCalls)
        assertEquals(listOf("A", "B"), after.map { it.title })
    }

    @Test
    fun addedOrRemovedGamesSortAgain() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val cache = cache()

        cache.sortedGames(listOf(a), GameFilterOptions.GAME_SORT_ALPHA)
        val after = cache.sortedGames(listOf(a, b), GameFilterOptions.GAME_SORT_ALPHA)

        assertEquals(2, sortCalls)
        assertEquals(listOf("A", "B"), after.map { it.title })
    }

    private fun game(
        title: String,
        uri: String,
        openTime: Long = 0L,
        engine: EngineType = EngineType.KIRIKIRI,
    ) = ScanGame(
        title = title,
        uri = uri,
        engine = engine,
        launchTarget = "data.xp3",
        openTime = openTime,
    )
}
