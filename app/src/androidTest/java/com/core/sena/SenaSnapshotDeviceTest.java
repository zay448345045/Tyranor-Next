package com.core.sena;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.ActivityManager;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.core.engine.EngineSessionRegistry;
import com.core.engine.LaunchContract;
import com.core.nativeplugin.NativeRuntimePack;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Opt-in snapshot helper: start the real host, save the first stable frame, then exit. */
@RunWith(AndroidJUnit4.class)
public final class SenaSnapshotDeviceTest {
    private static final String HOST = EngineSessionRegistry.HOST_SENA;
    private static final String PROCESS_SUFFIX = ":sena";

    @Test public void saveTitleFrame() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        File sample = SenaDeviceAcceptance.requireSample(app);
        File output = SenaDeviceAcceptance.requireScreenshotDirectory();
        assertTrue(NativeRuntimePack.ensure(app, NativeRuntimePack.PACK_SENA));
        assertTrue(hostPid(app) == 0);
        EngineSessionRegistry.clear(app, HOST);
        assertNull(EngineSessionRegistry.currentGame(app, HOST));

        Intent intent = new Intent().setComponent(
                        new ComponentName(app.getPackageName(), SenaActivity.class.getName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(LaunchContract.PATH, sample.getPath())
                .putExtra(LaunchContract.EXTRA_SENA_NLS, "gbk")
                .putExtra(LaunchContract.EXTRA_SENA_LANG, "cn")
                .putExtra(LaunchContract.LAUNCH_MODE, LaunchContract.LAUNCH_MODE_SOFTPAL);
        app.startActivity(intent);
        UiAutomation automation = instrumentation.getUiAutomation();
        String titlePath = new File(output, "sena-title.png").getPath();
        int hostPid = 0;
        try {
            long deadline = SystemClock.elapsedRealtime() + 45_000;
            while (SystemClock.elapsedRealtime() < deadline) {
                if (sample.getPath().equals(EngineSessionRegistry.currentGame(app, HOST))) break;
                SystemClock.sleep(50);
            }
            assertEquals(sample.getPath(), EngineSessionRegistry.currentGame(app, HOST));
            hostPid = hostPid(app);
            assertTrue(hostPid > 0 && hostPid != Process.myPid());
            SenaDeviceAcceptance.awaitStartupReveal(automation, hostPid);
            Bitmap shot = null;
            long frameDeadline = SystemClock.elapsedRealtime() + 60_000;
            while (SystemClock.elapsedRealtime() < frameDeadline) {
                shot = automation.takeScreenshot();
                if (shot != null && visible(shot)) break;
                if (shot != null) {
                    shot.recycle();
                    shot = null;
                }
                SystemClock.sleep(250);
            }
            assertTrue("no visible frame", shot != null);
            try {
                save(titlePath, shot);
            } finally {
                shot.recycle();
            }
            report("SNAPSHOT saved=" + titlePath + " bytes=" + new File(titlePath).length());

            for (int step = 1; step <= 8; step++) {
                injectTap(automation, app, 0.5f, 0.5f);
                SystemClock.sleep(1_500);
                Bitmap frame = automation.takeScreenshot();
                if (frame != null) {
                    save(new File(output, "sena-step" + step + ".png").getPath(), frame);
                    frame.recycle();
                }
            }
            report("SNAPSHOT steps 1..8 saved");
            shell(automation, "input keyevent KEYCODE_BACK");
            SystemClock.sleep(700);
            shell(automation, "input keyevent KEYCODE_BACK");
            long exit = SystemClock.elapsedRealtime() + 15_000;
            while (SystemClock.elapsedRealtime() < exit) {
                if (!alive(app, hostPid) && EngineSessionRegistry.currentGame(app, HOST) == null) break;
                SystemClock.sleep(50);
            }
        } finally {
            try {
                if (hostPid > 0 && alive(app, hostPid)) Process.killProcess(hostPid);
            } catch (RuntimeException ignored) {
                // failure-only cleanup
            }
        }
    }

    private static void save(String path, Bitmap bitmap) throws Exception {
        try (FileOutputStream out = new FileOutputStream(path)) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out));
        }
    }

    private static void injectTap(UiAutomation automation, Context app, float fx, float fy) {
        android.util.DisplayMetrics metrics = app.getResources().getDisplayMetrics();
        float x = metrics.widthPixels * fx;
        float y = metrics.heightPixels * fy;
        long down = SystemClock.uptimeMillis();
        android.view.MotionEvent downEvent = android.view.MotionEvent.obtain(
                down, down, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
        android.view.MotionEvent upEvent = android.view.MotionEvent.obtain(
                down, down + 60, android.view.MotionEvent.ACTION_UP, x, y, 0);
        try {
            automation.injectInputEvent(downEvent, true);
            automation.injectInputEvent(upEvent, true);
        } finally {
            downEvent.recycle();
            upEvent.recycle();
        }
    }

    private static boolean visible(Bitmap bitmap) {
        int stepX = Math.max(1, bitmap.getWidth() / 24);
        int stepY = Math.max(1, bitmap.getHeight() / 16);
        int n = 0;
        for (int y = stepY / 2; y < bitmap.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < bitmap.getWidth(); x += stepX) {
                int c = bitmap.getPixel(x, y);
                if (((c >> 16) & 0xFF) + ((c >> 8) & 0xFF) + (c & 0xFF) > 60) n++;
            }
        }
        return n >= 8;
    }

    private static String shell(UiAutomation automation, String command) throws Exception {
        ParcelFileDescriptor descriptor = automation.executeShellCommand(command);
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
            return output.toString("UTF-8");
        }
    }

    private static void report(String text) {
        Log.i("SenaDeviceTest", text);
        Bundle status = new Bundle();
        status.putString("stream", "\n" + text + "\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(0, status);
    }

    private static int hostPid(Context app) {
        ActivityManager manager = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager == null) return 0;
        for (ActivityManager.RunningAppProcessInfo process : manager.getRunningAppProcesses()) {
            if (process.uid == Process.myUid()
                    && process.processName.equals(app.getPackageName() + PROCESS_SUFFIX)) {
                return process.pid;
            }
        }
        return 0;
    }

    private static boolean alive(Context app, int pid) {
        return pid > 0 && hostPid(app) == pid;
    }
}
