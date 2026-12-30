// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.ContentResolver;
import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;

/**
 * Forwards Android accelerometer, gyroscope, magnetometer, fused device motion, and orientation
 * events to ikernel over the panel link when iOS requests sensor updates ('IDSR').
 */
final class MotionSensors implements SensorEventListener {
    static final int ACCELEROMETER = 1, GYRO = 2, MAGNETOMETER = 3, DEVICE_MOTION = 4,
            ORIENTATION = 5, AMBIENT_LIGHT = 6;
    private static final int FASTEST_US = 5000;
    private static final float G = SensorManager.GRAVITY_EARTH;

    private final Context context;
    private final SensorManager manager;
    private final DisplayManager displayManager;
    private final PanelLink link;
    private final Sensor[] sensors = new Sensor[4];
    private final int[] micros = new int[6];
    private final HandlerThread thread = new HandlerThread("motion-sensors");
    private final Handler handler;
    private final Object postLock = new Object();
    private boolean closed;
    private final DisplayManager.DisplayListener displayListener;
    // Read and written on `handler` only.
    private int cachedPortraitRotation = Surface.ROTATION_0;

    private final Sensor rotation, rate, userAcceleration;
    private DeviceMotionListener motion;

    private final Sensor gravity;
    private final AmbientLight light;
    private int displayOrientation = 1;
    private int flatOrientation;
    private int held;
    private boolean reportOrientation;
    private boolean pendingResync;
    private final Runnable pulseFollowup = this::completeOrientationPulse;

