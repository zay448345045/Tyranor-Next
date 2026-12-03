package com.tyranor.next.ui.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 倒影离屏图层的复用池（[ShelfRecyclePool]）。
 *
 * 背景：高速快甩时离开视口的书在 `onDetach` 释放自己的 `GraphicsLayer`、另一侧新滑进来的书立刻
 * 新建一张，连续甩动每秒几十次创建 / 释放原生缓冲（平摊 4.9 ms 抖动）。池子要保证：
 * - 借出的一定是已经回收过的对象（省掉重建），池里没有才让调用方现场新建；
 * - 上限严格（温热期最多留这么多张），满了就不再收，由调用方立刻释放；
 * - 冷下来 / 离开书架时 `close()` 一次交出全部对象，之后不再接收回收 —— 不会漏掉任何一张。
 */
class ShelfRecyclePoolTest {

    @Test
    fun emptyPoolHandsNothingOut() {
        val pool = ShelfRecyclePool<String>(capacity = 4)
        assertNull(pool.borrow())
        assertEquals(0, pool.size)
    }

    @Test
    fun recycledObjectIsBorrowedBackBeforeAnyNewOne() {
        val pool = ShelfRecyclePool<String>(capacity = 4)
        assertTrue(pool.recycle("a"))
        assertTrue(pool.recycle("b"))
        assertEquals("最近交回的先用", "b", pool.borrow())
        assertEquals("a", pool.borrow())
        assertNull(pool.borrow())
        assertEquals(0, pool.size)
    }

    @Test
    fun thePoolNeverHoldsMoreThanItsCapacity() {
        val pool = ShelfRecyclePool<String>(capacity = 3)
        assertTrue(pool.recycle("1"))
        assertTrue(pool.recycle("2"))
        assertTrue(pool.recycle("3"))
        // 满了：调用方必须立刻释放（这里用返回值代表「被拒收」）
        assertFalse(pool.recycle("4"))
        assertEquals(3, pool.size)
        assertEquals("3", pool.borrow())
        // 有了空位才能再收
        assertTrue(pool.recycle("4"))
        assertEquals(3, pool.size)
    }

    @Test
    fun closingHandsBackEverythingAndStopsAccepting() {
        val pool = ShelfRecyclePool<String>(capacity = 4)
        pool.recycle("a")
        pool.recycle("b")
        val released = pool.close()
        assertEquals(setOf("a", "b"), released.toSet())
        assertEquals(0, pool.size)
        assertFalse(pool.accepting)
        // 关闭之后再交回：一律拒收，调用方当场释放
        assertFalse(pool.recycle("c"))
        assertEquals(0, pool.close().size)
    }

    @Test
    fun openingAgainStartsAcceptingButKeepsNothingStale() {
        val pool = ShelfRecyclePool<String>(capacity = 2)
        pool.recycle("a")
        assertEquals(listOf("a"), pool.close())
        pool.open()
        assertTrue(pool.accepting)
        assertNull(pool.borrow())
        assertTrue(pool.recycle("b"))
        assertEquals("b", pool.borrow())
    }

    @Test
    fun drainEmptiesThePoolButKeepsItOpen() {
        val pool = ShelfRecyclePool<String>(capacity = 4)
        pool.recycle("a")
        pool.recycle("b")
        assertEquals(setOf("a", "b"), pool.drain().toSet())
        assertEquals(0, pool.size)
        assertTrue(pool.accepting)
        assertTrue(pool.recycle("c"))
    }

    /**
     * 连续甩动的稳态：每帧交回几张、借走几张，池子既不增长、也不丢对象。
     * 20 帧 × 3 本，容量 6 —— 全程只有最开始的 3 次回收留下对象，之后全是借还。
     */
    @Test
    fun aSustainedFlingTurnsThePoolOverWithoutGrowing() {
        val pool = ShelfRecyclePool<Int>(capacity = 6)
        var created = 0
        var live = ArrayList<Int>()
        var handedBack = 0
        repeat(20) { frame ->
            // 本帧离开视口的书交回图层
            val leaving = minOf(3, live.size)
            repeat(leaving) {
                val layer = live.removeAt(live.lastIndex)
                assertTrue("frame $frame", pool.recycle(layer))
                handedBack++
            }
            // 本帧新滑进来的书借图层（池里没有才现建）
            repeat(3) {
                val borrowed = pool.borrow() ?: (1_000 + created++)
                live.add(borrowed)
            }
        }
        // 稳态：池子容量之内周转，只现建了第一轮的那几张（外加容量允许的富余）
        assertTrue("created=$created", created <= 3 + 6)
        assertTrue(handedBack > 0)
        assertTrue(pool.size <= 6)
    }
}
