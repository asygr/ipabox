// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import java.io.Closeable;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.util.function.IntSupplier;

/**
 * Where the phone's linear actuator ends: iOS's haptics, which it plays as a waveform on an
 * audio device (guest/audio). Android has no way to play a waveform on a motor, so this finds
 * the events in it (HapticDetector) and plays those (Haptics). The app listens while it is on
 * the screen; the guest's driver connects each time iOS starts the actuator and sends a record
 * each IO cycle: 16-bit samples, 48 kHz, one channel.
 */
final class HapticLink implements Closeable {
    private static final String TAG = "IpaBoxHaptic";
    private static final int RATE = 48000;
    private static final int STOPPED_MS = 100;   // without a record: iOS stopped the actuator
    private static final int STARTED_MS = 3000;  // of the Home Screen: iOS has started

    private final Context app;
    private final LocalSocket bound;
    private final LocalServerSocket listener;
    private final DelayedSink sink;
    private volatile boolean closed;
    private LocalSocket current;  // guarded by this

    /** Null where the socket cannot be made: iOS goes without haptics. */
    static HapticLink open(Context c, IntSupplier audioLatencyMs) {
        try {
            return new HapticLink(c, audioLatencyMs);
        } catch (IOException e) {
            Log.w(TAG, "cannot serve haptics", e);
            return null;
        }
    }

    private HapticLink(Context c, IntSupplier audioLatencyMs) throws IOException {
        app = c.getApplicationContext();
        File path = new File(Kernel.home(c), "haptic.sock");
        path.delete();  // only here: as this link closes, the next one's may be there
        bound = new LocalSocket(LocalSocket.SOCKET_SEQPACKET);
        LocalServerSocket server = null;
        DelayedSink delayed = null;
        try {
            bound.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            server = new LocalServerSocket(bound.getFileDescriptor());
            listener = server;
            delayed = new DelayedSink(() -> Haptics.of(app), audioLatencyMs);
            sink = delayed;
            Thread t = new Thread(this::serve, "haptic-link");
            t.setPriority(Thread.MAX_PRIORITY);
            t.start();
        } catch (IOException | RuntimeException e) {
            if (delayed != null) delayed.close();
            if (server != null) try { server.close(); } catch (IOException ignored) { }
            try { bound.close(); } catch (IOException ignored) { }
            throw e;
        }
    }

    @Override
    public void close() {
        synchronized (this) {
            closed = true;
            shutdown(bound.getFileDescriptor());  // ends accept()
            if (current != null) shutdown(current.getFileDescriptor());
        }
        sink.close();
    }

    private static void shutdown(FileDescriptor fd) {
        try { Os.shutdown(fd, OsConstants.SHUT_RDWR); } catch (ErrnoException ignored) { }
    }

    private void serve() {
        try {
            while (!closed) {
                LocalSocket accepted = listener.accept();
                try (LocalSocket peer = accepted) {
                    synchronized (this) {
                        if (closed) break;
                        current = peer;
                    }
                    // play() drains and discards records until the Home Screen guard opens, then
                    // starts detection fresh on that same connection.
                    int peerUid = peer.getPeerCredentials().getUid();
                    if (peerUid == android.os.Process.myUid()) {
                        Log.i(TAG, "haptic peer connected (homeReady=" + HomeReady.isSince(app, STARTED_MS) + ")");
                        play(peer.getFileDescriptor());
                    } else {
                        Log.w(TAG, "haptic peer rejected (uid=" + peerUid + ")");
                    }
                } catch (ErrnoException | IOException e) {  // this connection's: the next may do
                    Log.w(TAG, "haptic link", e);
                } finally {
                    synchronized (this) { current = null; }
                }
            }
        } catch (IOException e) {
            if (!closed) Log.w(TAG, "haptic link closed", e);
        } finally {
            try { listener.close(); } catch (IOException ignored) { }
            try { bound.close(); } catch (IOException ignored) { }
        }
    }

