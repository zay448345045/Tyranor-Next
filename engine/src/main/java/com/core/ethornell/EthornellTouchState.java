package com.core.ethornell;

import com.core.games.MultiTouchWheelTracker;

/** Touch gesture state without Android dependencies; the host only adapts MotionEvent values. */
final class EthornellTouchState {
    interface Listener {
        void move(float x, float y);
        void left(boolean down);
        void leftTimer(boolean armed);
        void right(float x, float y);
        void wheel(boolean up);
        void cancel();
    }

    private final MultiTouchWheelTracker wheelTracker = new MultiTouchWheelTracker();
    private final Listener listener;
    private int primaryPointer = -1;
    private boolean leftPressed;
    private boolean leftPending;

    EthornellTouchState(Listener listener) {
        this.listener = listener;
    }

    int primaryPointer() {
        return primaryPointer;
    }

    void down(int pointerId, float x, float y, boolean inside) {
        if (primaryPointer != -1 || leftPressed || wheelTracker.gestureWasMultiTouch()) cancel();
        else reset();
        if (!inside) return;
        primaryPointer = pointerId;
        leftPending = true;
        listener.move(x, y);
        listener.leftTimer(true);
    }

    /** Runs after the host's short left-press delay; late callbacks are harmless after reset. */
    void fireLeft() {
        if (!leftPending || primaryPointer == -1 || wheelTracker.gestureWasMultiTouch()) return;
        leftPending = false;
        leftPressed = true;
        listener.left(true);
    }

    void pointerDown(int pointerCount, float averageY) {
        // The first additional finger retracts the primary left button exactly once.
        if (wheelTracker.onPointerDown(pointerCount, averageY)) releaseLeft();
    }

    void move(float averageY, boolean primaryPresent, float primaryX, float primaryY, boolean inside) {
        if (wheelTracker.wheelActive()) {
            int steps = wheelTracker.onMove(averageY);
            for (int i = 0; i < Math.abs(steps); i++) listener.wheel(steps > 0);
            return;
        }
        if (!primaryPresent) return;
        if (!inside) {
            if (!Float.isFinite(primaryX) || !Float.isFinite(primaryY)) {
                cancel();
                return;
            }
            // LEFT UP must carry the actual out-of-bounds position, not the cached DOWN position.
            listener.move(primaryX, primaryY);
            releaseLeft();
            primaryPointer = -1;
            return;
        }
        listener.move(primaryX, primaryY);
    }

    void pointerUp(int remainingPointers, float remainingAverageY, boolean primaryLifted) {
        wheelTracker.onPointerUp(remainingPointers, remainingAverageY);
        if (primaryLifted) {
            releaseLeft();
            primaryPointer = -1;
        }
    }

    void up(float x, float y, boolean inside) {
        if (wheelTracker.gestureWasMultiTouch()) {
            releaseLeft();
            if (!wheelTracker.wheelUsed() && inside) listener.right(x, y);
        } else {
            if (!inside) {
                if (!Float.isFinite(x) || !Float.isFinite(y)) {
                    if (primaryPointer != -1 || leftPressed || leftPending) {
                        cancel();
                        return;
                    }
                } else if (leftPressed || leftPending) {
                    listener.move(x, y);
                }
                releaseLeft();
            } else if (leftPending) {
                // Quick single tap: emit one atomic click instead of the delayed held button.
                listener.move(x, y);
                cancelPendingLeft();
                listener.left(true);
                listener.left(false);
            } else {
                if (leftPressed) listener.move(x, y);
                releaseLeft();
            }
        }
        reset();
    }

    void cancel() {
        reset();
        listener.cancel();
    }

    /** Host lifecycle cancellation already emits the native CANCEL through releaseInput. */
    void reset() {
        cancelPendingLeft();
        primaryPointer = -1;
        leftPressed = false;
        wheelTracker.reset();
    }

    private void cancelPendingLeft() {
        if (!leftPending) return;
        leftPending = false;
        listener.leftTimer(false);
    }

    private void releaseLeft() {
        cancelPendingLeft();
        if (!leftPressed) return;
        leftPressed = false;
        listener.left(false);
    }

    static boolean inside(float x, float y, int width, int height) {
        return Float.isFinite(x) && Float.isFinite(y) && width > 0 && height > 0
                && x >= 0 && y >= 0 && x < width && y < height;
    }
}
