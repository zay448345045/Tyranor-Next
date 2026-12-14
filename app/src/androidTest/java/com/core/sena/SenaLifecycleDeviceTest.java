package com.core.sena;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.MotionEvent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.core.engine.EngineSessionRegistry;
import com.core.engine.LaunchContract;
import com.core.nativeplugin.NativeRuntimePack;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Opt-in lifecycle/interaction acceptance on a real sample: pause/resume, key, frame change, exit. */
@RunWith(AndroidJUnit4.class)
public final class SenaLifecycleDeviceTest {
    private static final String HOST = EngineSessionRegistry.HOST_SENA;
    private static final String PROCESS_SUFFIX = ":sena";

    @Test public void pauseResumeKeyFrameChangeAndExit() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        File sample = SenaDeviceAcceptance.requireSample(app);
        assertTrue(NativeRuntimePack.ensure(app, NativeRuntimePack.PACK_SENA));
        assertTrue("An existing :sena host must finish before testing", hostPid(app) == 0);
        EngineSessionRegistry.clear(app, HOST); // stale file after a killed test is not a live session
        assertNull(EngineSessionRegistry.currentGame(app, HOST));

        Intent intent = new Intent().setComponent(
                        new ComponentName(app.getPackageName(), SenaActivity.class.getName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(LaunchContract.PATH, sample.getPath())
                .putExtra(LaunchContract.EXTRA_SENA_NLS, "gbk")
                .putExtra(LaunchContract.EXTRA_SENA_LANG, "cn")
                .putExtra(LaunchContract.EXTRA_SENA_DEBUG, true)
                .putExtra(LaunchContract.LAUNCH_MODE, LaunchContract.LAUNCH_MODE_SOFTPAL);
        app.startActivity(intent);
        UiAutomation automation = instrumentation.getUiAutomation();

        int hostPid = 0;
        try {
            long createDeadline = SystemClock.elapsedRealtime() + 45_000;
            String registered = null;
            while (SystemClock.elapsedRealtime() < createDeadline) {
                registered = EngineSessionRegistry.currentGame(app, HOST);
                if (sample.getPath().equals(registered)) break;
                hostPid = hostPid(app);
                SystemClock.sleep(50);
            }
            assertEquals(sample.getPath(), registered);
            hostPid = hostPid(app);
            assertTrue("Host process must be a separate :sena process",
                    hostPid > 0 && hostPid != Process.myPid());
            SenaDeviceAcceptance.awaitStartupReveal(automation, hostPid);
            waitForNonBlackFrame(automation, app, hostPid);

            // Read only this host's logs after backgrounding it, preserving the device log buffer.
            int resumesBeforeHome = countResumes(logs(automation, hostPid));
            shell(automation, "input keyevent KEYCODE_HOME");
            SystemClock.sleep(2_000);
            String paused = logs(automation, hostPid);
            assertTrue("Missing pause audio log:\n" + paused,
                    paused.contains("pause audio=true"));
            assertTrue("Host died while paused", isHostAlive(app, hostPid));

            app.startActivity(intent);
            SystemClock.sleep(3_000);
            String resumed = logs(automation, hostPid);
            if (countResumes(resumed) <= resumesBeforeHome) {
                shell(automation, "input keyevent KEYCODE_APP_SWITCH");
                SystemClock.sleep(1_000);
                injectTap(automation, app.getResources().getDisplayMetrics(), 0.5f, 0.5f);
                SystemClock.sleep(2_000);
                resumed = logs(automation, hostPid);
            }
            if (countResumes(resumed) <= resumesBeforeHome) {
                shell(automation, "input keyevent KEYCODE_APP_SWITCH");
                SystemClock.sleep(500);
                shell(automation, "input keyevent KEYCODE_APP_SWITCH");
                SystemClock.sleep(2_000);
                resumed = logs(automation, hostPid);
            }
            assertTrue("Missing resume audio log:\n" + resumed,
                    countResumes(resumed) > resumesBeforeHome);
            assertTrue("Host died after resume", isHostAlive(app, hostPid));

            shell(automation, "input keyevent KEYCODE_ENTER");
            SystemClock.sleep(1_000);
            String keys = logs(automation, hostPid);
            report("KEY_ENTER routed=" + keys.contains("key Enter down=true"));
            assertTrue("Host died after key", isHostAlive(app, hostPid));

            Bitmap before = automation.takeScreenshot();
            injectTap(automation, app.getResources().getDisplayMetrics(), 0.5f, 0.82f);
            SystemClock.sleep(2_000);
            Bitmap after = automation.takeScreenshot();
            double changed = before == null || after == null ? -1
                    : frameDifference(before, after);
            if (before != null) before.recycle();
            if (after != null) after.recycle();
            report("FRAME_CHANGE ratio=" + changed);
            assertTrue("Host died after title tap", isHostAlive(app, hostPid));

            shell(automation, "input keyevent KEYCODE_BACK");
            SystemClock.sleep(700);
            shell(automation, "input keyevent KEYCODE_BACK");
            long exitDeadline = SystemClock.elapsedRealtime() + 15_000;
            while (SystemClock.elapsedRealtime() < exitDeadline) {
                if (!isHostAlive(app, hostPid) && EngineSessionRegistry.currentGame(app, HOST) == null) break;
                SystemClock.sleep(50);
            }
            assertNull(EngineSessionRegistry.currentGame(app, HOST));
            assertFalse(isHostAlive(app, hostPid));
        } finally {
            try {
                if (hostPid > 0 && isHostAlive(app, hostPid)) Process.killProcess(hostPid);
            } catch (RuntimeException ignored) {
                // failure-only cleanup
            }
        }
    }

    private static void waitForNonBlackFrame(UiAutomation automation, Context app, int hostPid) {
        long deadline = SystemClock.elapsedRealtime() + 60_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            Bitmap shot = automation.takeScreenshot();
            if (shot != null) {
                boolean visible = hasVisibleContent(shot);
                shot.recycle();
                if (visible) return;
            }
            assertTrue(isHostAlive(app, hostPid));
            SystemClock.sleep(250);
        }
        throw new AssertionError("No non-black frame within 60s");
    }

