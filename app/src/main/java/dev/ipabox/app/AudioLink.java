// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.os.Build;
import android.os.PowerManager;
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
 * Uses standard AudioTrack (preserving Android system audio effects) with a compact jitter cushion, stops on idle silence, manages
 * audio focus, and exposes output latency so HapticLink stays synced with speaker output.
 */
final class AudioLink {
    private static final String TAG = "IpaBoxAudio";
    private static final int FORMAT = 0x55414449;  // 'IDAU'
    private static final int IDLE_MS = 60;
    private static final int TARGET_MS = 45;
    private static final int BUFFER_MS = 100;
    private static final int TRACK_CAPACITY_MS = 400;
    private static final int MAX_LAG_MS = 180;
    private static final int MAX_SYNC_MS = 250;
    private static final int DEFAULT_HAL_MS = 25;
    private static final int UNDERRUN_CUSHION_MS = 25;
    private static final int FADE_IN_MS = 3;
    private static final long PROFILE_SETTLE_MS = 20_000L;
    private static final long UNDERRUN_LOG_INTERVAL_MS = 5_000L;
    /** Retry cadence for a denied/delayed focus request that got no callback. */
    private static final long FOCUS_RETRY_MS = 1000;

    static final class AudioProfile {
        final int bufferMs;
        final int targetMs;
        final int maxLagMs;
        final int idleMs;
        final int drainMs;
        final boolean lowLatency;

        private AudioProfile(int bufferMs, int targetMs, int maxLagMs, int idleMs, int drainMs, boolean lowLatency) {
            this.bufferMs = bufferMs;
            this.targetMs = targetMs;
            this.maxLagMs = maxLagMs;
            this.idleMs = idleMs;
            this.drainMs = drainMs;
            this.lowLatency = lowLatency;
        }

        static AudioProfile forMode(boolean background) {
            return background
                    ? new AudioProfile(400, 160, 700, 150, 700, false)
                    : new AudioProfile(BUFFER_MS, TARGET_MS, MAX_LAG_MS, IDLE_MS, MAX_SYNC_MS, false);
        }
    }

    private static volatile boolean backgroundMode;

    static void setBackgroundMode(boolean background) {
        backgroundMode = background;
    }

    static MediaSession.Token liveMediaSessionToken() {
        return MediaBridge.sessionToken();
    }

    private final Context app;
    private final AudioManager audioManager;
    private volatile boolean running = true;
    private boolean started;
    private File path;
    private volatile HostSocket socket;
    private Thread thread;
    private volatile int latencyMs;

    private static final class FocusClaim {
        final AudioFocusRequest request;
        final int generation;
        boolean abandoned;  // guarded by the owning AudioLink
        FocusClaim(AudioFocusRequest request, int generation) {
            this.request = request;
            this.generation = generation;
        }
    }
    private FocusClaim focus;       // current burst's request, guarded by this
    private int focusGeneration;    // monotonic, guarded by this
    // All four fields below are guarded by `this` so main-thread focus callbacks
    // and the worker thread cannot race a stale grant past a focus loss.
    private float focusGain = 0f;
    private int focusGainSeq;
    private float appliedGain = -1f;
    private int appliedGainSeq = -1;
    private AudioTrack active;      // current track, guarded by this
    private boolean focusGranted;
    private boolean focusPending;
    private boolean focusLostForBurst;
    private volatile boolean trackWantsFocus;
    private long nextFocusRetryMs;
    private PowerManager.WakeLock wakeLock;
    private boolean playbackKeepAliveHeld;

    private static AudioLink live;
    private File livePath;
    private int boot = Integer.MIN_VALUE;

