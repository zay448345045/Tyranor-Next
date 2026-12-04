package com.core.games;

import org.junit.Test;
import static org.junit.Assert.*;

/** 多指 / 滚轮判据的行为契约；宿主 MotionEvent 分支按这些结论编排。 */
public final class MultiTouchWheelTrackerTest {
    private static final float STEP = MultiTouchWheelTracker.WHEEL_STEP_PX;

    @Test public void singlePointerNeverDrivesTheWheelAndIsNotMultiTouch() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        assertFalse(t.onPointerDown(1, 300f));
        assertFalse(t.gestureWasMultiTouch());
        assertFalse(t.wheelActive());
        assertEquals(0, t.onMove(300f));
        assertEquals(0, t.onMove(300f - 5 * STEP));
        assertFalse(t.wheelUsed());
    }

    @Test public void twoFingerTapWithoutMovementIsNotWheelUse() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        assertTrue(t.onPointerDown(2, 500f));
        assertTrue(t.wheelActive());
        assertEquals(0, t.onMove(501f));          // 1px 抖动不足一步
        assertFalse(t.wheelUsed());
    }

    @Test public void secondPointerDownAnchorsImmediatelySoFirstMoveScrolls() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        assertTrue(t.onPointerDown(2, 100f));
        assertEquals(1, t.onMove(160f));          // 第一段 60px 位移立刻折算为 1 格，不吞掉首段滑动
        assertTrue(t.wheelUsed());
    }

    @Test public void scrollEmitsSignedStepsAndMarksTheGesture() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2, 500f);
        assertEquals(2, t.onMove(500f + 2 * STEP));
        assertEquals(1, t.onMove(500f + 3 * STEP + 10f));   // 余量 10px 留到下一帧
        assertEquals(-2, t.onMove(500f + STEP - 5f));        // -115 + 余量 10 = -105 → 2 格，余 -9
        assertEquals(-1, t.onMove(500f - 5f));               // 再 -39 与余 -9 合成 -48 → 恰好 1 格
        assertTrue(t.wheelUsed());
    }

    /** R18-12 主体：抬到只剩 1 指即退出滚轮态，剩余单指的 MOVE 不再滚动。 */
    @Test public void liftingToOnePointerEndsTheWheelButKeepsTheGestureMultiTouch() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2, 500f);
        assertEquals(1, t.onMove(500f + STEP));
        t.onPointerUp(1, 500f + STEP);
        assertFalse(t.wheelActive());
        assertEquals(0, t.onMove(500f + 6 * STEP));          // 单指移动：不滚动
        assertTrue(t.gestureWasMultiTouch());                // 抬起时仍按多指手势收尾 → 右键不误触
        assertTrue(t.wheelUsed());
    }

    @Test public void liftingTwoFingersAtOnceToZeroEndsTheWheel() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(3, 500f);
        assertTrue(t.wheelActive());
        t.onPointerUp(0, Float.NaN);
        assertFalse(t.wheelActive());
        assertTrue(t.gestureWasMultiTouch());
    }

    /** 第三指落下与三指抬回两指：按剩余触点均值立刻重新锚定，质心跳变不误算滚动，随后移动正常滚动。 */
    @Test public void pointerCountChangeReanchorsAtRemainingAverageInsteadOfEmittingPhantomSteps() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2, 300f);
        assertEquals(0, t.onMove(300f));
        // 第三指落入导致质心瞬间跳到 100f：重锚为 100f，紧接着的第一帧 100f - 4*STEP 相对 100f 立刻正确滚 4 格，
        // 而不是把 300f->100f 的 200px 质心跳变计入滚动。
        assertFalse(t.onPointerDown(3, 100f));
        assertEquals(-4, t.onMove(100f - 4 * STEP));         // y 减小 = 手指上滑 = down
        // 三指抬掉一指回到两指，剩余两指均值跳到 800f：重锚为 800f，仅从 800f 起算后续移动。
        t.onPointerUp(2, 800f);
        assertTrue(t.wheelActive());
        assertEquals(1, t.onMove(800f + STEP));
        // 抬到 1 指再落回 2 指：基数再次改变，同样按新均值 900f 重锚
        t.onPointerUp(1, 800f);
        t.onPointerDown(2, 900f);
        assertEquals(2, t.onMove(900f + 2 * STEP));
    }

    @Test public void stickyGestureFlagsSurviveUntilResetForTheNextGesture() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2, 100f);
        t.onMove(100f + STEP);
        t.onPointerUp(0, Float.NaN);
        assertTrue(t.gestureWasMultiTouch());
        assertTrue(t.wheelUsed());
        t.reset();
        assertFalse(t.gestureWasMultiTouch());
        assertFalse(t.wheelUsed());
        assertFalse(t.wheelActive());
        assertFalse(t.onPointerDown(1, 100f));
    }
}
