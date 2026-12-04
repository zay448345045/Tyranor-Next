package com.core.sena;

import android.content.Context;
import java.nio.ByteBuffer;

/** JNI surface of {@code sena_bridge}; the engine library itself is dlopen-ed by absolute path. */
final class NativeSena {
    static {
        System.loadLibrary("sena_bridge");
    }

    private NativeSena() {
    }

    static native void nativeSetEngineLibraryPath(String path);

    static native boolean nativeInitAndroidContext(Context context);

    static native long nativeCreate(String gameRoot, String nls, String lang, int width, int height);

    static native int nativeStep(long handle, int dtMs);

    static native void nativeResize(long handle, int width, int height);

    static native void nativeTouch(long handle, int phase, float x, float y);

    static native void nativeDestroy(long handle);

    static native long nativeFrameGeneration(long handle);

    static native int nativeFrameWidth(long handle);

    static native int nativeFrameHeight(long handle);

    static native boolean nativeCopyFrame(long handle, ByteBuffer buffer);

    static native boolean nativeSubmitMessageboxResult(long handle, long requestId, long value);

    static native void nativeSetMessageboxCallback(long handle, Object callback);

    static native boolean nativeSetAudioPaused(long handle, boolean paused);

    static native void nativeKey(long handle, String key, boolean pressed);

    static native void nativeMouseButton(long handle, int button, boolean pressed);
}
