/*
 * JNI bridge to the prebuilt libtwoyi.so from TwoYi.
 *
 * Upstream: github.com/twoyi/twoyi — This Source Code Form is subject to the
 * terms of the Mozilla Public License, v. 2.0 (see jniLibs/arm64-v8a/NOTICE.md).
 *
 * libtwoyi.so's JNI_OnLoad registers its native methods against the class
 * "io/twoyi/Renderer" with exactly these names and signatures. The fully
 * qualified class name, the `static native` modifiers and every signature
 * must stay identical to the upstream register_natives table — otherwise
 * System.loadLibrary("twoyi") fails with UnsatisfiedLinkError.
 *
 * The library's hardcoded data paths were rewritten to com.dualverse by
 * scripts/patch-twoyi-paths.sh (same-length byte substitution).
 */
package io.twoyi;

import android.view.MotionEvent;
import android.view.Surface;

public final class Renderer {

    static {
        System.loadLibrary("twoyi");
    }

    private Renderer() {
    }

    /** Boots the container (spawn ./init with $TYLOADER) and starts GL rendering + input. */
    public static native void init(Surface surface, String loader, float xdpi, float ydpi, int fps);

    public static native void resetWindow(Surface surface, int top, int left, int width, int height);

    public static native void removeWindow(Surface surface);

    public static native void handleTouch(MotionEvent event);

    public static native void sendKeycode(int keycode);
}
