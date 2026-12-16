// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Per-app runtime overrides (orientation, fill-screen, floating bar) stored independently
 * by iOS bundle ID, falling back to container defaults when set to FOLLOW.
 */
final class AppPrefs {
    static final int FOLLOW = 0;
    static final int ORIENT_PORTRAIT = 1;
    static final int ORIENT_LANDSCAPE = 2;
    static final int TOGGLE_ON = 1;
    static final int TOGGLE_OFF = 2;

    private static final String PREFS = "ipabox_app_prefs";
    private static final String P_ORIENT = "orient:";
    private static final String P_FILL = "fill:";
    private static final String P_FLOAT = "float:";

    private AppPrefs() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static int getOrientation(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return FOLLOW;
        int v = prefs(c).getInt(P_ORIENT + bundleId, FOLLOW);
        return (v >= FOLLOW && v <= ORIENT_LANDSCAPE) ? v : FOLLOW;
    }

    static void setOrientation(Context c, String bundleId, int mode) {
        if (bundleId == null || bundleId.isEmpty()) return;
        SharedPreferences.Editor ed = prefs(c).edit();
        if (mode == FOLLOW) ed.remove(P_ORIENT + bundleId);
        else ed.putInt(P_ORIENT + bundleId, mode);
        ed.apply();
    }

    static int getFillScreen(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return FOLLOW;
        int v = prefs(c).getInt(P_FILL + bundleId, FOLLOW);
        return (v >= FOLLOW && v <= TOGGLE_OFF) ? v : FOLLOW;
    }

    static void setFillScreen(Context c, String bundleId, int mode) {
        if (bundleId == null || bundleId.isEmpty()) return;
        SharedPreferences.Editor ed = prefs(c).edit();
        if (mode == FOLLOW) ed.remove(P_FILL + bundleId);
        else ed.putInt(P_FILL + bundleId, mode);
        ed.apply();
    }

    static int getFloatingBar(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return FOLLOW;
        int v = prefs(c).getInt(P_FLOAT + bundleId, FOLLOW);
        return (v >= FOLLOW && v <= TOGGLE_OFF) ? v : FOLLOW;
    }

    static void setFloatingBar(Context c, String bundleId, int mode) {
        if (bundleId == null || bundleId.isEmpty()) return;
        SharedPreferences.Editor ed = prefs(c).edit();
        if (mode == FOLLOW) ed.remove(P_FLOAT + bundleId);
        else ed.putInt(P_FLOAT + bundleId, mode);
        ed.apply();
    }

    static boolean resolveFillScreen(Context c, String bundleId) {
        int m = getFillScreen(c, bundleId);
        if (m == TOGGLE_ON) return true;
        if (m == TOGGLE_OFF) return false;
        return ContainerSettings.isFillScreenEnabled(c);
    }

    static boolean resolveFloatingBar(Context c, String bundleId) {
        int m = getFloatingBar(c, bundleId);
        if (m == TOGGLE_ON) return true;
        if (m == TOGGLE_OFF) return false;
        return ContainerSettings.isFloatingBarEnabled(c);
    }

    static boolean hasAnyOverride(Context c, String bundleId) {
        return getOrientation(c, bundleId) != FOLLOW
                || getFillScreen(c, bundleId) != FOLLOW
                || getFloatingBar(c, bundleId) != FOLLOW;
    }

    static void clear(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty()) return;
        prefs(c).edit()
                .remove(P_ORIENT + bundleId)
                .remove(P_FILL + bundleId)
                .remove(P_FLOAT + bundleId)
                .apply();
    }
}
