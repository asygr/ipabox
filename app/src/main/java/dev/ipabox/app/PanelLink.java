// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.os.Process;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Private Unix socket panel link to ikernel (touches/keys out, power/refresh/fallback frames in).
 */
final class PanelLink {
    private static final int FRAME = 0x42464449;
    static final int POWER = 0x57504449;
    private static final int TOUCH = 0x43544449;
    private static final int KEY = 0x594B4449;
    private static final int NO_PICTURES = 0x504E4449;
    private static final int SENSOR_RATE = 0x52534449;
    private static final int COLOR_OPT_IN = 0x4F434449;   // 'IDCO'
    private static final int COLOR_MATRIX = 0x58434449;   // 'IDCX': then 9 floats, row-major
    private static final int LOCATION_SENSOR = 8;
    private static final int SENSOR = 0x4E534449;
    private static final int DEVICE_MOTION = 0x4D444449;
    private static final int STYLUS_ATTR = 0x41504449;    // 'IDPA'
    private static final int STYLUS = 0x4E504449;         // 'IDPN'

    static final int DOWN = 0, MOVE = 1, UP = 2, CANCEL = 3;
    private volatile Runnable onPress;
    static final int STYLUS_HOVER_ENTER = 0, STYLUS_HOVER_MOVE = 1, STYLUS_HOVER_EXIT = 2,
            STYLUS_DOWN = 3, STYLUS_MOVE = 4, STYLUS_UP = 5, STYLUS_CANCEL = 6;
    static final int STYLUS_FLAG_IN_RANGE = 1, STYLUS_FLAG_TOUCH = 2,
            STYLUS_FLAG_ERASER = 4, STYLUS_FLAG_BARREL = 8;
    static final int PAGE_KEYBOARD = 0x07, PAGE_CONSUMER = 0x0C;
    static final int USAGE_RETURN = 0x28;
    static final int USAGE_POWER = VolumeKeys.POWER,
            USAGE_VOLUME_UP = VolumeKeys.VOLUME_UP,
            USAGE_VOLUME_DOWN = VolumeKeys.VOLUME_DOWN,
            USAGE_PLAY_PAUSE = 0xCD,
            USAGE_NEXT_TRACK = 0xB5,
            USAGE_PREV_TRACK = 0xB6;

    interface Listener {
        /** A frame: width * height RGBA pixels, valid until return. True if the bitmap path used it. */
        boolean onFrame(int width, int height, ByteBuffer pixels);
        void onPower(PanelLink source, boolean on, int hz);
        default void onBrightness(PanelLink source, int percent) { }
        default void onColorMatrix(PanelLink source, float[] matrix) { }
        void onConnection(PanelLink source, boolean connected);
    }

