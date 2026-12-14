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
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.core.engine.EngineSessionRegistry;
import com.core.engine.LaunchContract;
import com.core.nativeplugin.NativeRuntimePack;
import com.tyranor.next.core.game.playtime.PlaytimeCheckpointStore;
import com.tyranor.next.core.game.playtime.PlaytimeRecordSnapshot;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Opt-in acceptance for the real Sena host on a real SoftPAL sample.
 *
 * <p>Pass the writable Koikake copy as {@code sena_sample_root} and enable
 * {@code sena_device_test} for the isolated {@code com.tyranor.next.senareview} package.
 */
@RunWith(AndroidJUnit4.class)
public final class SenaHostDeviceTest {
    private static final String HOST = EngineSessionRegistry.HOST_SENA;
    private static final String PROCESS_SUFFIX = ":sena";

    @Test public void realKoikakeCreatesFrameStaysAliveAndCloses() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        File sample = SenaDeviceAcceptance.requireSample(app);
        assertTrue("sena runtime pack must extract",
                NativeRuntimePack.ensure(app, NativeRuntimePack.PACK_SENA));
        assertTrue("An existing :sena host must finish before testing", hostPid(app) == 0);
        EngineSessionRegistry.clear(app, HOST); // stale file after a killed test is not a live session
        assertNull("Refuse to disturb an existing sena host",
                EngineSessionRegistry.currentGame(app, HOST));

        ComponentName component = new ComponentName(app.getPackageName(), SenaActivity.class.getName());
        ActivityInfo info = app.getPackageManager().getActivityInfo(component, 0);
        assertFalse("Production host must remain private", info.exported);
        assertEquals(app.getPackageName() + PROCESS_SUFFIX, info.processName);

        String sessionId = UUID.randomUUID().toString();
        String gameUri = "sena-test://" + sessionId;
        Intent intent = new Intent().setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(LaunchContract.GAMES_TITLE, "SoftPAL startup test")
                .putExtra(LaunchContract.PATH, sample.getPath())
                .putExtra(LaunchContract.ROOT_URI, gameUri)
                .putExtra(LaunchContract.PLAYTIME_SESSION_ID, sessionId)
                .putExtra(LaunchContract.EXTRA_SENA_NLS, "gbk")
                .putExtra(LaunchContract.EXTRA_SENA_LANG, "cn")
                .putExtra(LaunchContract.EXTRA_SENA_INTEGER_SCALE, false)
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
            assertEquals("Host never recorded a successful native create", sample.getPath(), registered);
            hostPid = hostPid(app);
            assertTrue("Host process must be a separate :sena process", hostPid > 0 && hostPid != Process.myPid());
            String startup = SenaDeviceAcceptance.awaitStartupReveal(automation, hostPid);
            int attached = startup.indexOf("attach parent host=SenaActivity");
            int created = startup.indexOf("create ok");
            int drawn = startup.indexOf("first game frame drawn");
            int revealed = startup.indexOf("revealed host=SenaActivity");
            assertTrue("Expected overlay, engine, game frame and reveal in order:\n" + startup,
                    attached >= 0 && attached < created && created < drawn && drawn < revealed);
            report("STARTUP_LOG\n" + startup);

            long frameDeadline = SystemClock.elapsedRealtime() + 60_000;
            boolean rendered = false;
            int screenWidth = 0;
            int screenHeight = 0;
            while (SystemClock.elapsedRealtime() < frameDeadline) {
                Bitmap shot = automation.takeScreenshot();
                if (shot != null) {
                    rendered = hasVisibleContent(shot);
                    screenWidth = shot.getWidth();
                    screenHeight = shot.getHeight();
                    shot.recycle();
                    if (rendered) break;
                }
                assertTrue("Host process died before first frame", isHostAlive(app, hostPid));
                SystemClock.sleep(250);
            }
            assertTrue("No non-black frame within 60s", rendered);
            // A screenshot can catch the launch animation before the host receives touch events.
            SystemClock.sleep(1_000);
            assertLetterboxTouchReleases(automation, hostPid, screenWidth, screenHeight);

