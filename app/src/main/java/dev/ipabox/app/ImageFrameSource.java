// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.media.ExifInterface;
import android.os.Handler;
import android.util.Log;
import android.util.Size;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Virtual camera source backed by a user-selected static image (with EXIF orientation
 * normalization) rendered once through {@link GlNv12Renderer} into an NV12 frame cache and
 * streamed periodically without requiring Android CAMERA permission.
 */
final class ImageFrameSource implements CameraFrameSource {
    private static final String TAG = "IpaBoxCamera";
    private static final int MAX_DECODE_DIM = 2560;
    private static final long FRAME_INTERVAL_MS = 66L;

    private final Context appContext;
    private final Handler handler;

    private boolean running;
    private int pendingShots;
    private FrameSink sink;
    private byte[] cachedNv12;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running || sink == null || cachedNv12 == null) return;
            while (pendingShots > 0 && emitFrame(true)) {
                pendingShots--;
            }
            emitFrame(false);
            handler.postDelayed(this, FRAME_INTERVAL_MS);
        }
    };

    ImageFrameSource(Context appContext, Handler handler) {
        this.appContext = appContext;
        this.handler = handler;
    }

    @Override
    public boolean requiresCameraPermission() {
        return false;
    }

    @Override
    public void start(boolean front, Size lockedPreview, Size lockedStill, FrameSink sink) {
        stop();
        this.sink = sink;
        this.running = true;
        if (!buildCachedFrame()) {
            running = false;
            sink.onError(false);
            return;
        }
        sink.onConfigured(
                VirtualCameraConfig.UNIFIED_WIDTH,
                VirtualCameraConfig.UNIFIED_HEIGHT,
                VirtualCameraConfig.UNIFIED_WIDTH,
                VirtualCameraConfig.UNIFIED_HEIGHT,
                VirtualCameraConfig.UNIFIED_WIDTH,
                VirtualCameraConfig.UNIFIED_HEIGHT,
                VirtualCameraConfig.UNIFIED_WIDTH,
                VirtualCameraConfig.UNIFIED_HEIGHT);
        emitFrame(false);
        handler.postDelayed(tick, FRAME_INTERVAL_MS);
    }

    @Override
    public void requestStill() {
        if (!running || cachedNv12 == null) return;
        if (!emitFrame(true)) {
            pendingShots++;
        }
    }

    @Override
    public void updateTransform() {
        if (!running) return;
        if (buildCachedFrame()) {
            emitFrame(false);
        }
    }

    @Override
    public void stop() {
        running = false;
        pendingShots = 0;
        handler.removeCallbacks(tick);
        cachedNv12 = null;
    }

    private boolean emitFrame(boolean isStill) {
        if (!running || sink == null || cachedNv12 == null) return false;
        int totalBytes = HEADER_BYTES + cachedNv12.length;
        byte[] packet = sink.acquirePacketBuffer(totalBytes, isStill);
        if (packet == null) return false;
        packet[0] = (byte) (isStill ? 1 : 0);
        ByteBuffer.wrap(packet, 1, Long.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(System.nanoTime());
        System.arraycopy(cachedNv12, 0, packet, HEADER_BYTES, cachedNv12.length);
        sink.onFrame(packet, totalBytes, isStill);
        return true;
    }

    private boolean buildCachedFrame() {
        int outW = VirtualCameraConfig.UNIFIED_WIDTH;
        int outH = VirtualCameraConfig.UNIFIED_HEIGHT;
        int nv12Len = outW * outH * 3 / 2;
        byte[] nv12 = new byte[nv12Len];

        int exifRot = 0;
        boolean exifMirror = false;
        String path = VirtualCameraConfig.getImagePath(appContext);
        Bitmap bmp = null;
        if (path != null && !path.isEmpty()) {
            int[] exif = readExifTransform(path);
            exifRot = exif[0];
            exifMirror = exif[1] != 0;
            bmp = decodeSampledBitmap(path);
        }
        if (bmp == null) {
            bmp = createPlaceholderBitmap(720, 960);
            exifRot = 0;
            exifMirror = false;
        }

        int extraRot = VirtualCameraConfig.getExtraRotation(appContext);
        int mirrorMode = VirtualCameraConfig.getMirror(appContext);
        int scaleMode = VirtualCameraConfig.getScaleMode(appContext);
        // Upright visual content must be rotated 270 deg CW into the 1280x960 landscape sensor buffer.
        int totalRot = VirtualCameraConfig.normalizeRotation(270 + exifRot + extraRot);
        boolean mirror = (mirrorMode == VirtualCameraConfig.MIRROR_ON) ^ exifMirror;

        GlNv12Renderer renderer = null;
        int tex = 0;
        try {
            renderer = new GlNv12Renderer(outW, outH);
            tex = renderer.uploadBitmap(bmp);
            boolean ok = renderer.renderTex2dToNv12(
                    tex, bmp.getWidth(), bmp.getHeight(), totalRot, mirror, scaleMode, nv12, 0);
            if (!ok) return false;
            cachedNv12 = nv12;
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "ImageFrameSource GL render failed", e);
            return false;
        } finally {
            if (renderer != null) {
                if (tex != 0) renderer.deleteTexture(tex);
                renderer.release();
            }
            bmp.recycle();
        }
    }

    private static Bitmap decodeSampledBitmap(String path) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;

        int sample = 1;
        int maxDim = Math.max(opts.outWidth, opts.outHeight);
        while (maxDim / sample > MAX_DECODE_DIM) {
            sample *= 2;
        }
        BitmapFactory.Options dec = new BitmapFactory.Options();
        dec.inSampleSize = sample;
        dec.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap raw = BitmapFactory.decodeFile(path, dec);
        if (raw == null) return null;
        if (raw.getConfig() != Bitmap.Config.ARGB_8888) {
            Bitmap converted = raw.copy(Bitmap.Config.ARGB_8888, false);
            raw.recycle();
            return converted;
        }
        return raw;
    }

    private static int[] readExifTransform(String path) {
        try {
            ExifInterface exif = new ExifInterface(path);
            int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (o) {
                case ExifInterface.ORIENTATION_ROTATE_90:
                    return new int[]{90, 0};
                case ExifInterface.ORIENTATION_ROTATE_180:
                    return new int[]{180, 0};
                case ExifInterface.ORIENTATION_ROTATE_270:
                    return new int[]{270, 0};
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    return new int[]{0, 1};
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    return new int[]{90, 1};
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    return new int[]{180, 1};
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    return new int[]{270, 1};
                default:
                    return new int[]{0, 0};
            }
        } catch (IOException ignored) {
            return new int[]{0, 0};
        }
    }

    static Bitmap createPlaceholderBitmap(int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        c.drawColor(0xFF141820);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(0xFF3DDC84);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(6f);
        c.drawRect(32f, 32f, w - 32f, h - 32f, p);
        p.setStrokeWidth(3f);
        c.drawLine(w * 0.5f - 48f, h * 0.5f, w * 0.5f + 48f, h * 0.5f, p);
        c.drawLine(w * 0.5f, h * 0.5f - 48f, w * 0.5f, h * 0.5f + 48f, p);
        return bmp;
    }
}
