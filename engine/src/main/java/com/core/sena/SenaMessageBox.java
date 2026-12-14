package com.core.sena;

import android.app.Activity;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.KeyEvent;
import com.core.engine.EngineUiText;
import com.core.engine.R;
import org.tvp.kirikiri2.KrDialogStyle;

/**
 * Kind-0 message box state machine. The engine suspends on the first step that reports one
 * and only advances after the host submits value 0; there is no cancel or timeout.
 */
final class SenaMessageBox {
    private static final String TAG = "SenaMessageBox";
    private final Activity activity;
    private final Handler main = new Handler(Looper.getMainLooper());
    private long handle;
    private Dialog dialog;
    private long pendingRequestId;
    private volatile boolean messageQueued;
    private long lastSubmittedRequestId;
    private boolean stopped = true;

    SenaMessageBox(Activity activity, long handle) {
        this.activity = activity;
        this.handle = handle;
    }

    void resume() {
        stopped = false;
    }

    /** Called by the native step. Post the acknowledgement or UI until the step has returned. */
    public void onMessage(long requestId, int kind, String title, String message) {
        messageQueued = true;
        main.post(() -> {
            messageQueued = false;
            show(requestId, kind, title, message);
        });
    }

    private void show(long requestId, int kind, String title, String message) {
        if (handle == 0 || requestId == 0 || requestId == pendingRequestId
                || requestId == lastSubmittedRequestId) return;
        if (kind != 0) {
            Log.w(TAG, "Acknowledging unknown message box kind=" + kind);
            submit(requestId);
            return;
        }
        if (stopped || activity.isFinishing() || activity.isDestroyed()) {
            submit(requestId);
            return;
        }
        confirm();
        pendingRequestId = requestId;
        dialog = KrDialogStyle.createDialog(activity, title, message, null,
                new String[] {EngineUiText.get(activity, R.string.engine_ok)},
                false, false, (d, which) -> confirm());
        // Consume the full BACK gesture and acknowledge it just like the OK button.
        dialog.setOnKeyListener((d, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) confirm();
            return true;
        });
        dialog.setOnDismissListener(d -> {
            if (dialog == d) confirm();
        });
        dialog.show();
    }

    boolean isPending() {
        return messageQueued || pendingRequestId != 0;
    }

    private void confirm() {
        long requestId = pendingRequestId;
        pendingRequestId = 0;
        dismissQuietly();
        submit(requestId);
    }

    private void submit(long requestId) {
        if (handle != 0 && requestId != 0 && requestId != lastSubmittedRequestId) {
            lastSubmittedRequestId = requestId;
            NativeSena.nativeSubmitMessageboxResult(handle, requestId, 0L);
        }
    }

    void stop() {
        stopped = true;
        confirm();
    }

    void destroy() {
        stop();
        handle = 0;
        messageQueued = false;
        main.removeCallbacksAndMessages(null);
    }

    private void dismissQuietly() {
        Dialog current = dialog;
        dialog = null;
        if (current != null) {
            try {
                current.dismiss();
            } catch (RuntimeException ignored) {
                // activity is already going away
            }
        }
    }
}
