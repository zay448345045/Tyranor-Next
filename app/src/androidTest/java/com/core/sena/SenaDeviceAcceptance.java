package com.core.sena;

import static org.junit.Assume.assumeTrue;

import android.app.UiAutomation;
import android.content.Context;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Isolation and startup checks shared by the SoftPAL device tests. */
public final class SenaDeviceAcceptance {
    private static final String TARGET_PACKAGE = "com.tyranor.next.senareview";

    private SenaDeviceAcceptance() {}

    public static File requireSample(Context app) {
        assumeTrue("Sena device acceptance is opt-in (-e sena_device_test true)",
                "true".equals(InstrumentationRegistry.getArguments().getString("sena_device_test")));
        assumeTrue("Sena device acceptance requires target package " + TARGET_PACKAGE,
                TARGET_PACKAGE.equals(app.getPackageName()));

        File sample = requireDirectory("sena_sample_root");
        File data = new File(sample, "data.pac");
        File executable = new File(sample, "koikake.exe");
        assumeTrue("Koikake sample must contain readable data.pac and koikake.exe files",
                data.isFile() && data.canRead() && executable.isFile() && executable.canRead());
        return sample;
    }

    public static File requireScreenshotDirectory() {
        return requireDirectory("sena_output_dir");
    }

    static String awaitStartupReveal(UiAutomation automation, int hostPid) throws IOException {
        return awaitStartupLog(automation, hostPid, "revealed host=SenaActivity");
    }

    static String awaitStartupLog(UiAutomation automation, int hostPid, String event) throws IOException {
        long deadline = SystemClock.elapsedRealtime() + 60_000;
        String log;
        do {
            ParcelFileDescriptor descriptor = automation.executeShellCommand(
                    "logcat -d --pid=" + hostPid + " -v brief -s EngineStartup:I SenaHost:I");
            try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                log = output.toString("UTF-8");
            }
            if (log.contains(event)) return log;
            SystemClock.sleep(100);
        } while (SystemClock.elapsedRealtime() < deadline);
        throw new AssertionError("SoftPAL startup did not report " + event + ":\n" + log);
    }

    private static File requireDirectory(String argument) {
        String path = InstrumentationRegistry.getArguments().getString(argument);
        assumeTrue("Pass -e " + argument + " with an explicit directory", path != null && !path.trim().isEmpty());
        File directory = new File(path);
        assumeTrue(argument + " must point to a writable directory",
                directory.isDirectory() && directory.canWrite());
        return directory;
    }
}
