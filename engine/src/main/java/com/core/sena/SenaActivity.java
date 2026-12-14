package com.core.sena;

import com.core.engine.EngineHostDiagnostic;
import com.core.diagnostics.DiagnosticDetails;
import com.core.diagnostics.DiagnosticTermination;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.core.engine.EnginePlayerOrientation;
import com.core.engine.EngineSessionRegistry;
import com.core.engine.EngineStartupOverlay;
import com.core.engine.EngineThemeColors;
import com.core.engine.EngineUiText;
import com.core.engine.LaunchContract;
import com.core.engine.R;
import com.core.input.InputRemapController;
import com.core.nativeplugin.NativeRuntimePack;

/** SoftPAL (sena-rs) host: Java frame pump over the engine's RGBA ABI. */
public final class SenaActivity extends AppCompatActivity implements Choreographer.FrameCallback {
    private static final String TAG = "SenaHost";
    private static final long FRAME_INTERVAL_MS = 16L;
    private static final float MAX_STEP_MS = 250f;
    private static final long BACK_EXIT_WINDOW_MS = 2_000L;
    private static final long FIRST_FRAME_TIMEOUT_NS = 120_000_000_000L;
    private static final long FRAME_WARNING_NS = 5_000_000_000L;
    private static final int NO_TOUCH = -1;

