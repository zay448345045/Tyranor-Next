package com.tyranor.next.ui.game

import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.GameSortKeys
import com.tyranor.next.core.game.model.ScanGame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Room 搜索命中集返回时的等价跳过。
 *
 * 搜索框在等 Room 的那几帧先显示内存标题匹配的结果，命中集回来后再整表换成 Room 的过滤结果。
 * 两者常常是同一批、同一次序、同一个实例——此时必须沿用内存那份 list，下游
 * `remember(searchedGames, …)` 的键不变，筛选与整表卡片都不重组、不重排；
 * 一旦真的不同（Room 认得别名 / 原名 / 标签，或资料被逐条更新），必须换成 Room 的结果。
 */
class SearchEquivalenceTest {
    private fun game(title: String, uri: String, openTime: Long = 0L) = ScanGame(
        title = title,
        uri = uri,
        engine = EngineType.KIRIKIRI,
        launchTarget = "data.xp3",
        openTime = openTime,
    )

    /** 两条路径筛出的都是同一批实例：沿用内存那份，`remember` 的键不变。 */
    @Test
    fun identicalHitsReuseTheInMemoryList() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val memory = listOf(a, b)

        assertSame(memory, reuseEquivalentSearchResult(memory, listOf(a, b)))
    }

    /** 空结果（一个都没搜到）同样是等价：不必为一个空表换掉另一张空表。 */
    @Test
    fun emptyResultsAreEquivalent() {
        val memory = emptyList<ScanGame>()
        assertSame(memory, reuseEquivalentSearchResult(memory, emptyList()))
    }

    /** 同一款游戏的资料被逐条更新（封面 / 标题 / 游玩状态）→ 实例变了，必须换成新的。 */
    @Test
    fun updatedInstancesReplaceTheInMemoryList() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val memory = listOf(a, b)
        val updatedA = a.copy(coverUri = "file:///covers/a.jpg", coverSource = "custom")

        assertNull(reuseEquivalentSearchResult(memory, listOf(updatedA, b)))
    }

    /** 次序不同（换了排序键）时不能沿用：卡片次序要跟着排序走。 */
    @Test
    fun reorderedHitsReplaceTheInMemoryList() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val memory = listOf(a, b)

        assertNull(reuseEquivalentSearchResult(memory, listOf(b, a)))
    }

    /** Room 认得更多（别名、原名、标签）→ 结果变长，必须换成 Room 的结果。 */
    @Test
    fun additionalRoomMatchesReplaceTheInMemoryList() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val c = game("C", "u:c")
        val memory = listOf(a, b)

        assertNull(reuseEquivalentSearchResult(memory, listOf(a, b, c)))
    }

    /** Room 认得更多也别反向吞掉：内存里多出来的内容同样算不同。 */
    @Test
    fun missingRoomMatchesReplaceTheInMemoryList() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")

        assertNull(reuseEquivalentSearchResult(listOf(a, b), listOf(a)))
    }

    /** 长度相同但元素不同（换了一批游戏）同样要换。 */
    @Test
    fun sameSizeDifferentGamesReplaceTheInMemoryList() {
        val a = game("A", "u:a")
        val b = game("B", "u:b")
        val c = game("C", "u:c")

        assertNull(reuseEquivalentSearchResult(listOf(a, b), listOf(a, c)))
    }

    @Test
    fun roomHitsReuseAnExistingEquivalentListAndCoverFillDoesNotRepeatTitleMatching() {
        val normalized = mutableListOf<String>()
        val search = GameTitleSearchCache { title ->
            normalized += title
            GameSortKeys.titleKey(title)
        }
        val a = game("Alpha", "u:a")
        val b = game("Beta", "u:b")
        val library = listOf(a, b)
        val hits = setOf(a.uri)

        val fallback = search.search(library, "ALPHA", roomHits = null)
        assertEquals(listOf(a), fallback)
        assertSame(fallback, search.search(library, "ALPHA", roomHits = hits))

        normalized.clear()
        val updated = a.copy(coverUri = "file:///covers/a.jpg", bangumiId = "42")
        assertSame(updated, search.search(listOf(updated, b), "ALPHA", roomHits = hits).single())
        assertSame(updated, search.search(listOf(updated, b), "ALPHA", roomHits = null).single())
        assertEquals(emptyList<String>(), normalized)

        // 等另一个词的命中集时，标题键仍可复用。
        assertSame(b, search.search(listOf(updated, b), "BETA", roomHits = null).single())
        assertEquals(listOf("BETA"), normalized)
    }

    @Test
    fun existingRoomHitsNeverBuildAMissingMemoryResultForThatTerm() {
        val search = GameTitleSearchCache { error("Room hits should not normalize titles") }
        val a = game("Alpha", "u:a").copy(coverUri = "file:///covers/a.jpg")

        assertSame(a, search.search(listOf(a), "Room alias", roomHits = setOf(a.uri)).single())
    }

    @Test
    fun roomHitsForAnotherTermDoNotReuseAnOlderMemoryResult() {
        val search = GameTitleSearchCache()
        val a = game("Alpha", "u:a")
        val library = listOf(a)
        val fallback = search.search(library, "Alpha", roomHits = null)
        val room = search.search(library, "Room alias", roomHits = setOf(a.uri))

        assertNotSame(fallback, room)
        assertSame(a, room.single())
    }

    @Test
    fun changingTitlesOrOrderInvalidatesTheCachedMatchIndices() {
        val search = GameTitleSearchCache()
        val a = game("Alpha", "u:a")
        val b = game("Beta", "u:b")
        val renamed = a.copy(title = "Other")

        assertEquals(listOf(a), search.search(listOf(a, b), "ALPHA", roomHits = null))
        assertEquals(listOf(a), search.search(listOf(b, a), "ALPHA", roomHits = null))
        assertEquals(emptyList<ScanGame>(), search.search(listOf(b, renamed), "ALPHA", roomHits = null))
    }
}
