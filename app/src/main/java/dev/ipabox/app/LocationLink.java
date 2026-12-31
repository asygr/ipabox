// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.location.LocationRequest;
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
    private static final long CARPLAY_INTERVAL_MS = 1000;
    private static final long HIGH_ACCURACY_HOLD_NS = 3_000_000_000L;
    private static final float HIGH_ACCURACY_MAX_M = 25f;
    private static final float COARSE_REJECT_MIN_M = 60f;
    private static final long MOCK_INTERVAL_MS = 1000;
    private static final String ASKED = "location-asked";

    static final int DEMAND_OFF = 0;
    static final int DEMAND_BALANCED = 1;
    static final int DEMAND_HIGH = 2;

    private static Context activeApp;
    private static LocationListener listener;
    private static boolean carPlayNavActive;
    private static boolean highAccuracyActive;
    private static long lastPreciseFixNs;
    private static boolean foregroundActive;
    private static int demandLevel;
    private static PanelLink demandOwner;
    private static Handler mockHandler;
    private static Runnable mockTicker;
    /** The latest window to want fixes (stopFor): one closing after it must not stop them. */
    private static java.lang.ref.WeakReference<Context> owner;

    private LocationLink() {}

    static long clampFixTimeNs(long fixTimeNs, long nowNs) {
        return (nowNs > 0 && fixTimeNs > nowNs) ? nowNs : fixTimeNs;
    }

    static boolean isValidAccuracy(boolean hasAccuracy, float accuracyM) {
        return hasAccuracy && Float.isFinite(accuracyM) && accuracyM > 0f;
    }

    static float filterAltitude(boolean hasAltitude, double altitudeM) {
        if (!hasAltitude || !Double.isFinite(altitudeM)) return Float.NaN;
        float f = (float) altitudeM;
        return Float.isFinite(f) ? f : Float.NaN;
    }

    static float filterVerticalAccuracy(boolean hasVerticalAccuracy, float verticalAccuracyM) {
        return (hasVerticalAccuracy && Float.isFinite(verticalAccuracyM) && verticalAccuracyM >= 0f)
                ? verticalAccuracyM : -1f;
    }

    static boolean shouldAcceptFix(boolean hasAccuracy, float accuracyM, long fixTimeNs, long lastHighAccNs) {
        if (lastHighAccNs <= 0 || fixTimeNs <= 0) return true;
        if (fixTimeNs < lastHighAccNs) return false;
        if (fixTimeNs - lastHighAccNs > HIGH_ACCURACY_HOLD_NS) return true;
        return isValidAccuracy(hasAccuracy, accuracyM) && accuracyM <= COARSE_REJECT_MIN_M;
    }

    private static boolean carPlayNavigationActive(Context c) {
        return ContainerDevice.current(c).isPhone() && CarPlay.route() != null;
    }

    static boolean ask(Activity a) {
        if (MockLocationStore.isEnabled(a) || granted(a)) return false;
        android.content.SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (prefs.getBoolean(ASKED, false)) return false;
        prefs.edit().putBoolean(ASKED, true).apply();
        a.requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, REQUEST);
        return true;
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void start(Context c) {
        owner = new java.lang.ref.WeakReference<>(c);
        foregroundActive = true;
        activeApp = c.getApplicationContext();
        reconcileLocked(true, null);
    }

    /**
     * Binds location demand ownership to the newly connected PanelLink so neither late positive
     * messages nor cleanup from a retired reader can interfere with the replacement connection.
     */
    static synchronized void attach(Context c, PanelLink owner) {
        // An old reader can finish connecting after its replacement. Check the volatile
        // stop flag here, under the same lock as the handover.
        if (owner.stopped() || demandOwner == owner) return;
        if (c != null && activeApp == null) activeApp = c.getApplicationContext();
        demandOwner = owner;
        if (demandLevel != DEMAND_OFF) {
            demandLevel = DEMAND_OFF;
            reconcileLocked(true, null);
        }
    }

    /**
     * Called when the guest reports its location demand tier (0 off, 1 balanced, 2 high).
     * Only the current owner may update demand. Its final cleanup can still turn it off.
     */
    static synchronized void setDemand(Context c, PanelLink owner, int level) {
        if (owner != demandOwner || (level > DEMAND_OFF && owner.stopped())) return;
        if (c != null && activeApp == null) activeApp = c.getApplicationContext();
        int clamped = level <= 0 ? DEMAND_OFF : (level >= DEMAND_HIGH ? DEMAND_HIGH : DEMAND_BALANCED);
        if (demandLevel == clamped) return;
        demandLevel = clamped;
        reconcileLocked(true, null);
    }

    private static void reconcileLocked(boolean resetFilter, Location fix) {
        Context app = activeApp;
        if (app == null) return;
        if (foregroundActive && MockLocationStore.isEnabled(app)) {
            stopReal(app);
            startMockTicker(app);
            return;
        }
        stopMockTicker();
        boolean carPlayNav = carPlayNavigationActive(app);
        boolean wantReal = foregroundActive && !MockLocationStore.isEnabled(app)
                && (demandLevel != DEMAND_OFF || carPlayNav) && granted(app);
        if (!wantReal) {
            stopReal(app);
            return;
        }
        // A fix from the current listener can be the first sign of a route change.
        // Accept it while demand and permission still hold, before replacing providers.
        if (fix != null) sendLocked(app, fix);
        boolean wantHigh = carPlayNav || demandLevel >= DEMAND_HIGH;
        if (listener == null) {
            startReal(app, carPlayNav, wantHigh, resetFilter);
        } else if (carPlayNav != carPlayNavActive || wantHigh != highAccuracyActive) {
            removeUpdatesLocked(app, false);
            startReal(app, carPlayNav, wantHigh, false);
        }
    }

    private static void removeUpdatesLocked(Context app, boolean resetFilter) {
        if (listener == null) return;
        LocationManager lm = app.getSystemService(LocationManager.class);
        if (lm != null) lm.removeUpdates(listener);
        listener = null;
        carPlayNavActive = false;
        highAccuracyActive = false;
        if (resetFilter) lastPreciseFixNs = 0;
    }

    private static void startReal(Context app, boolean carPlayNav, boolean highAccuracy, boolean resetFilter) {
        if (listener != null || !granted(app)) return;
        LocationManager lm = app.getSystemService(LocationManager.class);
        if (lm == null) return;
        if (resetFilter) lastPreciseFixNs = 0;
        LocationListener l = new LocationListener() {
            @Override
            public void onLocationChanged(Location loc) {
                onFix(this, loc);
            }

            @Override
            public void onStatusChanged(String provider, int status, Bundle extras) {}

            @Override
            public void onProviderEnabled(String provider) {}

            @Override
            public void onProviderDisabled(String provider) {}
        };
        boolean fine = app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
        boolean hasFused = Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER);
        java.util.List<String> available = lm.getAllProviders();
        boolean any = false;
        boolean fusedOk = false;
        long intervalMs = carPlayNav ? CARPLAY_INTERVAL_MS : REAL_INTERVAL_MS;
        float minDistM = carPlayNav ? 0f : REAL_MIN_DISTANCE_M;
        Location best = null;
        String[][] passes = carPlayNav
                ? new String[][] {
                    hasFused
                            ? (fine
                                    ? new String[] {LocationManager.GPS_PROVIDER, LocationManager.FUSED_PROVIDER}
                                    : new String[] {LocationManager.FUSED_PROVIDER})
                            : LocationProviders.direct(fine, Build.VERSION.SDK_INT),
                    hasFused
                            ? (fine
                                    ? new String[] {LocationManager.NETWORK_PROVIDER}
                                    : LocationProviders.direct(false, Build.VERSION.SDK_INT))
                            : new String[0],
                }
                : new String[][] {
                    LocationProviders.primary(hasFused, fine, Build.VERSION.SDK_INT),
                    LocationProviders.fallback(hasFused, fine, Build.VERSION.SDK_INT),
                };
        for (int pass = 0; pass < passes.length; pass++) {
            String[] providers = passes[pass];
            boolean runCarPlayFallback = pass > 0 && carPlayNav && hasFused && fine && !fusedOk;
            if ((any && !runCarPlayFallback) || providers.length == 0) continue;
            for (String p : providers) {
                if (available == null || !available.contains(p)) continue;
                try {
                    if (Build.VERSION.SDK_INT >= 31) {
                        int quality = (highAccuracy && fine)
                                ? LocationRequest.QUALITY_HIGH_ACCURACY
                                : LocationRequest.QUALITY_BALANCED_POWER_ACCURACY;
                        LocationRequest req = new LocationRequest.Builder(intervalMs)
                                .setMinUpdateIntervalMillis(intervalMs)
                                .setMinUpdateDistanceMeters(minDistM)
                                .setQuality(quality)
                                .build();
                        lm.requestLocationUpdates(p, req, app.getMainExecutor(), l);
                    } else {
                        lm.requestLocationUpdates(p, intervalMs, minDistM, l, Looper.getMainLooper());
                    }
                    any = true;
                    if (LocationManager.FUSED_PROVIDER.equals(p)) fusedOk = true;
                    if (resetFilter) {
                        Location known = lm.getLastKnownLocation(p);
                        if (known != null && (best == null || known.getElapsedRealtimeNanos() > best.getElapsedRealtimeNanos()))
                            best = known;
                    }
                } catch (SecurityException | IllegalArgumentException e) {
                    Log.w(TAG, "no location updates from " + p, e);
                }
            }
        }
        if (best != null) sendLocked(app, best);
        if (any) {
            activeApp = app;
            listener = l;
            carPlayNavActive = carPlayNav;
            highAccuracyActive = highAccuracy;
        }
    }

    static synchronized void onCarPlayRouteChanged() {
        reconcileLocked(false, null);
    }

    private static synchronized void onFix(LocationListener current, Location loc) {
        if (listener == current) reconcileLocked(false, loc);
    }

    private static void stopReal(Context app) {
        removeUpdatesLocked(app, true);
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

    static synchronized void stopFor(Context c) {
        Context o = owner == null ? null : owner.get();
        if (o != null && o != c) return;
        stop(c);
    }

    static synchronized void stop(Context c) {
        owner = null;
        foregroundActive = false;
        stopReal(c.getApplicationContext());
        stopMockTicker();
    }

    public static synchronized void refresh(Context c) {
        activeApp = c.getApplicationContext();
        if (MockLocationStore.isEnabled(activeApp)) {
            stopReal(activeApp);
            sendMock(activeApp);
            if (foregroundActive) {
                startMockTicker(activeApp);
            }
        } else {
            stopMockTicker();
            reconcileLocked(true, null);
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

    private static void sendLocked(Context app, Location loc) {
        if (loc == null) return;
        long fixNs = clampFixTimeNs(loc.getElapsedRealtimeNanos(), SystemClock.elapsedRealtimeNanos());
        boolean rawHasAcc = loc.hasAccuracy();
        float rawAcc = rawHasAcc ? loc.getAccuracy() : 0f;
        boolean hasAcc = isValidAccuracy(rawHasAcc, rawAcc);
        float acc = hasAcc ? rawAcc : 65f;
        if (!shouldAcceptFix(hasAcc, acc, fixNs, lastPreciseFixNs)) return;
        if (hasAcc && acc <= HIGH_ACCURACY_MAX_M && fixNs > lastPreciseFixNs) {
            lastPreciseFixNs = fixNs;
        }
        ByteBuffer b = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC);
        b.putDouble(loc.getLatitude());
        b.putDouble(loc.getLongitude());
        boolean hasAlt = loc.hasAltitude();
        b.putFloat(filterAltitude(hasAlt, hasAlt ? loc.getAltitude() : Double.NaN));
        b.putFloat(acc);
        boolean hasVertAcc = Build.VERSION.SDK_INT >= 26 && loc.hasVerticalAccuracy();
        b.putFloat(filterVerticalAccuracy(hasVertAcc, hasVertAcc ? loc.getVerticalAccuracyMeters() : -1f));
        boolean hasSpeed = loc.hasSpeed();
        float rawSpeed = hasSpeed ? loc.getSpeed() : -1f;
        b.putFloat(MotionAxes.filterSpeed(hasSpeed, rawSpeed));
        b.putFloat(MotionAxes.filterCourse(loc.hasBearing(), loc.hasBearing() ? loc.getBearing() : -1f,
                hasSpeed, rawSpeed));
        b.putLong(fixNs);
        BatteryLink.post(app, b.array());
    }
}