    private long handle;
    private FrameLayout root;
    private FrameLayout gameContent;
    private SenaFrameView view;
    private EngineStartupOverlay loadingOverlay;
    private OneShotPreDrawListener startupPreDraw;
    private final Runnable onStartupDrawn = () -> {
        startupDrawn = true;
        maybeInitializeEngine();
    };
    private final Runnable onFirstGameFrameDrawn = this::onFirstGameFrameDrawn;
    private boolean resumed;
    private boolean startupDrawn;
    private boolean initializationAttempted;
    private boolean startupFailed;
    private Runnable startupFailureListener;
    private long firstFrameRemainingNanos = FIRST_FRAME_TIMEOUT_NS;
    private SenaMessageBox messageBox;
    private SenaInputSink input;
    private InputRemapController remap;
    private boolean running;
    private boolean debug;
    private long lastFrameNanos;
    private float pendingMs;
    private long lastBackMs;
    private long lastFrameGeneration;
    private long frameWatchStartedNanos;
    private boolean frameWarningLogged;
    private int touchPointerId = NO_TOUCH;
    private float lastFrameX;
    private float lastFrameY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        EngineHostDiagnostic.bind(this);
        EnginePlayerOrientation.lockOnCreate(this, savedInstanceState);
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        root = new FrameLayout(this);
        gameContent = new FrameLayout(this);
        view = new SenaFrameView(this);
        view.setIntegerScale(getIntent().getBooleanExtra(LaunchContract.EXTRA_SENA_INTEGER_SCALE, false));
        view.setFirstFrameDrawnListener(onFirstGameFrameDrawn);
        view.setOnTouchListener(this::onTouch);
        gameContent.addView(view, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(gameContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        loadingOverlay = new EngineStartupOverlay(this);
        loadingOverlay.attachTo(root);
        setContentView(root);
        installBackHandling();

        // Let the loading view draw before synchronous native initialization on the host thread.
        startupPreDraw = OneShotPreDrawListener.add(root, () -> root.post(onStartupDrawn));
    }

    private void maybeInitializeEngine() {
        if (!startupDrawn || !resumed || initializationAttempted || isFinishing() || isDestroyed()) return;
        initializationAttempted = true;
        Intent intent = getIntent();
        if (!LaunchContract.LAUNCH_MODE_SOFTPAL.equals(
                intent.getStringExtra(LaunchContract.LAUNCH_MODE))) {
            failStartup(R.string.sena_host_invalid_launch, EngineHostDiagnostic.ENGINE_GAME_DIRECTORY_INVALID);
            return;
        }
        String gameRoot = gameRootOf(intent);
        if (gameRoot == null || gameRoot.isEmpty()) {
            failStartup(R.string.sena_host_create_failed, EngineHostDiagnostic.ENGINE_GAME_DIRECTORY_INVALID);
            return;
        }
        String library = NativeRuntimePack.libraryPath(this, NativeRuntimePack.PACK_SENA, "libsena.so");
        if (library == null) {
            failStartup(R.string.sena_host_library_missing, EngineHostDiagnostic.ENGINE_LIBRARY_UNAVAILABLE);
            return;
        }
        String nls = valueOrDefault(intent.getStringExtra(LaunchContract.EXTRA_SENA_NLS), "sjis");
        String lang = valueOrDefault(intent.getStringExtra(LaunchContract.EXTRA_SENA_LANG), "jp");
        debug = intent.getBooleanExtra(LaunchContract.EXTRA_SENA_DEBUG, false);

        int width = view.getWidth();
        int height = view.getHeight();
        try {
            NativeSena.nativeSetEngineLibraryPath(library);
            if (!NativeSena.nativeInitAndroidContext(getApplicationContext())) {
                EngineHostDiagnostic.ENGINE_AUDIO_INITIALIZATION_FAILED.record(this);
                Log.w(TAG, "initAndroidContext failed; audio may be unavailable");
            }
            handle = NativeSena.nativeCreate(gameRoot, nls, lang, width, height);
        } catch (LinkageError failure) {
            Log.e(TAG, "Unable to load the Sena JNI bridge", failure);
            failStartup(R.string.sena_host_library_missing, EngineHostDiagnostic.ENGINE_LIBRARY_UNAVAILABLE);
            return;
        }
        if (handle == 0) {
            failStartup(R.string.sena_host_create_failed, EngineHostDiagnostic.ENGINE_NATIVE_INITIALIZATION_FAILED);
            return;
        }
        EngineSessionRegistry.record(this, EngineSessionRegistry.HOST_SENA, gameRoot);
        messageBox = new SenaMessageBox(this, handle);
        NativeSena.nativeSetMessageboxCallback(handle, messageBox);
        input = new SenaInputSink(this);
        String gameId = valueOrDefault(intent.getStringExtra(LaunchContract.ROOT_URI), gameRoot);
        remap = InputRemapController.Companion.install(this, gameContent, gameId,
                EngineThemeColors.fromIntent(intent), input, false);
        Log.i(TAG, "create ok root=" + gameRoot + " nls=" + nls + " lang=" + lang
                + " size=" + width + "x" + height);
        resumeEngine();
    }

    private void installBackHandling() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (remap != null && !isStartupScreenVisible() && remap.handleBack()) {
                    lastBackMs = 0L;
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (lastBackMs != 0L && now - lastBackMs <= BACK_EXIT_WINDOW_MS) {
                    userRequestedExit = true;
                    finish();
                    return;
                }
                lastBackMs = now;
                toast(R.string.engine_fb_back_again_to_exit, Toast.LENGTH_SHORT);
            }
        });
    }

    private void onFirstGameFrameDrawn() {
        if (isFinishing() || isDestroyed() || startupFailed) return;
        Log.i(TAG, "first game frame drawn");
        loadingOverlay.reveal();
    }

    private void immersive() {
        if (debug) Log.d(TAG, "immersive");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        WindowInsetsControllerCompat bars =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        bars.hide(WindowInsetsCompat.Type.systemBars());
        bars.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    private static String valueOrDefault(String value, String fallback) {
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static String gameRootOf(Intent intent) {
        return valueOrDefault(intent.getStringExtra(LaunchContract.PATH),
                intent.getStringExtra(LaunchContract.GAME_PATH));
    }

    public boolean hasStartupFailed() {
        return startupFailed;
    }

    public void setStartupFailureListener(Runnable listener) {
        startupFailureListener = listener;
    }

    private boolean isStartupScreenVisible() {
        return loadingOverlay.getVisibility() == View.VISIBLE;
    }

    private boolean userRequestedExit;

    private void failStartup(int stringRes, EngineHostDiagnostic diagnostic) {
        startupFailed = true;
        running = false;
        if (handle != 0) NativeSena.nativeSetAudioPaused(handle, true);
        loadingOverlay.fail(stringRes == 0 ? null : EngineUiText.get(this, stringRes), diagnostic);
        if (startupFailureListener != null) startupFailureListener.run();
    }

    private void toast(int stringRes, int duration) {
        Toast.makeText(this, EngineUiText.get(this, stringRes), duration).show();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // singleInstance keeps the original game, settings, and playtime session.
        String requestedRoot = gameRootOf(intent);
        boolean rejected = requestedRoot != null && !requestedRoot.equals(gameRootOf(getIntent()));
        EngineHostDiagnostic.recordAdmission(intent, rejected);
        if (rejected) {
            toast(R.string.engine_another_game_running, Toast.LENGTH_SHORT);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        EnginePlayerOrientation.saveState(this, outState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        EnginePlayerOrientation.applyLocked(this);
        resumed = true;
        immersive();
        if (startupFailed) return;
        if (handle == 0) maybeInitializeEngine();
        else resumeEngine();
    }

    private void resumeEngine() {
        messageBox.resume();
        if (remap != null) remap.onResume();
        boolean audio = NativeSena.nativeSetAudioPaused(handle, false);
        Log.i(TAG, "resume audio=" + audio);
        running = true;
        lastFrameNanos = 0L;
        frameWatchStartedNanos = 0L;
        frameWarningLogged = false;
        pendingMs = 0f;
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    protected void onPause() {
        resumed = false;
        running = false;
        lastBackMs = 0L;
        Choreographer.getInstance().removeFrameCallback(this);
        cancelTouch();
        if (input != null) input.releaseAll();
        boolean audio = handle != 0 && NativeSena.nativeSetAudioPaused(handle, true);
        Log.i(TAG, "pause audio=" + audio);
        if (remap != null) remap.onPause();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (messageBox != null) messageBox.stop();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        if (startupPreDraw != null) startupPreDraw.removeListener();
        if (root != null) root.removeCallbacks(onStartupDrawn);
        if (view != null) {
            view.setFirstFrameDrawnListener(null);
            view.removeCallbacks(onFirstGameFrameDrawn);
        }
        startupFailureListener = null;
        if (loadingOverlay != null) loadingOverlay.dispose();
        if (messageBox != null) messageBox.destroy();
        if (handle != 0) {
            NativeSena.nativeSetMessageboxCallback(handle, null);
            NativeSena.nativeDestroy(handle);
            handle = 0;
        }
        if (remap != null) remap.onDestroy();
        EngineSessionRegistry.clear(this, EngineSessionRegistry.HOST_SENA);
        super.onDestroy();
        // The app's pause callback checkpoints playtime synchronously before normal teardown.
        // Let Android recreate the Activity in this process when configuration changes require it.
        if (isFinishing()) {
            if (startupFailed) EngineHostDiagnostic.recordTermination(this, DiagnosticTermination.STARTUP_FAILED);
            else if (userRequestedExit) EngineHostDiagnostic.recordTermination(this, DiagnosticTermination.NORMAL);
            android.os.Process.killProcess(android.os.Process.myPid());
        }
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        if (!running || handle == 0) return;
        long elapsedNanos = lastFrameNanos == 0L ? 0L : Math.max(0L, frameTimeNanos - lastFrameNanos);
        lastFrameNanos = frameTimeNanos;
        pendingMs += Math.min(elapsedNanos / 1_000_000f, MAX_STEP_MS);
        if (loadingOverlay.isLoading() && hasWindowFocus() && !messageBox.isPending()) {
            firstFrameRemainingNanos -= elapsedNanos;
            if (firstFrameRemainingNanos <= 0L) {
                Log.w(TAG, "Timed out waiting for the first game frame");
                failStartup(0, EngineHostDiagnostic.ENGINE_SENA_FIRST_FRAME_TIMEOUT);
                return;
            }
        }
        if (pendingMs < FRAME_INTERVAL_MS) {
            Choreographer.getInstance().postFrameCallback(this);
            return;
        }
        int stepMs = Math.round(Math.min(pendingMs, MAX_STEP_MS));
        pendingMs = 0f;
        int status = NativeSena.nativeStep(handle, stepMs);
        if (debug) Log.d(TAG, "step ms=" + stepMs + " status=" + status);
        if (status != 0) {
            Log.i(TAG, "native step ended status=" + status);
            if (status == 2 && isStartupScreenVisible()) {
                failStartup(0, EngineHostDiagnostic.ENGINE_NATIVE_INITIALIZATION_FAILED);
            } else {
                if (status == 2) EngineHostDiagnostic.ENGINE_NATIVE_RUNTIME_FAILED.record(this, new DiagnosticDetails(status));
                else if (status == 1) userRequestedExit = true; // Native orderly completion.
                finish();
            }
            return;
        }
        long generation = NativeSena.nativeFrameGeneration(handle);
        if (generation != 0L && generation != lastFrameGeneration
                && !(loadingOverlay.isLoading() && messageBox.isPending())
                && view.copyAndDraw(handle)) {
            lastFrameGeneration = generation;
            frameWatchStartedNanos = frameTimeNanos;
            frameWarningLogged = false;
        } else if (frameWatchStartedNanos == 0L || messageBox.isPending()) {
            frameWatchStartedNanos = frameTimeNanos;
            frameWarningLogged = false;
        } else if (!frameWarningLogged && frameTimeNanos - frameWatchStartedNanos >= FRAME_WARNING_NS) {
            Log.w(TAG, lastFrameGeneration == 0L ? "first frame not ready after 5s"
                    : "frame generation stalled at " + lastFrameGeneration);
            frameWarningLogged = true;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    private boolean onTouch(View v, MotionEvent event) {
        if (handle == 0) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelTouch();
        } else if (action == MotionEvent.ACTION_DOWN) {
            cancelTouch();
            float[] point = view.toFrame(event.getX(), event.getY());
            if (point != null) {
                touchPointerId = event.getPointerId(0);
                sendTouch(0, point[0], point[1]);
            }
        } else if (touchPointerId != NO_TOUCH) {
            int index = event.findPointerIndex(touchPointerId);
            if (index < 0) {
                cancelTouch();
            } else if (action == MotionEvent.ACTION_MOVE ||
                    ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
                            && event.getActionIndex() == index)) {
                float[] point = view.toFrame(event.getX(index), event.getY(index));
                if (action == MotionEvent.ACTION_MOVE) {
                    if (point != null) sendTouch(1, point[0], point[1]);
                } else if (point == null || (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    cancelTouch();
                } else {
                    sendTouch(2, point[0], point[1]);
                    touchPointerId = NO_TOUCH;
                }
            }
        }
        return true;
    }

    private void cancelTouch() {
        if (touchPointerId == NO_TOUCH) return;
        sendTouch(3, lastFrameX, lastFrameY);
        touchPointerId = NO_TOUCH;
    }

    private void sendTouch(int phase, float x, float y) {
        lastFrameX = x;
        lastFrameY = y;
        if (debug) Log.d(TAG, "touch phase=" + phase);
        NativeSena.nativeTouch(handle, phase, x, y);
    }

    void sendKey(String name, boolean down) {
        if (handle != 0) {
            if (debug) Log.d(TAG, "key " + name + " down=" + down);
            NativeSena.nativeKey(handle, name, down);
        }
    }

    void sendMouseButton(int button, boolean down) {
        if (handle != 0) {
            if (debug) Log.d(TAG, "mouse button=" + button + " down=" + down);
            NativeSena.nativeMouseButton(handle, button, down);
        }
    }

    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        if (remap != null && !isStartupScreenVisible() && remap.dispatchKeyEvent(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (remap != null && !isStartupScreenVisible() && remap.dispatchGenericMotionEvent(event)) return true;
        return super.dispatchGenericMotionEvent(event);
    }
}
