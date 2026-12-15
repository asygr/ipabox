// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * Bidirectional volume bridge between iOS iDroidAudio HAL and Android STREAM_MUSIC via volume.sock.
 */
final class VolumeLink {
    private static final int MAGIC = 0x4C564449;  // 'IDVL'

    interface Listener {
        void onVolume(float volume);
    }

    private final String path;
    private final Listener listener;
    private final LinkedBlockingQueue<Float> outgoing = new LinkedBlockingQueue<>();
    private volatile boolean running = true;
    private volatile LocalSocket socket;
    private volatile Thread writer;
    private Thread thread;

    VolumeLink(String socketPath, Listener listener) {
        this.path = socketPath;
        this.listener = listener;
    }

    void set(float volume) {
        outgoing.offer(volume);
    }

    void start() {
        thread = new Thread(this::run, "volume-link");
        thread.start();
    }

    void stop() {
        running = false;
        LocalSocket s = socket;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
        Thread w = writer;
        if (w != null) w.interrupt();
        if (thread != null) thread.interrupt();
    }

    private void run() {
        byte[] record = new byte[8];
        while (running) {
            LocalSocket s = new LocalSocket();
            Thread w = null;
            try {
                s.connect(new LocalSocketAddress(path, LocalSocketAddress.Namespace.FILESYSTEM));
                socket = s;
                outgoing.clear();
                w = new Thread(() -> write(s), "volume-link-out");
                writer = w;
                w.start();
                DataInputStream in = new DataInputStream(s.getInputStream());
                while (running) {
                    in.readFully(record);
                    ByteBuffer b = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN);
                    if (b.getInt() == MAGIC) listener.onVolume(b.getFloat());
                }
            } catch (IOException e) {
                // Guest audio HAL not up yet, or exited: retry.
            } finally {
                socket = null;
                if (w != null) {
                    if (writer == w) writer = null;
                    w.interrupt();
                }
                try { s.close(); } catch (IOException ignored) { }
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void write(LocalSocket s) {
        try {
            OutputStream out = s.getOutputStream();
            while (running && socket == s) {
                Float v = outgoing.take();
                if (!running || socket != s) break;
                ByteBuffer b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
                b.putInt(MAGIC).putFloat(v);
                out.write(b.array());
                out.flush();
            }
        } catch (IOException | InterruptedException ignored) { }
    }
}