    AudioLink(Context context) {
        this.app = context.getApplicationContext();
        this.audioManager = (AudioManager) this.app.getSystemService(Context.AUDIO_SERVICE);
        if (this.audioManager == null) {
            synchronized (this) {
                setFocusGainLocked(1f);
            }
        }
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
        MediaBridge.start(app);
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

    private void onFocusChange(int generation, int change) {
        synchronized (this) {
            FocusClaim claim = focus;
            if (claim == null || claim.abandoned || claim.generation != generation) {
                Log.i(TAG, "audio focus change=" + change + " ignored (retired generation=" + generation + ")");
                return;
            }
            switch (change) {
                case AudioManager.AUDIOFOCUS_GAIN:
                    if (!running || !trackWantsFocus) {
                        abandonFocus();
                        break;
                    }
                    focusGranted = true;
                    focusPending = false;
                    focusLostForBurst = false;
                    setFocusGainLocked(1f);
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                    setFocusGainLocked(focusGranted ? 0.25f : 0f);
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                    setFocusGainLocked(0f);
                    break;
                case AudioManager.AUDIOFOCUS_LOSS:
                    focusLostForBurst = true;
                    releaseClaimLocked();
                    break;
            }
            Log.i(TAG, "audio focus change=" + change + " gain=" + focusGain
                    + " granted=" + focusGranted + " generation=" + generation);
        }
    }

    private AudioFocusRequest buildFocusRequest(int generation) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
        return new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(change -> onFocusChange(generation, change))
                .setWillPauseWhenDucked(true)
                .setAcceptsDelayedFocusGain(true)
                .build();
    }

    private void requestFocus() {
        if (audioManager == null) return;
        synchronized (this) {
            if (!running || focus != null) return;
            focusLostForBurst = false;
            int generation = ++focusGeneration;
            FocusClaim claim = new FocusClaim(buildFocusRequest(generation), generation);
            focus = claim;
            int r;
            try {
                r = audioManager.requestAudioFocus(claim.request);
            } catch (RuntimeException e) {
                Log.w(TAG, "audio focus request failed", e);
                r = AudioManager.AUDIOFOCUS_REQUEST_FAILED;
            }
            boolean granted = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            boolean delayed = r == AudioManager.AUDIOFOCUS_REQUEST_DELAYED;
            focusGranted = granted;
            focusPending = delayed;
            setFocusGainLocked(granted ? 1f : 0f);
            long retryAt = (!granted && !delayed)
                    ? android.os.SystemClock.elapsedRealtime() + FOCUS_RETRY_MS : 0;
            if (!granted && !delayed) {
                releaseClaimLocked();
                nextFocusRetryMs = retryAt;
            } else {
                nextFocusRetryMs = 0;
            }
            Log.i(TAG, "audio focus request=" + r + " granted=" + granted
                    + " pending=" + delayed + " gain=" + focusGain + " generation=" + generation);
            if ((granted || delayed) && !running) abandonFocus();
        }
    }

    private void retryFocusIfNeeded() {
        if (audioManager == null) return;
        synchronized (this) {
            if (!running || !trackWantsFocus || focus != null || focusLostForBurst) return;
            if (nextFocusRetryMs == 0 || android.os.SystemClock.elapsedRealtime() < nextFocusRetryMs) return;
        }
        requestFocus();
    }

    private void setFocusGainLocked(float gain) {
        focusGain = gain;
        focusGainSeq++;
    }

    /**
     * Applies the latest focus gain while holding this link's lock so a stale grant read
     * before a focus callback cannot overwrite a subsequent loss or duck.
     */
    boolean applyFocusGain(AudioTrack track) {
        synchronized (this) {
            float gain = focusGain;
            int seq = focusGainSeq;
            if (seq == appliedGainSeq && gain == appliedGain) return true;
            try {
                int rc = track.setVolume(gain);
                if (isVolumeTrackLost(rc)) {
                    Log.w(TAG, "AudioTrack.setVolume failed: " + rc + "; reconnecting");
                    return false;
                }
                if (rc == AudioTrack.SUCCESS) {
                    appliedGain = gain;
                    appliedGainSeq = seq;
                } else {
                    appliedGain = -1f;
                    appliedGainSeq = -1;
                }
                return true;
            } catch (IllegalStateException e) {
                Log.w(TAG, "AudioTrack.setVolume invalid state; reconnecting", e);
                return false;
            }
        }
    }

