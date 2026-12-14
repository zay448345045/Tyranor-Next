package org.libsdl.app;

import com.core.engine.EngineHostDiagnostic;
import com.core.diagnostics.DiagnosticDetails;
import android.os.Process;
import android.util.Log;

/* JADX INFO: loaded from: classes.dex */
class SDLMain implements Runnable {
    @Override // java.lang.Runnable
    public void run() {
        SDLActivity host = SDLActivity.mSingleton;
        String mainSharedObject = host.getMainSharedObject();
        String mainFunction = host.getMainFunction();
        String[] arguments = host.getArguments();
        try {
            Process.setThreadPriority(-4);
        } catch (Exception e8) {
            Log.v("SDL", "modify thread properties failed " + e8.toString());
        }
        Log.v("SDL", "Running main function " + mainFunction + " from library " + mainSharedObject);
        int status = SDLActivity.nativeRunMain(mainSharedObject, mainFunction, arguments);
        if (status != 0) EngineHostDiagnostic.ENGINE_NATIVE_MAIN_RETURNED_NONZERO.record(host, new DiagnosticDetails(status));
        Log.v("SDL", "Finished main function");
        SDLActivity sDLActivity = SDLActivity.mSingleton;
        if (sDLActivity == null || sDLActivity.isFinishing()) {
            return;
        }
        SDLActivity.mSDLThread = null;
        SDLActivity.mSingleton.finish();
    }
}
