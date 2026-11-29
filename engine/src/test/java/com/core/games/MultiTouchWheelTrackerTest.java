package com.core.games;

import org.junit.Test;
import static org.junit.Assert.*;

/** 多指 / 滚轮判据的行为契约；宿主 MotionEvent 分支按这些结论编排。 */
public final class MultiTouchWheelTrackerTest {
    private static final float STEP = MultiTouchWheelTracker.WHEEL_STEP_PX;

    @Test public void singlePointerNeverDrivesTheWheelAndIsNotMultiTouch() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        assertFalse(t.onPointerDown(1));
        assertFalse(t.gestureWasMultiTouch());
        assertFalse(t.wheelActive());
        assertEquals(0, t.onMove(300f));
        assertEquals(0, t.onMove(300f - 5 * STEP));
        assertFalse(t.wheelUsed());
    }

    @Test public void twoFingerTapWithoutMovementIsNotWheelUse() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        assertTrue(t.onPointerDown(2));
        assertTrue(t.wheelActive());
        assertEquals(0, t.onMove(500f));          // 首帧只锚定
        assertEquals(0, t.onMove(501f));          // 1px 抖动不足一步
        assertFalse(t.wheelUsed());
    }

    @Test public void scrollEmitsSignedStepsAndMarksTheGesture() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2);
        t.onMove(500f);
        assertEquals(2, t.onMove(500f + 2 * STEP));
        assertEquals(1, t.onMove(500f + 3 * STEP + 10f));   // 余量 10px 留到下一帧
        assertEquals(-2, t.onMove(500f + STEP - 5f));        // -115 + 余量 10 = -105 → 2 格，余 -9
        assertEquals(-1, t.onMove(500f - 5f));               // 再 -39 与余 -9 合成 -48 → 恰好 1 格
        assertTrue(t.wheelUsed());
    }

    /** R18-12 主体：抬到只剩 1 指即退出滚轮态，剩余单指的 MOVE 不再滚动。 */
    @Test public void liftingToOnePointerEndsTheWheelButKeepsTheGestureMultiTouch() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2);
        t.onMove(500f);
        assertEquals(1, t.onMove(500f + STEP));
        t.onPointerUp(1);
        assertFalse(t.wheelActive());
        assertEquals(0, t.onMove(500f + 6 * STEP));          // 单指移动：不滚动
        assertTrue(t.gestureWasMultiTouch());                // 抬起时仍按多指手势收尾 → 右键不误触
        assertTrue(t.wheelUsed());
    }

    @Test public void liftingTwoFingersAtOnceToZeroEndsTheWheel() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(3);
        assertTrue(t.wheelActive());
        t.onPointerUp(0);
        assertFalse(t.wheelActive());
        assertTrue(t.gestureWasMultiTouch());
    }

    /** 第三指落下改变均值基数：下一帧必须重新锚定，不得把基数跳变算成位移。 */
    @Test public void pointerCountChangeReanchorsInsteadOfEmittingPhantomSteps() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2);
        t.onMove(300f);
        t.onPointerDown(3);
        assertEquals(0, t.onMove(300f - 4 * STEP));          // 3 指均值与 2 指均值不可比 → 重新锚定
        assertEquals(-1, t.onMove(300f - 5 * STEP));         // y 减小 = 手指上滑 = down
        // 抬到 1 指再落回 2 指：基数再次改变，同样重新锚定
        t.onPointerUp(1);
        t.onPointerDown(2);
        assertEquals(0, t.onMove(900f));
        assertEquals(2, t.onMove(900f + 2 * STEP));
    }

    @Test public void stickyGestureFlagsSurviveUntilResetForTheNextGesture() {
        MultiTouchWheelTracker t = new MultiTouchWheelTracker();
        t.onPointerDown(2);
        t.onMove(100f);
        t.onMove(100f + STEP);
        t.onPointerUp(0);
        assertTrue(t.gestureWasMultiTouch());
        assertTrue(t.wheelUsed());
        t.reset();
        assertFalse(t.gestureWasMultiTouch());
        assertFalse(t.wheelUsed());
        assertFalse(t.wheelActive());
        assertFalse(t.onPointerDown(1));
    }
}
