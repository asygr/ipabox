// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Container audio link client (reads PCM stream from guest iDroidAudio HAL over private Unix socket).
 * Uses low-latency AudioTrack with a compact jitter cushion, stops on idle silence, manages
 * audio focus, and exposes output latency so HapticLink stays synced with speaker output.
 */
final class AudioLink {
    private static final String TAG = "IpaBoxAudio";
    private static final int FORMAT = 0x55414449;  // 'IDAU'
    private static final int IDLE_MS = 50;
    private static final int TARGET_MS = 25;
    private static final int BUFFER_MS = 60;
    private static final int MAX_LAG_MS = 120;
    private static final int MAX_SYNC_MS = 250;
    private static final int DEFAULT_HAL_MS = 25;

    private final Context app;
    private final AudioManager audioManager;
    private volatile boolean running = true;
    private boolean started;
    private File path;
    private volatile HostSocket socket;
    private Thread thread;
    private volatile int latencyMs;

    private static AudioLink live;
    private File livePath;
    private int boot = Integer.MIN_VALUE;

    AudioLink(Context context) {
        this.app = context.getApplicationContext();
        this.audioManager = (AudioManager) this.app.getSystemService(Context.AUDIO_SERVICE);
    }

    /** The process-wide link for path, bound to the current boot's generation. */
    static synchronized AudioLink obtain(Context app, File path) {
        return obtain(app, path, Kernel.generation());
    }

    /**
     * The process-wide link for path and boot. Ties the reader to its boot generation so an
     * exiting container never retires a reader already captured for its replacement.
     */
    static synchronized AudioLink obtain(Context app, File path, int boot) {
        AudioLink a = live;
        if (a != null && a.isRunning() && path.equals(a.livePath)) {
            a.boot = boot;
            return a;
        }
        if (a != null) a.stop();
        a = new AudioLink(app);
        a.livePath = path;
        a.boot = boot;
        live = a;
        return a;
    }

    /** Stops and forgets the process-wide link when the container ends. */
    static synchronized void stopLive() {
        AudioLink a = live;
        if (a == null) return;
        live = null;
        a.stop();
    }

    /** Retires the live reader only if it still serves the given boot generation. */
    static synchronized void stopLive(int boot) {
        AudioLink a = live;
        if (a == null || a.boot != boot) return;
        live = null;
        a.stop();
    }

    /** Rebuilds the live link so an audio-effects change applies to the active stream immediately. */
    static void reapplyEffects(Context app) {
        if (app == null) return;
        File path = socketPath(app);
        AudioLink a;
        synchronized (AudioLink.class) {
            a = live;
            if (a == null || !a.isRunning() || !path.equals(a.livePath)) {
                Log.i(TAG, "reapplyEffects: no live reader to rebuild (live="
                        + (a != null) + ", running=" + (a != null && a.isRunning()) + ")");
                return;
            }
            live = null;
            a.stop();
        }
        AudioLink next = obtain(app, path);
        next.start(path);
        Log.i(TAG, "reapplyEffects: rebuilt reader boot=" + next.boot
                + " effects=" + ContainerSettings.isAudioEffectsEnabled(app));
    }

    private boolean isRunning() {
        return running;
    }

    int outputLatencyMs() {
        return latencyMs;
    }

    /** Follows whichever AudioLink is currently live so HapticLink stays synced after rebuilds. */
    static int liveLatencyMs() {
        AudioLink a;
        synchronized (AudioLink.class) {
            a = live;
        }
        return a == null ? 0 : a.outputLatencyMs();
    }

    /** The socket a system serves the speaker on, beside the device's root (--audio-socket). */
    static File socketPath(Context c) {
        return new File(Kernel.home(c), "audio.sock");
    }

    synchronized void start(File path) {
        if (!running || started || path == null) return;
        this.path = path;
        started = true;
        thread = new Thread(this::run, "audio-link");
        thread.start();
    }

    void stop() {
        HostSocket s;
        Thread t;
        synchronized (this) {
            running = false;
            s = socket;
            t = thread;
        }
        latencyMs = 0;
        if (s != null) {
            try { s.close(); } catch (IOException ignored) { }
        }
        if (t != null) t.interrupt();
    }

