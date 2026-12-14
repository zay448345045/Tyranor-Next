package com.tyranor.next.core.engine.xsystem

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.core.nativeplugin.NativeRuntimePack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * Device acceptance for the System35 runtime pack.
 *
 * The pack is extracted from the APK assets and stamped with the install identity, so a host
 * started without going through that path reports "runtime pack missing" and never loads the
 * engine. This test reuses the same extraction entry point, then pins the extracted library to the
 * bytes this build shipped: `xsystem` is the only pack without a provenance file, so this assertion
 * is its only identity check.
 *
 * Opt-in: `-e xsys35_device_acceptance true`. The test refuses to run on a non-isolated package and
 * fails (not skips) when the library does not match, because a skipped identity check would read as
 * `OK` in the runner summary while proving nothing.
 *
 * Rendering is not asserted here; it needs a real game and is recorded in
 * `engine/xsystem35/source-patches/evidence/`.
 */
@RunWith(AndroidJUnit4::class)
class Xsystem35RuntimePackDeviceTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext

    private fun argument(name: String): String? =
        InstrumentationRegistry.getArguments().getString(name)?.trim()?.takeIf { it.isNotEmpty() }

    @Test
    fun runtimePackExtractsTheShippedEngineLibrary() {
        assumeTrue(
            "xsys35_device_acceptance not set",
            argument(ARGUMENT) == "true",
        )
        // Extracting into a production install would rewrite its runtime pack; only the isolated
        // package is allowed to run this.
        assertEquals(
            "run this on the isolated package, not on a production install",
            ISOLATED_PACKAGE,
            context.packageName,
        )
        assertTrue(
            "runtime pack extraction failed",
            NativeRuntimePack.ensure(context, NativeRuntimePack.PACK_XSYSTEM),
        )

        val library = NativeRuntimePack.libraryPath(context, NativeRuntimePack.PACK_XSYSTEM, ENGINE_LIBRARY)
        assertTrue("$ENGINE_LIBRARY missing after extraction", library != null && File(library).isFile)
        assertEquals("engine library is not the one this build ships", EXPECTED_ENGINE_SHA256, sha256(File(library!!)))
        assertEquals("engine library size differs from the recorded build", EXPECTED_ENGINE_BYTES, File(library).length())

        // The host links against the SDL build from the same pack, and the xsystem4 host shares it.
        for (name in COMPANION_LIBRARIES) {
            val path = NativeRuntimePack.libraryPath(context, NativeRuntimePack.PACK_XSYSTEM, name)
            assertTrue("$name missing after extraction", path != null && File(path).isFile)
        }
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val ARGUMENT = "xsys35_device_acceptance"
        const val ISOLATED_PACKAGE = "com.tyranor.next.patchtest"
        const val ENGINE_LIBRARY = "libxsystem35.so"

        /** Recorded in `engine/xsystem35/BUILD.md` §6; update both together. */
        const val EXPECTED_ENGINE_SHA256 =
            "c9e48c88e5b6a9220ecb1a0126bdda405f07099b9ad482e522ed0099360cca6a"
        const val EXPECTED_ENGINE_BYTES = 1_740_736L

        val COMPANION_LIBRARIES = listOf("libSDL2x.so", "libxsystem4.so")
    }
}
