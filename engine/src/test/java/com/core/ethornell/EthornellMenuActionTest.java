package com.core.ethornell;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public final class EthornellMenuActionTest {
    @Test public void immediateActionRunsOnceDespiteRepeatedLifecycleCallbacks() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, true, true, true);
        state.onResume(true, true);
        state.onWindowFocusChanged(true, true, true);
        state.onSurfaceChanged(true, true, true);
        assertEquals(1, runs.get());
    }

    @Test public void focusBeforeResumeRunsOnlyWhenResumeArrives() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, false, false, true);
        state.onWindowFocusChanged(true, false, true);
        assertEquals(0, runs.get());
        state.onResume(true, true);
        assertEquals(1, runs.get());
        state.onWindowFocusChanged(true, true, true);
        state.onSurfaceChanged(true, true, true);
        assertEquals(1, runs.get());
    }

    @Test public void resumeBeforeFocusRunsOnlyWhenFocusArrives() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, true, false, true);
        state.onResume(false, true);
        assertEquals(0, runs.get());
        state.onWindowFocusChanged(true, true, true);
        state.onResume(true, true);
        assertEquals(1, runs.get());
    }

    @Test public void neitherResumeNorFocusAloneReleasesPendingAction() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, false, false, true);
        state.onResume(false, true);
        state.onWindowFocusChanged(true, false, true);
        state.onWindowFocusChanged(false, true, true);
        assertEquals(0, runs.get());
        state.onWindowFocusChanged(true, true, true);
        assertEquals(1, runs.get());
    }

    @Test public void surfaceBeforeResumeAndFocusWaitsForBothLifecycleGates() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, false, false, false);
        state.onSurfaceChanged(true, false, false);
        state.onWindowFocusChanged(true, false, true);
        assertEquals(0, runs.get());
        state.onResume(true, true);
        assertEquals(1, runs.get());
    }

    @Test public void resumeAndFocusBeforeSurfaceRunOnceWhenSurfaceArrives() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, true, true, false);
        state.onResume(true, false);
        state.onWindowFocusChanged(true, true, false);
        assertEquals(0, runs.get());
        state.onSurfaceChanged(true, true, true);
        state.onSurfaceChanged(true, true, true);
        state.onResume(true, true);
        state.onWindowFocusChanged(true, true, true);
        assertEquals(1, runs.get());
    }

    @Test public void invalidSurfaceCallbacksNeitherRunNorDropPendingAction() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger runs = new AtomicInteger();
        state.request(runs::incrementAndGet, true, true, false);
        state.onSurfaceChanged(false, true, true);
        state.onSurfaceChanged(false, true, true);
        state.onResume(true, false);
        state.onWindowFocusChanged(true, true, false);
        assertEquals(0, runs.get());
        state.onSurfaceChanged(true, true, true);
        assertEquals(1, runs.get());
    }

    @Test public void dismissDropsPendingAndImmediateActionSupersedesOlderPending() {
        EthornellMenuAction state = new EthornellMenuAction();
        AtomicInteger oldRuns = new AtomicInteger(), newRuns = new AtomicInteger();
        state.request(oldRuns::incrementAndGet, false, false, true);
        state.dismiss();
        state.onResume(true, true);
        state.onSurfaceChanged(true, true, true);
        assertEquals(0, oldRuns.get());

        state.request(oldRuns::incrementAndGet, true, false, true);
        state.request(newRuns::incrementAndGet, true, true, true);
        state.onWindowFocusChanged(true, true, true);
        assertEquals(0, oldRuns.get());
        assertEquals(1, newRuns.get());
    }

    @Test public void menuPulseUsesCurrentSurfaceCenterAndRejectsInvalidSurface() {
        assertArrayEquals(new float[]{400.5f, 300.5f},
                EthornellMenuAction.surfaceCenter(true, 801, 601), 0f);
        assertNull(EthornellMenuAction.surfaceCenter(false, 801, 601));
        assertNull(EthornellMenuAction.surfaceCenter(true, 0, 601));
        assertNull(EthornellMenuAction.surfaceCenter(true, 801, -1));
    }
}
