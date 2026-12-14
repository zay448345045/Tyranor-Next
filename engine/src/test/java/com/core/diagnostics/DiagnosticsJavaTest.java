package com.core.diagnostics;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class DiagnosticsJavaTest {
    @Test public void javaCallerCanUseTheSharedOverloadsBeforeInstallation() {
        DiagnosticCode failure = new DiagnosticCode("ENGINE_TEST_FAILURE", DiagnosticSource.ENGINE, "PLAYER", "STARTUP");
        Diagnostics.record(failure);
        Diagnostics.record(failure, new DiagnosticContext("ARTEMIS"), new DiagnosticDetails(4, 2));
        assertEquals(DiagnosticSeverity.ERROR, failure.getSeverity());
    }
}