    MotionSensors(Context context, PanelLink link) {
        this.context = context;
        this.link = link;
        manager = (SensorManager) context.getApplicationContext().getSystemService(Context.SENSOR_SERVICE);
        displayManager = (DisplayManager) context.getApplicationContext().getSystemService(Context.DISPLAY_SERVICE);
        if (manager != null) {
            sensors[ACCELEROMETER] = manager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            sensors[GYRO] = first(Sensor.TYPE_GYROSCOPE_UNCALIBRATED, Sensor.TYPE_GYROSCOPE);
            sensors[MAGNETOMETER] = first(Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED, Sensor.TYPE_MAGNETIC_FIELD);
            rotation = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR);
            rate = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            userAcceleration = manager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION);
            gravity = sensors[ACCELEROMETER];
        } else {
            rotation = null;
            rate = null;
            userAcceleration = null;
            gravity = null;
        }
        thread.start();
        handler = new Handler(thread.getLooper());
        light = manager != null ? new AmbientLight(manager, link, handler) : null;
        displayListener = new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { cachedPortraitRotation = readPortraitSensorRotation(); }
            @Override public void onDisplayRemoved(int id) { cachedPortraitRotation = readPortraitSensorRotation(); }
            @Override public void onDisplayChanged(int id) { cachedPortraitRotation = readPortraitSensorRotation(); }
        };
        if (displayManager != null) displayManager.registerDisplayListener(displayListener, handler);
        post(() -> cachedPortraitRotation = readPortraitSensorRotation());
    }

    private void post(Runnable r) {
        synchronized (postLock) {
            if (closed) return;
            handler.post(r);
        }
    }

    private void postDelayed(Runnable r, long delayMs) {
        synchronized (postLock) {
            if (closed) return;
            handler.postDelayed(r, delayMs);
        }
    }

    private Sensor first(int type, int otherwise) {
        Sensor s = manager.getDefaultSensor(type);
        return s != null ? s : manager.getDefaultSensor(otherwise);
    }

    void rate(int sensor, int us) {
        post(() -> rateOnHandler(sensor, us));
    }

    private void rateOnHandler(int sensor, int us) {
        if (us < 0) us = 0;
        if (sensor == AMBIENT_LIGHT) {
            if (light != null) light.rate(us);
            return;
        }
        if (manager == null || sensor < 1 || sensor > 5 || micros[sensor] == us) return;
        if (us != 0) cachedPortraitRotation = readPortraitSensorRotation();
        if (sensor == DEVICE_MOTION) {
            if (rotation == null) return;
            if (us == 0) {
                if (motion != null) {
                    manager.unregisterListener(motion);
                    motion = null;
                }
                micros[sensor] = 0;
            } else {
                DeviceMotionListener prev = motion;
                DeviceMotionListener next = new DeviceMotionListener(Math.max(us, FASTEST_US), prev);
                if (next.start()) {
                    motion = next;
                    micros[sensor] = us;
                    if (prev != null) manager.unregisterListener(prev);
                } else {
                    manager.unregisterListener(next);
                    if (prev != null) {
                        manager.unregisterListener(prev);
                        motion = null;
                    }
                    micros[sensor] = 0;
                }
            }
        } else if (sensor == ORIENTATION) {
            if (micros[sensor] != 0 && gravity != null) manager.unregisterListener(orientation, gravity);
            micros[sensor] = us;
            held = 0;
            flatOrientation = 0;
            handler.removeCallbacks(pulseFollowup);
            reportOrientation = false;
            if (us != 0) {
                if (gravity != null) manager.registerListener(orientation, gravity, Math.max(us, 50_000), handler);
                if (pendingResync && displayOrientation != 1) {
                    pendingResync = false;
                    pulseOrientation();
                } else {
                    int cur = effectiveOrientation();
                    held = cur;
                    link.sensor(System.nanoTime(), ORIENTATION, held, 0, 0);
                }
            }
        } else {
            if (sensors[sensor] == null) return;
            if (micros[sensor] != 0) manager.unregisterListener(this, sensors[sensor]);
            if (us == 0) {
                micros[sensor] = 0;
                return;
            }
            if (manager.registerListener(this, sensors[sensor], Math.max(us, FASTEST_US), handler)) {
                micros[sensor] = us;
            } else {
                micros[sensor] = 0;
            }
        }
    }

    void off() {
        post(this::offOnHandler);
    }

    private void offOnHandler() {
        if (manager == null) {
            java.util.Arrays.fill(micros, 0);
            return;
        }
        manager.unregisterListener(this);
        if (motion != null) {
            manager.unregisterListener(motion);
            motion = null;
        }
        manager.unregisterListener(orientation);
        if (light != null) light.off();
        handler.removeCallbacks(pulseFollowup);
        java.util.Arrays.fill(micros, 0);
        flatOrientation = 0;
        pendingResync = false;
        reportOrientation = false;
    }

    void quit() {
        synchronized (postLock) {
            if (closed) return;
            closed = true;
            handler.post(this::offOnHandler);
        }
        if (displayManager != null) displayManager.unregisterDisplayListener(displayListener);
        thread.quitSafely();
    }

    private int readPortraitSensorRotation() {
        Display d = null;
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                d = context.getDisplay();
            } catch (UnsupportedOperationException ignored) {
            }
        }
        if (d == null) {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) d = wm.getDefaultDisplay();
        }
        if (d != null) {
            Display.Mode mode = d.getMode();
            if (mode != null && mode.getPhysicalWidth() > mode.getPhysicalHeight()) {
                return Surface.ROTATION_270;
            }
        }
        return Surface.ROTATION_0;
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        float[] v = e.values;
        long nanos = e.timestamp - (SystemClock.elapsedRealtimeNanos() - System.nanoTime());
        int rot = cachedPortraitRotation;
        float sx = MotionAxes.remapX(rot, v[0], v[1]);
        float sy = MotionAxes.remapY(rot, v[0], v[1]);
        Sensor s = e.sensor;
        if (s == sensors[ACCELEROMETER]) link.sensor(nanos, ACCELEROMETER, -sx / G, -sy / G, -v[2] / G);
        else if (s == sensors[GYRO]) link.sensor(nanos, GYRO, sx, sy, v[2]);
        else if (s == sensors[MAGNETOMETER]) link.sensor(nanos, MAGNETOMETER, sx, sy, v[2]);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }

    // Cold starts start with empty caches and drop a bogus initial identity attitude sample;
    // non-zero rate changes keep the previous instance's caches, timestamp, and filter state.
    private final class DeviceMotionListener implements SensorEventListener {
        private final int at;
        private final float[] lastRate = new float[3], lastAcceleration = new float[3];
        private final float[] quaternion = new float[4], motionSample = new float[10];
        private long rateTime, accelerationTime, lastAttitudeNs = -1L;
        private boolean dropInitialIdentity;

        DeviceMotionListener(int at, DeviceMotionListener prev) {
            this.at = at;
            if (prev != null) {
                System.arraycopy(prev.lastRate, 0, lastRate, 0, 3);
                rateTime = prev.rateTime;
                System.arraycopy(prev.lastAcceleration, 0, lastAcceleration, 0, 3);
                accelerationTime = prev.accelerationTime;
                lastAttitudeNs = prev.lastAttitudeNs;
                dropInitialIdentity = prev.dropInitialIdentity;
            } else {
                dropInitialIdentity = true;
            }
        }

        boolean start() {
            if (!manager.registerListener(this, rotation, at, handler)) return false;
            if (rate != null) manager.registerListener(this, rate, at, handler);
            if (userAcceleration != null) manager.registerListener(this, userAcceleration, at, handler);
            return true;
        }

        @Override
        public void onSensorChanged(SensorEvent e) {
            if (e.sensor == rate) {
                System.arraycopy(e.values, 0, lastRate, 0, 3);
                rateTime = e.timestamp;
                return;
            }
            if (e.sensor == userAcceleration) {
                for (int i = 0; i < 3; ++i) lastAcceleration[i] = -e.values[i] / G;
                accelerationTime = e.timestamp;
                return;
            }
            if (e.timestamp < 0 || (lastAttitudeNs >= 0 && e.timestamp <= lastAttitudeNs)) return;
            lastAttitudeNs = e.timestamp;
            SensorManager.getQuaternionFromVector(quaternion, e.values);
            if (dropInitialIdentity) {
                dropInitialIdentity = false;
                if (MotionAxes.isExactIdentityQuaternion(quaternion)) return;
            }
            int rot = cachedPortraitRotation;
            float[] m = motionSample;
            java.util.Arrays.fill(m, 0f);
            MotionAxes.remapQuaternion(rot, quaternion, m);
            if (Math.abs(e.timestamp - rateTime) < 100_000_000L) {
                m[4] = MotionAxes.remapX(rot, lastRate[0], lastRate[1]);
                m[5] = MotionAxes.remapY(rot, lastRate[0], lastRate[1]);
                m[6] = lastRate[2];
            }
            if (Math.abs(e.timestamp - accelerationTime) < 100_000_000L) {
                m[7] = MotionAxes.remapX(rot, lastAcceleration[0], lastAcceleration[1]);
                m[8] = MotionAxes.remapY(rot, lastAcceleration[0], lastAcceleration[1]);
                m[9] = lastAcceleration[2];
            }
            link.deviceMotion(e.timestamp - (SystemClock.elapsedRealtimeNanos() - System.nanoTime()), m);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    }

    private void completeOrientationPulse() {
        if (micros[ORIENTATION] == 0) return;
        int target = displayOrientation;
        held = target;
        link.sensor(System.nanoTime(), ORIENTATION, target, 0, 0);
    }

    private int effectiveOrientation() {
        return flatOrientation != 0 ? flatOrientation : displayOrientation;
    }

    void seedHostOrientation() {
        post(() -> link.sensor(0, ORIENTATION, effectiveOrientation(), 0, 1));
    }

    void setDisplayQuarterTurns(int q) {
        post(() -> setDisplayQuarterTurnsOnHandler(q));
    }

    private void setDisplayQuarterTurnsOnHandler(int q) {
        int orient;
        switch (q & 3) {
            case 1:  orient = 3; break;
            case 2:  orient = 2; break;
            case 3:  orient = 4; break;
            default: orient = 1; break;
        }
        // A rotation reaches us again at layout. Replaying the old face-up/down
        // reading then can cancel the turn before iOS has laid out the app.
        if (orient == displayOrientation) return;
        displayOrientation = orient;
        if (micros[ORIENTATION] != 0 && held != orient) {
            held = orient;
            link.sensor(System.nanoTime(), ORIENTATION, orient, 0, 0);
        } else {
            link.sensor(0, ORIENTATION, orient, 0, 1);
        }
    }

    void resyncOrientation() {
        resyncOrientation(null);
    }

    void resyncOrientation(Runnable afterDispatch) {
        post(() -> {
            resyncOrientationOnHandler();
            if (afterDispatch != null) afterDispatch.run();
        });
    }

    private void resyncOrientationOnHandler() {
        if (displayOrientation == 1) return;
        if (micros[ORIENTATION] == 0) {
            pendingResync = true;
            return;
        }
        pendingResync = false;
        pulseOrientation();
    }

    private void pulseOrientation() {
        handler.removeCallbacks(pulseFollowup);
        link.sensor(0, ORIENTATION, displayOrientation, 0, 1);
        held = 1;
        link.sensor(System.nanoTime(), ORIENTATION, 1, 1, 0);
        postDelayed(pulseFollowup, 200);
    }

    void refreshOrientation() {
        post(() -> {
            if (gravity == null) {
                if (micros[ORIENTATION] != 0) {
                    int cur = effectiveOrientation();
                    held = cur;
                    link.sensor(System.nanoTime(), ORIENTATION, cur, 0, 0);
                }
            } else {
                reportOrientation = true;
            }
        });
    }

    private final SensorEventListener orientation = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent e) {
            if (micros[ORIENTATION] == 0) return;
            int fromG = MotionAxes.fromGravity(e.values, G, cachedPortraitRotation, effectiveOrientation());
            int nextFlat = (fromG == 5 || fromG == 6) ? fromG : 0;
            boolean unchanged = nextFlat == flatOrientation;
            boolean forced = reportOrientation;
            if (unchanged && !forced) return;
            reportOrientation = false;
            flatOrientation = nextFlat;
            // First touch refreshes the last turn unless gravity actually changed.
            int cur = unchanged && held == displayOrientation ? held : effectiveOrientation();
            if (micros[ORIENTATION] != 0 && (cur != held || forced)) {
                held = cur;
                long nanos = e.timestamp - (SystemClock.elapsedRealtimeNanos() - System.nanoTime());
                link.sensor(nanos, ORIENTATION, cur, 0, 0);
            } else {
                link.sensor(0, ORIENTATION, cur, 0, 1);
            }
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {
        }
    };
}
