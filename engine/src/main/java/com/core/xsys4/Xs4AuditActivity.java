package com.core.xsys4;

/** Runs the native AIN audit in a separate process from the game. */
public final class Xs4AuditActivity extends Xs4Activity {
    public static final String PROCESS_SUFFIX = ":xsys4audit";

    @Override
    protected boolean isAudit() {
        return true;
    }
}
