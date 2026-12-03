package com.tyranor.next.ui.game

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.mutableStateOf
import com.tyranor.next.core.engine.EngineType
import com.tyranor.next.core.game.model.GameFilterOptions
import com.tyranor.next.core.game.model.ScanGame
import com.tyranor.next.core.game.model.sortGames
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架与筛选抽屉在游戏库数量变化（如删除第三方模块游戏并重新扫描）时的索引边界防护测试。
 */
class GameShelfPageGuardTest {

    private fun game(
        index: Int,
        engine: EngineType = EngineType.KIRIKIRI,
        openTime: Long = 0L,
    ) = ScanGame(
        title = "Game $index",
        uri = "content://games/$index",
        engine = engine,
        launchTarget = "data.xp3",
        openTime = openTime,
    )

    @Test
    fun shelfPageKeyReturnsUriWithinBoundsAndFallsBackToIndexWhenListShrunk() {
        // sortGames 返回新列表；本测试只按下标读取，不依赖底层列表类型。
        val threeGames = sortGames(
            listOf(
                game(2),
                game(0),
                game(1),
            ),
            GameFilterOptions.GAME_SORT_ALPHA,
        )

        assertEquals("content://games/0", shelfPageKey(threeGames, 0))
        assertEquals("content://games/1", shelfPageKey(threeGames, 1))
        assertEquals("content://games/2", shelfPageKey(threeGames, 2))
        // 子组合更新前 pageCount 先涨到 4 时，旧列表下标 3 不得越界。
        assertEquals(3, shelfPageKey(threeGames, 3))
        assertEquals(-1, shelfPageKey(threeGames, -1))
        assertEquals(0, shelfPageKey(emptyList(), 0))
    }

    @Test
    fun shelfPageAdjustmentClampsOutOfBoundsPageWhenMeasuredKeyIsMissing() {
        val threeGames = sortGames(
            listOf(
                game(0),
                game(1),
                game(2),
            ),
            GameFilterOptions.GAME_SORT_ALPHA,
        )

        assertNull(shelfPageAdjustment(threeGames, page = 2, measuredUri = null))
        assertEquals(2, shelfPageAdjustment(threeGames, page = 3, measuredUri = null))
        assertEquals(0, shelfPageAdjustment(threeGames, page = -1, measuredUri = null))
        assertNull(shelfPageAdjustment(emptyList(), page = 3, measuredUri = null))
    }

    @Test
    fun shelfPageAdjustmentReanchorsWhenDeletedLastModuleGameRemovesTailPage() {
        val remaining = sortGames(
            listOf(
                game(0, openTime = 100L),
                game(1, openTime = 500L),
                game(2, openTime = 200L),
            ),
            GameFilterOptions.GAME_SORT_ALPHA,
        )

        // 删除了下标 3 的第三方模块游戏后，测量键已不在新列表内：回落到最近游玩的那一本。
        assertEquals(1, shelfPageAdjustment(remaining, page = 3, measuredUri = "content://games/deleted-module"))
        // 若当前显示的游戏在新列表里移到了新下标，则对齐到新下标。
        assertEquals(2, shelfPageAdjustment(remaining, page = 3, measuredUri = "content://games/2"))
        // 下标与 URI 已一致时无需调整。
        assertNull(shelfPageAdjustment(remaining, page = 1, measuredUri = "content://games/1"))
    }

    @Test
    fun filterEngineChoicesRetainRemovedEngineUntilClearedAndClampSelection() {
        val availableWithoutRuntime = listOf(EngineType.KIRIKIRI, EngineType.ONS, EngineType.TYRANO)

        val retained = resolveFilterEngineChoices(availableWithoutRuntime, EngineType.RUNTIME_MODULE.name)
        assertEquals(
            listOf(EngineType.KIRIKIRI, EngineType.ONS, EngineType.TYRANO, EngineType.RUNTIME_MODULE),
            retained,
        )

        val keysAfterReset = listOf(GameFilterOptions.GAME_FILTER_ENGINE_ALL) +
            resolveFilterEngineChoices(availableWithoutRuntime, GameFilterOptions.GAME_FILTER_ENGINE_ALL)
                .map { it.name }
        assertEquals(4, keysAfterReset.size)
        // 选中项已从列表消失且筛选回到全部/未知值时，索引收敛到合法范围。
        assertEquals(0, resolveFilterSelectionIndex(keysAfterReset, EngineType.RUNTIME_MODULE.name))
        assertEquals(0, resolveFilterSelectionIndex(emptyList(), EngineType.RUNTIME_MODULE.name))
    }