            injectTap(automation, app.getResources().getDisplayMetrics(), 0.5f, 0.82f);
            SystemClock.sleep(2_000);
            assertTrue("Host died after touch", isHostAlive(app, hostPid));

            app.startActivity(new Intent(intent)
                    .putExtra(LaunchContract.PATH, new File(sample, "other-game").getPath())
                    .putExtra(LaunchContract.ROOT_URI, gameUri + "/other")
                    .putExtra(LaunchContract.PLAYTIME_SESSION_ID, sessionId + "-other"));
            SystemClock.sleep(500);
            assertTrue("A duplicate launch must leave the original process alive", isHostAlive(app, hostPid));
            assertEquals("A duplicate launch must keep the original game", sample.getPath(),
                    EngineSessionRegistry.currentGame(app, HOST));

            Set<String> closedBeforeExit = closedPlaytimeRecords(app, sessionId, gameUri);
            shell(automation, "input keyevent KEYCODE_BACK");
            SystemClock.sleep(700);
            assertTrue("The first BACK must keep the host alive", isHostAlive(app, hostPid));
            assertEquals(sample.getPath(), EngineSessionRegistry.currentGame(app, HOST));
            shell(automation, "input keyevent KEYCODE_BACK");
            long exitDeadline = SystemClock.elapsedRealtime() + 15_000;
            while (SystemClock.elapsedRealtime() < exitDeadline) {
                if (!isHostAlive(app, hostPid) && EngineSessionRegistry.currentGame(app, HOST) == null) break;
                SystemClock.sleep(50);
            }
            report("EXIT_LOG\n" + shell(automation,
                    "logcat -d -v brief -s SenaHost:V -s sena:V"));
            assertNull("Host must clear EngineSessionRegistry on exit",
                    EngineSessionRegistry.currentGame(app, HOST));
            assertFalse("Host process must exit after the second BACK", isHostAlive(app, hostPid));
            Set<String> closedAfterExit = closedPlaytimeRecords(app, sessionId, gameUri);
            closedAfterExit.removeAll(closedBeforeExit);
            assertFalse("Exit must write a new closed playtime checkpoint", closedAfterExit.isEmpty());
        } finally {
            try {
                if (hostPid > 0 && isHostAlive(app, hostPid)) Process.killProcess(hostPid);
            } catch (RuntimeException ignored) {
                // failure-only cleanup
            }
        }
    }

    @Test public void invalidLaunchShowsStartupFailureAndCanExit() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        SenaDeviceAcceptance.requireSample(app);
        assertEquals("An existing :sena host must finish before testing", 0, hostPid(app));
        UiAutomation automation = instrumentation.getUiAutomation();
        String sessionId = UUID.randomUUID().toString();
        String gameUri = "sena-test://" + sessionId;
        app.startActivity(new Intent(app, SenaActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(LaunchContract.UI_LANGUAGE_TAG, "en")
                .putExtra(LaunchContract.PLAYTIME_SESSION_ID, sessionId)
                .putExtra(LaunchContract.ROOT_URI, gameUri));

        int pid = 0;
        try {
            long deadline = SystemClock.elapsedRealtime() + 15_000;
            while (pid == 0 && SystemClock.elapsedRealtime() < deadline) {
                pid = hostPid(app);
                if (pid == 0) SystemClock.sleep(50);
            }
            assertTrue("Failure must stay in the private host", pid > 0 && pid != Process.myPid());
            String startup = SenaDeviceAcceptance.awaitStartupLog(automation, pid, "fail host=SenaActivity");
            assertTrue(startup.contains("attach parent host=SenaActivity"));
            assertFalse(startup.contains("create ok"));
            assertFalse(startup.contains("revealed host=SenaActivity"));
            report("STARTUP_FAILURE_LOG\n" + startup);
            Configuration english = new Configuration(app.getResources().getConfiguration());
            english.setLocale(Locale.ENGLISH);
            String failureText = app.createConfigurationContext(english)
                    .getString(com.core.engine.R.string.sena_host_invalid_launch);
            awaitVisibleText(automation, failureText);
            assertFalse("Failure must close the playtime segment before the user exits",
                    closedPlaytimeRecords(app, sessionId, gameUri).isEmpty());

            shell(automation, "input keyevent KEYCODE_BACK");
            SystemClock.sleep(700);
            assertTrue("The first BACK must keep the failure screen open", isHostAlive(app, pid));
            shell(automation, "input keyevent KEYCODE_BACK");
            long exitDeadline = SystemClock.elapsedRealtime() + 15_000;
            while (isHostAlive(app, pid) && SystemClock.elapsedRealtime() < exitDeadline) {
                SystemClock.sleep(50);
            }
            assertFalse("The failure screen must close after the second BACK", isHostAlive(app, pid));
        } finally {
            if (isHostAlive(app, pid)) Process.killProcess(pid);
        }
    }

    private static void awaitVisibleText(UiAutomation automation, String text) {
        long deadline = SystemClock.elapsedRealtime() + 5_000;
        while (SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null && root.findAccessibilityNodeInfosByText(text).stream()
                    .anyMatch(AccessibilityNodeInfo::isVisibleToUser)) return;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Missing visible SoftPAL startup error: " + text);
    }

    private static Set<String> closedPlaytimeRecords(Context app, String sessionId, String gameUri) {
        Set<String> closed = new HashSet<>();
        for (PlaytimeRecordSnapshot record : new PlaytimeCheckpointStore(app.getNoBackupFilesDir()).readAll()) {
            if (record.getSessionId().startsWith(sessionId)) {
                assertEquals("A duplicate launch must preserve the original session", sessionId, record.getSessionId());
                assertEquals(gameUri, record.getGameUri());
                if (record.getClosed() && record.getDurationMillis() > 0) closed.add(record.getRecordId());
            }
        }
        return closed;
    }

    private static void assertLetterboxTouchReleases(UiAutomation automation, int pid,
                                                      int width, int height) throws Exception {
        // Koikake's 16:9 frame leaves bars when the device has a different aspect ratio.
        int barX = (width - height * 16 / 9) / 2;
        int barY = (height - width * 9 / 16) / 2;
        if (barX < 24 && barY < 24) {
            report("TOUCH letterbox check skipped for near-16:9 viewport");
            return;
        }
        int x = barX >= 24 ? barX / 2 : width / 2;
        int y = barY >= 24 ? barY / 2 : height / 2;
        long downTime = SystemClock.uptimeMillis();
        injectTouch(automation, downTime, MotionEvent.ACTION_DOWN, width / 2, height / 2);
        injectTouch(automation, downTime, MotionEvent.ACTION_MOVE, x, y);
        injectTouch(automation, downTime, MotionEvent.ACTION_UP, x, y);
        String log = shell(automation, "logcat -d --pid=" + pid + " -s SenaHost:D");
        assertTrue("A touch released in the letterbox must send CANCEL", log.contains("touch phase=0")
                && log.contains("touch phase=3"));
        report("TOUCH letterbox release delivered CANCEL");
    }

    private static void injectTouch(UiAutomation automation, long downTime, int action, int x, int y) {
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            assertTrue("Unable to inject touch action " + action, automation.injectInputEvent(event, true));
        } finally {
            event.recycle();
        }
    }

    private static boolean hasVisibleContent(Bitmap bitmap) {
        int stepX = Math.max(1, bitmap.getWidth() / 24);
        int stepY = Math.max(1, bitmap.getHeight() / 16);
        int visible = 0;
        for (int y = stepY / 2; y < bitmap.getHeight(); y += stepY) {
            for (int x = stepX / 2; x < bitmap.getWidth(); x += stepX) {
                int color = bitmap.getPixel(x, y);
                int r = (color >> 16) & 0xFF;
                int g = (color >> 8) & 0xFF;
                int b = color & 0xFF;
                if (r + g + b > 60) visible++;
            }
        }
        return visible >= 8;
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
