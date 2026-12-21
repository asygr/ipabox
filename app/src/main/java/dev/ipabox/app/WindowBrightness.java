// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.Window;
import android.view.WindowManager;

/** Overrides only the panel's own window brightness. No WRITE_SETTINGS or global changes. */
public final class WindowBrightness {
    public static final String GUEST = "windowBrightnessGuest";
    private static final String KEY = "windowBrightness";
    private static final String FOLLOW = "windowBrightnessFollowSystem";

    private WindowBrightness() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE);
    }

    public static boolean followsSystem(Context c) {
        SharedPreferences p = prefs(c);
        return p.getBoolean(FOLLOW, !p.contains(KEY));
    }

    public static void setFollowSystem(Context c, boolean follow) {
        prefs(c).edit().putBoolean(FOLLOW, follow).apply();
    }

    public static int getCustomBrightness(Context c) {
        return Math.max(0, Math.min(100, prefs(c).getInt(KEY, 50)));
    }

    public static void setCustomBrightness(Context c, int percent) {
        int clamped = Math.max(0, Math.min(100, percent));
        prefs(c).edit().putInt(KEY, clamped).apply();
    }

    public static boolean isGuestBrightnessEnabled(Context c) {
        return prefs(c).getBoolean(GUEST, false);
    }

    public static void setGuestBrightnessEnabled(Context c, boolean enabled) {
        prefs(c).edit().putBoolean(GUEST, enabled).apply();
    }

    static void apply(Activity a, int guest) {
        if (guest >= 0 && isGuestBrightnessEnabled(a) && ContainerDevice.current(a).isPhone()) {
            set(a.getWindow(), guest);
        } else {
            apply(a);
        }
    }

    static void apply(Activity a) {
        set(a.getWindow(), followsSystem(a) ? -1 : getCustomBrightness(a));
    }

    private static void set(Window w, int value) {
        WindowManager.LayoutParams p = w.getAttributes();
        float level = value < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                : Math.max(0.04f, value / 100f);
        if (p.screenBrightness == level) return;
        p.screenBrightness = level;
        w.setAttributes(p);
    }
}
