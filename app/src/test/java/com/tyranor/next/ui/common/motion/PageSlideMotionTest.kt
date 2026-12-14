package com.tyranor.next.ui.common.motion

import androidx.compose.animation.core.CubicBezierEasing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 同窗口二级页侧推的纯函数：与 `res/anim/page_*.xml` + `res/interpolator/page_push.xml` 的数值必须逐点一致。
 * 这些断言是「用户可见转场不变」的数学基线，改动曲线、时长或行程必须先让它们失败再更新 XML。
 */
class PageSlideMotionTest {
    private val duration = MotionSprings.PushDurationMillis

    @Test
    fun pushEndpointsMatchWindowAnimations() {
        // 推入首帧：新页完全在屏幕外（translateX 100%），下层没有让位
        assertEquals(1f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, 0f), 0f)
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Under, 0f), 0f)
        // 推入结束：新页就位，下层让开 30%（page_push_exit.xml）
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, 1f), 0f)
        assertEquals(-0.30f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Under, 1f), 1e-6f)
    }

    @Test
    fun popEndpointsMatchWindowAnimations() {
        // 返回首帧：本层还在原位，下层仍在 -30%（page_pop_enter.xml 的起点）
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Moving, 0f), 0f)
        assertEquals(-0.30f, pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Under, 0f), 1e-6f)
        // 返回结束：本层整页退出（100%），下层回到原位
        assertEquals(1f, pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Moving, 1f), 0f)
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Under, 1f), 0f)
    }

    @Test
    fun offsetsAreMonotonicInTime() {
        var previousMovingIn = Float.POSITIVE_INFINITY
        var previousUnderIn = Float.POSITIVE_INFINITY
        var previousMovingOut = Float.NEGATIVE_INFINITY
        var previousUnderOut = Float.NEGATIVE_INFINITY
        for (step in 0..100) {
            val eased = step / 100f
            val movingIn = pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, eased)
            val underIn = pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Under, eased)
            val movingOut = pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Moving, eased)
            val underOut = pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Under, eased)
            // 推入：新页向右→左单调推进，下层单调左移
            assertTrue(previousMovingIn >= movingIn)
            assertTrue(previousUnderIn >= underIn)
            // 返回：本层单调右移退出，下层单调右移回位
            assertTrue(previousMovingOut <= movingOut)
            assertTrue(previousUnderOut <= underOut)
            previousMovingIn = movingIn
            previousUnderIn = underIn
            previousMovingOut = movingOut
            previousUnderOut = underOut
        }
    }

    @Test
    fun theUnderLayerAlwaysCoversWhatTheMovingLayerExposes() {
        // 任一时刻下层都盖住上层让出来的条带，屏幕上不会露出「下面的下面」（窗口动画同理）
        for (step in 0..200) {
            val eased = step / 200f
            val movingIn = pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, eased)
            val underIn = pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Under, eased)
            assertTrue("push $eased", underIn + 1f >= movingIn)
            val movingOut = pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Moving, eased)
            val underOut = pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Under, eased)
            assertTrue("pop $eased", underOut + 1f >= movingOut)
        }
    }

    @Test
    fun easedProgressUsesTheWindowInterpolator() {
        // 曲线与窗口插值器同一根贝塞尔；也确认 MotionSprings.PushEasing 本身没被改动
        val reference = CubicBezierEasing(0.22f, 0.61f, 0.36f, 1f)
        for (step in 1..99) {
            val fraction = step / 100f
            val elapsed = (fraction * duration * 1_000_000f).toLong()
            val expected = reference.transform(fraction)
            assertEquals(expected, MotionSprings.PushEasing.transform(fraction), 1e-6f)
            assertEquals(expected, pageSlideEased(elapsed, duration), 1e-4f)
        }
    }

    @Test
    fun elapsedTimeIsClampedAndTheEndpointsAreExact() {
        // 首帧严格 0（新页完全在屏幕外），越过时长严格 1
        assertEquals(0f, pageSlideEased(0L, duration), 0f)
        assertEquals(0f, pageSlideEased(-5L, duration), 0f)
        assertEquals(1f, pageSlideEased(duration * 1_000_000L, duration), 0f)
        assertEquals(1f, pageSlideEased(duration * 10L * 1_000_000L, duration), 0f)
        // τ 截断：时长正中间严格落在 [0,1] 内且不越界
        val middle = pageSlideEased(duration * 500_000L, duration)
        assertTrue(middle in 0f..1f)
    }

    @Test
    fun disabledSystemTransitionLandsInOneFrame() {
        // 过渡动画缩放为 0：时长 0，任何时刻都直接到位（与窗口动画「瞬间结束」等价）
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, pageSlideEased(0L, 0)), 0f)
        assertEquals(
            -0.30f,
            pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Under, pageSlideEased(0L, 0)),
            1e-6f,
        )
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Under, pageSlideEased(0L, 0)), 0f)
    }

    @Test
    fun outOfRangeEasedProgressIsClamped() {
        assertEquals(1f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, -1f), 0f)
        assertEquals(0f, pageSlideOffsetFraction(PageSlideKind.Push, PageSlideRole.Moving, 2f), 0f)
        assertEquals(1f, pageSlideOffsetFraction(PageSlideKind.Pop, PageSlideRole.Moving, 2f), 0f)
    }

    /**
     * 交接窗口只在推入时存在：返回的移动层一开始就在原位（`pageSlideOffsetFraction(Pop, Moving, 0f) = 0`），
     * 不构成「整页在视口外」的窗口；关闭一次后也不会再打开（取消 / 无动画 / 首次布局超时都不重开）。
     */
    @Test
    fun onlyAPushOpensTheHandoffWindow() {
        assertTrue(PageSlide(PageSlideKind.Push).pushHandoffOpen)
        assertFalse(PageSlide(PageSlideKind.Pop).pushHandoffOpen)
        val push = PageSlide(PageSlideKind.Push)
        push.closePushHandoff()
        push.markFirstLayout()
        assertFalse("closing is one-way", push.pushHandoffOpen)
    }
}
