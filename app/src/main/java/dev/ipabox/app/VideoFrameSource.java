// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.util.Log;
import android.util.Size;
import android.view.Surface;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Virtual camera source that decodes a user-selected video in a loop via {@link MediaExtractor}
 * and {@link MediaCodec} onto an OES {@link SurfaceTexture} and transforms/packs NV12 via
 * {@link GlNv12Renderer}. Falls back to a clean placeholder stream if no video is selected.
 */
final class VideoFrameSource implements CameraFrameSource {
    private static final String TAG = "IpaBoxCamera";
    private static final long PLACEHOLDER_INTERVAL_MS = 66L;

    private final Context appContext;
    private final Handler handler;

    private int generation;
    private volatile boolean running;
    private FrameSink sink;

    private GlNv12Renderer renderer;
    private int oesTexId;
    private SurfaceTexture surfaceTexture;
    private Surface surface;
    private Thread decoderThread;

    private int srcW = VirtualCameraConfig.UNIFIED_HEIGHT;
    private int srcH = VirtualCameraConfig.UNIFIED_WIDTH;
    private int videoRotation;
    private int extraRotation;
    private int mirrorMode;
    private int scaleMode;
    private int pendingShots;
    private boolean loggedFirstFrame;
    private final float[] stMatrix = new float[16];

    private byte[] placeholderNv12;
    private final Runnable placeholderTick = new Runnable() {
        @Override
        public void run() {
            if (!running || sink == null || placeholderNv12 == null) return;
            emitPlaceholder(false);
            handler.postDelayed(this, PLACEHOLDER_INTERVAL_MS);
        }
    };

    VideoFrameSource(Context appContext, Handler handler) {
        this.appContext = appContext;
        this.handler = handler;
    }

    @Override
    public boolean requiresCameraPermission() {
        return false;
    }

    @Override
    public void updateTransform() {
        extraRotation = VirtualCameraConfig.getExtraRotation(appContext);
        mirrorMode = VirtualCameraConfig.getMirror(appContext);
        scaleMode = VirtualCameraConfig.getScaleMode(appContext);
        if (running && placeholderNv12 != null) {
            buildPlaceholder();
            emitPlaceholder(false);
        }
    }

    @Override
    public void requestStill() {
        if (!running) return;
        if (placeholderNv12 != null) {
            emitPlaceholder(true);
        } else {
            pendingShots++;
        }
    }

    @Override
    public void start(boolean front, Size lockedPreview, Size lockedStill, FrameSink sink) {
        stop();
        this.sink = sink;
        this.running = true;
        this.pendingShots = 0;
        this.loggedFirstFrame = false;
        updateTransform();
        final int opened = ++generation;

        String path = VirtualCameraConfig.getVideoPath(appContext);
        if (path == null || path.isEmpty() || !VirtualCameraConfig.hasMedia(appContext, true)) {
            startPlaceholder(sink);
            return;
        }

        try {
            MediaExtractor probe = new MediaExtractor();
            MediaFormat videoFormat = null;
            String mime = null;
            int trackIndex = -1;
            try {
                probe.setDataSource(path);
                int count = probe.getTrackCount();
                for (int i = 0; i < count; i++) {
                    MediaFormat f = probe.getTrackFormat(i);
                    String m = f.getString(MediaFormat.KEY_MIME);
                    if (m != null && m.startsWith("video/")) {
                        trackIndex = i;
                        videoFormat = f;
                        mime = m;
                        break;
                    }
                }
            } finally {
                probe.release();
            }

            if (trackIndex < 0 || videoFormat == null || mime == null) {
                Log.w(TAG, "No video track in " + path);
                startPlaceholder(sink);
                return;
            }

            srcW = Math.max(2, videoFormat.getInteger(MediaFormat.KEY_WIDTH));
            srcH = Math.max(2, videoFormat.getInteger(MediaFormat.KEY_HEIGHT));
            videoRotation = videoFormat.containsKey(MediaFormat.KEY_ROTATION)
                    ? VirtualCameraConfig.normalizeRotation(videoFormat.getInteger(MediaFormat.KEY_ROTATION))
                    : 0;

            renderer = new GlNv12Renderer(VirtualCameraConfig.UNIFIED_WIDTH, VirtualCameraConfig.UNIFIED_HEIGHT);
            oesTexId = renderer.createOesTexture();
            surfaceTexture = new SurfaceTexture(oesTexId);
            surfaceTexture.setDefaultBufferSize(srcW, srcH);
            surfaceTexture.setOnFrameAvailableListener(st -> onFrameAvailable(opened), handler);
            surface = new Surface(surfaceTexture);

            sink.onConfigured(
                    VirtualCameraConfig.UNIFIED_WIDTH,
                    VirtualCameraConfig.UNIFIED_HEIGHT,
                    VirtualCameraConfig.UNIFIED_WIDTH,
                    VirtualCameraConfig.UNIFIED_HEIGHT,
                    VirtualCameraConfig.UNIFIED_WIDTH,
                    VirtualCameraConfig.UNIFIED_HEIGHT,
                    VirtualCameraConfig.UNIFIED_WIDTH,
                    VirtualCameraConfig.UNIFIED_HEIGHT);

            final int selectedTrack = trackIndex;
            final String selectedMime = mime;
            decoderThread = new Thread(
                    () -> decodeLoop(opened, path, selectedTrack, selectedMime),
                    "virtual-video-dec");
            decoderThread.start();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Failed to start virtual video source", e);
            releaseGlOnly();
            startPlaceholder(sink);
        }
    }