    private static boolean hasVisibleContent(Bitmap bitmap) {
        int stepX = Math.max(1, bitmap.getWidth() / 24);
        int stepY = Math.max(1, bitmap.getHeight() / 16);
        int visible = 0;
        for (int y = stepY / 2; y < bitmap.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < bitmap.getWidth(); x += stepX) {
                int color = bitmap.getPixel(x, y);
                if (((color >> 16) & 0xFF) + ((color >> 8) & 0xFF) + (color & 0xFF) > 60) visible++;
            }
        }
        return visible >= 8;
    }

    private static double frameDifference(Bitmap before, Bitmap after) {
        int stepX = Math.max(1, before.getWidth() / 32);
        int stepY = Math.max(1, before.getHeight() / 20);
        int total = 0;
        int changed = 0;
        for (int y = stepY / 2; y < before.getHeight() && y < after.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < before.getWidth() && x < after.getWidth(); x += stepX) {
                int a = before.getPixel(x, y);
                int b = after.getPixel(x, y);
                int distance = Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF))
                        + Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF))
                        + Math.abs((a & 0xFF) - (b & 0xFF));
                total++;
                if (distance > 24) changed++;
            }
        }
        return total == 0 ? -1 : changed / (double) total;
    }

    private static void injectTap(UiAutomation automation, DisplayMetrics metrics, float fx, float fy) {
        float x = metrics.widthPixels * fx;
        float y = metrics.heightPixels * fy;
        long down = SystemClock.uptimeMillis();
        MotionEvent downEvent = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent upEvent = MotionEvent.obtain(down, down + 60, MotionEvent.ACTION_UP, x, y, 0);
        try {
            automation.injectInputEvent(downEvent, true);
            automation.injectInputEvent(upEvent, true);
        } finally {
            downEvent.recycle();
            upEvent.recycle();
        }
    }

    private static int countResumes(String log) {
        return log.split("resume audio=true", -1).length - 1;
    }

    private static String logs(UiAutomation automation, int pid) throws Exception {
        return shell(automation, "logcat -d --pid=" + pid + " -v brief -s SenaHost:V");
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

    private static boolean isHostAlive(Context app, int pid) {
        return pid > 0 && hostPid(app) == pid;
    }
}
