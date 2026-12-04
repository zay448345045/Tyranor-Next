package com.core.sena;

import static org.junit.Assume.assumeTrue;

import android.content.Context;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;

/** Shared preconditions for running SoftPAL device tests against an isolated sample. */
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

    private static File requireDirectory(String argument) {
        String path = InstrumentationRegistry.getArguments().getString(argument);
        assumeTrue("Pass -e " + argument + " with an explicit directory", path != null && !path.trim().isEmpty());
        File directory = new File(path);
        assumeTrue(argument + " must point to a writable directory",
                directory.isDirectory() && directory.canWrite());
        return directory;
    }
}