    private void startPlaceholder(FrameSink sink) {
        if (!buildPlaceholder()) {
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
        emitPlaceholder(false);
        handler.postDelayed(placeholderTick, PLACEHOLDER_INTERVAL_MS);
    }

    private boolean buildPlaceholder() {
        int outW = VirtualCameraConfig.UNIFIED_WIDTH;
        int outH = VirtualCameraConfig.UNIFIED_HEIGHT;
        byte[] nv12 = new byte[outW * outH * 3 / 2];
        Bitmap bmp = ImageFrameSource.createPlaceholderBitmap(720, 960);
        GlNv12Renderer r = null;
        int tex = 0;
        try {
            r = new GlNv12Renderer(outW, outH);
            tex = r.uploadBitmap(bmp);
            int totalRot = VirtualCameraConfig.normalizeRotation(270 + extraRotation);
            boolean mirror = mirrorMode == VirtualCameraConfig.MIRROR_ON;
            if (!r.renderTex2dToNv12(tex, bmp.getWidth(), bmp.getHeight(), totalRot, mirror, scaleMode, nv12, 0)) {
                return false;
            }
            placeholderNv12 = nv12;
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "Placeholder GL render failed", e);
            return false;
        } finally {
            if (r != null) {
                if (tex != 0) r.deleteTexture(tex);
                r.release();
            }
            bmp.recycle();
        }
    }

