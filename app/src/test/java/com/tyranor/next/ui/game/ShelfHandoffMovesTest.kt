package com.tyranor.next.ui.game

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 书架交接动画的在场计数（[ShelfHandoffMoves]）：书架停稳缓存的冷热就按它的 `settled` 走。
 *
 * 关键约束（真机：冷态首次点书卡顿 / 翻开后书架一直逐帧重放）：
 * - 起飞、落回、重新翻开、打断收尾任何一段还在走，都必须算「没停稳」；
 * - 两段重叠（书还在飞就点了合上 / 合上途中又点回来）时，先结束的那一段不能把状态提前变回「已停稳」；
 * - 交还（`release`）直接归零，旧代次迟到的 `end` 不影响新交接。
 */
class ShelfHandoffMovesTest {
    @Test fun settledUntilTheHandoffStarts() {
        val moves = ShelfHandoffMoves()
        assertTrue(moves.settled.value)
    }

    @Test fun oneHandoffKeepsMovingUntilItEnds() {
        val moves = ShelfHandoffMoves()
        val generation = moves.begin()
        assertFalse("起飞途中书架上的盒子在逐帧淡出", moves.settled.value)
        moves.end(generation)
        assertTrue("动画停稳后才复用停稳缓存", moves.settled.value)
    }

    @Test fun overlappingHandoffsStayMovingUntilTheLastOneEnds() {
        val moves = ShelfHandoffMoves()
        val opening = moves.begin()
        val closing = moves.begin() // 书还在飞就点了合上
        moves.end(opening) // 起飞被取消、先收尾
        assertFalse("落回还在走，不能提前判定停稳", moves.settled.value)
        moves.end(closing)
        assertTrue(moves.settled.value)
    }

    @Test fun unbalancedEndNeverReportsMoving() {
        val moves = ShelfHandoffMoves()
        moves.end()
        assertTrue("没有 begin 的 end 是空操作，不会把书架卡在「正在动」", moves.settled.value)
    }

    @Test fun releaseSettlesAndLateEndsLeaveTheNextHandoffActive() {
        val moves = ShelfHandoffMoves()
        val opening = moves.begin()
        val closing = moves.begin()
        moves.reset() // 书合上、那一盒已放回原位：不再等被取消的动画各自收尾
        assertTrue(moves.settled.value)

        val next = moves.begin()
        moves.end(opening)
        moves.end(closing)
        assertFalse(moves.settled.value)

        moves.end(next)
        assertTrue(moves.settled.value)
    }
}
