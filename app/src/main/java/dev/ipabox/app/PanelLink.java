// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * TCP loopback panel link to ikernel (touches/keys out, power/refresh/fallback frames in).
 */
final class PanelLink {
    static final int PORT = 27042;
    private static final int FRAME = 0x42464449;
    static final int POWER = 0x57504449;
    private static final int TOUCH = 0x43544449;
    private static final int KEY = 0x594B4449;
    private static final int NO_PICTURES = 0x504E4449;
    private static final int SENSOR_RATE = 0x52534449;
    private static final int SENSOR = 0x4E534449;
    private static final int DEVICE_MOTION = 0x4D444449;

    static final int DOWN = 0, MOVE = 1, UP = 2, CANCEL = 3;
    static final int PAGE_KEYBOARD = 0x07, PAGE_CONSUMER = 0x0C;
    static final int USAGE_RETURN = 0x28;
    static final int USAGE_POWER = 0x30, USAGE_VOLUME_UP = 0xE9, USAGE_VOLUME_DOWN = 0xEA;

    interface Listener {
        void onFrame(int width, int height, ByteBuffer pixels);
        void onPower(boolean on);
        void onRefreshRate(int hz);
        void onConnection(PanelLink source, boolean connected);
    }

    private final Listener listener;
    private final android.content.Context context;
    private MotionSensors sensors;
    private final Object queueLock = new Object();
    private final PanelOutbox outbox = new PanelOutbox();
    private volatile boolean running = true;
    private boolean started;
    private int port = PORT;
    private volatile Socket socket;
    private volatile boolean firstTouch;
    private volatile boolean ringer = true;
    private volatile boolean ringerSet;
    private Thread reader, writer;

    PanelLink(Listener listener, android.content.Context context) {
        this.listener = listener;
        this.context = context.getApplicationContext();
    }

    synchronized void start(int port) {
        if (!running || started || port <= 0) return;
        this.port = port;
        started = true;
        sensors = new MotionSensors(context, this);
        reader = new Thread(this::readLoop, "panel-link-in");
        writer = new Thread(this::writeLoop, "panel-link-out");
        reader.start();
        writer.start();
    }

    void stop() {
        Socket s;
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

    void touch(long nanos, int finger, int phase, float x, float y) {
        if (firstTouch && phase == DOWN) {
            firstTouch = false;
            MotionSensors ms = sensors;
            if (ms != null) ms.refreshOrientation();
        }
        sendInput(true, nanos, packet(TOUCH).putInt(finger).putInt(phase).putFloat(x).putFloat(y));
    }

    void sensor(long nanos, int sensor, float x, float y, float z) {
        ByteBuffer b = packet(SENSOR).putInt(sensor).putFloat(x).putFloat(y).putFloat(z);
        if (sensor == MotionSensors.ORIENTATION) sendInput(true, nanos, b);
        else sendSensor(nanos, b);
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

    /** The ring/silent switch's position: at ring, or at silent. Each new server is told it. */
    void ringer(boolean ring) {
        if (ringerSet && ringer == ring) return;
        ringer = ring;
        ringerSet = true;
        sendRinger();
    }

    private void sendRinger() {
        send(packet(KEY).putInt(0x0B).putInt(0x2E).putInt(ringer ? 1 : 0).putInt(0));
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

    private void readLoop() {
        long startedAt = android.os.SystemClock.uptimeMillis();
        ByteBuffer pixels = null;
        byte[] header = new byte[16];
        while (running) {
            boolean notified = false;
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress("127.0.0.1", port), 1000);
                s.setTcpNoDelay(true);
                synchronized (this) {
                    if (!running) break;
                    synchronized (queueLock) {
                        outbox.reset();
                        firstTouch = true;
                        socket = s;
                    }
                }
                if (DisplayLink.LOADED) send(packet(NO_PICTURES).putInt(1).putInt(0).putInt(0).putInt(0));
                sendRinger();
                listener.onConnection(this, true);
                notified = true;
                DataInputStream in = new DataInputStream(s.getInputStream());
                while (running) {
                    in.readFully(header);
                    ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                    int magic = h.getInt(), a = h.getInt(), b = h.getInt();
                    if (magic == POWER) {
                        if (b > 0) listener.onRefreshRate(b);
                        listener.onPower(a != 0);
                    } else if (magic == SENSOR_RATE) {
                        MotionSensors ms = sensors;
                        if (ms != null) ms.rate(a, b);
                    } else if (magic == FRAME && a > 0 && b > 0 && a <= 8192 && b <= 8192) {
                        int size = a * b * 4;
                        if (pixels == null || pixels.capacity() != size) pixels = ByteBuffer.allocate(size);
                        in.readFully(pixels.array(), 0, size);
                        pixels.rewind();
                        listener.onFrame(a, b, pixels);
                    } else {
                        android.util.Log.w("IpaBox", "panel link unexpected message 0x" + Integer.toHexString(magic));
                        throw new IOException("unexpected message " + Integer.toHexString(magic));
                    }
                }
            } catch (IOException ignored) {
            } finally {
                MotionSensors ms = sensors;
                if (ms != null) ms.off();
                synchronized (this) {
                    synchronized (queueLock) {
                        socket = null;
                        outbox.reset();
                    }
                }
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
        byte[] batch = new byte[1024];
        while (running) {
            int len;
            Socket s;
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
                len = outbox.drainBatch(batch);
            }
            if (s == null || len == 0) continue;
            try {
                OutputStream out = s.getOutputStream();
                out.write(batch, 0, len);
                out.flush();
            } catch (IOException ignored) {
            }
        }
    }
}
