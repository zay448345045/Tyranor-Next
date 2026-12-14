package com.tyranor.next.core.game.launch

import com.tyranor.next.core.game.save.sync.SaveSyncError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LaunchDiagnosticsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun cmvsIgnoresAnErrorFromAnotherDispatch() {
        val dir = temporary.newFolder()
        dir.resolve("launch-error.txt").writeText("code=library\ntoken=previous\nreported=1\n")
        assertNull(readCmvsDiagnosticFailure(dir, "current", 0L))
        assertEquals(CmvsDiagnosticFailure("library", associated = true, reported = true),
            readCmvsDiagnosticFailure(dir, "previous", 0L))
    }

    @Test fun cmvsUsesLegacyErrorForUiOnlyWhenCurrentConfigAndTimeMatch() {
        val dir = temporary.newFolder()
        dir.resolve("launch.cfg").writeText("game=/fictional/game\ntoken=current\n")
        val error = dir.resolve("launch-error.txt").apply { writeText("code=vulkan\nraw private text\n") }
        assertNull(readCmvsDiagnosticFailure(dir, "current", error.lastModified() + 1))
        assertNull(readCmvsDiagnosticFailure(dir, "other", 0L))
        assertEquals(CmvsDiagnosticFailure("vulkan", associated = false, reported = false),
            readCmvsDiagnosticFailure(dir, "current", 0L))
    }

    @Test fun codeMappingKeepsBusySeparateAndDropsOriginalDetails() {
        assertTrue(LaunchResult.Failure.AllFilesAccessRequested.isExpectedBlock())
        assertTrue(LaunchResult.Failure.SavePreparationFailed(SaveSyncError.GAME_RUNNING).isExpectedBlock())
        val failure = LaunchResult.Failure.KrkrSaveDirUnavailable("/fictional/private/path", true)
        assertFalse(failure.isExpectedBlock())
        assertEquals("SAVE_DIRECTORY_UNAVAILABLE", failure.diagnosticCode())
    }
}
