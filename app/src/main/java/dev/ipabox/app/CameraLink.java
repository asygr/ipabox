// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.HandlerThread;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.util.Size;
import android.util.SizeF;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Foreground Android endpoint for the guest capture service's camera streams. */
final class CameraLink implements Closeable {
    private static final String TAG = "IpaBoxCamera";
    static final int REQUEST = 71;
    static final int CMD_STILL_FLASH_OFF = 1;
    static final int CMD_STILL_FLASH_ON = 3;
    static final int CMD_STILL_FLASH_AUTO = 4;
    static final int CMD_ENABLE_SCENE_META = 5;
    static final int CMD_TARGET_FPS = 6;
    static final int CMD_OPTICAL_ZOOM = 7;
    private static final int LIMIT = 5;

    static boolean isStillCommand(int cmd) {
        return cmd == CMD_STILL_FLASH_OFF
                || cmd == CMD_STILL_FLASH_ON
                || cmd == CMD_STILL_FLASH_AUTO;
    }

    private final Context appContext;
    private volatile Activity activity;
    private final HandlerThread thread = new HandlerThread("camera-frames");
    private final Handler handler;
    private final HandlerThread socketThread = new HandlerThread("camera-socket");
    private final Handler sender;

    private static final class Client {
        final LocalSocket socket;
        final int peerPid;
        final boolean front;
        final boolean wide;
        volatile boolean sceneMetaEnabled;
        volatile int requestedMinFps;
        volatile int requestedMaxFps;
        boolean asked; // UI thread only, once per guest connection
        final CameraMetering.Point point = new CameraMetering.Point();
        int bias;
        Size sentWirePreview;
        Size sentWireStill;
        Size lockedSourcePreview;
        Size lockedSourceStill;

        Client(LocalSocket socket, int peerPid, boolean front, boolean wide) {
            this.socket = socket;
            this.peerPid = peerPid;
            this.front = front;
            this.wide = wide;
        }
    }

    private LocalSocket bound;
    private final java.util.Set<LocalSocket> encoders = new java.util.HashSet<>();
    private final java.util.Set<LocalSocket> zoomPeers = new java.util.HashSet<>();
    private long zoomEpoch;
    private volatile long currentZoomEpoch;
    private volatile float activeMaxGuestZoom = 1.0f;
    private volatile Client current;
    private volatile boolean closed;
    private volatile boolean paused;
    private boolean requestingPermission; // UI thread only

    /** Android's camera went from under an open stream: open it again on the next resume. */
    private volatile boolean lost;
    private Client activeClient;
    private CameraFrameSource activeSource;
    private int activeMode = -1;

    private boolean sending; // handler thread only
    private boolean stillSending; // handler thread only
    private byte[] previewBuf;
    private byte[] stillBuf;

    /** Timed retries, and hardware errors, since the last frame or resume. */
    private volatile int retries;
    private volatile int errors;
    private final Runnable retry = this::recover;
    private final CameraManager.AvailabilityCallback availability = new CameraManager.AvailabilityCallback() {
        // Any camera: with no concurrent cameras, letting another one go frees ours too.
        @Override public void onCameraAvailable(String id) { recover(); }
        @Override public void onCameraAccessPrioritiesChanged() { recover(); }
    };

