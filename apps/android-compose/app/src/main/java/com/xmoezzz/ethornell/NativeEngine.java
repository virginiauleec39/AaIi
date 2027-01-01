package com.xmoezzz.ethornell;

import android.content.Context;
import android.view.Surface;

/**
 * JNI bindings for the ethornell-rs mobile engine, libethornell_mobile.so.
 * The class and package must match the exported JNI symbols
 * (Java_com_xmoezzz_ethornell_NativeEngine_*, crates/ethornell-vm/src/mobile/android_jni.rs).
 * Every call except nativeInit / nativeLastError runs on the engine thread
 * that created the handle.
 */
public final class NativeEngine {
    static {
        System.loadLibrary("ethornell_mobile");
    }

    private NativeEngine() {}

    public static final int CONFIG_HIDPI_TEXT = 1 << 3;

    // EthornellInputV1 kinds.
    public static final int INPUT_MOVE = 1;
    public static final int INPUT_BUTTON_DOWN = 2;
    public static final int INPUT_BUTTON_UP = 3;
    public static final int INPUT_KEY_DOWN = 4;
    public static final int INPUT_KEY_UP = 5;
    public static final int INPUT_WHEEL = 6;
    public static final int INPUT_CANCEL = 7;

    // Windows mouse button descriptors.
    public static final int BUTTON_LEFT = 1;
    public static final int BUTTON_RIGHT = 2;

    // EthornellEventV1 kinds.
    public static final int EVENT_DIAGNOSTIC = 1;
    public static final int EVENT_CONFIRMATION = 2;
    public static final int EVENT_CLOSED = 3;
    public static final int EVENT_TITLE = 4;
    public static final int EVENT_DIALOG = 5;

    // Pause reasons.
    public static final int PAUSE_ACTIVITY = 1;
    public static final int PAUSE_FOCUS = 2;

    public static final int STATUS_OK = 0;
    public static final int STATUS_NOT_YET = 1;

    public static native int nativeInit(Context application);

    /** Returns the handle, 0 on failure (see nativeLastError). */
    public static native long nativeCreate(
            String resourceRoot, String userRoot, String fontPath, int textEncoding, int flags);

    public static native int nativeSetSurface(
            long handle, Surface surface, int widthPx, int heightPx, long generation);

    public static native int nativeDetachSurface(long handle, long generation);

    public static native int nativeStep(long handle, long monotonicTimeNs);

    public static native int nativeInput(long handle, int kind, float x, float y, int code, float value);

    public static native int nativeSetPaused(long handle, int reasonMask);

    public static native int nativeRequestClose(long handle);

    /** Text of the next event, or null. meta receives kind / requestId / code. */
    public static native String nativePollEvent(long handle, long[] meta);

    public static native int nativeCompleteRequest(long handle, long requestId, int result);

    /** JSON description of a dialog request (kind 5), or null. */
    public static native String nativeRequestPayload(long handle, long requestId);

    /** Answers a dialog request with JSON (see platform/android/include/ABI.md). */
    public static native int nativeCompleteDialog(long handle, long requestId, String answer);

    public static native int nativeDestroy(long handle);

    public static native String nativeLastError();
}
