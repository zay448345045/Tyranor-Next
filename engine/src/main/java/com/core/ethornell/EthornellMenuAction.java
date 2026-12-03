package com.core.ethornell;

/** Defers one explicit host-menu action until resume, focus and Surface are all ready. */
final class EthornellMenuAction {
    private Runnable pending;

    void request(Runnable action, boolean resumed, boolean focused, boolean surfaceReady) {
        if (resumed && focused && surfaceReady) {
            // A newer immediate action supersedes anything left by an older dialog callback.
            pending = null;
            action.run();
        } else {
            pending = action;
        }
    }

    void onResume(boolean focused, boolean surfaceReady) {
        if (focused && surfaceReady) runPending();
    }

    void onWindowFocusChanged(boolean focused, boolean resumed, boolean surfaceReady) {
        if (focused && resumed && surfaceReady) runPending();
    }

    void onSurfaceChanged(boolean surfaceReady, boolean resumed, boolean focused) {
        if (surfaceReady && resumed && focused) runPending();
    }

    void dismiss() {
        pending = null;
    }

    private void runPending() {
        Runnable action = pending;
        if (action == null) return;
        // Clear before running so lifecycle callbacks cannot execute the same pulse twice.
        pending = null;
        action.run();
    }

    /** Current attached Surface dimensions, never a cached pointer position. */
    static float[] surfaceCenter(boolean valid, int width, int height) {
        if (!valid || width <= 0 || height <= 0) return null;
        return new float[]{width / 2f, height / 2f};
    }
}
