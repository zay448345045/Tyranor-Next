package com.tyranor.next.ui.settings;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.Manifest;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.core.sena.SenaDeviceAcceptance;
import com.tyranor.next.core.engine.EngineType;
import com.tyranor.next.core.game.model.ScanGame;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Opt-in proof that the global and per-game SoftPAL settings pages actually render. */
@RunWith(AndroidJUnit4.class)
public final class SenaSettingsDeviceTest {
    @Test public void globalAndPerGameScreensExposeSoftpalOptions() throws Exception {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context app = instrumentation.getTargetContext();
        File sample = SenaDeviceAcceptance.requireSample(app);
        File output = SenaDeviceAcceptance.requireScreenshotDirectory();
        assumeTrue("Shared-storage permission required", Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? Environment.isExternalStorageManager()
                : app.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        == PackageManager.PERMISSION_GRANTED);
        UiAutomation automation = instrumentation.getUiAutomation();

        Intent global = EngineSettingsActivity.Companion.createIntent(
                app, EngineSettingsKind.SOFTPAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(global);
        SystemClock.sleep(3_000);
        assertSettingsActivityIsResumed(automation, EngineSettingsActivity.class);
        save(automation, new File(output, "sena-settings-global.png"));
        report("GLOBAL_SETTINGS screenshot ok");

        ScanGame game = new ScanGame(
                "SoftPAL Test", "content://sena-settings-test", EngineType.SOFTPAL,
                sample.getPath(),
                null, null, null, null, null, null, null, null, null, null, null, 0L);
        Intent perGame = PerGameSettingsActivity.Companion.createIntent(app, game)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        app.startActivity(perGame);
        SystemClock.sleep(3_000);
        assertSettingsActivityIsResumed(automation, PerGameSettingsActivity.class);
        save(automation, new File(output, "sena-settings-pergame.png"));
        report("PER_GAME_SETTINGS screenshot ok");
    }

    private static void assertSettingsActivityIsResumed(UiAutomation automation, Class<?> activity)
            throws Exception {
        String dump = shell(automation, "dumpsys activity activities");
        for (String line : dump.split("\n")) {
            if ((line.contains("topResumedActivity") || line.contains("mResumedActivity"))
                    && line.contains(activity.getSimpleName())) return;
        }
        throw new AssertionError("Settings Activity never resumed: " + activity.getSimpleName());
    }

    private static void save(UiAutomation automation, File path) throws Exception {
        android.graphics.Bitmap shot = automation.takeScreenshot();
        assertTrue("Unable to capture settings screenshot", shot != null);
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(path)) {
            assertTrue("Unable to encode settings screenshot", shot.compress(
                    android.graphics.Bitmap.CompressFormat.PNG, 100, out));
        } finally {
            shot.recycle();
        }
        assertTrue("Settings screenshot is incomplete: " + path, path.length() > 10_000);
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
        android.util.Log.i("SenaDeviceTest", text);
        android.os.Bundle status = new android.os.Bundle();
        status.putString("stream", "\n" + text + "\n");
        InstrumentationRegistry.getInstrumentation().sendStatus(0, status);
    }
}
