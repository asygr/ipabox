// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Per-launch uptime telemetry for iOS app startup stages, logged to Logcat ("IpaBoxLaunch")
 * and surfaced in Settings boot diagnostics.
 */
final class LaunchMetrics {
    private static final String TAG = "IpaBoxLaunch";
    private static final int HISTORY_LIMIT = 5;

    private static Record latest;
    private static final ArrayDeque<Record> history = new ArrayDeque<>();

    private LaunchMetrics() { }

    static final class Record {
        final String bundleId;
        final String appName;
        final boolean warmContainer;
        final boolean switching;
        final long tapAtMs;
        final long activityAtMs;
        long overlayAtMs;
        long dispatchedAtMs;
        long daemonOkAtMs;
        String daemonMethod = "";
        long activeAtMs;
        long revealAtMs;
        long overlayGoneAtMs;
        long framesAtActive = -1L;
        long framesAtReveal = -1L;
        boolean fromHome;
        String outcome = "in_progress";
        private boolean archived;

        Record(String bundleId, String appName, long tapAtMs, long activityAtMs,
               boolean warmContainer, boolean switching) {
            this.bundleId = bundleId;
            this.appName = appName;
            this.tapAtMs = tapAtMs > 0L ? tapAtMs : activityAtMs;
            this.activityAtMs = activityAtMs;
            this.warmContainer = warmContainer;
            this.switching = switching;
        }

        synchronized void markOverlay(long now) {
            if (overlayAtMs == 0L) overlayAtMs = now;
        }

        synchronized void markDispatched(long now) {
            if (dispatchedAtMs == 0L) dispatchedAtMs = now;
        }

        synchronized void markDaemonOk(long now, String method) {
            if (daemonOkAtMs == 0L) {
                daemonOkAtMs = now;
                daemonMethod = method == null ? "" : method;
            }
        }

        synchronized void markActive(long now, long frames, boolean fromHomeScreen) {
            if (activeAtMs == 0L) {
                activeAtMs = now;
                framesAtActive = frames;
                fromHome = fromHomeScreen;
            }
        }

        synchronized void markReveal(long now, long frames) {
            if (revealAtMs == 0L) {
                revealAtMs = now;
                framesAtReveal = frames;
            }
        }

        synchronized void markDone(long now, String result) {
            if (archived) return;
            archived = true;
            overlayGoneAtMs = now;
            outcome = (result == null || result.isEmpty()) ? "ok" : result;
            archive(this);
            Log.i(TAG, toLogLine());
        }

        private String label() {
            return (appName != null && !appName.isEmpty()) ? appName : bundleId;
        }

        private String toLogLine() {
            return String.format(Locale.ROOT,
                    "%s [%s] warm=%d sw=%d home=%d method=%s tap->act=%dms ovl=%dms disp=%dms d2a=%dms ok=%dms actv=%dms rev=%dms gone=%dms total=%dms frames=%s",
                    label(),
                    outcome,
                    warmContainer ? 1 : 0,
                    switching ? 1 : 0,
                    fromHome ? 1 : 0,
                    daemonMethod.isEmpty() ? "-" : daemonMethod,
                    delta(tapAtMs, activityAtMs),
                    delta(activityAtMs, overlayAtMs),
                    delta(activityAtMs, dispatchedAtMs),
                    delta(dispatchedAtMs, activeAtMs),
                    delta(dispatchedAtMs, daemonOkAtMs),
                    delta(daemonOkAtMs, activeAtMs),
                    delta(activeAtMs, revealAtMs),
                    delta(revealAtMs, overlayGoneAtMs),
                    delta(tapAtMs, overlayGoneAtMs),
                    (framesAtActive >= 0L && framesAtReveal >= framesAtActive)
                            ? String.valueOf(framesAtReveal - framesAtActive) : "-");
        }
    }

    static synchronized Record start(String bundleId, String appName, long tapAtMs,
                                      boolean warmContainer, boolean switching) {
        long now = SystemClock.uptimeMillis();
        Record r = new Record(bundleId, appName, tapAtMs, now, warmContainer, switching);
        latest = r;
        return r;
    }

    private static synchronized void archive(Record done) {
        history.addFirst(done);
        while (history.size() > HISTORY_LIMIT) history.removeLast();
    }

    private static long delta(long from, long to) {
        return (from > 0L && to >= from) ? (to - from) : -1L;
    }

