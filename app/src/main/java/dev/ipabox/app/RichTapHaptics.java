// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;

/**
 * RichTap, which several makers build into their Android (android.os.HapticPlayer): events
 * with an intensity and a frequency of their own, as iOS's have, in RichTap's HE format. Calls
 * the vendor framework by name. Android's effects take over if a required method fails.
 */
final class RichTapHaptics extends Haptics {
    private static final int HE_1_MIN_MAJOR = 0x16;
    private static final int LONGEST_MS = 5000;  // RichTap takes no longer event
    private static final float RESTART = 0.2f;

    private final Method create, start, stop;
    private final Method update;  // the strength of an event that plays; null where there is none (Xiaomi)
    private final Constructor<?> player;
    private final ExecutorService worker; // where MiHaptic's stop() queues its cancel, if found
    private Object tapPlayer;
    private Object playing;  // the vibration's player
    private long until;      // when it ends by itself
    private float strengthNow;
    private boolean failed;

    /** Null where the device has no RichTap. */
    static RichTapHaptics create(Context c) {
        // On duchamp with Android 17 (#2181), HapticPlayer posts to its own worker,
        // where VibratorManagerService throws in HalVibration.canPipelineWith.
        // The exception escapes tap()'s catch. Use Android's public effects there.
        if (Build.VERSION.SDK_INT == 37 && "duchamp".equals(Build.DEVICE)
                && "Xiaomi".equalsIgnoreCase(Build.MANUFACTURER)) return null;
        try {
            return new RichTapHaptics(c);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private RichTapHaptics(Context c) throws ReflectiveOperationException {
        super(c);
        Class<?> effect = Class.forName("android.os.DynamicEffect");
        Class<?> p = Class.forName("android.os.HapticPlayer");
        if (!Boolean.TRUE.equals(p.getMethod("isAvailable").invoke(null)) || !supportsHe1(p))
            throw new ReflectiveOperationException("HE 1 not available");
        create = effect.getMethod("create", String.class);
        player = p.getConstructor(effect);
        start = p.getMethod("start", int.class, int.class, int.class);
        stop = p.getMethod("stop");
        worker = workerOf(p);
        Method m = null;
        try {
            m = p.getMethod("updateAmplitude", int.class);
        } catch (NoSuchMethodException ignored) { }
        update = m;
    }

    /** MiHaptic's HapticPlayer sends start and stop from one static executor of its own. */
    private static ExecutorService workerOf(Class<?> player) {
        if (Build.VERSION.SDK_INT < 28) return null;
        try {
            // A blocked field to getDeclaredField.
            for (Field f : HiddenApiBypass.getStaticFields(player)) {
                if (!"mExcutor".equals(f.getName())) continue;
                f.setAccessible(true);
                return (ExecutorService) f.get(null);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(TAG, "RichTap worker", e);
        }
        return null;
    }

    private static boolean supportsHe1(Class<?> player) throws ReflectiveOperationException {
        try {
            // The RichTap reference player rejects HE 1 below engine version 1.6.
            int major = (int) player.getMethod("getMajorVersion").invoke(null);
            return major >= HE_1_MIN_MAJOR && major <= 0xff;
        } catch (NoSuchMethodException e) {
            // MiHaptic 1.0 (myron) and 2.0 both accept HE 1 transients.
            if (!"Xiaomi".equalsIgnoreCase(Build.MANUFACTURER)) return false;
            Object version = player.getMethod("getVersion").invoke(null);
            return "1.0".equals(version) || "2.0".equals(version);
        }
    }

    @Override
    public boolean separateAttacks() { return true; }

    /**
     * iOS's 80 to 200 Hz and up, as 40 to 53 of RichTap's 0 to 100: there a transient is both
     * strong and short.
     */
    private static int frequency(float hz) {
        return Math.round(Math.max(40, Math.min(53, 40 + (hz - 80) * 13 / 120)));
    }

    private Object newPlayer(String event) throws ReflectiveOperationException {
        return player.newInstance(create.invoke(null,
                "{\"Metadata\":{\"Version\":1},\"Pattern\":[{\"Event\":" + event + "}]}"));
    }

    private void stopPlaying() throws ReflectiveOperationException {
        if (playing == null) return;
        stop.invoke(playing);
        playing = null;
        until = 0;
    }

    private boolean stopTap() {
        if (tapPlayer == null) return false;
        try {
            stop.invoke(tapPlayer);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "RichTap stop tap", e);
            failed = true;
        } finally {
            tapPlayer = null;
        }
        return true;
    }

    private void disable(String action, Throwable error) {
        Log.w(TAG, action, error);
        failed = true;
        stopTap();
        try {
            stopPlaying();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "RichTap stop", e);
        }
    }

    @Override
    public void tap(float strength, float hz) {
        if (failed) {
            super.tap(strength, hz);
            return;
        }
        try {
            tapPlayer = newPlayer(String.format(Locale.ROOT, "{\"Type\":\"transient\",\"RelativeTime\":0,"
                    + "\"Parameters\":{\"Intensity\":%d,\"Frequency\":%d}}",
                    Math.max(1, Math.round(100 * (float) Math.sqrt(strength))), frequency(hz)));
            start.invoke(tapPlayer, 1, 0, 255);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable("RichTap tap", e);
            super.tap(strength, hz);
        }
    }

    @Override
    public void sustain(float strength, float hz) {
        if (stopTap() && worker != null) {
            try {
                worker.submit(() -> { }).get();
            } catch (InterruptedException | ExecutionException e) {
                Log.w(TAG, "RichTap stop wait", e);
            }
        }
        if (failed) {
            super.sustain(strength, hz);
            return;
        }
        long now = SystemClock.uptimeMillis();
        try {
            if (playing != null && until - now > 2 * HapticDetector.AGAIN_MS) {
                if (update != null) {
                    if (amplitude(strength) != amplitude(strengthNow)) {
                        update.invoke(playing, amplitude(strength));
                        strengthNow = strength;
                    }
                    return;
                }
                if (Math.abs(strength - strengthNow) < RESTART) return;
            }
            int d = LONGEST_MS;
            // The curve must start and end at 0, or RichTap refuses the event.
            Object next = newPlayer(String.format(Locale.ROOT, "{\"Type\":\"continuous\",\"RelativeTime\":0,\"Duration\":%d,"
                    + "\"Parameters\":{\"Intensity\":100,\"Frequency\":%d,\"Curve\":["
                    + "{\"Time\":0,\"Intensity\":0,\"Frequency\":0},{\"Time\":1,\"Intensity\":1,\"Frequency\":0},"
                    + "{\"Time\":%d,\"Intensity\":1,\"Frequency\":0},{\"Time\":%d,\"Intensity\":0,\"Frequency\":0}]}}",
                    d, frequency(hz), d - 1, d));
            stopPlaying();
            playing = next;
            start.invoke(playing, 1, 0, amplitude(strength));
            until = now + d;
            strengthNow = strength;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable("RichTap vibration", e);
            super.sustain(strength, hz);
        }
    }

    @Override
    public void sustainEnd() {
        super.sustainEnd();
        try {
            stopPlaying();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.w(TAG, "RichTap stop", e);
            failed = true;
        }
    }
}
