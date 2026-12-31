// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;

/**
 * Bidirectional volume bridge between iOS iDroidAudio HAL and Android STREAM_MUSIC.
 * Shared between {@link ContainerKeepAliveService} (for background playback sync) and
 * {@link ContainerActivity} (when the panel is foregrounded).
 */
final class VolumeSync {
    private static final String VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";

    private static Context app;
    private static AudioManager audio;
    private static int max = 1;
    private static VolumeLink link;
    private static float guestVolume = -1f;
    private static float sentVolume = -1f;
    private static volatile long guestAt;
    private static volatile int volumeAtHide = -1;
    private static boolean muteReplay;
    private static volatile boolean linkDecided;
    private static volatile boolean visible;
    private static boolean active;
    private static final Handler handler = new Handler(Looper.getMainLooper());

    private VolumeSync() { }

    private static final Runnable poll = new Runnable() {
        @Override
        public void run() {
            synchronized (VolumeSync.class) {
                if (!active) return;
                // Only while IpaBox is behind: in front, the volume keys go to iOS and its HUD is
                // what they change; the phone's own stream is not touched from here.
                if (!visible) sendPhoneVolume();
                handler.postDelayed(this, 1000L);
            }
        }
    };

    private static final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (i.getIntExtra(EXTRA_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return;
            synchronized (VolumeSync.class) {
                if (active) sendPhoneVolume();
            }
        }
    };

    private static final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            synchronized (VolumeSync.class) {
                if (active) applyGuestVolume();
            }
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            synchronized (VolumeSync.class) {
                if (active) applyGuestVolume();
            }
        }
    };

    /** Starts the volume bridge for background keep-alive without claiming foreground visibility. */
    static synchronized void attachBackground(Context c) {
        ensureStarted(c);
    }

    /** Updates foreground visibility; stops the bridge when hidden unless keep-alive is running. */
    static synchronized void setForeground(Context c, boolean foreground) {
        if (foreground) {
            boolean wasActive = active;
            ensureStarted(c);
            visible = true;
            if (wasActive) {
                decideReturn();
            } else {
                sendPhoneVolume();
            }
        } else {
            visible = false;
            if (audio != null) {
                volumeAtHide = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
            }
            if (!ContainerKeepAliveService.isRunning()) {
                stop();
            }
        }
    }

    static synchronized void stop() {
        if (!active) return;
        active = false;
        visible = false;
        handler.removeCallbacks(poll);
        if (app != null) {
            try { app.unregisterReceiver(receiver); } catch (IllegalArgumentException ignored) { }
        }
        if (audio != null) {
            try { audio.unregisterAudioDeviceCallback(deviceCallback); } catch (RuntimeException ignored) { }
        }
        if (link != null) {
            link.stop();
            link = null;
        }
        guestVolume = -1f;
        sentVolume = -1f;
        guestAt = 0L;
        muteReplay = false;
        linkDecided = false;
    }

    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    private static void ensureStarted(Context c) {
        if (active) return;
        app = c.getApplicationContext();
        audio = app.getSystemService(AudioManager.class);
        max = audio != null ? Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) : 1;
        guestVolume = -1f;
        sentVolume = app.getSharedPreferences("volume", Context.MODE_PRIVATE).getFloat("sent", -1f);
        guestAt = 0L;
        muteReplay = false;
        linkDecided = false;
        link = new VolumeLink(new File(Kernel.home(app), "volume.sock").getPath(),
                VolumeSync::onGuestVolume, VolumeSync::onConnected);
        link.start();
        IntentFilter filter = new IntentFilter(VOLUME_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
        } else {
            app.registerReceiver(receiver, filter);
        }
        if (audio != null) {
            audio.registerAudioDeviceCallback(deviceCallback, handler);
        }
        active = true;
        handler.removeCallbacks(poll);
        handler.postDelayed(poll, 1000L);
    }

    private static synchronized void onConnected() {
        if (active) decideReturn();
    }

    private static synchronized void decideReturn() {
        muteReplay = false;
        if (audio == null) {
            linkDecided = true;
            return;
        }
        int step = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
        int atHide = volumeAtHide;
        volumeAtHide = -1;
        try {
            int known;
            if (atHide >= 0) known = atHide;
            else if (sentVolume >= 0f) known = Math.round(sentVolume * max);
            else return;
            if (step == known) return;
            muteReplay = true;
            guestVolume = step / (float) max;
            sentVolume = guestVolume;
            saveSentVolume(guestVolume);
            VolumeLink l = link;
            if (l != null) l.set(guestVolume);
        } finally {
            linkDecided = true;
        }
    }

    private static void saveSentVolume(float v) {
        if (app != null) {
            app.getSharedPreferences("volume", Context.MODE_PRIVATE).edit().putFloat("sent", v).apply();
        }
    }

    /** Nearest Android stream step for a normalized 0..1 volume level (#5524). */
    static int toStep(float volume, int maxVolume) {
        if (maxVolume <= 0) return 0;
        int step = Math.round(volume * maxVolume);
        if (step < 0) return 0;
        if (step > maxVolume) return maxVolume;
        return step;
    }

    /** Normalized 0..1 level actually applied to Android after integer step quantization. */
    static float quantize(float volume, int maxVolume) {
        if (maxVolume <= 0) return volume;
        return toStep(volume, maxVolume) / (float) maxVolume;
    }

    /** Whether Android's current normalized level differs from the last sent level by a real step. */
    static boolean hasChanged(float current, float sent, int maxVolume) {
        if (sent < 0f) return true;
        if (maxVolume <= 0) return current != sent;
        return Math.abs(current - sent) > 0.55f / maxVolume;
    }

    private static synchronized void onGuestVolume(float v, boolean replay) {
        if (!active) return;
        if (replay) {
            if (muteReplay) {
                muteReplay = false;
                return;
            }
        } else if (muteReplay) {
            muteReplay = false;
        }
        guestVolume = v;
        guestAt = SystemClock.uptimeMillis();
        float applied = quantize(v, max);
        sentVolume = applied;
        saveSentVolume(applied);
        applyGuestVolume();
    }

    private static void applyGuestVolume() {
        if (!visible || !linkDecided || audio == null) return;
        float v = guestVolume;
        if (v < 0f) return;
        int step = toStep(v, max);
        if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) != step) {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0);
        }
    }

    private static void sendPhoneVolume() {
        if (audio == null) return;
        float v = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max;
        boolean landing = SystemClock.uptimeMillis() - guestAt < 1500L;
        if (landing) return;
        if (!hasChanged(v, sentVolume, max)) return;
        sentVolume = v;
        saveSentVolume(v);
        VolumeLink l = link;
        if (l != null) l.set(v);
    }
}
