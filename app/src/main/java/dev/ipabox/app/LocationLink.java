// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Bridges Android LocationManager fixes (or built-in virtual coordinates) to ikernel as
 * 'IDLC' records over battery.sock while IpaBox is in the foreground so guest apps see
 * CLLocationManager updates.
 */
final class LocationLink {
    private static final String TAG = "IpaBox";
    static final int MAGIC = 0x434c4449;          // 'IDLC'
    static final int REQUEST = 41;
    private static final long REAL_INTERVAL_MS = 3000;
    private static final float REAL_MIN_DISTANCE_M = 5f;
    private static final long MOCK_INTERVAL_MS = 1000;
    private static final String ASKED = "location-asked";

    private static LocationListener listener;
    private static boolean foregroundActive;
    private static Handler mockHandler;
    private static Runnable mockTicker;

    private LocationLink() {}

    static void ask(Activity a) {
        if (!ContainerSettings.isRealLocationEnabled(a) || MockLocationStore.isEnabled(a) || granted(a)) return;
        android.content.SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (prefs.getBoolean(ASKED, false)) return;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST);
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void start(Context c) {
        foregroundActive = true;
        Context app = c.getApplicationContext();
        if (MockLocationStore.isEnabled(app)) {
            stopReal(app);
            startMockTicker(app);
            return;
        }
        stopMockTicker();
        startReal(app);
    }

    private static void startReal(Context app) {
        if (listener != null || !ContainerSettings.isRealLocationEnabled(app) || !granted(app)) return;
        LocationManager lm = app.getSystemService(LocationManager.class);
        if (lm == null) return;
        LocationListener l = new LocationListener() {
            @Override
            public void onLocationChanged(Location loc) {
                if (!MockLocationStore.isEnabled(app)) {
                    send(app, loc);
                }
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {}

            @Override
            public void onProviderEnabled(String provider) {}

            @Override
            public void onProviderDisabled(String provider) {}
        };
        boolean any = false;
        try {
            String[] providers = Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER)
                    ? new String[] {LocationManager.FUSED_PROVIDER}
                    : new String[] {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
            Location best = null;
            for (String p : providers) {
                if (!lm.getAllProviders().contains(p)) continue;
                lm.requestLocationUpdates(p, REAL_INTERVAL_MS, REAL_MIN_DISTANCE_M, l, Looper.getMainLooper());
                any = true;
                Location known = lm.getLastKnownLocation(p);
                if (known != null && (best == null || known.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos()))
                    best = known;
            }
            if (best != null) send(app, best);
        } catch (SecurityException | IllegalArgumentException e) {
            Log.w(TAG, "no location updates", e);
        }
        if (any) listener = l;
    }

    private static void stopReal(Context app) {
        if (listener == null) return;
        LocationManager lm = app.getSystemService(LocationManager.class);
        if (lm != null) lm.removeUpdates(listener);
        listener = null;
    }

    private static void startMockTicker(Context app) {
        if (mockHandler == null) {
            mockHandler = new Handler(Looper.getMainLooper());
        }
        stopMockTicker();
        sendMock(app);
        mockTicker = new Runnable() {
            @Override
            public void run() {
                synchronized (LocationLink.class) {
                    if (!foregroundActive || !MockLocationStore.isEnabled(app) || mockTicker != this) {
                        return;
                    }
                    sendMock(app);
                    mockHandler.postDelayed(this, MOCK_INTERVAL_MS);
                }
            }
        };
        mockHandler.postDelayed(mockTicker, MOCK_INTERVAL_MS);
    }

    private static void stopMockTicker() {
        if (mockHandler != null && mockTicker != null) {
            mockHandler.removeCallbacks(mockTicker);
        }
        mockTicker = null;
    }

    static synchronized void startIfGranted(Context c) {
        start(c);
    }

    static synchronized void stop(Context c) {
        foregroundActive = false;
        stopReal(c.getApplicationContext());
        stopMockTicker();
    }

    public static synchronized void refresh(Context c) {
        Context app = c.getApplicationContext();
        if (MockLocationStore.isEnabled(app)) {
            stopReal(app);
            sendMock(app);
            if (foregroundActive) {
                startMockTicker(app);
            }
        } else {
            stopMockTicker();
            if (!ContainerSettings.isRealLocationEnabled(app)) {
                stopReal(app);
            } else if (foregroundActive) {
                startReal(app);
            }
        }
    }

    private static void sendMock(Context app) {
        double lat = MockLocationStore.getLatitude(app);
        double lng = MockLocationStore.getLongitude(app);
        float alt = MockLocationStore.getAltitude(app);
        if (MockLocationStore.isJitterEnabled(app)) {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            lat = MockLocationStore.clampLat(lat + (rnd.nextDouble() - 0.5) * 0.000024);
            lng = MockLocationStore.clampLng(lng + (rnd.nextDouble() - 0.5) * 0.000024);
        }
        ByteBuffer b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC);
        b.putDouble(lat);
        b.putDouble(lng);
        b.putFloat(alt);
        b.putFloat(8.0f);
        b.putFloat(5.0f);
        b.putFloat(0f);
        b.putFloat(0f);
        b.putLong(SystemClock.elapsedRealtimeNanos());
        BatteryLink.post(app, b.array());
    }

    private static void send(Context app, Location loc) {
        if (loc == null) return;
        ByteBuffer b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC);
        b.putDouble(loc.getLatitude());
        b.putDouble(loc.getLongitude());
        b.putFloat(loc.hasAltitude() ? (float) loc.getAltitude() : Float.NaN);
        b.putFloat(loc.hasAccuracy() && loc.getAccuracy() > 0 ? loc.getAccuracy() : 65f);
        b.putFloat(Build.VERSION.SDK_INT >= 26 && loc.hasVerticalAccuracy() ? loc.getVerticalAccuracyMeters() : -1f);
        boolean hasSpeed = loc.hasSpeed();
        float rawSpeed = hasSpeed ? loc.getSpeed() : -1f;
        b.putFloat(MotionAxes.filterSpeed(hasSpeed, rawSpeed));
        b.putFloat(MotionAxes.filterCourse(loc.hasBearing(), loc.hasBearing() ? loc.getBearing() : -1f,
                hasSpeed, rawSpeed));
        b.putLong(loc.getElapsedRealtimeNanos());
        BatteryLink.post(app, b.array());
    }
}