    private final Listener listener;
    private final android.content.Context context;
    private MotionSensors sensors;
    private int displayQuarterTurns;
    private final Object queueLock = new Object();
    private final PanelOutbox outbox = new PanelOutbox();
    private volatile boolean running = true;
    private boolean started;
    private File path;
    private volatile HostSocket socket;
    private volatile boolean firstTouch;
    private static final class RingerState {
        final boolean ring;
        final long seq;
        RingerState(boolean ring, long seq) { this.ring = ring; this.seq = seq; }
    }
    private static volatile RingerState ringerState = new RingerState(
            true, Math.max(1L, android.os.SystemClock.elapsedRealtime() / 1000L));
    private static volatile long ringerDeliveredSeq = 0;
    private static final ExecutorService RINGER_DELIVERY =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "ringer-delivery"));
    private static volatile WeakReference<PanelLink> sConnectedPanel = new WeakReference<>(null);
    private Thread reader, writer;

    PanelLink(Listener listener, android.content.Context context) {
        this.listener = listener;
        this.context = context.getApplicationContext();
    }

    /** The socket a system serves the link on, beside the device's root (--panel-socket). */
    static File socketPath(android.content.Context c) {
        return new File(Kernel.home(c), "panel.sock");
    }

    synchronized void start(File path) {
        if (!running || started || path == null) return;
        this.path = path;
        started = true;
        sensors = new MotionSensors(context, this);
        sensors.setDisplayQuarterTurns(displayQuarterTurns);
        reader = new Thread(this::readLoop, "panel-link-in");
        writer = new Thread(this::writeLoop, "panel-link-out");
        reader.start();
        writer.start();
    }

    /** True once stop() has retired this link (distinguished from temporary socket disconnects). */
    synchronized boolean stopped() {
        return !running;
    }

    /** Whether this link currently has a live socket to the guest. */
    boolean connected() {
        return running && socket != null;
    }

    void stop() {
        HostSocket s;
        Thread r, w;
        MotionSensors ms;
        synchronized (this) {
            running = false;
            s = socket;
            r = reader;
            w = writer;
            ms = sensors;
        }
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
        if (r != null) r.interrupt();
        if (w != null) w.interrupt();
        synchronized (queueLock) {
            queueLock.notifyAll();
        }
        if (ms != null) ms.quit();
    }

    void setDisplayQuarterTurns(int quarterTurns) {
        MotionSensors ms;
        synchronized (this) {
            displayQuarterTurns = quarterTurns & 3;
            ms = sensors;
        }
        if (ms != null) ms.setDisplayQuarterTurns(quarterTurns);
    }

    void resyncOrientation() {
        resyncOrientation(null);
    }

    void resyncOrientation(Runnable afterDispatch) {
        MotionSensors ms = sensors;
        if (ms != null) {
            ms.resyncOrientation(afterDispatch);
        } else if (afterDispatch != null) {
            afterDispatch.run();
        }
    }

    void onPress(Runnable r) {
        onPress = r;
    }

    private void pressed() {
        Runnable r = onPress;
        if (r != null) r.run();
    }

    void touch(long nanos, int finger, int phase, float x, float y) {
        if (phase == DOWN) pressed();
        if (firstTouch && phase == DOWN) {
            firstTouch = false;
            MotionSensors ms = sensors;
            if (ms != null) ms.refreshOrientation();
        }
        sendInput(true, nanos, packet(TOUCH).putInt(finger).putInt(phase).putFloat(x).putFloat(y));
    }

    /** An Apple Pencil stylus pose and sample (hostlink.h), taken at `nanos` of the monotonic clock. */
    void stylus(long nanos, int phase, int flags, float x, float y,
                float pressure, float tiltRad, float azimuthRad) {
        if (phase == STYLUS_DOWN) pressed();
        ByteBuffer b = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(STYLUS_ATTR).putFloat(pressure).putFloat(tiltRad).putFloat(azimuthRad).putInt(flags)
                .putInt(STYLUS).putInt(phase).putInt(flags).putFloat(x).putFloat(y);
        sendInput(true, nanos, b);
    }

    void sensor(long nanos, int sensor, float x, float y, float z) {
        ByteBuffer b = packet(SENSOR).putInt(sensor).putFloat(x).putFloat(y).putFloat(z);
        if (sensor == MotionSensors.ORIENTATION || sensor == MotionSensors.AMBIENT_LIGHT) {
            sendInput(true, nanos, b);
        } else {
            sendSensor(nanos, b);
        }
    }

    void deviceMotion(long nanos, float[] m) {
        ByteBuffer b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).putInt(DEVICE_MOTION);
        for (float v : m) b.putFloat(v);
        sendSensor(nanos, b.putInt(0));
    }

    void key(int usage, boolean down) {
        hidKey(PAGE_CONSUMER, usage, down);
    }

    /** Sends a HID key press/release on any usage page (0x07 keyboard, 0x0C consumer). */
    void hidKey(int page, int usage, boolean down) {
        send(packet(KEY).putInt(page).putInt(usage).putInt(down ? 1 : 0).putInt(0));
    }

    void consumerChord(int... changes) {
        send(chord(PAGE_CONSUMER, changes));
    }

    private static ByteBuffer chord(int page, int[] changes) {
        ByteBuffer packet = ByteBuffer.allocate(changes.length * 20).order(ByteOrder.LITTLE_ENDIAN);
        for (int k : changes)
            packet.putInt(KEY).putInt(page).putInt(Math.abs(k)).putInt(k > 0 ? 1 : 0).putInt(0);
        return packet;
    }

    // One outbox entry: a reconnect or batch boundary must not split the two key records.
    void keyPair(int page, int first, boolean firstDown, int second, boolean secondDown) {
        ByteBuffer pair = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN);
        pair.putInt(KEY).putInt(page).putInt(first).putInt(firstDown ? 1 : 0).putInt(0);
        pair.putInt(KEY).putInt(page).putInt(second).putInt(secondDown ? 1 : 0).putInt(0);
        send(pair);
    }

    void tapReturn() {
        keyPair(PAGE_KEYBOARD, USAGE_RETURN, true, USAGE_RETURN, false);
    }

    /**
     * Records the phone's ring/silent position process-wide even when no panel link is connected.
     */
    static void rememberRinger(boolean ring) {
        synchronized (PanelLink.class) {
            RingerState s = ringerState;
            if (s.ring != ring) {
                long seq = Math.max(android.os.SystemClock.elapsedRealtime() / 1000L, s.seq + 1);
                ringerState = new RingerState(ring, seq);
            }
        }
    }

    /** Records the ring/silent position and sends it on this live link if connected. */
    void ringer(boolean ring) {
        boolean changed;
        synchronized (PanelLink.class) { changed = ringerState.ring != ring; }
        rememberRinger(ring);
        if (changed && connected()) sendRinger();
    }

    /** Delivers a ring/silent change to the guest even while the panel Activity is in background. */
    static void ringerChanged(android.content.Context app, boolean ring) {
        rememberRinger(ring);
        RINGER_DELIVERY.execute(() -> {
            final RingerState s = ringerState;
            if (s.seq <= ringerDeliveredSeq) return;
            PanelLink live = connectedInstance();
            if (live != null) {
                if (!live.ringerOnOutbox(s)) {
                    android.util.Log.w("IpaBoxRinger", "version " + s.seq + " not queued; will retry");
                }
            } else if (sendRingerToGuest(app, s)) {
                ringerDeliveredSeq = Math.max(ringerDeliveredSeq, s.seq);
            }
        });
    }

    private static PanelLink connectedInstance() {
        PanelLink p = sConnectedPanel.get();
        return p != null && p.connected() ? p : null;
    }

    private boolean ringerOnOutbox(RingerState s) {
        synchronized (queueLock) {
            if (!running || socket == null) return false;
            outbox.enqueueInput(false, 0, packet(KEY).putInt(0x0B).putInt(0x2E)
                    .putInt(s.ring ? 1 : 0).putInt((int) s.seq).array(), s.seq);
            queueLock.notify();
            return true;
        }
    }

    private void sendRinger() {
        RingerState s = ringerState;
        send(packet(KEY).putInt(0x0B).putInt(0x2E).putInt(s.ring ? 1 : 0).putInt((int) s.seq));
    }

    static boolean sendMediaKeyToGuest(android.content.Context c, int usage) {
        PanelLink live = connectedInstance();
        if (live != null) {
            live.keyPair(PAGE_CONSUMER, usage, true, usage, false);
            return true;
        }
        File sockPath = socketPath(c);
        if (!sockPath.exists()) return false;
        try (HostSocket s = HostSocket.connect(sockPath)) {
            OutputStream out = s.getOutputStream();
            out.write(packet(NO_PICTURES).putInt(1).putInt(0).putInt(0).putInt(0).array());
            out.write(packet(KEY).putInt(PAGE_CONSUMER).putInt(usage).putInt(1).putInt(0).array());
            out.write(packet(KEY).putInt(PAGE_CONSUMER).putInt(usage).putInt(0).putInt(0).array());
            out.flush();
            return true;
        } catch (IOException e) {
            android.util.Log.w("IpaBoxMedia", "control media key connect failed", e);
            return false;
        }
    }

    static boolean sendRingerToGuest(android.content.Context c, RingerState state) {
        File sockPath = socketPath(c);
        if (!sockPath.exists()) return false;
        try (HostSocket s = HostSocket.connect(sockPath)) {
            OutputStream out = s.getOutputStream();
            out.write(packet(NO_PICTURES).putInt(1).putInt(0).putInt(0).putInt(0).array());
            out.write(packet(KEY).putInt(0x0B).putInt(0x2E)
                    .putInt(state.ring ? 1 : 0).putInt((int) state.seq).array());
            out.flush();
            return true;
        } catch (IOException e) {
            android.util.Log.w("IpaBoxRinger", "control ringer connect failed", e);
            return false;
        }
    }

    /** A magic as the links' records have them: 'I', then three of A-Z and 0-9 (kernel/panel_reader.h). */
    static boolean linkMagic(int magic) {
        if ((magic & 0xFF) != 'I') return false;
        for (int shift = 8; shift < 32; shift += 8) {
            int c = (magic >>> shift) & 0xFF;
            if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9'))) return false;
        }
        return true;
    }

    private static ByteBuffer packet(int magic) {
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).putInt(magic);
    }

    private void send(ByteBuffer packet) {
        sendInput(false, 0, packet);
    }

    private void sendInput(boolean hasTime, long nanos, ByteBuffer packet) {
        synchronized (queueLock) {
            if (socket == null) return;
            outbox.enqueueInput(hasTime, nanos, packet.array());
            queueLock.notify();
        }
    }

    private void sendSensor(long nanos, ByteBuffer packet) {
        synchronized (queueLock) {
            if (socket == null) return;
            if (outbox.enqueueSensor(nanos, packet.array())) {
                queueLock.notify();
            }
        }
    }

    // Keep the staging buffer across software frames. On GPU handoff it can go:
    // any late packets (including the first on reconnect) reuse it only until GC.
    private volatile ByteBuffer frameBuffer;
    private WeakReference<ByteBuffer> spare = new WeakReference<>(null);

    void releaseFrameBuffer() {
        frameBuffer = null;
    }

    private void readFrame(DataInputStream in, int width, int height) throws IOException {
        int size = width * height * 4;
        ByteBuffer pixels = frameBuffer;
        if (pixels == null) pixels = spare.get();
        if (pixels == null || pixels.capacity() != size) {
            pixels = ByteBuffer.allocate(size);
            spare = new WeakReference<>(pixels);
        }
        // Only the reader touches the bytes. Publish before the callback so a
        // concurrent handoff can drop the cache without interrupting this read.
        frameBuffer = pixels;
        in.readFully(pixels.array(), 0, size);
        if (!running) return;
        pixels.rewind();
        if (!listener.onFrame(width, height, pixels)) releaseFrameBuffer();
    }

    private void readLoop() {
        long startedAt = android.os.SystemClock.uptimeMillis();
        byte[] header = new byte[16];
        while (running) {
            boolean notified = false;
            try (HostSocket s = HostSocket.connect(path)) {
                synchronized (this) {
                    if (!running) break;
                    synchronized (queueLock) {
                        outbox.reset();
                        firstTouch = true;
                        socket = s;
                    }
                }
                if (DisplayLink.LOADED) send(packet(NO_PICTURES).putInt(1).putInt(0).putInt(0).putInt(0));
                send(packet(COLOR_OPT_IN).putInt(1).putInt(0).putInt(0).putInt(0));
                sendRinger();
                MotionSensors msConnect = sensors;
                if (msConnect != null) msConnect.seedHostOrientation();
                sConnectedPanel = new WeakReference<>(this);
                LocationLink.attach(context, this);
                listener.onConnection(this, true);
                notified = true;
                DataInputStream in = new DataInputStream(s.getInputStream());
                int power = -1, rate = -1, percent = -1;
                while (running) {
                    in.readFully(header);
                    if (!running) return;
                    ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                    int magic = h.getInt(), a = h.getInt(), b = h.getInt(), c = h.getInt();
                    if (magic == POWER) {
                        if (a != power || b != rate) {
                            power = a;
                            rate = b;
                            listener.onPower(this, a != 0, b);
                        }
                        int level = c > 0 && c <= 65537 ? ((c - 1) * 100 + 32768) / 65536 : -1;
                        if (level != percent) {
                            percent = level;
                            listener.onBrightness(this, level);
                        }
                    } else if (magic == SENSOR_RATE) {
                        if (a == LOCATION_SENSOR) {
                            LocationLink.setDemand(context, this, b);
                        } else {
                            MotionSensors ms = sensors;
                            if (ms != null) ms.rate(a, b);
                        }
                    } else if (magic == FRAME && a > 0 && b > 0 && a <= 8192 && b <= 8192) {
                        readFrame(in, a, b);
                    } else if (magic == COLOR_MATRIX) {
                        byte[] body = new byte[36];
                        in.readFully(body);
                        if (!running) return;
                        ByteBuffer mb = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
                        float[] m = new float[9];
                        for (int i = 0; i < 9; i++) m[i] = mb.getFloat();
                        listener.onColorMatrix(this, m);
                    } else if (magic == FRAME || !linkMagic(magic)) {
                        android.util.Log.w("IpaBox", "panel link unexpected message 0x" + Integer.toHexString(magic));
                        throw new IOException("unexpected message " + Integer.toHexString(magic));
                    }
                    // Else a record of a newer ikernel's: its 16 bytes are passed over.
                }
            } catch (IOException ignored) {
            } finally {
                releaseFrameBuffer();
                MotionSensors ms = sensors;
                if (ms != null) ms.off();
                LocationLink.setDemand(context, this, 0);
                synchronized (this) {
                    synchronized (queueLock) {
                        socket = null;
                        outbox.reset();
                    }
                }
                if (sConnectedPanel.get() == this) sConnectedPanel = new WeakReference<>(null);
                if (notified) listener.onConnection(this, false);
            }
            try {
                Thread.sleep(android.os.SystemClock.uptimeMillis() - startedAt < 10_000L ? 100L : 500L);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void writeLoop() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY);
        } catch (SecurityException | IllegalArgumentException ignored) {
        }
        byte[] batch = new byte[1024];
        long[] maxRingerSeq = new long[1];
        while (running) {
            int len;
            maxRingerSeq[0] = 0;
            HostSocket s;
            synchronized (queueLock) {
                while (running && (socket == null || outbox.isEmpty())) {
                    try {
                        queueLock.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (!running) return;
                s = socket;
                len = outbox.drainBatch(batch, maxRingerSeq);
            }
            if (s == null || len == 0) continue;
            try {
                OutputStream out = s.getOutputStream();
                out.write(batch, 0, len);
                out.flush();
                if (maxRingerSeq[0] > ringerDeliveredSeq) {
                    ringerDeliveredSeq = maxRingerSeq[0];
                }
            } catch (IOException ignored) {
            }
        }
    }
}