    @Test
    fun shelfPageAdjustmentGuardAppliesImmediatelyOnceWhenInteractive() {
        val guard = ShelfPageAdjustmentGuard(2 to 0.25f)

        assertFalse(guard.applied)
        assertEquals(2 to 0.25f, guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(guard.applied)
        // 已应用后即使再次检查也不重放。
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
    }

    @Test
    fun shelfPageAdjustmentGuardDefersWhileNonInteractiveThenAppliesOnce() {
        val guard = ShelfPageAdjustmentGuard(1 to 0f)

        // 重排发生时仅因不可交互延后（无聚焦请求）：暂不应用也不消耗机会。
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertFalse(guard.applied)
        assertFalse(guard.deferredByFocus)
        assertFalse(guard.dropped)

        // 恢复交互且无聚焦请求时补应用一次。
        assertEquals(1 to 0f, guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(guard.applied)
        assertFalse(guard.dropped)

        // 用户翻页后再经历 interactive false -> true，不再重放旧调整。
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
    }

    @Test
    fun shelfPageAdjustmentGuardDropsAdjustmentAfterPendingFocusClears() {
        val guard = ShelfPageAdjustmentGuard(2 to 0.25f)

        // 聚焦待处理（即使此时不可交互）必须记录已被聚焦延后。
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = true))
        assertTrue(guard.deferredByFocus)
        assertFalse(guard.applied)
        assertFalse(guard.dropped)

        // 聚焦结束后即使仍未恢复交互也作废，之后再恢复交互不再应用旧调整。
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertTrue(guard.dropped)
        assertFalse(guard.applied)
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertFalse(guard.applied)

        // 先因不可交互延后，恢复前又收到聚焦请求：聚焦结束后同样作废。
        val deferredFirstGuard = ShelfPageAdjustmentGuard(4 to 0f)
        assertNull(deferredFirstGuard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertFalse(deferredFirstGuard.deferredByFocus)
        assertNull(deferredFirstGuard.consumeIfReady(interactive = false, hasPendingFocus = true))
        assertTrue(deferredFirstGuard.deferredByFocus)
        assertNull(deferredFirstGuard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(deferredFirstGuard.dropped)
        assertFalse(deferredFirstGuard.applied)
        assertNull(deferredFirstGuard.consumeIfReady(interactive = true, hasPendingFocus = false))
    }

    @Test
    fun shelfPageAdjustmentGuardDropsAfterMultipleInteractiveCallsDuringPendingFocus() {
        val guard = ShelfPageAdjustmentGuard(3 to 0f)

        repeat(3) {
            assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = true))
            assertTrue(guard.deferredByFocus)
            assertFalse(guard.applied)
            assertFalse(guard.dropped)
        }

        // 聚焦结束后直接丢弃，后续再次交互也不再返回。
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(guard.dropped)
        assertFalse(guard.applied)
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
    }