    private void releaseClaimLocked() {
        FocusClaim claim = focus;
        if (claim != null) {
            claim.abandoned = true;
            focus = null;
        }
        focusGranted = false;
        focusPending = false;
        setFocusGainLocked(0f);
        appliedGain = -1f;
        appliedGainSeq = -1;
        // Silence the active track immediately without waiting for the worker's socket read.
        if (active != null) {
            try {
                active.setVolume(0f);
            } catch (IllegalStateException ignored) { }
        }
        if (claim != null) {
            try {
                audioManager.abandonAudioFocusRequest(claim.request);
            } catch (RuntimeException e) {
                Log.w(TAG, "audio focus abandon failed", e);
            }
        }
    }

    private void abandonFocus() {
        if (audioManager == null) return;
        synchronized (this) {
            releaseClaimLocked();
            nextFocusRetryMs = 0;
        }
    }

    private void setPlaybackKeepAlive(boolean active) {
        if (active == playbackKeepAliveHeld) return;
        if (active) {
            try {
                if (wakeLock == null) {
                    PowerManager pm = app.getSystemService(PowerManager.class);
                    if (pm != null) {
                        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "IpaBox:audio");
                        wakeLock.setReferenceCounted(false);
                    }
                }
                if (wakeLock != null && !wakeLock.isHeld()) {
                    wakeLock.acquire();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "audio wake lock acquire failed", e);
            }
            MediaBridge.onAudioStreamActive(app, true);
            playbackKeepAliveHeld = true;
        } else {
            MediaBridge.onAudioStreamActive(app, false);
            try {
                if (wakeLock != null && wakeLock.isHeld()) {
                    wakeLock.release();
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "audio wake lock release failed", e);
            }
            playbackKeepAliveHeld = false;
        }
    }

    private void releasePlaybackKeepAlive() {
        setPlaybackKeepAlive(false);
        wakeLock = null;
    }

    /**
     * Deadband-hysteresis playback-rate controller: keeps exact 1:1 {@code rate} inside the
     * deadband (bypassing AudioFlinger software resampling) and applies gentle <=0.15% drift
     * correction only when buffer level meaningfully diverges from target.
     */
    static int computeTargetRate(int rate, float levelFrames, int targetFrames,
                                 int currentRate, boolean background) {
        int deadband = Math.max(rate * (background ? 55 : 15) / 1000, targetFrames / 3);
        float err = levelFrames - targetFrames;
        float absErr = Math.abs(err);
        int threshold = (currentRate == rate) ? deadband : Math.max(1, deadband / 2);
        if (absErr <= threshold) return rate;
        float excess = absErr - (deadband * 0.5f);
        float norm = Math.min(1f, excess / Math.max(1f, (float) deadband));
        int steps = Math.max(1, Math.min(6, Math.round(norm * 6)));
        int stepHz = Math.max(1, rate / 4000);
        return rate + (err > 0f ? steps : -steps) * stepHz;
    }

    /**
     * Applies an in-place linear fade-in ramp over {@code fadeFrames} starting at
     * {@code startFrame} for little-endian 32-bit float or 16-bit signed PCM.
     */
    static int applyFadeIn(byte[] samples, int lengthBytes, int channels, int bits,
                           int startFrame, int fadeFrames) {
        if (samples == null || lengthBytes <= 0 || fadeFrames <= 0 || startFrame >= fadeFrames || channels <= 0) {
            return startFrame;
        }
        int bytesPerSample = bits / 8;
        if (bytesPerSample != 2 && bytesPerSample != 4) return startFrame;
        int frameBytes = channels * bytesPerSample;
        int totalFrames = lengthBytes / frameBytes;
        int framesToRamp = Math.min(totalFrames, fadeFrames - startFrame);
        if (bits == 32) {
            for (int f = 0; f < framesToRamp; f++) {
                float gain = (startFrame + f) / (float) fadeFrames;
                int base = f * frameBytes;
                for (int c = 0; c < channels; c++) {
                    int off = base + c * 4;
                    int raw = (samples[off] & 0xFF)
                            | ((samples[off + 1] & 0xFF) << 8)
                            | ((samples[off + 2] & 0xFF) << 16)
                            | ((samples[off + 3] & 0xFF) << 24);
                    int out = Float.floatToRawIntBits(Float.intBitsToFloat(raw) * gain);
                    samples[off] = (byte) (out & 0xFF);
                    samples[off + 1] = (byte) ((out >>> 8) & 0xFF);
                    samples[off + 2] = (byte) ((out >>> 16) & 0xFF);
                    samples[off + 3] = (byte) ((out >>> 24) & 0xFF);
                }
            }
        } else {
            for (int f = 0; f < framesToRamp; f++) {
                float gain = (startFrame + f) / (float) fadeFrames;
                int base = f * frameBytes;
                for (int c = 0; c < channels; c++) {
                    int off = base + c * 2;
                    short s = (short) ((samples[off] & 0xFF) | ((samples[off + 1] & 0xFF) << 8));
                    int scaled = Math.round(s * gain);
                    if (scaled > 32767) scaled = 32767;
                    else if (scaled < -32768) scaled = -32768;
                    samples[off] = (byte) (scaled & 0xFF);
                    samples[off + 1] = (byte) ((scaled >>> 8) & 0xFF);
                }
            }
        }
        return startFrame + framesToRamp;
    }

    /** Whether {@link AudioTrack#setVolume(float)} reported a dead or uninitialized track. */
    static boolean isVolumeTrackLost(int status) {
        return status == AudioTrack.ERROR_INVALID_OPERATION || status == AudioTrack.ERROR_DEAD_OBJECT;
    }

    private static int alignToFrame(int bytes, int frame) {
        return bytes + (frame - bytes % frame) % frame;
    }

    private static int applyProfileToTrack(AudioTrack track, int rate, int frame,
                                           int minBytes, AudioProfile profile,
                                           boolean updateStartThreshold) {
        int capFrames = track.getBufferCapacityInFrames();
        if (capFrames <= 0) capFrames = Math.max(1, track.getBufferSizeInFrames());
        int minFrames = Math.max(1, minBytes / frame);
        int wantFrames = Math.max(minFrames, Math.min(capFrames, rate * profile.bufferMs / 1000));
        int applied = track.setBufferSizeInFrames(wantFrames);
        int bufFrames = applied > 0 ? applied : Math.max(1, track.getBufferSizeInFrames());
        if (updateStartThreshold && Build.VERSION.SDK_INT >= 31) {
            int target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
            track.setStartThresholdInFrames(target);
        }
        return bufFrames;
    }

    private static AudioTrack buildAudioTrack(AudioAttributes attrs, int rate, int mask,
                                              int encoding, int frame, int minBytes,
                                              AudioProfile profile) {
        int capMs = Math.max(TRACK_CAPACITY_MS, profile.bufferMs);
        int capBytes = alignToFrame(Math.max(minBytes, rate * capMs / 1000 * frame), frame);
        int perfMode = profile.lowLatency
                ? AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
                : AudioTrack.PERFORMANCE_MODE_NONE;
        AudioTrack built = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(rate).setChannelMask(mask)
                        .setEncoding(encoding).build())
                .setBufferSizeInBytes(capBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(perfMode)
                .build();
        applyProfileToTrack(built, rate, frame, minBytes, profile, true);
        return built;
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
        byte[] header = new byte[16];
        AudioTimestamp ts = new AudioTimestamp();
        AudioReconnectPolicy reconnect = new AudioReconnectPolicy();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
        while (running) {
            AudioTrack track = null;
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
                boolean activeBg = backgroundMode;
                AudioProfile profile = AudioProfile.forMode(activeBg);
                boolean activeLowLatency = profile.lowLatency;
                track = buildAudioTrack(attrs, rate, mask, encoding, frame, minBytes, profile);
                synchronized (this) {
                    if (!running) break;
                    appliedGain = -1f;
                    appliedGainSeq = -1;
                    active = track;
                }
                int bufFrames = applyProfileToTrack(track, rate, frame, minBytes, profile, true);
                reconnect.onSessionReady();
                int bufBytes = bufFrames * frame;
                int target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                int holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                int holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                int maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                int keepBytes = (target + rate * 15 / 1000) * frame;
                byte[] buf = new byte[Math.max(frame, rate / 100 * frame)];
                byte[] cushion = new byte[target * frame];
                int underrunCushionBytes = Math.min(cushion.length,
                        Math.max(frame, rate * UNDERRUN_CUSHION_MS / 1000 * frame));
                int fadeFramesTotal = Math.max(1, rate * FADE_IN_MS / 1000);
                int fadeCursor = fadeFramesTotal;
                ByteBuffer pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                AudioCatchUp catchUp = new AudioCatchUp(rate, channels, bits, buf);
                int carry = 0;
                float level = 0;
                long written = 0;
                long played = 0;
                long realEndFrame = 0;
                int lastHead = 0;
                int playing = rate;
                boolean rateAdjustable = true;
                boolean trackActive = false;
                boolean pendingStartThreshold = false;
                long drainDeadline = 0;
                long profileSettleUntilMs = 0L;
                int lastUnderrunCount = track.getUnderrunCount();
                long lastUnderrunLogMs = 0L;
                int loopIter = 0;
                int halLatencyMs = DEFAULT_HAL_MS;
                AudioIdlePolicy idlePolicy = new AudioIdlePolicy();
                idlePolicy.setBackground(activeBg);
                while (running) {
                    if (backgroundMode != activeBg) {
                        boolean wasBg = activeBg;
                        activeBg = backgroundMode;
                        profile = AudioProfile.forMode(activeBg);
                        idlePolicy.setBackground(activeBg);
                        if (track != null && profile.lowLatency == activeLowLatency) {
                            bufFrames = applyProfileToTrack(track, rate, frame, minBytes, profile, !trackActive);
                            bufBytes = bufFrames * frame;
                            target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                            holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                            holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                            maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                            keepBytes = (target + rate * 15 / 1000) * frame;
                            cushion = new byte[target * frame];
                            underrunCushionBytes = Math.min(cushion.length,
                                    Math.max(frame, rate * UNDERRUN_CUSHION_MS / 1000 * frame));
                            if (cushion.length > pcm.capacity()) {
                                pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                            }
                            if (trackActive) {
                                pendingStartThreshold = true;
                                long transNow = android.os.SystemClock.uptimeMillis();
                                s.setSoTimeout(idlePolicy.isHolding()
                                        ? idlePolicy.nextWaitMs(transNow, AudioIdlePolicy.HOLD_CHUNK_MS)
                                        : profile.idleMs);
                                profileSettleUntilMs = (wasBg && !activeBg)
                                        ? transNow + PROFILE_SETTLE_MS
                                        : 0L;
                            } else {
                                pendingStartThreshold = false;
                                level = target;
                                profileSettleUntilMs = 0L;
                            }
                            Log.i(TAG, "audio profile switched seamlessly: background=" + activeBg
                                    + " bufFrames=" + bufFrames + " targetMs=" + profile.targetMs
                                    + " active=" + trackActive);
                        } else {
                            if (track != null) {
                                if (trackActive) {
                                    try { track.stop(); } catch (IllegalStateException ignored) { }
                                }
                                track.release();
                            }
                            track = buildAudioTrack(attrs, rate, mask, encoding, frame, minBytes, profile);
                            activeLowLatency = profile.lowLatency;
                            profileSettleUntilMs = 0L;
                            synchronized (this) {
                                appliedGain = -1f;
                                appliedGainSeq = -1;
                                active = track;
                            }
                            bufFrames = applyProfileToTrack(track, rate, frame, minBytes, profile, true);
                            bufBytes = bufFrames * frame;
                            target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                            holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                            holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                            maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                            keepBytes = (target + rate * 15 / 1000) * frame;
                            cushion = new byte[target * frame];
                            underrunCushionBytes = Math.min(cushion.length,
                                    Math.max(frame, rate * UNDERRUN_CUSHION_MS / 1000 * frame));
                            pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                            written = 0;
                            played = 0;
                            realEndFrame = 0;
                            lastHead = track.getPlaybackHeadPosition();
                            lastUnderrunCount = track.getUnderrunCount();
                            playing = rate;
                            rateAdjustable = true;
                            level = target;
                            if (trackActive) {
                                if (!applyFocusGain(track)) break;
                                int cw = writeFully(track, pcm, cushion, cushion.length);
                                written += cw / frame;
                                fadeCursor = 0;
                                track.play();
                                if (!applyFocusGain(track)) break;
                                s.setSoTimeout(profile.idleMs);
                            }
                            Log.i(TAG, "audio profile switched: background=" + activeBg
                                    + " bufMs=" + profile.bufferMs + " lowLatency=" + profile.lowLatency);
                        }
                    }
                    if (trackWantsFocus) retryFocusIfNeeded();
                    if (!applyFocusGain(track)) break;
                    int joined = 0;
                    if (trackActive && carry == 0) {
                        int avail = in.available();
                        int head = track.getPlaybackHeadPosition();
                        int delta = head - lastHead;
                        if (delta > 0) {
                            played += delta;
                            lastHead = head;
                        }
                        long aheadFrames = written - played;
                        if (profileSettleUntilMs > 0L) {
                            long settleTarget = (long) target + Math.max(rate * 15L / 1000L, target / 3L);
                            if (aheadFrames <= settleTarget
                                    || android.os.SystemClock.uptimeMillis() >= profileSettleUntilMs) {
                                profileSettleUntilMs = 0L;
                            }
                        }
                        long totalLagBytes = Math.max(0L, aheadFrames) * frame + avail;
                        long effectiveMaxLagBytes = profileSettleUntilMs > 0L
                                ? Math.max(maxLagBytes, (long) rate * TRACK_CAPACITY_MS / 1000 * frame)
                                : maxLagBytes;
                        if (totalLagBytes > effectiveMaxLagBytes && avail >= frame) {
                            joined = catchUp.readJoin(in, avail, totalLagBytes - keepBytes);
                        }
                    }
                    int n = joined;
                    if (n == 0) {
                        try {
                            n = in.read(buf, carry, buf.length - carry);
                        } catch (SocketTimeoutException e) {
                            n = 0;
                        }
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
                            if (drainDeadline == 0) drainDeadline = now + profile.drainMs;
                            int delta = track.getPlaybackHeadPosition() - lastHead;
                            if (delta > 0) {
                                played += delta;
                                lastHead += delta;
                            }
                            long remainingReal = realEndFrame - played;
                            if (AudioIdlePolicy.isRealAudioRemaining(realEndFrame, played) && now < drainDeadline) {
                                int waitMs = Math.max(1, (int) Math.min(profile.idleMs, (remainingReal * 1000 + rate - 1) / rate));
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
                            boolean realAudioTimedOut = AudioIdlePolicy.isRealAudioRemaining(realEndFrame, played);
                            latencyMs = 0;
                            if (n == 0 && running && !realAudioTimedOut) {
                                idlePolicy.beginHold(now);
                                if (idlePolicy.shouldKeepHolding(now)) {
                                    // Real audio drained: end focus demand during silence hold so
                                    // retries cannot grab focus from another app while playing silence.
                                    trackWantsFocus = false;
                                    abandonFocus();
                                    long aheadFrames = written - played;
                                    int pad = AudioIdlePolicy.silencePadFrames(aheadFrames, holdKeepFrames);
                                    if (pad > 0) {
                                        writeFully(track, pcm, cushion, pad * frame);
                                        written += pad;
                                    }
                                    s.setSoTimeout(idlePolicy.nextWaitMs(now, AudioIdlePolicy.HOLD_CHUNK_MS));
                                    continue;
                                }
                            }
                            track.stop();
                            if (rateAdjustable && playing != rate) {
                                track.setPlaybackRate(rate);
                                playing = rate;
                            }
                            idlePolicy.onStopped(now);
                            trackActive = false;
                            drainDeadline = 0;
                            profileSettleUntilMs = 0L;
                            latencyMs = 0;
                            written = 0;
                            played = 0;
                            realEndFrame = 0;
                            s.setSoTimeout(0);
                            trackWantsFocus = false;
                            setPlaybackKeepAlive(false);
                            abandonFocus();
                            if (pendingStartThreshold) {
                                if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(target);
                                pendingStartThreshold = false;
                            }
                        }
                        if (n < 0) break;
                        continue;
                    }
                    int total = carry + n;
                    int usable = total - (total % frame);
                    int rem = total - usable;
                    if (usable == 0) {
                        carry = rem;
                        continue;
                    }
                    long realNow = android.os.SystemClock.uptimeMillis();
                    boolean wasHolding = idlePolicy.isHolding();
                    idlePolicy.onRealAudio(realNow);
                    if (drainDeadline != 0 || wasHolding) {
                        drainDeadline = 0;
                        if (wasHolding) {
                            fadeCursor = 0;
                            if (trackActive) {
                                trackWantsFocus = true;
                                requestFocus();
                                if (!applyFocusGain(track)) break;
                            }
                        }
                        if (trackActive) s.setSoTimeout(profile.idleMs);
                    }
                    if (!trackActive) {
                        if (backgroundMode != activeBg) {
                            activeBg = backgroundMode;
                            profile = AudioProfile.forMode(activeBg);
                            idlePolicy.setBackground(activeBg);
                            if (track != null && profile.lowLatency == activeLowLatency) {
                                bufFrames = applyProfileToTrack(track, rate, frame, minBytes, profile, true);
                                bufBytes = bufFrames * frame;
                                target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                                holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                                holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                                maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                                keepBytes = (target + rate * 15 / 1000) * frame;
                                cushion = new byte[target * frame];
                                underrunCushionBytes = Math.min(cushion.length,
                                        Math.max(frame, rate * UNDERRUN_CUSHION_MS / 1000 * frame));
                                if (cushion.length > pcm.capacity()) {
                                    pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                                }
                                Log.i(TAG, "audio profile switched seamlessly before start: background=" + activeBg
                                        + " bufFrames=" + bufFrames + " targetMs=" + profile.targetMs);
                            } else {
                                if (track != null) track.release();
                                track = buildAudioTrack(attrs, rate, mask, encoding, frame, minBytes, profile);
                                activeLowLatency = profile.lowLatency;
                                synchronized (this) {
                                    appliedGain = -1f;
                                    appliedGainSeq = -1;
                                    active = track;
                                }
                                bufFrames = applyProfileToTrack(track, rate, frame, minBytes, profile, true);
                                bufBytes = bufFrames * frame;
                                target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                                holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                                holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                                maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                                keepBytes = (target + rate * 15 / 1000) * frame;
                                cushion = new byte[target * frame];
                                underrunCushionBytes = Math.min(cushion.length,
                                        Math.max(frame, rate * UNDERRUN_CUSHION_MS / 1000 * frame));
                                pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                                Log.i(TAG, "audio profile switched before start: background=" + activeBg
                                        + " bufMs=" + profile.bufferMs + " lowLatency=" + profile.lowLatency);
                            }
                            profileSettleUntilMs = 0L;
                            pendingStartThreshold = false;
                        } else if (pendingStartThreshold) {
                            if (Build.VERSION.SDK_INT >= 31) track.setStartThresholdInFrames(target);
                            pendingStartThreshold = false;
                        }
                        trackWantsFocus = true;
                        setPlaybackKeepAlive(true);
                        requestFocus();
                        if (!applyFocusGain(track)) break;
                        lastHead = track.getPlaybackHeadPosition();
                        lastUnderrunCount = track.getUnderrunCount();
                        written = 0;
                        played = 0;
                        realEndFrame = 0;
                        int cw = writeFully(track, pcm, cushion, cushion.length);
                        written += cw / frame;
                        latencyMs = clampSyncMs(halLatencyMs + target * 1000 / rate);
                        track.play();
                        trackActive = true;
                        if (!applyFocusGain(track)) break;
                        fadeCursor = 0;
                        fadeCursor = applyFadeIn(buf, usable, channels, bits, fadeCursor, fadeFramesTotal);
                        int w = writeFully(track, pcm, buf, usable);
                        written += w / frame;
                        realEndFrame = written;
                        level = target;
                        latencyMs = clampSyncMs(halLatencyMs + (int) (written * 1000L / rate));
                        s.setSoTimeout(profile.idleMs);
                    } else {
                        int head = track.getPlaybackHeadPosition();
                        int delta = head - lastHead;
                        if (delta > 0) {
                            played += delta;
                            lastHead = head;
                        }
                        long ahead = written - played;
                        boolean hadUnderrun = ahead <= 0;
                        if (joined != 0) catchUp.blend(joined, hadUnderrun);
                        if (hadUnderrun) {
                            int cw = writeFully(track, pcm, cushion, underrunCushionBytes);
                            written += cw / frame;
                            ahead = cw / frame;
                            level = ahead;
                            fadeCursor = 0;
                        }
                        if (rateAdjustable) {
                            level += (ahead - level) / 50f;
                            int now = computeTargetRate(rate, level, target, playing, activeBg);
                            if (now != playing) {
                                if (track.setPlaybackRate(now) == AudioTrack.SUCCESS) {
                                    playing = now;
                                } else {
                                    rateAdjustable = false;
                                    playing = rate;
                                }
                            }
                        }
                        if (fadeCursor < fadeFramesTotal) {
                            fadeCursor = applyFadeIn(buf, usable, channels, bits, fadeCursor, fadeFramesTotal);
                        }
                        int w = writeFully(track, pcm, buf, usable);
                        written += w / frame;
                        realEndFrame = written;
                        long queuedFrames = Math.max(0L, written - played);
                        int queuedMs = (int) (queuedFrames * 1000L / rate);
                        if (hadUnderrun || (++loopIter % 50) == 0) {
                            int curUnderruns = track.getUnderrunCount();
                            if (curUnderruns > lastUnderrunCount
                                    && realNow - lastUnderrunLogMs >= UNDERRUN_LOG_INTERVAL_MS) {
                                Log.w(TAG, "audio underrun: total=" + curUnderruns
                                        + " (+" + (curUnderruns - lastUnderrunCount) + ")"
                                        + " bg=" + activeBg + " aheadMs=" + queuedMs
                                        + " bufFrames=" + bufFrames);
                                lastUnderrunCount = curUnderruns;
                                lastUnderrunLogMs = realNow;
                            } else if (curUnderruns < lastUnderrunCount) {
                                lastUnderrunCount = curUnderruns;
                            }
                        }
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
                if (running) {
                    AudioReconnectPolicy.LogLevel level = reconnect.recordFailure();
                    if (level == AudioReconnectPolicy.LogLevel.FULL) {
                        Log.d(TAG, "audio link reconnect", e);
                    } else if (level == AudioReconnectPolicy.LogLevel.SUMMARY) {
                        Log.d(TAG, "audio link reconnect (" + reconnect.failureCount() + "): " + e.getMessage());
                    }
                }
            } finally {
                latencyMs = 0;
                synchronized (this) {
                    socket = null;
                    active = null;
                }
                if (track != null) track.release();
                trackWantsFocus = false;
                releasePlaybackKeepAlive();
                abandonFocus();
            }
            try {
                Thread.sleep(reconnect.nextDelayMs());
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
