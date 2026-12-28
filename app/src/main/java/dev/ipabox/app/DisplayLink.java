// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.os.Build;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceView;

/**
 * JNI bridge to libipaboxpanel.so (zero-copy SurfaceControl presentation).
 */
final class DisplayLink {
    private static volatile PanelView owner;
    static final boolean LOADED = load();

    private static boolean load() {
        try {
            System.loadLibrary("ipaboxpanel");
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static synchronized void surface(PanelView view, Surface surface) {
        surface(view, view, surface);
    }

    static synchronized void surface(PanelView view, SurfaceView target, Surface surface) {
        if (!LOADED || (surface == null && owner != view)) return;
        owner = surface == null ? null : view;
        // Parent the GPU layer onto the view's own SurfaceControl when available (API 34+) so
        // foldable cover-to-inner switches don't crop the child layer to the old canvas size.
        SurfaceControl parent = surface != null && target != null && Build.VERSION.SDK_INT >= 34
                ? target.getSurfaceControl() : null;
        setSurface(surface, parent != null && parent.isValid() ? parent : null);
    }

    static synchronized void panel(PanelView view, int left, int top, int width, int height, int quarterTurns, boolean on) {
        if (view == owner) setPanel(left, top, width, height, quarterTurns, on);
    }

    static synchronized void alpha(PanelView view, float alpha) {
        if (view == owner) setAlpha(alpha);
    }

    /** Hardware cursor overlay pixels (RGBA8888). */
    static synchronized void cursorImage(PanelView view, int width, int height, byte[] rgba) {
        if (LOADED && view == owner) setCursorImage(width, height, rgba);
    }

    /** Hardware cursor overlay rectangle in panel pixels and whether it shows. */
    static synchronized void cursorPos(
            PanelView view, int x, int y, int w, int h, int panelW, int panelH, boolean visible) {
        if (LOADED && view == owner) setCursorPos(x, y, w, h, panelW, panelH, visible);
    }

    /**
     * Whether a system listens at the panel link's Unix socket at path (Kernel.panelAnswers),
     * found without waiting. Only where the library is loaded.
     */
    static boolean listening(String path) {
        return LOADED && listeningNative(path);
    }

    /** The physical display's live presented refresh rate (bounded by its active mode), for ADPF targets. */
    static void displayRefreshRate(int displayId, float modeHz, float liveHz, boolean capped) {
        if (LOADED && (modeHz > 0f || liveHz > 0f)) setDisplayRefreshRate(displayId, modeHz, liveHz, capped);
    }

    static long frames() {
        return LOADED ? frameCount() : 0;
    }

    static long frameSize() {
        return LOADED ? frameSizeNative() : 0;
    }

    static synchronized boolean onScreen(PanelView view) {
        return LOADED && view == owner && onScreenNative();
    }

    /** The row-major 3x3 display colour matrix baked into the GPU layer's current frame, or null. */
    static synchronized float[] bakedColor(PanelView view) {
        return LOADED && view == owner ? bakedColorNative() : null;
    }

    private static void onFrameSize() {
        PanelView view = owner;
        if (view != null) view.post(view::layoutByFrameSize);
    }

    private static void onLayerShown() {
        PanelView view = owner;
        if (view != null) view.post(view::onLayerShown);
    }

    /** Called when GPU display-colour ownership changes on the active layer (API 29-33 fallback). */
    private static void onColorApplied() {
        PanelView view = owner;
        if (view != null) view.post(view::syncColorTransform);
    }

    /**
     * Called synchronously on the display-link thread (API 34+) when colour ownership or the baked
     * matrix changes so parent SurfaceControl colour/corner-radius changes commit atomically with
     * the incoming GPU buffer or visibility transaction.
     */
    private static boolean applyWithColor(float[] baked, long nativeCtx) {
        PanelView view = owner;
        if (view == null) return false;
        return view.applyWithColor(baked, nativeCtx);
    }

    static native boolean commitNativeTx(long nativeCtx, SurfaceControl.Transaction tx);

    static synchronized void frameRate(PanelView view, float hz) {
        if (LOADED && view == owner) setFrameRate(hz);
    }

    static synchronized void press(PanelView view, int guestHz) {
        if (!LOADED || view != owner || Build.VERSION.SDK_INT < 31) return;
        Display d = view.getDisplay();
        onPress(ScrollPacing.retouchPeriodNanos(guestHz, d == null ? 0 : d.getRefreshRate()));
    }

    private static native void onPress(long periodNanos);

    /** Renewed as the finger moves. Only wait for a commit when guest and display clocks match. */
    static synchronized void drag(PanelView view, int guestHz) {
        if (!LOADED || view != owner || Build.VERSION.SDK_INT < 31) return;
        Display d = view.getDisplay();
        float hz = d == null ? 0 : d.getRefreshRate();
        setPacing(ScrollPacing.dragWaitNanos(guestHz, hz), ScrollPacing.STOPPED_MS * 1_000_000L, true);
    }

    /** Covers the fast initial phase of a flick; false cancels an active fling window. */
    static synchronized void fling(PanelView view, boolean start) {
        if (!LOADED || view != owner || Build.VERSION.SDK_INT < 31) return;
        Display d = start ? view.getDisplay() : null;
        long period = d == null ? 0 : Math.round(1e9 / Math.max(60, d.getRefreshRate()));
        setPacing(period, 1_250_000_000L, false);
    }

    private static native void setPacing(long periodNanos, long durationNanos, boolean drag);
    private static native void setSurface(Surface surface, SurfaceControl parent);
    private static native void setFrameRate(float hz);
    private static native void setAlpha(float alpha);
    private static native long frameCount();
    private static native long frameSizeNative();
    private static native boolean onScreenNative();
    private static native float[] bakedColorNative();
    private static native boolean listeningNative(String path);
    private static native void setPanel(int left, int top, int width, int height, int quarterTurns, boolean on);
    private static native void setCursorImage(int width, int height, byte[] rgba);
    private static native void setCursorPos(
            int x, int y, int w, int h, int panelW, int panelH, boolean visible);
    private static native void setDisplayRefreshRate(int displayId, float modeHz, float liveHz, boolean capped);

    private DisplayLink() { }
}
