package com.core.ethornell;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public final class EthornellTouchStateTest {
    private static final float STEP = 48f;

    private static final class Recorder implements EthornellTouchState.Listener {
        final List<String> events = new ArrayList<>();
        int timerArms, timerCancels;
        @Override public void move(float x, float y) { events.add("move:" + x + ":" + y); }
        @Override public void left(boolean down) { events.add("left:" + down); }
        @Override public void leftTimer(boolean armed) { if (armed) timerArms++; else timerCancels++; }
        @Override public void right(float x, float y) { events.add("right:" + x + ":" + y); }
        @Override public void wheel(boolean up) { events.add("wheel:" + up); }
        @Override public void cancel() { events.add("cancel"); }
        long count(String prefix) { return events.stream().filter(event -> event.startsWith(prefix)).count(); }
    }

    @Test public void singleFingerKeepsOrdinaryLeftClickBehavior() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(7, 20, 30, true);
        assertEquals(7, state.primaryPointer());
        state.move(30, true, 25, 35, true);
        state.up(25, 35, true);
        assertEquals(List.of("move:20.0:30.0", "move:25.0:35.0",
                "move:25.0:35.0", "left:true", "left:false"), out.events);
        assertEquals(-1, state.primaryPointer());
        assertEquals(1, out.timerArms);
        assertEquals(1, out.timerCancels);
        assertEquals(0, out.count("right:"));
    }

    @Test public void twoFingerTapRetractsLeftAndEmitsExactlyOneRightClick() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.pointerDown(2, 100);
        state.fireLeft(); // A stale timer callback cannot emit LEFT DOWN after cancellation.
        state.pointerUp(1, 30, false);
        state.up(20, 30, true);
        assertEquals(0, out.count("left:true"));
        assertEquals(0, out.count("left:false"));
        assertEquals(1, out.count("right:"));
        state.up(20, 30, true); // Stale duplicate UP cannot repeat the gesture.
        assertEquals(1, out.count("right:"));
        assertEquals(0, out.count("left:false"));
    }

    @Test public void delayedSinglePressFiresOnceAndReleasesOnUp() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.fireLeft();
        state.fireLeft();
        state.move(35, true, 25, 35, true);
        state.up(25, 35, true);
        assertEquals(1, out.count("left:true"));
        assertEquals(1, out.count("left:false"));
        assertEquals(0, out.count("right:"));
    }

    @Test public void lateSecondFingerReleasesAnAlreadyPressedLeftBeforeRightClick() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.fireLeft();
        state.pointerDown(2, 100);
        state.up(20, 30, true);
        assertEquals(1, out.count("left:true"));
        assertEquals(1, out.count("left:false"));
        assertEquals(1, out.count("right:"));
    }

    @Test public void verticalTwoFingerScrollEmitsWheelAndSuppressesRightClick() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 100, true);
        state.pointerDown(2, 100);
        state.move(100 + 2 * STEP, true, 20, 100 + 2 * STEP, true);
        state.move(100 + STEP, true, 20, 100 + STEP, true);
        assertEquals(2, out.count("wheel:true"));
        assertEquals(1, out.count("wheel:false"));
        state.pointerUp(1, 100 + STEP, false);
        // Remaining one-finger movement may reposition, but cannot continue the wheel.
        state.move(100 + 8 * STEP, true, 20, 100 + 8 * STEP, true);
        assertEquals(3, out.count("wheel:"));
        state.up(20, 100 + 8 * STEP, true);
        assertEquals(0, out.count("right:"));
        assertEquals(0, out.count("left:false"));
    }

    @Test public void cancelReleasesGestureWithoutRightClickOrStickyLeft() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.pointerDown(2, 100);
        state.move(100 + STEP, true, 20, 100 + STEP, true);
        state.cancel();
        assertEquals(0, out.count("left:false"));
        assertEquals(1, out.count("cancel"));
        assertEquals(-1, state.primaryPointer());
        state.up(20, 30, true);
        assertEquals(0, out.count("right:"));
        assertEquals(1, out.count("cancel"));

        state.down(2, 40, 50, true);
        state.up(40, 50, true);
        assertEquals(1, out.count("left:true"));
        assertEquals(1, out.count("left:false"));
        assertEquals(0, out.count("right:"));
    }

    @Test public void thirdPointerDoesNotRetractLeftTwiceOrDuplicateRightClick() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.pointerDown(2, 80);
        state.pointerDown(3, 100);
        state.pointerUp(2, 90, false);
        state.pointerUp(1, 30, false);
        state.up(20, 30, true);
        assertEquals(0, out.count("left:false"));
        assertEquals(1, out.count("right:"));
        assertEquals(0, out.count("wheel:"));
    }

    @Test public void primaryLiftBeforeRemainingFingerStillClosesMultiTouchCleanly() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.pointerDown(2, 80);
        state.pointerUp(1, 130, true);
        assertEquals(-1, state.primaryPointer());
        state.move(130, false, Float.NaN, Float.NaN, false);
        state.up(50, 130, true);
        assertEquals(0, out.count("left:false"));
        assertEquals(1, out.count("right:50.0:130.0"));
    }

    @Test public void finiteOutOfBoundsMoveUpdatesPositionBeforeLeftUp() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.fireLeft();
        state.move(30, true, -1, 30, false);
        state.up(-1, 30, false);
        assertEquals(List.of("move:20.0:30.0", "left:true", "move:-1.0:30.0", "left:false"), out.events);
        assertEquals(-1, state.primaryPointer());
        assertEquals(0, out.count("right:"));
        assertEquals(0, out.count("cancel"));
    }

    @Test public void finiteOutOfBoundsUpAlsoUpdatesPositionBeforeLeftUp() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.fireLeft();
        state.up(-1, 30, false);
        assertEquals(List.of("move:20.0:30.0", "left:true", "move:-1.0:30.0", "left:false"), out.events);
        assertEquals(-1, state.primaryPointer());
        assertEquals(0, out.count("right:"));
    }

    @Test public void nonFiniteMoveCancelsWithoutPoisoningPositionOrLeavingStickyInput() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.fireLeft();
        state.move(30, true, Float.NaN, 30, false);
        assertEquals(List.of("move:20.0:30.0", "left:true", "cancel"), out.events);
        assertEquals(-1, state.primaryPointer());
        state.up(20, 30, true);
        assertEquals(0, out.count("right:"));
        assertEquals(1, out.count("cancel"));

        state.down(2, 40, 50, true);
        state.up(40, 50, true);
        assertEquals(2, out.count("left:true"));
        assertEquals(1, out.count("left:false"));
        assertEquals(0, out.count("right:"));
        assertFalse(out.events.contains("move:NaN:30.0"));
    }

    @Test public void nonFiniteUpCancelsHeldPressWithoutRightClick() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.fireLeft();
        state.up(Float.POSITIVE_INFINITY, 30, false);
        assertEquals(List.of("move:20.0:30.0", "left:true", "cancel"), out.events);
        assertEquals(-1, state.primaryPointer());
        state.up(20, 30, true);
        assertEquals(0, out.count("right:"));
        assertEquals(0, out.count("left:false"));
        assertEquals(1, out.count("cancel"));
    }

    @Test public void leavingBoundsBeforeDelayedPressCannotProduceLaterClick() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.move(30, true, -1, 30, false);
        assertEquals(List.of("move:20.0:30.0", "move:-1.0:30.0"), out.events);
        assertEquals(-1, state.primaryPointer());
        state.fireLeft();
        state.up(20, 30, true);
        assertEquals(0, out.count("right:"));
        assertEquals(0, out.count("left:true"));
        assertEquals(0, out.count("left:false"));

        assertTrue(EthornellTouchState.inside(0, 0, 100, 50));
        assertFalse(EthornellTouchState.inside(100, 0, 100, 50));
        assertFalse(EthornellTouchState.inside(0, 50, 100, 50));
        assertFalse(EthornellTouchState.inside(Float.NaN, 0, 100, 50));
        assertFalse(EthornellTouchState.inside(0, 0, 0, 50));
    }

    @Test public void unexpectedNewDownCancelsPreviousGestureBeforeStartingFresh() {
        Recorder out = new Recorder();
        EthornellTouchState state = new EthornellTouchState(out);
        state.down(1, 20, 30, true);
        state.down(2, 40, 50, true);
        assertEquals(1, out.count("cancel"));
        assertEquals(2, state.primaryPointer());
        state.up(40, 50, true);
        assertEquals(1, out.count("left:true"));
        // The old pending state is cancelled before it can emit any button edge.
        assertEquals(1, out.count("left:false"));
        assertEquals(0, out.count("right:"));
    }
}
