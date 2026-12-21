// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.view.Window;
import android.view.WindowManager;

/** Keeps the panel window aligned with Android's system brightness. */
public final class WindowBrightness {
    private WindowBrightness() { }

    static void apply(Activity a, int guest) {
        apply(a);
    }

    static void apply(Activity a) {
        Window w = a.getWindow();
        WindowManager.LayoutParams p = w.getAttributes();
        if (p.screenBrightness == WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) return;
        p.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        w.setAttributes(p);
    }
}