    private void emitPlaceholder(boolean isStill) {
        if (!running || sink == null || placeholderNv12 == null) return;
        int totalBytes = HEADER_BYTES + placeholderNv12.length;
        byte[] packet = sink.acquirePacketBuffer(totalBytes, isStill);
        if (packet == null) return;
        packet[0] = (byte) (isStill ? 1 : 0);
        ByteBuffer.wrap(packet, 1, Long.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(System.nanoTime());
        System.arraycopy(placeholderNv12, 0, packet, HEADER_BYTES, placeholderNv12.length);
        sink.onFrame(packet, totalBytes, isStill);
    }

    private void decodeLoop(int opened, String path, int trackIndex, String mime) {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(path);
            extractor.selectTrack(trackIndex);
            MediaFormat format = extractor.getTrackFormat(trackIndex);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, surface, null, 0);
            codec.start();

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long prevPtsUs = -1L;
            long prevWallNs = 0L;

            while (running && opened == generation) {
                int inIndex = codec.dequeueInputBuffer(10_000);
                if (inIndex >= 0) {
                    ByteBuffer inBuf = codec.getInputBuffer(inIndex);
                    if (inBuf != null) {
                        int sampleSize = extractor.readSampleData(inBuf, 0);
                        if (sampleSize < 0) {
                            extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
                            sampleSize = extractor.readSampleData(inBuf, 0);
                            prevPtsUs = -1L;
                            prevWallNs = 0L;
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                break;
                            }
                        }
                        long ptsUs = extractor.getSampleTime();
                        codec.queueInputBuffer(inIndex, 0, sampleSize, Math.max(0L, ptsUs), 0);
                        extractor.advance();
                    }
                }

                int outIndex = codec.dequeueOutputBuffer(info, 10_000);
                if (outIndex >= 0) {
                    boolean render = info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0;
                    if (render) {
                        long nowNs = System.nanoTime();
                        if (prevPtsUs >= 0 && prevWallNs > 0) {
                            long ptsDeltaMs = (info.presentationTimeUs - prevPtsUs) / 1000L;
                            long targetDelayMs = Math.max(33L, Math.min(120L, ptsDeltaMs));
                            long elapsedMs = (nowNs - prevWallNs) / 1_000_000L;
                            long sleepMs = targetDelayMs - elapsedMs;
                            if (sleepMs > 0) {
                                try {
                                    Thread.sleep(sleepMs);
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    codec.releaseOutputBuffer(outIndex, false);
                                    break;
                                }
                            }
                        }
                        prevPtsUs = info.presentationTimeUs;
                        prevWallNs = System.nanoTime();
                    }
                    if (!running || opened != generation) {
                        codec.releaseOutputBuffer(outIndex, false);
                        break;
                    }
                    codec.releaseOutputBuffer(outIndex, render);
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFmt = codec.getOutputFormat();
                    if (outFmt.containsKey(MediaFormat.KEY_WIDTH) && outFmt.containsKey(MediaFormat.KEY_HEIGHT)) {
                        int w = outFmt.getInteger(MediaFormat.KEY_WIDTH);
                        int h = outFmt.getInteger(MediaFormat.KEY_HEIGHT);
                        if (w > 0 && h > 0) {
                            srcW = w;
                            srcH = h;
                        }
                    }
                }
            }
        } catch (IOException | IllegalStateException | IllegalArgumentException e) {
            if (running && opened == generation) {
                Log.w(TAG, "Virtual video decode error", e);
                handler.post(() -> {
                    if (running && opened == generation && sink != null) {
                        releaseGlOnly();
                        startPlaceholder(sink);
                    }
                });
            }
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Exception ignored) { }
                try { codec.release(); } catch (Exception ignored) { }
            }
            try { extractor.release(); } catch (Exception ignored) { }
        }
    }

    private void onFrameAvailable(int opened) {
        SurfaceTexture st = surfaceTexture;
        if (st == null) return;
        try {
            st.updateTexImage();
        } catch (RuntimeException e) {
            return;
        }
        if (opened != generation || !running || renderer == null || sink == null) return;

        int outW = VirtualCameraConfig.UNIFIED_WIDTH;
        int outH = VirtualCameraConfig.UNIFIED_HEIGHT;
        int totalBytes = HEADER_BYTES + outW * outH * 3 / 2;
        boolean isStill = pendingShots > 0;
        byte[] packet = isStill ? sink.acquirePacketBuffer(totalBytes, true) : null;
        if (packet == null) {
            isStill = false;
            packet = sink.acquirePacketBuffer(totalBytes, false);
        }
        if (packet == null) return;

        st.getTransformMatrix(stMatrix);
        int totalRot = VirtualCameraConfig.normalizeRotation(270 + videoRotation + extraRotation);
        if (!loggedFirstFrame) {
            loggedFirstFrame = true;
            int stRotCw = VirtualCameraConfig.detectStMatrixRotationCw(stMatrix);
            int shaderRot = VirtualCameraConfig.normalizeRotation(totalRot - stRotCw);
            boolean mirrored = VirtualCameraConfig.detectStMatrixMirrored(stMatrix);
            Log.i(TAG, String.format(java.util.Locale.US,
                    "VideoFrameSource first frame src=%dx%d videoRot=%d m=[%.2f,%.2f; %.2f,%.2f] stRot=%d desired=%d shaderRot=%d mirrored=%b",
                    srcW, srcH, videoRotation, stMatrix[0], stMatrix[1], stMatrix[4], stMatrix[5],
                    stRotCw, totalRot, shaderRot, mirrored));
        }
        boolean mirror = mirrorMode == VirtualCameraConfig.MIRROR_ON;

        long frameTs = System.nanoTime();
        if (!renderer.renderOesToNv12(
                oesTexId, stMatrix, srcW, srcH, totalRot, mirror, scaleMode,
                frameTs, packet, HEADER_BYTES, isStill)) {
            return;
        }

        packet[0] = (byte) (isStill ? 1 : 0);
        if (isStill) pendingShots--;
        long outTs = renderer.lastFrameTimestampNs();
        if (outTs <= 0) outTs = frameTs;
        ByteBuffer.wrap(packet, 1, Long.BYTES)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(outTs);
        sink.onFrame(packet, totalBytes, isStill);
    }

    @Override
    public void stop() {
        running = false;
        generation++;
        pendingShots = 0;
        loggedFirstFrame = false;
        handler.removeCallbacks(placeholderTick);
        placeholderNv12 = null;
        Thread t = decoderThread;
        decoderThread = null;
        if (t != null) {
            t.interrupt();
            try {
                t.join(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        releaseGlOnly();
    }

    private void releaseGlOnly() {
        if (surface != null) {
            surface.release();
            surface = null;
        }
        if (surfaceTexture != null) {
            surfaceTexture.setOnFrameAvailableListener(null);
            surfaceTexture.release();
            surfaceTexture = null;
        }
        if (renderer != null) {
            if (oesTexId != 0) {
                renderer.deleteTexture(oesTexId);
                oesTexId = 0;
            }
            renderer.release();
            renderer = null;
        }
    }
}