    CameraLink(Activity activity) throws IOException {
        this.appContext = activity.getApplicationContext();
        this.activity = activity;
        File path = new File(Kernel.home(appContext), "camera.sock");
        path.delete();  // only here: as this link closes, the next one's may be there
        LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_STREAM);
        LocalServerSocket server = null;
        CameraManager manager = null;
        boolean availabilityRegistered = false;
        try {
            socket.bind(new LocalSocketAddress(path.toString(), LocalSocketAddress.Namespace.FILESYSTEM));
            server = new LocalServerSocket(socket.getFileDescriptor());
            bound = socket;
            thread.start();
            handler = new Handler(thread.getLooper());
            manager = appContext.getSystemService(CameraManager.class);
            if (manager != null) {
                manager.registerAvailabilityCallback(availability, handler);
                availabilityRegistered = true;
            }
            socketThread.start();
            sender = new Handler(socketThread.getLooper());
            final LocalServerSocket listener = server;
            new Thread(() -> serve(socket, listener), "camera-link").start();
        } catch (IOException | RuntimeException e) {
            bound = null;
            if (availabilityRegistered && manager != null) {
                try { manager.unregisterAvailabilityCallback(availability); } catch (RuntimeException ignored) { }
            }
            if (thread.isAlive()) thread.quitSafely();
            if (socketThread.isAlive()) socketThread.quitSafely();
            if (server != null) try { server.close(); } catch (IOException ignored) { }
            try { socket.close(); } catch (IOException ignored) { }
            throw e;
        }
    }

    void attach(Activity activity) {
        this.activity = activity;
    }

    void detachActivity(Activity activity) {
        if (this.activity == activity) this.activity = null;
    }

    private static final int ACCEPT_RETRIES = 3;
    private static final long ACCEPT_RETRY_MS = 100;

    private void serve(LocalSocket socket, LocalServerSocket server) {
        int failures = 0;
        try {
            while (!closed) {
                LocalSocket peer;
                try {
                    peer = server.accept();
                    failures = 0;
                } catch (IOException e) {
                    if (closed) break;
                    if (++failures > ACCEPT_RETRIES) {
                        Log.w(TAG, "Capture listener closed", e);
                        break;
                    }
                    Log.w(TAG, "Capture accept failed, retrying", e);
                    synchronized (this) {
                        if (closed) break;
                        try { wait(ACCEPT_RETRY_MS); }
                        catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                    continue;
                }
                if (closed) {
                    try { peer.close(); } catch (IOException ignored) { }
                    break;
                }
                new Thread(() -> handleClient(peer), "camera-peer").start();
            }
        } finally {
            synchronized (this) {
                if (bound == socket) bound = null;
            }
            try { server.close(); } catch (IOException ignored) { }
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    private void handleClient(LocalSocket peer) {
        Client client = null;
        try (LocalSocket socket = peer) {
            android.net.Credentials creds = socket.getPeerCredentials();
            if (creds.getUid() != android.os.Process.myUid()) return;
            int peerPid = creds.getPid();
            socket.setSoTimeout(5000);
            java.io.InputStream in = new LocalSocketInput(socket.getInputStream());
            int mode = in.read();
            if (mode == VideoEncoderLink.MODE_CAMERA_AVC
                    || mode == VideoEncoderLink.MODE_SCREEN_HEVC
                    || mode == VideoEncoderLink.MODE_CARPLAY_AVC) {
                int cameraRate = 30;
                synchronized (this) {
                    if (closed) return;
                    encoders.add(socket);
                    if (mode == VideoEncoderLink.MODE_CAMERA_AVC && !paused && current != null
                            && current.peerPid == peerPid && current.requestedMaxFps >= 60) {
                        cameraRate = 60;
                    }
                }
                try {
                    VideoEncoderLink.serve(socket, mode, cameraRate);
                } finally {
                    synchronized (this) {
                        encoders.remove(socket);
                    }
                }
                return;
            }
            if (mode == 10) {
                final Client owner;
                final long peerEpoch;
                synchronized (this) {
                    if (closed) return;
                    owner = current;
                    peerEpoch = zoomEpoch;
                    if (owner == null || owner.front) {
                        byte[] unavailable = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                                .putFloat(1.0f).array();
                        socket.getOutputStream().write(unavailable);
                        return;
                    }
                    zoomPeers.add(socket);
                }
                try {
                    float maxZoom = activeMaxGuestZoom;
                    if (peerEpoch != currentZoomEpoch) return;
                    byte[] handshake = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
                            .putFloat(maxZoom).array();
                    socket.getOutputStream().write(handshake);
                    socket.setSoTimeout(0);
                    int tag;
                    while ((tag = in.read()) == 1) {
                        byte[] raw = new byte[4];
                        if (!readFully(in, raw)) break;
                        float zoom = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).getFloat();
                        if (Float.isFinite(zoom) && zoom > 0f) {
                            handler.post(() -> {
                                if (peerEpoch == currentZoomEpoch && current == owner && activeSource != null) {
                                    activeSource.setGuestZoom(zoom);
                                }
                            });
                        }
                    }
                } finally {
                    synchronized (this) {
                        zoomPeers.remove(socket);
                    }
                }
                return;
            }
            if (mode != 5 && mode != 6 && mode != 7) return;
            socket.setSoTimeout(0);
            client = new Client(socket, peerPid, mode == 7, mode == 6);
            Client previous;
            java.util.List<LocalSocket> staleZoomPeers = null;
            synchronized (this) {
                if (closed) return;
                previous = current;
                current = client;
                currentZoomEpoch = ++zoomEpoch;
                activeMaxGuestZoom = 1.0f;
                if (!zoomPeers.isEmpty()) staleZoomPeers = new java.util.ArrayList<>(zoomPeers);
            }
            if (staleZoomPeers != null) {
                for (LocalSocket zp : staleZoomPeers) disconnect(zp);
            }
            if (previous != null) {
                handler.post(() -> releaseSourceIf(previous));
                disconnect(previous.socket);
            }
            Client active = client;
            Activity host = activity;
            if (host != null) {
                host.runOnUiThread(() -> startWhenAllowed(active));
            } else if (!requiresPermissionForConfiguredMode()) {
                handler.post(() -> open(active));
            }
            DataInputStream commands = new DataInputStream(in);
            for (;;) {
                int command = commands.read();
                if (isStillCommand(command)) {
                    final int flashMode = command;
                    handler.post(() -> captureStill(active, flashMode));
                } else if (command == CMD_ENABLE_SCENE_META) {
                    active.sceneMetaEnabled = true;
                } else if (command == CMD_TARGET_FPS) {
                    int minFps = commands.readUnsignedByte();
                    int maxFps = commands.readUnsignedByte();
                    active.requestedMinFps = minFps;
                    active.requestedMaxFps = maxFps;
                    handler.post(() -> applyTargetFps(active, minFps, maxFps));
                } else if (command == CMD_OPTICAL_ZOOM) {
                    float zoom = Float.intBitsToFloat(Integer.reverseBytes(commands.readInt()));
                    if (!active.front && Float.isFinite(zoom) && zoom >= 1f) {
                        handler.post(() -> {
                            if (current == active && activeClient == active && activeSource != null) {
                                activeSource.setGuestZoom(zoom);
                            }
                        });
                    }
                } else if (command >= 128) {
                    int width = commands.readUnsignedShort(), height = commands.readUnsignedShort();
                    handler.post(() -> meter(active, command, width, height));
                } else if (command == CameraMetering.CLEAR_POINT || command >= 64) {
                    handler.post(() -> meter(active, command, 0, 0));
                } else {
                    break;
                }
            }
        } catch (IOException e) {
            if (!closed) Log.w(TAG, "Capture connection closed", e);
        } finally {
            if (client != null) {
                Client finishing = client;
                boolean wasCurrent;
                java.util.List<LocalSocket> staleZoomPeers = null;
                synchronized (this) {
                    wasCurrent = (current == finishing);
                    if (wasCurrent) {
                        current = null;
                        currentZoomEpoch = ++zoomEpoch;
                        activeMaxGuestZoom = 1.0f;
                        if (!zoomPeers.isEmpty()) staleZoomPeers = new java.util.ArrayList<>(zoomPeers);
                    }
                }
                if (staleZoomPeers != null) {
                    for (LocalSocket zp : staleZoomPeers) disconnect(zp);
                }
                if (wasCurrent) Log.i(TAG, "stream ended" + (paused ? " while away" : ""));
                if (wasCurrent) handler.post(() -> releaseSourceIf(finishing));
            }
        }
    }

    private static boolean readFully(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int n = in.read(dst, off, dst.length - off);
            if (n < 0) return false;
            off += n;
        }
        return true;
    }

    private boolean requiresPermissionForConfiguredMode() {
        int mode = VirtualCameraConfig.getMode(appContext);
        return mode != VirtualCameraConfig.MODE_VIRTUAL_IMAGE
                && mode != VirtualCameraConfig.MODE_VIRTUAL_VIDEO;
    }

    private void startWhenAllowed(Client client) {
        Activity host = activity;
        if (closed || paused || current != client || requestingPermission
                || host == null || host.isFinishing() || host.isDestroyed()) return;
        if (!requiresPermissionForConfiguredMode() || granted()) {
            handler.post(() -> open(client));
        } else if (!client.asked) {
            client.asked = requestingPermission = true;
            host.requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST);
        }
    }

    private boolean granted() {
        return appContext.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    void permissionResult(boolean allowed) {
        requestingPermission = false;
        Client client = current;
        if (closed || client == null) return;
        client.asked = true;
        if (allowed || !requiresPermissionForConfiguredMode()) {
            handler.post(() -> open(client));
        } else if (!paused) {
            Activity host = activity;
            if (host != null && !host.isFinishing() && !host.isDestroyed()) {
                android.widget.Toast.makeText(host, R.string.camera_permission_off,
                        android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    void reloadSource() {
        if (closed) return;
        handler.post(() -> {
            Client client = current;
            if (closed || paused || client == null) return;
            int wantedMode = VirtualCameraConfig.getMode(appContext);
            if (wantedMode == activeMode && activeSource != null) {
                if (wantedMode == VirtualCameraConfig.MODE_VIRTUAL_IMAGE
                        || wantedMode == VirtualCameraConfig.MODE_VIRTUAL_VIDEO) {
                    open(client);
                } else {
                    activeSource.updateTransform();
                }
                return;
            }
            if (client.sentWirePreview != null) {
                boolean wasLegacy = activeMode == VirtualCameraConfig.MODE_LEGACY_YUV;
                boolean wantLegacy = wantedMode == VirtualCameraConfig.MODE_LEGACY_YUV;
                if (wasLegacy != wantLegacy && (!isUnifiedSize(client.sentWirePreview)
                        || !isUnifiedSize(client.sentWireStill))) {
                    Log.i(TAG, "Deferring YUV/GPU switch until next camera session due to locked size");
                    return;
                }
            }
            if (wantedMode != VirtualCameraConfig.MODE_VIRTUAL_IMAGE
                    && wantedMode != VirtualCameraConfig.MODE_VIRTUAL_VIDEO
                    && !granted()) {
                Activity host = activity;
                if (host != null) {
                    host.runOnUiThread(() -> startWhenAllowed(client));
                }
                return;
            }
            open(client);
        });
    }

    private static boolean isUnifiedSize(Size s) {
        return s != null
                && s.getWidth() == VirtualCameraConfig.UNIFIED_WIDTH
                && s.getHeight() == VirtualCameraConfig.UNIFIED_HEIGHT;
    }

    private CameraFrameSource createSource(int mode) {
        switch (mode) {
            case VirtualCameraConfig.MODE_LEGACY_YUV:
                return new LegacyYuvCameraSource(appContext, handler);
            case VirtualCameraConfig.MODE_VIRTUAL_IMAGE:
                return new ImageFrameSource(appContext, handler);
            case VirtualCameraConfig.MODE_VIRTUAL_VIDEO:
                return new VideoFrameSource(appContext, handler);
            default:
                return new SurfaceTextureCameraSource(appContext, handler);
        }
    }

    private void open(Client client) {
        if (closed || paused || current != client) return;
        int mode = VirtualCameraConfig.getMode(appContext);
        boolean needsPerm = mode != VirtualCameraConfig.MODE_VIRTUAL_IMAGE
                && mode != VirtualCameraConfig.MODE_VIRTUAL_VIDEO;
        if (needsPerm && !granted()) return;
        startSource(client, mode);
    }

    private void startSource(Client client, int mode) {
        releaseSource();
        lost = false;
        handler.removeCallbacks(retry);
        activeClient = client;
        activeMode = mode;
        activeSource = createSource(mode);
        final CameraFrameSource startedSource = activeSource;

        startedSource.start(client.front, client.wide, client.lockedSourcePreview, client.lockedSourceStill,
                new CameraFrameSource.FrameSink() {
                    @Override
                    public void onConfigured(
                            int wirePreviewW, int wirePreviewH,
                            int wireStillW, int wireStillH,
                            int sourcePreviewW, int sourcePreviewH,
                            int sourceStillW, int sourceStillH) {
                        if (activeSource != startedSource || current != client || closed || paused) {
                            return;
                        }
                        if (client.sentWirePreview == null) {
                            ByteBuffer dimensions = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
                            dimensions.putInt(wirePreviewW)
                                    .putInt(wirePreviewH)
                                    .putInt(wireStillW)
                                    .putInt(wireStillH);
                            final byte[] handshake = dimensions.array();
                            sender.post(() -> {
                                if (current != client || closed) return;
                                try {
                                    client.socket.getOutputStream().write(handshake);
                                } catch (IOException e) {
                                    disconnect(client.socket);
                                }
                            });
                            client.sentWirePreview = new Size(wirePreviewW, wirePreviewH);
                            client.sentWireStill = new Size(wireStillW, wireStillH);
                            client.lockedSourcePreview = new Size(sourcePreviewW, sourcePreviewH);
                            client.lockedSourceStill = new Size(sourceStillW, sourceStillH);
                            activeMaxGuestZoom = client.front ? 1.0f : startedSource.maxGuestZoom();
                            if (client.point.hasPoint() || client.bias != 0) {
                                startedSource.updateMetering(client.point, client.bias, client.point.hasPoint());
                            }
                            if (client.requestedMaxFps > 0 || client.requestedMinFps > 0) {
                                startedSource.setTargetFps(client.requestedMinFps, client.requestedMaxFps);
                            }
                        } else if (client.sentWirePreview.getWidth() != wirePreviewW
                                || client.sentWirePreview.getHeight() != wirePreviewH
                                || client.sentWireStill.getWidth() != wireStillW
                                || client.sentWireStill.getHeight() != wireStillH) {
                            Log.w(TAG, "Stream dimensions changed mid-session; disconnecting");
                            disconnect(client.socket);
                        } else {
                            activeMaxGuestZoom = client.front ? 1.0f : startedSource.maxGuestZoom();
                        }
                    }

                    @Override
                    public byte[] acquirePacketBuffer(int totalBytes, boolean isStill) {
                        if (activeSource != startedSource || current != client || closed || paused) {
                            return null;
                        }
                        if (isStill) {
                            if (stillSending) {
                                return null;
                            }
                            if (stillBuf == null || stillBuf.length != totalBytes) {
                                stillBuf = new byte[totalBytes];
                            }
                            return stillBuf;
                        }
                        if (sending) {
                            return null;
                        }
                        if (previewBuf == null || previewBuf.length != totalBytes) {
                            previewBuf = new byte[totalBytes];
                        }
                        return previewBuf;
                    }

                    @Override
                    public void onFrame(byte[] packet, int length, boolean isStill) {
                        if (activeSource != startedSource || current != client || closed || paused) {
                            return;
                        }
                        retries = errors = 0;
                        if (isStill) {
                            if (packet == stillBuf) stillSending = true;
                        } else {
                            sending = true;
                        }
                        sender.post(() -> {
                            try {
                                client.socket.getOutputStream().write(packet, 0, length);
                            } catch (IOException e) {
                                disconnect(client.socket);
                            } finally {
                                handler.post(() -> {
                                    if (isStill) {
                                        if (packet == stillBuf) stillSending = false;
                                    } else {
                                        sending = false;
                                    }
                                });
                            }
                        });
                    }

                    @Override
                    public void onError(boolean recoverable) {
                        if (activeSource != startedSource || current != client || closed || paused) {
                            return;
                        }
                        if (!recoverable && activeMode == VirtualCameraConfig.MODE_GPU_COMPAT) {
                            if (client.sentWirePreview == null) {
                                Log.w(TAG, "GPU compat camera failed; falling back to legacy YUV source");
                                startSource(client, VirtualCameraConfig.MODE_LEGACY_YUV);
                            } else {
                                Log.w(TAG, "GPU compat camera failed after resume; scheduling recovery");
                                errors++;
                                lose();
                            }
                            return;
                        }
                        if (recoverable) {
                            errors++;
                            lose();
                        } else {
                            disconnect(client.socket);
                        }
                    }
                });
    }

    private void captureStill(Client client, int flashMode) {
        if (current != client || activeClient != client || activeSource == null) return;
        activeSource.requestStill(flashMode);
    }

    private void applyTargetFps(Client client, int minFps, int maxFps) {
        if (current != client || activeClient != client || activeSource == null) return;
        activeSource.setTargetFps(minFps, maxFps);
    }

    private void meter(Client client, int command, int width, int height) {
        if (current != client) return;
        boolean clear = command == CameraMetering.CLEAR_POINT;
        if (clear || command >= 128) {
            if (!clear && (width == 0 || height == 0)) return;
            client.point.update(command, width, height);
        } else {
            client.bias = command;
        }
        if (activeClient != client || activeSource == null) return;
        activeSource.updateMetering(client.point, client.bias, command >= 128);
    }

    /** Camera handler only. The camera is gone or was not to be had: ask again shortly, and
     *  whenever Android says it is free. */
    private void lose() {
        lost = true;
        handler.removeCallbacks(retry);
        if (retries < LIMIT) handler.postDelayed(retry, 500L << retries++);
    }

    private void recover() {
        Client client = current;
        if (lost && !paused && !closed && client != null && errors < LIMIT) open(client);
    }

    // Prefer pixels that survive the guest sensor's 4:3 crop within the stream's budget.
    static Size selectSize(Size[] sizes, int maxLongSide, int maxShortSide) {
        Size best = null;
        long bestUsable = 0, bestArea = Long.MAX_VALUE;
        for (Size size : sizes) {
            int w = size.getWidth(), h = size.getHeight();
            long area = (long) w * h;
            long longSide = Math.max(w, h), shortSide = Math.min(w, h);
            if (((w | h) & 1) != 0 || longSide > maxLongSide || shortSide > maxShortSide) continue;
            long usable = Math.min(longSide, shortSide * 4 / 3) * Math.min(shortSide, longSide * 3 / 4);
            if (usable > bestUsable || (usable == bestUsable && area < bestArea)) {
                best = size;
                bestUsable = usable;
                bestArea = area;
            }
        }
        return best;
    }

    static JSONObject defaultVirtualCapabilities() throws JSONException {
        JSONObject lenses = new JSONObject();
        JSONObject back = new JSONObject();
        back.put("width", VirtualCameraConfig.UNIFIED_WIDTH)
                .put("height", VirtualCameraConfig.UNIFIED_HEIGHT)
                .put("PixelSize", 1.4)
                .put("FocalLength", 4.2)
                .put("LensFNumber", 1.8)
                .put("hasAutoFocus", true);
        lenses.put("Back Camera", back);

        JSONObject front = new JSONObject();
        front.put("width", VirtualCameraConfig.UNIFIED_WIDTH)
                .put("height", VirtualCameraConfig.UNIFIED_HEIGHT)
                .put("PixelSize", 1.12)
                .put("FocalLength", 2.7)
                .put("LensFNumber", 2.2)
                .put("hasAutoFocus", false);
        lenses.put("Front Camera", front);
        return lenses;
    }

    static Float widestZoom(CameraCharacteristics info) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return null;
        android.util.Range<Float> range = info.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
        if (range == null || range.getLower() == null || range.getLower() >= 0.95f) return null;
        return range.getLower();
    }

    static JSONObject capabilities(Context context) throws CameraAccessException, JSONException {
        JSONObject lenses = new JSONObject();
        CameraManager manager = context.getSystemService(CameraManager.class);
        if (manager != null) {
            CameraSelection<JSONObject> cameras = new CameraSelection<>(CameraSelection.Request.INVENTORY);
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics info;
                try {
                    info = manager.getCameraCharacteristics(id);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                Integer facing = info.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || (facing != CameraCharacteristics.LENS_FACING_FRONT &&
                        facing != CameraCharacteristics.LENS_FACING_BACK)) continue;
                boolean front = facing == CameraCharacteristics.LENS_FACING_FRONT;
                if (!cameras.needs(front, false)) continue;
                Size[] sizes = LegacyYuvCameraSource.yuvSizes(info);
                if (sizes == null) continue;
                Size still = LegacyYuvCameraSource.stillSize(context, info, sizes);
                if (still == null) continue;
                JSONObject lens = new JSONObject();
                lens.put("width", still.getWidth()).put("height", still.getHeight());
                float[] focal = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
                float[] apertures = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
                SizeF physical = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
                Size pixels = info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                if (physical != null && pixels != null && pixels.getWidth() > 0)
                    lens.put("PixelSize", 1000.0 * physical.getWidth() / pixels.getWidth());
                if (focal != null && focal.length > 0) lens.put("FocalLength", focal[0]);
                if (apertures != null && apertures.length > 0) lens.put("LensFNumber", apertures[0]);
                Float focus = info.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE);
                if (focus != null) lens.put("hasAutoFocus", focus > 0);
                cameras.add(lens, front, false);
                if (cameras.front != null && cameras.back != null) break;
            }
            if (cameras.front != null) lenses.put("Front Camera", cameras.front);
            if (cameras.back != null) lenses.put("Back Camera", cameras.back);
        }
        if (VirtualCameraConfig.isVirtualMode(context)
                || !lenses.has("Back Camera")
                || !lenses.has("Front Camera")) {
            JSONObject fallback = defaultVirtualCapabilities();
            if (!lenses.has("Back Camera")) lenses.put("Back Camera", fallback.getJSONObject("Back Camera"));
            if (!lenses.has("Front Camera")) lenses.put("Front Camera", fallback.getJSONObject("Front Camera"));
        }
        return lenses;
    }

    private void releaseSourceIf(Client owner) {
        if (activeClient == owner) releaseSource();
    }

    private void releaseSource() {
        activeClient = null;
        activeMode = -1;
        activeMaxGuestZoom = 1.0f;
        if (activeSource != null) {
            activeSource.stop();
            activeSource = null;
        }
    }

    private static void disconnect(LocalSocket peer) {
        try { peer.shutdownInput(); } catch (IOException ignored) { }
        try { peer.shutdownOutput(); } catch (IOException ignored) { }
    }

    private static void shutdown(LocalSocket socket) {
        if (socket == null) return;
        FileDescriptor fd = socket.getFileDescriptor();
        if (fd != null) {
            try { Os.shutdown(fd, OsConstants.SHUT_RDWR); } catch (ErrnoException ignored) { }
        }
    }

    /** The activity is out of sight: let Android's camera go, but keep the guest's connection.
     *  iOS does not reconnect a stream that is cut, and its preview stayed frozen. */
    void pause() {
        paused = true;
        Log.i(TAG, "paused, " + (current != null ? "iOS connected" : "no stream"));
        releaseNow();
    }

    void resume() {
        if (!paused && !lost) return;
        paused = false;
        lost = false;
        retries = errors = 0;
        Client client = current;
        Log.i(TAG, "resumed, " + (client != null ? "iOS connected" : "no stream"));
        if (client == null) return;
        startWhenAllowed(client);
    }

    private void releaseNow() {
        if (Thread.currentThread() == thread) {
            releaseSource();
        } else {
            CountDownLatch released = new CountDownLatch(1);
            if (handler.post(() -> {
                try { releaseSource(); }
                finally { released.countDown(); }
            })) {
                try { released.await(1, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        }
    }

    @Override public void close() {
        Client peer;
        java.util.List<LocalSocket> openEncoders;
        java.util.List<LocalSocket> openZoomPeers;
        synchronized (this) {
            if (closed) return;
            closed = true;
            peer = current;
            current = null;
            currentZoomEpoch = ++zoomEpoch;
            activeMaxGuestZoom = 1.0f;
            openEncoders = new java.util.ArrayList<>(encoders);
            encoders.clear();
            openZoomPeers = new java.util.ArrayList<>(zoomPeers);
            zoomPeers.clear();
            shutdown(bound);  // wake accept(); the listener thread owns the descriptors
            bound = null;
            notifyAll();
        }
        if (peer != null) disconnect(peer.socket);
        for (LocalSocket enc : openEncoders) disconnect(enc);
        for (LocalSocket zp : openZoomPeers) disconnect(zp);
        CameraManager manager = appContext.getSystemService(CameraManager.class);
        if (manager != null) manager.unregisterAvailabilityCallback(availability);
        releaseNow();
        thread.quitSafely();
        socketThread.quitSafely();
    }
}