    private static void raiseAudioPriority() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        } catch (SecurityException | IllegalArgumentException e) {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            } catch (SecurityException | IllegalArgumentException ignored) {
            }
        }
    }

    private void run() {
        raiseAudioPriority();
        long startedAt = android.os.SystemClock.uptimeMillis();
        byte[] header = new byte[16];
        AudioTimestamp ts = new AudioTimestamp();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        AudioFocusRequest focusReq = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener(change -> { })
                .build();
        while (running) {
            AudioTrack track = null;
            boolean hasFocus = false;
            try (HostSocket s = HostSocket.connect(path)) {
                synchronized (this) {
                    if (!running) break;
                    socket = s;
                }
                DataInputStream in = new DataInputStream(s.getInputStream());
                in.readFully(header);
                ByteBuffer h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                int magic = h.getInt(), rate = h.getInt(), channels = h.getInt(), bits = h.getInt();
                if (magic != FORMAT || (bits != 16 && bits != 32) || channels < 1 || channels > 2 || rate < 8000 || rate > 192000)
                    throw new IOException("unexpected format");
                int encoding = bits == 32 ? AudioFormat.ENCODING_PCM_FLOAT : AudioFormat.ENCODING_PCM_16BIT;
                int frame = channels * (bits / 8);
                int mask = channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
                int minBytes = AudioTrack.getMinBufferSize(rate, mask, encoding);
                if (minBytes <= 0) throw new IOException("AudioTrack.getMinBufferSize: " + minBytes);
                int bufBytes = Math.max(minBytes, rate * BUFFER_MS / 1000 * frame);
                bufBytes += (frame - bufBytes % frame) % frame;
                // Opt-in: normal mixer keeps OEM/system effects (Dolby, spatial audio) applied to
                // this track. Default stays low latency so ringtone and haptic-sync stay tight.
                AudioTrack.Builder trackBuilder = new AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(rate).setChannelMask(mask)
                                .setEncoding(encoding).build())
                        .setBufferSizeInBytes(bufBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM);
                if (app == null || !ContainerSettings.isAudioEffectsEnabled(app)) {
                    trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
                }
                track = trackBuilder.build();
                int bufFrames = Math.max(1, track.getBufferSizeInFrames());
                int target = Math.min(rate * TARGET_MS / 1000, Math.max(1, bufFrames / 2));
                if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(target);
                int maxLagBytes = Math.max(bufBytes, rate * MAX_LAG_MS / 1000 * frame);
                int keepBytes = (target + rate * 15 / 1000) * frame;
                byte[] buf = new byte[Math.max(frame, rate / 100 * frame)];
                byte[] cushion = new byte[target * frame];
                ByteBuffer pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                int carry = 0;
                float level = 0;
                long written = 0;
                long played = 0;
                int lastHead = 0;
                int playing = rate;
                boolean rateAdjustable = true;
                boolean trackActive = false;
                long drainDeadline = 0;
                int halLatencyMs = DEFAULT_HAL_MS;
                while (running) {
                    if (trackActive && carry == 0) {
                        int avail = in.available();
                        int head = track.getPlaybackHeadPosition();
                        int delta = head - lastHead;
                        if (delta > 0) {
                            played += delta;
                            lastHead = head;
                        }
                        long aheadFrames = written - played;
                        long totalLagBytes = Math.max(0L, aheadFrames) * frame + avail;
                        if (totalLagBytes > maxLagBytes && avail >= frame) {
                            long skip = Math.min(avail, totalLagBytes - keepBytes);
                            skip -= skip % frame;
                            while (skip > 0) {
                                int drop = (int) Math.min(skip, buf.length);
                                in.readFully(buf, 0, drop);
                                skip -= drop;
                            }
                        }
                    }
                    int n;
                    try {
                        n = in.read(buf, carry, buf.length - carry);
                    } catch (SocketTimeoutException e) {
                        n = 0;
                    }
                    // A clean speaker close can follow the final PCM write immediately.
                    // Drain on EOF too, before release discards the queued frames.
                    if (n <= 0) {
                        if (trackActive && running) {
                            if (Build.VERSION.SDK_INT < 31 && written < bufFrames) {
                                while (written < bufFrames) {
                                    int pad = (int) Math.min(target, bufFrames - written);
                                    writeFully(track, pcm, cushion, pad * frame);
                                    written += pad;
                                }
                            }
                            long now = android.os.SystemClock.uptimeMillis();
                            if (drainDeadline == 0) drainDeadline = now + MAX_SYNC_MS;
                            int delta = track.getPlaybackHeadPosition() - lastHead;
                            long remaining = written - played - Math.max(0, delta);
                            if (remaining > 0 && now < drainDeadline) {
                                int waitMs = Math.max(1, (int) Math.min(IDLE_MS, (remaining * 1000 + rate - 1) / rate));
                                if (n < 0) {
                                    // EOF reads return immediately. Wait for the head instead.
                                    try {
                                        Thread.sleep(waitMs);
                                    } catch (InterruptedException stop) {
                                        return;
                                    }
                                } else {
                                    s.setSoTimeout(waitMs);
                                }
                                continue;
                            }
                            track.stop();
                            if (rateAdjustable && playing != rate) {
                                track.setPlaybackRate(rate);
                                playing = rate;
                            }
                            if (hasFocus && audioManager != null) {
                                audioManager.abandonAudioFocusRequest(focusReq);
                                hasFocus = false;
                            }
                            trackActive = false;
                            latencyMs = 0;
                            written = 0;
                            played = 0;
                            s.setSoTimeout(0);
                        }
                        if (n < 0) break;
                        continue;
                    }
                    if (drainDeadline != 0) {
                        drainDeadline = 0;
                        if (trackActive) s.setSoTimeout(IDLE_MS);
                    }
                    int total = carry + n;
                    int usable = total - (total % frame);
                    int rem = total - usable;
                    if (usable == 0) {
                        carry = rem;
                        continue;
                    }
                    if (!trackActive) {
                        if (!hasFocus && audioManager != null) {
                            audioManager.requestAudioFocus(focusReq);
                            hasFocus = true;
                        }
                        lastHead = track.getPlaybackHeadPosition();
                        written = 0;
                        played = 0;
                        int cw = writeFully(track, pcm, cushion, cushion.length);
                        written += cw / frame;
                        latencyMs = clampSyncMs(halLatencyMs + target * 1000 / rate);
                        track.play();
                        trackActive = true;
                        int w = writeFully(track, pcm, buf, usable);
                        written += w / frame;
                        level = target;
                        latencyMs = clampSyncMs(halLatencyMs + (int) (written * 1000L / rate));
                        s.setSoTimeout(IDLE_MS);
                    } else {
                        int head = track.getPlaybackHeadPosition();
                        int delta = head - lastHead;
                        if (delta > 0) {
                            played += delta;
                            lastHead = head;
                        }
                        long ahead = written - played;
                        if (ahead <= 0) {
                            int cw = writeFully(track, pcm, cushion, cushion.length);
                            written += cw / frame;
                            ahead = cw / frame;
                            level = target;
                        }
                        if (rateAdjustable) {
                            level += (ahead - level) / 50f;
                            float off = Math.max(-1f, Math.min(1f, (level - target) / target));
                            int now = rate + Math.round(off * 10) * rate / 2000;
                            if (now != playing) {
                                if (track.setPlaybackRate(now) == AudioTrack.SUCCESS) {
                                    playing = now;
                                } else {
                                    rateAdjustable = false;
                                    playing = rate;
                                }
                            }
                        }
                        int w = writeFully(track, pcm, buf, usable);
                        written += w / frame;
                        long queuedFrames = Math.max(0L, written - played);
                        int queuedMs = (int) (queuedFrames * 1000L / rate);
                        int measured = measureLatencyMs(track, ts, written, rate, queuedMs);
                        if (measured >= 0) {
                            halLatencyMs = Math.max(0, Math.min(MAX_SYNC_MS, measured - queuedMs));
                            latencyMs = clampSyncMs(measured);
                        } else {
                            latencyMs = clampSyncMs(halLatencyMs + queuedMs);
                        }
                    }
                    if (rem > 0) System.arraycopy(buf, usable, buf, 0, rem);
                    carry = rem;
                }
            } catch (IOException | RuntimeException e) {
                if (running) Log.d(TAG, "audio link reconnect", e);
            } finally {
                latencyMs = 0;
                synchronized (this) {
                    socket = null;
                }
                if (track != null) track.release();
                if (hasFocus && audioManager != null) audioManager.abandonAudioFocusRequest(focusReq);
            }
            try {
                Thread.sleep(android.os.SystemClock.uptimeMillis() - startedAt < 10_000L ? 100L : 500L);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static int writeFully(AudioTrack track, ByteBuffer pcm, byte[] samples, int length) throws IOException {
        pcm.clear();
        pcm.put(samples, 0, length);
        pcm.flip();
        while (pcm.hasRemaining()) {
            int n = track.write(pcm, pcm.remaining(), AudioTrack.WRITE_BLOCKING);
            if (n <= 0) throw new IOException("AudioTrack write: " + n);
        }
        return length;
    }

    private static int measureLatencyMs(AudioTrack track, AudioTimestamp ts, long written, int rate, int queuedMs) {
        if (!track.getTimestamp(ts)) return -1;
        if (ts.framePosition < 0 || ts.framePosition > written) return -1;
        long nowNs = System.nanoTime();
        long presentNs = ts.nanoTime + (written - ts.framePosition) * 1_000_000_000L / rate;
        long delayMs = (presentNs - nowNs) / 1_000_000L;
        if (delayMs < queuedMs - 20 || delayMs > MAX_SYNC_MS * 2L) return -1;
        return (int) Math.max(0L, delayMs);
    }

    private static int clampSyncMs(int ms) {
        return Math.max(0, Math.min(MAX_SYNC_MS, ms));
    }
}
