// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.util.Size;

/**
 * Source of NV12 camera frames feeding {@link CameraLink}'s guest socket.
 * Implementations run lifecycle methods on CameraLink's dedicated frame HandlerThread.
 */
interface CameraFrameSource {
    interface FrameSink {
        void onConfigured(
                int wirePreviewW, int wirePreviewH,
                int wireStillW, int wireStillH,
                int sourcePreviewW, int sourcePreviewH,
                int sourceStillW, int sourceStillH);
        byte[] acquirePacketBuffer(int totalBytes, boolean isStill);
        void onFrame(byte[] packet, int length, boolean isStill);
        void onError(boolean recoverable);
    }

    int HEADER_BYTES = 1 + Long.BYTES;

    boolean requiresCameraPermission();

    void start(boolean front, Size lockedPreview, Size lockedStill, FrameSink sink);

    default void start(boolean front, boolean wide, Size lockedPreview, Size lockedStill, FrameSink sink) {
        start(front, lockedPreview, lockedStill, sink);
    }

    void requestStill();

    default void requestStill(int flashMode) {
        requestStill();
    }

    default void setTargetFps(int minFps, int maxFps) {}

    default float maxGuestZoom() {
        return 1.0f;
    }

    default void setGuestZoom(float zoom) {}

    void updateTransform();

    default void updateMetering(CameraMetering.Point point, int bias, boolean triggerScan) {}

    void stop();
}
