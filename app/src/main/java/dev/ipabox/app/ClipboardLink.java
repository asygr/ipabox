// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Bidirectional plain-text / URL clipboard bridge between Android and guest iOS apps via
 * /private/var/idroid/{clip-to-ios,clip-from-ios}. Uses FNV-1a-64 hashes and consume-and-unlink
 * files to prevent echo loops and stale overwrites.
 */
final class ClipboardLink {
    private static final String TAG = "IpaBox";
    static final int MAX_BYTES = 512 * 1024;
    static final int HEADER_BYTES = 17; // 16 lowercase hex chars + '\n'
    private static final long POLL_MS = 400L;
    static final String CLIP_TO_IOS = "clip-to-ios";
    static final String CLIP_FROM_IOS = "clip-from-ios";
    static final String NO_CLIP_MARKER = "no-clipboard-sync";

    private static final ExecutorService IO =
            Executors.newSingleThreadExecutor(r -> new Thread(r, "ipabox-clipboard"));

    static final class Packet {
        final long hash;
        final String text;

        Packet(long hash, String text) {
            this.hash = hash;
            this.text = text;
        }
    }

    static long fnv1a64(byte[] data) {
        long h = 0xcbf29ce484222325L;
        for (byte b : data) {
            h ^= (b & 0xffL);
            h *= 0x100000001b3L;
        }
        return h;
    }

    static String formatHex64(long h) {
        char[] out = new char[16];
        char[] hex = "0123456789abcdef".toCharArray();
        long v = h;
        for (int i = 15; i >= 0; i--) {
            out[i] = hex[(int) (v & 0xfL)];
            v >>>= 4;
        }
        return new String(out);
    }

    static byte[] encodePacket(String text) {
        if (text == null || text.isEmpty()) return null;
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        if (body.length == 0 || body.length > MAX_BYTES) return null;
        byte[] header = (formatHex64(fnv1a64(body)) + "\n").getBytes(StandardCharsets.US_ASCII);
        byte[] packet = new byte[header.length + body.length];
        System.arraycopy(header, 0, packet, 0, header.length);
        System.arraycopy(body, 0, packet, header.length, body.length);
        return packet;
    }

    static Packet decodePacket(byte[] raw) {
        if (raw == null || raw.length <= HEADER_BYTES || raw.length > HEADER_BYTES + MAX_BYTES) {
            return null;
        }
        if (raw[16] != '\n') return null;
        long h = 0L;
        for (int i = 0; i < 16; i++) {
            int b = raw[i] & 0xff;
            int d;
            if (b >= '0' && b <= '9') d = b - '0';
            else if (b >= 'a' && b <= 'f') d = b - 'a' + 10;
            else if (b >= 'A' && b <= 'F') d = b - 'A' + 10;
            else return null;
            h = (h << 4) | d;
        }
        String text = new String(raw, HEADER_BYTES, raw.length - HEADER_BYTES, StandardCharsets.UTF_8);
        if (text.isEmpty()) return null;
        return new Packet(h, text);
    }

    static void syncMarker(Context c, File root) {
        if (c == null || root == null) return;
        File dir = new File(root, "private/var/idroid");
        dir.mkdirs();
        File marker = new File(dir, NO_CLIP_MARKER);
        if (ContainerSettings.isClipboardSyncEnabled(c)) {
            marker.delete();
        } else {
            try {
                if (!marker.exists()) {
                    try (FileOutputStream out = new FileOutputStream(marker)) {
                        out.write(new byte[] {'1', '\n'});
                    }
                }
            } catch (IOException ignored) { }
        }
    }

    private final Activity activity;
    private final Context appContext;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ClipboardManager clipboard;
    private boolean registered;
    private boolean running;
    private volatile boolean hasHash;
    private volatile long lastHash;

    ClipboardLink(Activity activity) {
        this.activity = activity;
        this.appContext = activity.getApplicationContext();
    }

    private File dir() {
        return new File(Kernel.home(appContext), "root/private/var/idroid");
    }

