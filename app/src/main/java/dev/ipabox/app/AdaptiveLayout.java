// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.pm.ActivityInfo;

/**
 * Responsive layout and orientation helpers for tablets and wide landscape screens.
 * Phones (smallestScreenWidthDp < 600) remain locked to portrait with unchanged layouts.
 */
final class AdaptiveLayout {
    static final int SIDEBAR_WIDTH_DP = 224;

    private AdaptiveLayout() { }

    /**
     * Returns true when the current window should show an iPadOS-style left sidebar instead of
     * a bottom tab bar (e.g. tablet landscape ~1130x760 or expanded desktop-width windows).
     */
    static boolean shouldUseSideNav(int widthDp, int heightDp) {
        return widthDp >= 720 && (widthDp >= 840 || widthDp > heightDp);
    }

    /**
     * Scales the launcher app grid column count up on wide windows while leaving phones (< 540dp)
     * strictly at their configured {@code baseColumns}.
     */
    static int adaptiveGridColumns(int baseColumns, int availableWidthDp) {
        int base = Math.max(ContainerSettings.GRID_COLUMNS_MIN,
                Math.min(ContainerSettings.GRID_COLUMNS_MAX, baseColumns));
        if (availableWidthDp < 540) return base;
        int targetCellDp = base <= 3 ? 132 : (base >= 5 ? 96 : 112);
        return Math.max(base, Math.min(8, availableWidthDp / targetCellDp));
    }

    /**
     * Allows full rotation on tablets (smallestScreenWidthDp >= 600) while keeping phones
     * locked to portrait in management/launcher activities.
     */
    static void applyActivityOrientation(Activity activity) {
        if (activity == null) return;
        activity.setRequestedOrientation(ContainerDevice.isAndroidTablet(activity)
                ? ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }
}