    private static String fmt(long from, long to) {
        long d = delta(from, to);
        return d >= 0L ? (d + " ms") : "—";
    }

    private static String slowestStage(Record r) {
        String name = "—";
        long max = -1L;
        boolean okReady = r.daemonOkAtMs > 0L && (r.activeAtMs == 0L || r.daemonOkAtMs <= r.activeAtMs);
        long[] vals = okReady ? new long[] {
                delta(r.tapAtMs, r.activityAtMs),
                delta(r.activityAtMs, r.dispatchedAtMs),
                delta(r.dispatchedAtMs, r.daemonOkAtMs),
                delta(r.daemonOkAtMs, r.activeAtMs),
                delta(r.activeAtMs, r.revealAtMs),
                delta(r.revealAtMs, r.overlayGoneAtMs),
        } : new long[] {
                delta(r.tapAtMs, r.activityAtMs),
                delta(r.activityAtMs, r.dispatchedAtMs),
                delta(r.dispatchedAtMs, r.activeAtMs),
                delta(r.activeAtMs, r.revealAtMs),
                delta(r.revealAtMs, r.overlayGoneAtMs),
        };
        String[] labels = okReady ? new String[] {
                "tap→onCreate",
                "onCreate→dispatch",
                "dispatch→daemon OK",
                "OK→ACTIVE",
                "ACTIVE→reveal",
                "reveal→gone",
        } : new String[] {
                "tap→onCreate",
                "onCreate→dispatch",
                "dispatch→ACTIVE",
                "ACTIVE→reveal",
                "reveal→gone",
        };
        for (int i = 0; i < vals.length; i++) {
            if (vals[i] > max) {
                max = vals[i];
                name = labels[i];
            }
        }
        return max >= 0L ? (name + " (" + max + " ms)") : "—";
    }

    static synchronized String formatDiagnostics() {
        Record r = latest != null ? latest : history.peekFirst();
        if (r == null) return null;
        synchronized (r) {
            StringBuilder sb = new StringBuilder();
            String mode = (r.warmContainer ? "温热" : "冷启") + (r.switching ? " · 切换" : "");
            sb.append("最近应用启动  ").append(r.label()).append(" (").append(r.outcome).append(", ").append(mode).append(")\n");
            sb.append("总耗时 (tap→gone)  ").append(fmt(r.tapAtMs, r.overlayGoneAtMs)).append('\n');
            sb.append("tap→onCreate  ").append(fmt(r.tapAtMs, r.activityAtMs))
                    .append(" · overlay  ").append(fmt(r.activityAtMs, r.overlayAtMs)).append('\n');
            sb.append("onCreate→dispatch  ").append(fmt(r.activityAtMs, r.dispatchedAtMs)).append('\n');
            sb.append("dispatch→ACTIVE  ").append(fmt(r.dispatchedAtMs, r.activeAtMs)).append('\n');
            sb.append("dispatch→OK (").append(r.daemonMethod.isEmpty() ? "—" : r.daemonMethod).append(")  ")
                    .append(fmt(r.dispatchedAtMs, r.daemonOkAtMs))
                    .append(" · OK→ACTIVE  ").append(fmt(r.daemonOkAtMs, r.activeAtMs)).append('\n');
            sb.append("ACTIVE→reveal  ").append(fmt(r.activeAtMs, r.revealAtMs))
                    .append(" (新帧 ").append((r.framesAtActive >= 0L && r.framesAtReveal >= r.framesAtActive)
                            ? String.valueOf(r.framesAtReveal - r.framesAtActive) : "—").append(")\n");
            sb.append("reveal→gone  ").append(fmt(r.revealAtMs, r.overlayGoneAtMs)).append('\n');
            sb.append("最慢阶段  ").append(slowestStage(r));
            if (history.size() > 1) {
                sb.append("\n\n历史记录");
                int idx = 0;
                for (Record h : history) {
                    if (idx++ == 0 && h == r) continue;
                    synchronized (h) {
                        sb.append("\n· ").append(h.label()).append(" [").append(h.outcome).append("] ")
                                .append(fmt(h.tapAtMs, h.overlayGoneAtMs))
                                .append(" (OK→ACTV ").append(fmt(h.daemonOkAtMs, h.activeAtMs))
                                .append(", ACTV→REV ").append(fmt(h.activeAtMs, h.revealAtMs)).append(')');
                    }
                }
            }
            return sb.toString();
        }
    }
}
