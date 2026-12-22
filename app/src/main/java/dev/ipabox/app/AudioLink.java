// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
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
                    ? new AudioProfile(320, 120, 600, 150, 600, false)
                    : new AudioProfile(BUFFER_MS, TARGET_MS, MAX_LAG_MS, IDLE_MS, MAX_SYNC_MS, true);
        }
    }

    private static volatile boolean backgroundMode;
    private static volatile MediaSession.Token liveMediaToken;

    static void setBackgroundMode(boolean background) {
        backgroundMode = background;
    }

    static MediaSession.Token liveMediaSessionToken() {
        return liveMediaToken;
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
    private volatile float focusGain = 0f;
    private float appliedGain = -1f;
    private boolean focusGranted;
    private boolean focusPending;
    private boolean focusLostForBurst;
    private volatile boolean trackWantsFocus;
    private long nextFocusRetryMs;
    private PowerManager.WakeLock wakeLock;
    private MediaSession mediaSession;
    private boolean playbackKeepAliveHeld;

    private static AudioLink live;
    private File livePath;
    private int boot = Integer.MIN_VALUE;

    AudioLink(Context context) {
        this.app = context.getApplicationContext();
        this.audioManager = (AudioManager) this.app.getSystemService(Context.AUDIO_SERVICE);
        if (this.audioManager == null) focusGain = 1f;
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
                    focusGain = 1f;
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                    focusGain = focusGranted ? 0.25f : 0f;
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                    focusGain = 0f;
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
            focusGain = granted ? 1f : 0f;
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

    private void releaseClaimLocked() {
        FocusClaim claim = focus;
        if (claim != null) {
            claim.abandoned = true;
            focus = null;
            try {
                audioManager.abandonAudioFocusRequest(claim.request);
            } catch (RuntimeException e) {
                Log.w(TAG, "audio focus abandon failed", e);
            }
        }
        focusGranted = false;
        focusPending = false;
        focusGain = 0f;
        appliedGain = -1f;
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
            try {
                if (mediaSession == null) {
                    mediaSession = new MediaSession(app, "IpaBoxAudio");
                    mediaSession.setMetadata(new MediaMetadata.Builder()
                            .putString(MediaMetadata.METADATA_KEY_TITLE, "IpaBox")
                            .build());
                }
                mediaSession.setPlaybackState(new PlaybackState.Builder()
                        .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                        .build());
                mediaSession.setActive(true);
                liveMediaToken = mediaSession.getSessionToken();
                ContainerKeepAliveService.onMediaSessionChanged(app, liveMediaToken);
            } catch (RuntimeException e) {
                Log.w(TAG, "audio media session activate failed", e);
            }
            playbackKeepAliveHeld = true;
        } else {
            liveMediaToken = null;
            ContainerKeepAliveService.onMediaSessionChanged(app, null);
            try {
                if (mediaSession != null) {
                    mediaSession.setPlaybackState(new PlaybackState.Builder()
                            .setState(PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                            .build());
                    mediaSession.setActive(false);
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "audio media session pause failed", e);
            }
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
        try {
            if (mediaSession != null) {
                mediaSession.release();
            }
        } catch (RuntimeException ignored) {
        } finally {
            mediaSession = null;
            wakeLock = null;
        }
    }

    private static AudioTrack buildAudioTrack(AudioAttributes attrs, int rate, int mask,
                                              int encoding, int frame, int minBytes,
                                              AudioProfile profile) {
        int bufBytes = Math.max(minBytes, rate * profile.bufferMs / 1000 * frame);
        bufBytes += (frame - bufBytes % frame) % frame;
        int perfMode = profile.lowLatency
                ? AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
                : AudioTrack.PERFORMANCE_MODE_NONE;
        AudioTrack built = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(rate).setChannelMask(mask)
                        .setEncoding(encoding).build())
                .setBufferSizeInBytes(bufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(perfMode)
                .build();
        int bufFrames = Math.max(1, built.getBufferSizeInFrames());
        int target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
        if (Build.VERSION.SDK_INT >= 31) built.setStartThresholdInFrames(target);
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
        long startedAt = android.os.SystemClock.uptimeMillis();
        byte[] header = new byte[16];
        AudioTimestamp ts = new AudioTimestamp();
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
                int bufBytes = Math.max(minBytes, rate * profile.bufferMs / 1000 * frame);
                bufBytes += (frame - bufBytes % frame) % frame;
                track = buildAudioTrack(attrs, rate, mask, encoding, frame, minBytes, profile);
                appliedGain = -1f;
                int bufFrames = Math.max(1, track.getBufferSizeInFrames());
                int target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                int holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                int holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                int maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                int keepBytes = (target + rate * 15 / 1000) * frame;
                byte[] buf = new byte[Math.max(frame, rate / 100 * frame)];
                byte[] cushion = new byte[target * frame];
                ByteBuffer pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                int carry = 0;
                float level = 0;
                long written = 0;
                long played = 0;
                long realEndFrame = 0;
                int lastHead = 0;
                int playing = rate;
                boolean rateAdjustable = true;
                boolean trackActive = false;
                long drainDeadline = 0;
                int halLatencyMs = DEFAULT_HAL_MS;
                AudioIdlePolicy idlePolicy = new AudioIdlePolicy();
                idlePolicy.setBackground(activeBg);
                while (running) {
                    if (backgroundMode != activeBg) {
                        activeBg = backgroundMode;
                        profile = AudioProfile.forMode(activeBg);
                        idlePolicy.setBackground(activeBg);
                        if (track != null) {
                            if (trackActive) {
                                try { track.stop(); } catch (IllegalStateException ignored) { }
                            }
                            track.release();
                        }
                        bufBytes = Math.max(minBytes, rate * profile.bufferMs / 1000 * frame);
                        bufBytes += (frame - bufBytes % frame) % frame;
                        track = buildAudioTrack(attrs, rate, mask, encoding, frame, minBytes, profile);
                        appliedGain = -1f;
                        bufFrames = Math.max(1, track.getBufferSizeInFrames());
                        target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                        holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                        holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                        maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                        keepBytes = (target + rate * 15 / 1000) * frame;
                        cushion = new byte[target * frame];
                        pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                        written = 0;
                        played = 0;
                        realEndFrame = 0;
                        lastHead = track.getPlaybackHeadPosition();
                        playing = rate;
                        rateAdjustable = true;
                        level = target;
                        if (trackActive) {
                            float gain = focusGain;
                            try {
                                track.setVolume(gain);
                                appliedGain = gain;
                            } catch (IllegalStateException e) {
                                return;
                            }
                            int cw = writeFully(track, pcm, cushion, cushion.length);
                            written += cw / frame;
                            track.play();
                            s.setSoTimeout(profile.idleMs);
                        }
                        Log.i(TAG, "audio profile switched: background=" + activeBg
                                + " bufMs=" + profile.bufferMs + " lowLatency=" + profile.lowLatency);
                    }
                    if (trackActive) retryFocusIfNeeded();
                    float gain = focusGain;
                    if (gain != appliedGain) {
                        try {
                            track.setVolume(gain);
                            appliedGain = gain;
                        } catch (IllegalStateException e) {
                            return;
                        }
                    }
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
                            latencyMs = 0;
                            written = 0;
                            played = 0;
                            realEndFrame = 0;
                            s.setSoTimeout(0);
                            trackWantsFocus = false;
                            setPlaybackKeepAlive(false);
                            abandonFocus();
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
                        if (trackActive) s.setSoTimeout(profile.idleMs);
                    }
                    if (!trackActive) {
                        if (backgroundMode != activeBg) {
                            activeBg = backgroundMode;
                            profile = AudioProfile.forMode(activeBg);
                            idlePolicy.setBackground(activeBg);
                            if (track != null) track.release();
                            bufBytes = Math.max(minBytes, rate * profile.bufferMs / 1000 * frame);
                            bufBytes += (frame - bufBytes % frame) % frame;
                            track = buildAudioTrack(attrs, rate, mask, encoding, frame, minBytes, profile);
                            appliedGain = -1f;
                            bufFrames = Math.max(1, track.getBufferSizeInFrames());
                            target = Math.min(rate * profile.targetMs / 1000, Math.max(1, bufFrames / 2));
                            holdChunkFrames = Math.min(target, Math.max(1, rate * AudioIdlePolicy.HOLD_CHUNK_MS / 1000));
                            holdKeepFrames = Math.min(target, Math.max(holdChunkFrames, rate * AudioIdlePolicy.HOLD_KEEP_MS / 1000));
                            maxLagBytes = Math.max(bufBytes, rate * profile.maxLagMs / 1000 * frame);
                            keepBytes = (target + rate * 15 / 1000) * frame;
                            cushion = new byte[target * frame];
                            pcm = ByteBuffer.allocateDirect(Math.max(buf.length, cushion.length));
                            Log.i(TAG, "audio profile switched before start: background=" + activeBg
                                    + " bufMs=" + profile.bufferMs + " lowLatency=" + profile.lowLatency);
                        }
                        trackWantsFocus = true;
                        setPlaybackKeepAlive(true);
                        requestFocus();
                        float startGain = focusGain;
                        try {
                            track.setVolume(startGain);
                        } catch (IllegalStateException e) {
                            return;
                        }
                        appliedGain = startGain;
                        lastHead = track.getPlaybackHeadPosition();
                        written = 0;
                        played = 0;
                        realEndFrame = 0;
                        int cw = writeFully(track, pcm, cushion, cushion.length);
                        written += cw / frame;
                        latencyMs = clampSyncMs(halLatencyMs + target * 1000 / rate);
                        track.play();
                        trackActive = true;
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
                        realEndFrame = written;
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
                trackWantsFocus = false;
                releasePlaybackKeepAlive();
                abandonFocus();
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
