// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Keep only the last unexpected exit, independent of the container Activity lifetime. */
final class ExitReport {
    private static final String KEY = "latest";
    private static Process watched; // guarded by Kernel.class
    private static long started;
    private static Context owner;

    static final class Snapshot {
        final String id;
        final String text;

        Snapshot(String id, String text) {
            this.id = id;
            this.text = text;
        }
    }

    private ExitReport() { }

    static void suppress() {
        synchronized (Kernel.class) {
            watched = null;
            owner = null;
        }
    }

    static void watch(Context context, Process child) {
        Context app = context.getApplicationContext();
        synchronized (Kernel.class) {
            owner = app;
            watched = child;
            started = SystemClock.elapsedRealtime();
        }
        Thread watcher = new Thread(() -> {
            try {
                child.waitFor();
                synchronized (Kernel.class) {
                    if (child == watched) finish();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "guest-exit");
        watcher.setDaemon(true);
        watcher.start();
    }

    // Called under Kernel.class before the next boot can truncate ikernel.log.
    static void finish() {
        Context c = owner;
        owner = null;
        Process child = watched;
        watched = null;
        if (c == null || child == null || child.isAlive()) return;
        int code = child.exitValue();
        if (!Kernel.expectedExit(code)) {
            save(c, code, (SystemClock.elapsedRealtime() - started) / 1000,
                    ExitSummary.category(Kernel.why(c)));
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("guest-exit", Context.MODE_PRIVATE);
    }

    private static String versionOf(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v != null ? v : "";
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    static synchronized void save(Context c, int code, long seconds, int category) {
        prefs(c).edit().clear()
                .putString(KEY, UUID.randomUUID().toString())
                .putString("version", versionOf(c))
                .putInt("api", Build.VERSION.SDK_INT)
                .putString("time", Instant.now().truncatedTo(ChronoUnit.MINUTES).toString())
                .putInt("code", code)
                .putLong("seconds", seconds)
                .putInt("category", category)
                .apply();
    }

    private static String format(Context c, SharedPreferences p) {
        int code = p.getInt("code", 0);
        String[] categories = c.getResources().getStringArray(R.array.exit_categories);
        int idx = p.getInt("category", 0);
        if (idx < 0 || idx >= categories.length) idx = 0;
        String detail = code == 0
                ? c.getString(R.string.exit_launch)
                : c.getString(R.string.exit_status, p.getLong("seconds", 0), code, categories[idx]);
        return "IpaBox " + p.getString("version", "")
                + " / Android API " + p.getInt("api", 0)
                + " / iOS\n" + p.getString("time", "") + "\n" + detail;
    }

    static synchronized Snapshot read(Context c) {
        SharedPreferences p = prefs(c);
        String id = p.getString(KEY, null);
        if (id == null) return null;
        return new Snapshot(id, format(c, p));
    }

    static synchronized void clear(Context c, String id) {
        if (id == null) return;
        SharedPreferences p = prefs(c);
        if (id.equals(p.getString(KEY, null))) {
            p.edit().clear().apply();
        }
    }
}
