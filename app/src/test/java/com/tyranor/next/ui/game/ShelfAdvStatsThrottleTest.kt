package com.tyranor.next.ui.game

import com.tyranor.next.core.game.playtime.GamePlaytimeStats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架 ADV 卡片游玩时长的订阅节流（[ShelfAdvSubscription]）与轻量内存缓存（[ShelfPlaytimeMemo]）。
 *
 * 背景：高速快甩经过几十本书时，卡片每 80 ms 换一本，每换一本都重建一条 Room 观察流，
 * 实测每秒 12.5 次重建 / 销毁、抢数据库锁与两个核。规矩：
 * - 停稳立即订阅当前这一本（读数不会停在旧的一本上）；
 * - 滚动中同一本要停留满 [SHELF_ADV_STATS_DWELL_MILLIS] 才算「在看它」，快速掠过一本都不订阅；
 * - 当前书的首条读数到达前先读前台缓存，读数只来自真实观察结果，且条数有上限。
 */
class ShelfAdvStatsThrottleTest {

    private fun stats(total: Long) = GamePlaytimeStats(totalMillis = total, lastSessionMillis = total / 4)

    @Test
    fun restingCardSubscribesImmediately() {
        val subscription = ShelfAdvSubscription()
        assertEquals(0L, subscription.onShown("a", scrolling = false))
        assertTrue(subscription.confirm("a"))
        assertEquals("a", subscription.subscribed)
        // 同一本再上报：不必重建订阅
        assertEquals(0L, subscription.onShown("a", scrolling = false))
        assertFalse(subscription.confirm("a"))
    }

    @Test
    fun aFastFlingNeverRebuildsTheSubscription() {
        val subscription = ShelfAdvSubscription(dwellMillis = 160L)
        subscription.confirm("start")
        // 卡片每 80 ms 换一本（高速甩动实际是每秒 12.5 次）：每一本都没停满 160 ms 就被换走，
        // 等待计时的协程随 key 取消，`confirm` 一次都不会被调用 —— 订阅始终停在起甩前那一本。
        for (uri in listOf("b", "c", "d", "e", "f", "g", "h", "i")) {
            assertEquals(160L, subscription.onShown(uri, scrolling = true))
        }
        assertEquals("start", subscription.subscribed)
        // 只在真的停满时才换（同一本重复上报不会重启计时）
        assertTrue(subscription.confirm("i"))
        assertEquals("i", subscription.subscribed)
        assertEquals(0L, subscription.onShown("i", scrolling = true))
    }

    @Test
    fun aBookThatStaysPutIsSubscribedOnceTheWaitIsOver() {
        val subscription = ShelfAdvSubscription(dwellMillis = 160L)
        assertEquals(160L, subscription.onShown("slow", scrolling = true))
        assertTrue(subscription.confirm("slow"))
        assertEquals("slow", subscription.subscribed)
    }

    @Test
    fun settlingSwitchesTheSubscriptionAtOnce() {
        val subscription = ShelfAdvSubscription(dwellMillis = 160L)
        subscription.confirm("a")
        assertEquals(160L, subscription.onShown("b", scrolling = true))
        // 手指抬起 → 立即切到当前这一本，读数瞬时刷新
        assertEquals(0L, subscription.onShown("b", scrolling = false))
        assertTrue(subscription.confirm("b"))
        assertEquals("b", subscription.subscribed)
    }

    @Test
    fun settlingKeepsTheShownBooksCachedReadingUntilTheNewSubscriptionEmits() {
        val memo = ShelfPlaytimeMemo("b")
        val cachedB = stats(20_000L)
        memo.record(memo.request, cachedB)
        memo.select("a")
        memo.record(memo.request, stats(60_000L))
        val subscription = ShelfAdvSubscription()
        subscription.confirm("a")
        assertEquals(SHELF_ADV_STATS_DWELL_MILLIS, subscription.onShown("b", scrolling = true))

        // B 未停留满订阅阈值，停稳首帧仍持有 A 的请求和实时读数。
        assertEquals("a", memo.request.uri)
        assertEquals(cachedB, memo.statsForAdvCard("b"))
        assertEquals(0L, subscription.onShown("b", scrolling = false))
        assertTrue(subscription.confirm("b"))
        memo.select("b")
        assertEquals(cachedB, memo.statsForAdvCard("b"))

        val freshB = stats(25_000L)
        memo.record(memo.request, freshB)
        assertEquals(freshB, memo.statsForAdvCard("b"))
    }