    @Test
    fun shelfPageAdjustmentGuardIgnoresSubsequentFocusAfterAlreadyApplied() {
        val guard = ShelfPageAdjustmentGuard(3 to 0.5f)

        assertEquals(3 to 0.5f, guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(guard.applied)
        assertFalse(guard.deferredByFocus)
        assertFalse(guard.dropped)

        // 已应用后再出现并结束聚焦请求，不再返回且不改变已应用态。
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = true))
        assertFalse(guard.deferredByFocus)
        assertFalse(guard.dropped)
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(guard.applied)
    }

    @Test
    fun shelfPageAdjustmentGuardAlwaysReturnsNullWhenAdjustmentIsNull() {
        val guard = ShelfPageAdjustmentGuard(null)

        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertNull(guard.consumeIfReady(interactive = false, hasPendingFocus = true))
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = true))
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertFalse(guard.applied)
        assertFalse(guard.deferredByFocus)
        assertFalse(guard.dropped)
    }

    @Test
    fun shelfPageAdjustmentGuardAllowsNewAdjustmentWhenGamesChange() {
        val initialGames = listOf(game(0), game(1), game(2))
        val firstPage = shelfPageAdjustment(initialGames, page = 3, measuredUri = "content://games/1")
        val firstGuard = ShelfPageAdjustmentGuard(firstPage?.let { it to 0f })

        assertEquals(1 to 0f, firstGuard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertNull(firstGuard.consumeIfReady(interactive = false, hasPendingFocus = false))
        assertNull(firstGuard.consumeIfReady(interactive = true, hasPendingFocus = false))

        // games 再次变化（如删除当前页并重扫）后，重建守卫重新允许应用一次。
        val updatedGames = listOf(game(0, openTime = 100L), game(2, openTime = 300L))
        val secondPage = shelfPageAdjustment(updatedGames, page = 1, measuredUri = "content://games/1")
        val secondGuard = ShelfPageAdjustmentGuard(secondPage?.let { it to 0f })

        assertEquals(1 to 0f, secondGuard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertTrue(secondGuard.applied)
        assertNull(secondGuard.consumeIfReady(interactive = true, hasPendingFocus = false))
    }

    @Test
    fun refreshedListCentersAnInterruptedTrackDragEvenWhenTheMeasuredPageIsUnchanged() {
        val previous = List(6) { game(it) }
        val updated = previous.toMutableList().apply { this[5] = game(6) }
        val measuredUri = previous[4].uri

        assertNull(shelfPageAdjustment(updated, page = 4, measuredUri = measuredUri))
        val target = shelfListPageAdjustment(updated, 4, measuredUri, 0.25f, interruptedTrackScroll = true)
        val guard = ShelfPageAdjustmentGuard(target)
        assertEquals(4 to 0f, guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertNull(guard.consumeIfReady(interactive = true, hasPendingFocus = false))

        assertNull(shelfListPageAdjustment(updated, 4, measuredUri, 0f, interruptedTrackScroll = true))
        assertNull(shelfListPageAdjustment(updated, 4, measuredUri, 0.25f, interruptedTrackScroll = false))
        assertNull(shelfListPageAdjustment(emptyList(), 4, measuredUri, 0.25f, interruptedTrackScroll = true))
    }

    @Test
    fun refreshedListCancelsTrackTapEvenWhenTheMeasuredPageNeedsNoAdjustment() = runTest {
        val previous = List(9) { game(it) }
        val updated = previous.toMutableList().apply { this[8] = game(9) }
        val oldVersion = Any()
        var listVersion = oldVersion
        val knobSeek = ShelfKnobSeek { listVersion }
        var page = 4
        val measuredUri = previous[page].uri
        val seek = launch(start = CoroutineStart.UNDISPATCHED) {
            knobSeek.seek(target = 8, listVersion = oldVersion) { target ->
                delay(100)
                page = target
            }
        }
        assertEquals(8, knobSeek.targetPage)

        listVersion = Any()
        knobSeek.invalidatePreviousList()
        assertTrue(seek.isCancelled)
        assertFalse(knobSeek.active)
        assertNull(knobSeek.targetPage)
        assertNull(shelfListPageAdjustment(updated, page, measuredUri, 0f, interruptedTrackScroll = true))
        // 刷新前排队、刷新后才启动的点按也不能写入旧下标。
        knobSeek.seek(target = 8, listVersion = oldVersion) { page = it }
        assertEquals(4, page)
        assertEquals(measuredUri, updated[page].uri)
    }

    @Test
    fun consecutiveRefreshesRecenterAnInterruptedTrackTapAfterTheSeekExits() = runTest {
        val original = List(9) { game(it) }
        val firstRefresh = original.dropLast(1) + game(9)
        val secondRefresh = firstRefresh.dropLast(1) + game(10)
        val page = 4
        val measuredUri = original[page].uri
        val originalVersion = Any()
        var listVersion = originalVersion
        val pendingRecenter = mutableStateOf(false)
        val knobSeek = ShelfKnobSeek(pendingRecenter) { listVersion }
        val pager = PagerState(currentPage = page) { original.size }
        fun guardFor(games: List<ScanGame>) = ShelfPageAdjustmentGuard(
            games, pager.currentPage, measuredUri, pager.currentPageOffsetFraction, pendingRecenter,
        ) { pager.currentPageOffsetFraction }

        val seek = launch(start = CoroutineStart.UNDISPATCHED) {
            knobSeek.seek(target = 8, listVersion = originalVersion) {
                pager.requestScrollToPage(page, 0.25f)
                awaitCancellation()
            }
        }

        listVersion = Any()
        val firstGuard = guardFor(firstRefresh)
        knobSeek.invalidatePreviousList()
        assertTrue(seek.isCompleted)
        assertFalse(knobSeek.active)
        assertEquals(page to 0f, firstGuard.consumeIfReady(interactive = true, hasPendingFocus = false))

        // 首轮守卫已取到目标，但第二次刷新发生在 Pager 提交归中前。
        listVersion = Any()
        val secondGuard = guardFor(secondRefresh)
        knobSeek.invalidatePreviousList()
        knobSeek.seek(target = 8, listVersion = originalVersion) { error("Stale track tap ran") }
        assertTrue(pendingRecenter.value)
        assertNull(shelfPageAdjustment(secondRefresh, pager.currentPage, measuredUri))
        assertEquals(0.25f, pager.currentPageOffsetFraction, 0f)
        val (centeredPage, centeredOffset) = checkNotNull(
            secondGuard.consumeIfReady(interactive = true, hasPendingFocus = false),
        )
        pager.requestScrollToPage(centeredPage, centeredOffset)
        assertEquals(page, pager.currentPage)
        assertEquals(measuredUri, secondRefresh[pager.currentPage].uri)
        assertEquals(0f, pager.currentPageOffsetFraction, 0f)

        knobSeek.seek(target = 6, listVersion = listVersion) { assertFalse(pendingRecenter.value) }
    }

    @Test
    fun unchangedListLetsTrackTapContinueToItsTarget() = runTest {
        val listVersion = Any()
        val knobSeek = ShelfKnobSeek { listVersion }
        val pages = mutableListOf(4)
        val seek = launch(start = CoroutineStart.UNDISPATCHED) {
            knobSeek.seek(target = 8, listVersion = listVersion) { target ->
                delay(50)
                pages += 6
                delay(50)
                pages += target
            }
        }

        knobSeek.invalidatePreviousList()
        assertTrue(knobSeek.active)
        seek.join()
        assertEquals(listOf(4, 6, 8), pages)
        assertFalse(knobSeek.active)
        assertNull(knobSeek.targetPage)
    }

    @Test
    fun reorderKeepsTheMeasuredUriWhenTheOldTrackGestureEndsLate() {
        val previous = listOf(game(0), game(1), game(2))
        val reordered = listOf(previous[2], previous[0], previous[1])
        val oldVersion = Any()
        val newVersion = Any()
        val oldSession = ShelfScrubState(oldVersion)
        assertTrue(oldSession.moveTo(2.4f))

        val measuredUri = previous[1].uri
        val target = shelfListPageAdjustment(reordered, 1, measuredUri, 0.2f, interruptedTrackScroll = true)
        val guard = ShelfPageAdjustmentGuard(target)
        assertFalse(oldSession.canWrite(newVersion))
        oldSession.invalidate()

        assertEquals(2 to 0f, guard.consumeIfReady(interactive = true, hasPendingFocus = false))
        assertFalse(oldSession.finish(1, 0f))
        assertEquals(measuredUri, reordered[2].uri)
        assertEquals(2 to 0.2f, shelfListPageAdjustment(reordered, 1, measuredUri, 0.2f, interruptedTrackScroll = false))
    }

    @Test
    fun foregroundRemainsLiveUntilTheLastBatchArrivalFinishesOrLeaves() {
        val batch = ShelfBatchArrivalState()
        val first = mutableStateOf(true)
        val staggered = mutableStateOf(true)
        assertFalse(batch.active)
        batch.track(first)
        batch.track(staggered)
        first.value = false
        assertTrue(batch.active)
        staggered.value = false
        assertFalse(batch.active)
        val interrupted = mutableStateOf(true)
        batch.track(interrupted)
        assertTrue(batch.active)
        batch.forget(interrupted)
        assertFalse(batch.active)
    }
}
