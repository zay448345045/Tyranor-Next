package com.tyranor.next.core.diagnostics

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class AppDiagnosticsTest {
    @Test
    fun observedFailurePreservesOriginalException() {
        val expected = IOException("private message")
        var mapped: Exception? = null
        val thrown = assertThrows(IOException::class.java) {
            AppDiagnostics.observeFailure(AppDiagnosticOperation.WEB_DAV, "SYNC_GAME", reason = {
                mapped = it
                "LOCAL_IO"
            }) { throw expected }
        }
        assertSame(expected, mapped)
        assertSame(expected, thrown)
    }

    @Test
    fun failedMappingDoesNotReplaceOriginalException() {
        val expected = IOException("original operation failed")
        val thrown = assertThrows(IOException::class.java) {
            AppDiagnostics.observeFailure(AppDiagnosticOperation.WEB_DAV, "SYNC_GAME", reason = {
                error("diagnostic mapping failed")
            }) { throw expected }
        }
        assertSame(expected, thrown)
    }

    @Test
    fun cancelledOperationDoesNotMapToFailure() {
        val expected = CancellationException("cancelled")
        val thrown = assertThrows(CancellationException::class.java) {
            AppDiagnostics.observeFailure(AppDiagnosticOperation.WEB_DAV, "SYNC_ALL", reason = {
                error("Cancellation must skip the error mapper")
            }) { throw expected }
        }
        assertSame(expected, thrown)
    }

    @Test
    fun nullableSuccessPreservesItsTypeAndValue() {
        val value: String? = AppDiagnostics.observeFailure(AppDiagnosticOperation.GAME_SAVE, "EXPORT") { null }
        assertEquals(null, value)
    }

    @Test
    fun successfulOperationDoesNotMapToFailure() {
        assertEquals(3, AppDiagnostics.observeFailure(AppDiagnosticOperation.GAME_SAVE, "EXPORT", reason = {
            error("Success must skip the error mapper")
        }) { 3 })
    }
}