    @Test
    fun settlingAfterBackgroundingRejectsStaleCacheAndReadingsFromThePreviousBook() {
        val memo = ShelfPlaytimeMemo("b")
        val beforeStopB = memo.request
        val cachedB = stats(20_000L)
        memo.record(beforeStopB, cachedB)
        memo.select("a")

        memo.clear()
        memo.record(memo.request, stats(60_000L))
        assertNull(memo.statsForAdvCard("b"))

        memo.select("b")
        memo.record(beforeStopB, cachedB)
        assertNull(memo.statsForAdvCard("b"))
    }

    @Test
    fun theDwellStaysBetweenTheInfoSwapAndASecondOfRoomQueries() {
        assertTrue(SHELF_ADV_STATS_DWELL_MILLIS >= 120L)
        assertTrue(SHELF_ADV_STATS_DWELL_MILLIS <= 240L)
    }

    @Test
    fun memoKeepsTheLastRealReadingPerBook() {
        val memo = ShelfPlaytimeMemo("a", capacity = 4)
        assertNull(memo.get("a"))
        memo.select("a")
        memo.record(memo.request, stats(60_000L))
        assertEquals(60_000L, memo.get("a")?.totalMillis)
        memo.select("a")
        memo.record(memo.request, stats(90_000L))
        assertEquals("后到的真实读数覆盖旧的", 90_000L, memo.get("a")?.totalMillis)
    }

    @Test
    fun memoIsBoundedAndDropsTheLeastRecentlyUsed() {
        val memo = ShelfPlaytimeMemo("a", capacity = 3)
        memo.select("a")
        memo.record(memo.request, stats(1L))
        memo.select("b")
        memo.record(memo.request, stats(2L))
        memo.select("c")
        memo.record(memo.request, stats(3L))
        assertEquals(3, memo.size)
        // 用一下 a：它变成最近使用
        assertEquals(1L, memo.get("a")?.totalMillis)
        memo.select("d")
        memo.record(memo.request, stats(4L))
        assertEquals(3, memo.size)
        assertNull("最久没用的被淘汰", memo.get("b"))
        assertEquals(1L, memo.get("a")?.totalMillis)
        memo.clear()
        assertEquals(0, memo.size)
    }

    @Test
    fun memoCapacityIsSmallEnoughToStayLightweight() {
        assertTrue(SHELF_PLAYTIME_MEMO_CAPACITY in 8..64)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun switchingBooksClearsLiveUntilTheNewFlowActuallyEmits() = runTest {
        val memo = ShelfPlaytimeMemo("a")
        val requestA = memo.request
        memo.record(requestA, stats(60_000L))
        assertEquals(60_000L, memo.live?.totalMillis)

        memo.select("b")
        val requestB = memo.request
        val firstB = CompletableDeferred<GamePlaytimeStats>()
        backgroundScope.launch {
            flow { emit(firstB.await()) }.collect { memo.record(requestB, it) }
        }
        runCurrent()
        assertEquals(requestA.foregroundGeneration, requestB.foregroundGeneration)
        assertNull(memo.live)
        assertNull(memo.get("b"))
        memo.record(requestA, stats(90_000L)) // A 的查询此时才返回。
        assertNull(memo.live)
        assertNull(memo.get("b"))
        assertEquals(60_000L, memo.get("a")?.totalMillis)

        firstB.complete(stats(20_000L))
        runCurrent()
        assertEquals(20_000L, memo.live?.totalMillis)
        assertEquals(20_000L, memo.get("b")?.totalMillis)
    }

    @Test
    fun foregroundRestartAcceptsOnlyFreshReadingsEvenForTheSameUri() {
        val memo = ShelfPlaytimeMemo("a")
        val beforeStop = memo.request
        memo.record(beforeStop, stats(60_000L))

        memo.clear()
        val afterStop = memo.request
        assertEquals(beforeStop.uri, afterStop.uri)
        assertEquals(beforeStop.foregroundGeneration + 1, afterStop.foregroundGeneration)
        memo.record(beforeStop, stats(60_000L))
        assertNull(memo.live)
        assertNull(memo.get("a"))

        memo.record(afterStop, stats(120_000L))
        memo.record(beforeStop, stats(30_000L))
        assertEquals(120_000L, memo.live?.totalMillis)
        assertEquals(120_000L, memo.get("a")?.totalMillis)
    }
}