    /** One connection's haptics, until it ends. */
    private void play(FileDescriptor fd) throws ErrnoException {
        HapticDetector detector = null;
        long deadline = System.currentTimeMillis() + 30_000;
        byte[] record = new byte[1 << 14];  // an IO cycle is 256 samples, 4096 at most
        StructPollfd poll = new StructPollfd();
        poll.fd = fd;
        poll.events = (short) OsConstants.POLLIN;
        boolean loggedActive = false;
        try {
            while (!closed) {
                if (detector == null) {
                    if (HomeReady.isSince(app, STARTED_MS)) {
                        detector = new HapticDetector(RATE, sink);
                    } else if (System.currentTimeMillis() > deadline) {
                        Log.w(TAG, "haptic peer timed out waiting for HomeReady");
                        return;
                    }
                }
                int timeout = detector != null ? (detector.active() ? STOPPED_MS : -1) : 200;
                if (detector != null && detector.awaitingAttack()) timeout = 16;  // three 256-frame cycles
                if (Os.poll(new StructPollfd[] {poll}, timeout) == 0) {
                    if (detector != null) detector.end();
                    continue;
                }
                int n = Os.read(fd, record, 0, record.length);
                if (n <= 0) return;
                if (detector == null && HomeReady.isSince(app, STARTED_MS)) {
                    detector = new HapticDetector(RATE, sink);
                }
                if (detector != null) {
                    detector.feed(record, n);
                    if (!loggedActive && detector.active()) {
                        loggedActive = true;
                        Log.i(TAG, "haptic waveform active (bytes=" + n + ")");
                    }
                }
            }
        } catch (java.io.InterruptedIOException e) {
            // The connection ends with it.
        } finally {
            if (detector != null) detector.end();
        }
    }

    static final class DelayedSink implements HapticDetector.Sink, Closeable {
        private HapticDetector.Sink target;  // guarded by this
        private final IntSupplier delayMs;
        private final HandlerThread thread = new HandlerThread("haptic-sync");
        private final Handler handler;
        private long lastDeadline;
        private long sustainDelay = -1;
        private boolean loggedDispatch;
        private boolean closed;

        DelayedSink(java.util.function.Supplier<HapticDetector.Sink> factory, IntSupplier delayMs) {
            this.delayMs = delayMs;
            thread.start();
            handler = new Handler(thread.getLooper());
            // Probe the vibrator on the playback queue, before the first event.
            // Do not hold the monitor over Binder calls: close() can race startup.
            handler.post(() -> {
                HapticDetector.Sink ready;
                try {
                    ready = factory.get();
                } catch (RuntimeException e) {
                    Log.w(TAG, "cannot initialize haptics", e);
                    return;
                }
                synchronized (this) {
                    if (!closed) target = ready;
                }
            });
        }

        @Override
        public synchronized boolean separateAttacks() {
            return target != null && target.separateAttacks();
        }

        private synchronized void dispatch(Runnable action, boolean sustain) {
            if (closed) return;
            long now = SystemClock.uptimeMillis();
            long delay = sustain && sustainDelay >= 0 ? sustainDelay : delayMs.getAsInt();
            if (target != null && !loggedDispatch) {
                loggedDispatch = true;
                Log.i(TAG, "haptic dispatched (sustain=" + sustain + ", delayMs=" + delay + ")");
            }
            lastDeadline = Math.max(lastDeadline, now + delay);
            if (sustain && sustainDelay < 0) sustainDelay = lastDeadline - now;
            handler.postAtTime(() -> {
                synchronized (this) {
                    if (!closed && target != null) action.run();
                }
            }, lastDeadline);
        }

        @Override
        public void tap(float strength, float hz) {
            dispatch(() -> target.tap(strength, hz), false);
        }

        @Override
        public void sustain(float strength, float hz) {
            dispatch(() -> target.sustain(strength, hz), true);
        }

        @Override
        public synchronized void sustainEnd() {
            dispatch(() -> target.sustainEnd(), true);
            sustainDelay = -1;
        }

        @Override
        public synchronized void close() {
            closed = true;
            thread.quit();
            if (target != null) target.sustainEnd();
        }
    }
}
