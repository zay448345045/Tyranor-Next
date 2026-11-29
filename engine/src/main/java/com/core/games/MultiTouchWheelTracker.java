package com.core.games;

/**
 * 多指滚轮手势判据：把「当前是否处于滚轮态、本帧位移折合几格」从宿主的
 * {@code MotionEvent} 分支里剥出来，使 POINTER_UP 回到单指、非有限坐标、
 * 指数变化重锚这些边界能在 JVM 上直接断言。
 *
 * <p>两个正交状态，缺一则任一方都会出错：
 * <ul>
 *   <li>{@code gestureWasMultiTouch}：本次手势（DOWN→UP）是否曾出现 ≥2 指，
 *       粘到 UP / CANCEL，决定抬手按「双指轻点 = 右键」还是单指点击收尾；</li>
 *   <li>{@code wheelActive}：当前是否 ≥2 指，决定 MOVE 驱动滚轮还是引擎指针。
 *       抬到只剩 1 指即退出并清空累加——剩余单指的 MOVE 不得凭残留继续滚动。</li>
 * </ul>
 *
 * <p>指数变化（POINTER_DOWN / 仍剩 ≥2 指的 POINTER_UP）后均值 y 的含义已变，
 * 下一帧 MOVE 重新锚定而不是沿用旧锚点，避免均值跳变被误算为一段滚动。
 * 方向沿用既有引擎约定：手指沿屏幕向下（y 增大）计为 {@code up}。
 * 无 Android 依赖；宿主负责发射 {@code fbWheel} 与左右键。
 */
final class MultiTouchWheelTracker {
    static final float WHEEL_STEP_PX = 48f;
    static final int MAX_WHEEL_STEPS = 16;

    private boolean gestureWasMultiTouch;
    private boolean wheelActive;
    private boolean wheelUsed;
    private float anchorY = Float.NaN;
    private float accum;

    /** ACTION_DOWN / ACTION_CANCEL：手势结束，全部归零。 */
    void reset() {
        gestureWasMultiTouch = false;
        wheelActive = false;
        wheelUsed = false;
        anchorY = Float.NaN;
        accum = 0f;
    }

    /**
     * 指数增加（ACTION_DOWN / ACTION_POINTER_DOWN）：指数 ≥2 即进入（或保持）滚轮态并
     * 强制下一帧重新锚定；指数 <2 不改变任何状态——单指永远不构成多指手势。
     *
     * @param pointerCount 落下后仍在屏幕上的指数
     * @return 仅当本次手势首次成为多指时为 {@code true}——宿主据此取消待发的
     *         左键按下（迟到的第二指不得再触发点击）。
     */
    boolean onPointerDown(int pointerCount) {
        if (pointerCount < 2) {
            return false;
        }
        boolean firstContact = !gestureWasMultiTouch;
        gestureWasMultiTouch = true;
        wheelActive = true;
        anchorY = Float.NaN;
        accum = 0f;
        return firstContact;
    }

    /**
     * ACTION_POINTER_UP：剩余 ≤1 指即退出滚轮态并清空累加；仍剩 ≥2 指则保持
     * 滚轮态但强制下一帧重新锚定。
     *
     * @param remainingPointers 抬起后仍在屏幕上的指数
     */
    void onPointerUp(int remainingPointers) {
        if (remainingPointers <= 1) {
            wheelActive = false;
        }
        anchorY = Float.NaN;
        accum = 0f;
    }

    /**
     * ACTION_MOVE：仅在滚轮态折算滚轮格数，累加不足一格时跨帧结转。
     *
     * @param averageY 当前所有触点的平均 y
     * @return 有符号格数：正数表示 {@code up}，负数表示 {@code down}，0 表示本帧无滚动。
     *         非有限样本与尚未锚定的首帧均返回 0 且不污染累加。
     */
    int onMove(float averageY) {
        if (!wheelActive || !Float.isFinite(averageY)) {
            return 0;
        }
        if (!Float.isFinite(anchorY)) {
            anchorY = averageY;
            accum = 0f;
            return 0;
        }
        float delta = averageY - anchorY;
        anchorY = averageY;
        if (!Float.isFinite(delta)) {
            accum = 0f;
            return 0;
        }
        accum += delta;
        if (!Float.isFinite(accum)) {
            accum = 0f;
            return 0;
        }
        int steps = (int) Math.min(MAX_WHEEL_STEPS, Math.floor(Math.abs(accum) / WHEEL_STEP_PX));
        if (steps == 0) {
            return 0;
        }
        boolean up = accum > 0f;
        wheelUsed = true;
        float remaining = accum + (up ? -steps * WHEEL_STEP_PX : steps * WHEEL_STEP_PX);
        accum = Math.abs(remaining) >= WHEEL_STEP_PX ? 0f : remaining;
        return up ? steps : -steps;
    }

    /** 当前是否 ≥2 指：宿主据此决定 MOVE 走滚轮还是引擎指针移动。 */
    boolean wheelActive() {
        return wheelActive;
    }

    /** 本次手势是否曾为多指：UP 时宿主据此选双指收尾（松左键；未滚动则右键）。 */
    boolean gestureWasMultiTouch() {
        return gestureWasMultiTouch;
    }

    /** 本次手势是否实际发射过滚轮格：双指收尾时据此抑制右键。 */
    boolean wheelUsed() {
        return wheelUsed;
    }
}