    private ClipboardManager manager() {
        if (clipboard == null) {
            clipboard = activity.getSystemService(ClipboardManager.class);
        }
        return clipboard;
    }

    private final ClipboardManager.OnPrimaryClipChangedListener listener = this::syncHostToGuest;
    private final Runnable focusSync = this::syncHostToGuest;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            pollFromIosOnce();
            main.postDelayed(this, POLL_MS);
        }
    };

    void start() {
        stopPollingOnly();
        if (!ContainerSettings.isClipboardSyncEnabled(appContext)) return;
        running = true;
        ClipboardManager cm = manager();
        if (cm != null && !registered) {
            try {
                cm.addPrimaryClipChangedListener(listener);
                registered = true;
            } catch (RuntimeException e) {
                Log.w(TAG, "cannot register clipboard listener", e);
            }
        }
        main.post(poll);
        if (activity.hasWindowFocus()) {
            syncHostToGuest();
        }
    }

    void onFocusGained() {
        if (!ContainerSettings.isClipboardSyncEnabled(appContext)) return;
        main.removeCallbacks(focusSync);
        main.post(focusSync);
        main.postDelayed(focusSync, 180L);
    }

    void stop() {
        stopPollingOnly();
        // Flush any copy made right before leaving the container activity.
        if (ContainerSettings.isClipboardSyncEnabled(appContext)) {
            pollFromIosOnce();
        }
    }

    private void stopPollingOnly() {
        running = false;
        main.removeCallbacks(poll);
        main.removeCallbacks(focusSync);
        if (registered && clipboard != null) {
            try {
                clipboard.removePrimaryClipChangedListener(listener);
            } catch (RuntimeException ignored) { }
            registered = false;
        }
    }

    private void syncHostToGuest() {
        if (!ContainerSettings.isClipboardSyncEnabled(appContext)) return;
        ClipboardManager cm = manager();
        if (cm == null) return;
        String text;
        try {
            if (!cm.hasPrimaryClip()) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence cs = clip.getItemAt(0).coerceToText(activity);
            text = cs == null ? null : cs.toString();
        } catch (RuntimeException e) {
            return;
        }
        if (text == null || text.isEmpty()) return;
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        if (body.length == 0 || body.length > MAX_BYTES) return;
        long h = fnv1a64(body);
        if (hasHash && h == lastHash) return;
        byte[] packet = encodePacket(text);
        if (packet == null) return;
        lastHash = h;
        hasHash = true;
        final File targetDir = dir();
        final int byteLen = body.length;
        IO.execute(() -> {
            writeAtomic(targetDir, CLIP_TO_IOS, packet);
            Log.i(TAG, "clipboard: android -> ios (" + byteLen + " B)");
        });
    }

    private void pollFromIosOnce() {
        final File src = new File(dir(), CLIP_FROM_IOS);
        if (!src.isFile()) return;
        IO.execute(() -> {
            if (!src.isFile()) return;
            byte[] raw;
            try {
                long len = src.length();
                if (len <= HEADER_BYTES || len > HEADER_BYTES + MAX_BYTES) {
                    src.delete();
                    return;
                }
                raw = Files.readAllBytes(src.toPath());
            } catch (IOException e) {
                return;
            } finally {
                src.delete();
            }
            Packet pkt = decodePacket(raw);
            if (pkt == null) return;
            if (hasHash && pkt.hash == lastHash) return;
            lastHash = pkt.hash;
            hasHash = true;
            Log.i(TAG, "clipboard: ios -> android (" + pkt.text.length() + " chars)");
            main.post(() -> {
                ClipboardManager cm = manager();
                if (cm == null) return;
                try {
                    cm.setPrimaryClip(ClipData.newPlainText("IpaBox", pkt.text));
                } catch (RuntimeException e) {
                    Log.w(TAG, "cannot update Android clipboard from iOS", e);
                }
            });
        });
    }

    private static void writeAtomic(File dir, String name, byte[] data) {
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        File tmp = new File(dir, name + ".tmp");
        File dst = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(dst)) {
            tmp.delete();
        }
    }
}
