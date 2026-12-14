// SPDX-License-Identifier: GPL-3.0-or-later
package dev.ipabox.app;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.util.DisplayMetrics;
import android.view.Display;

import java.io.File;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The phone's logical size and the pixels drawn per point, fixed for one boot.
 * Follows tall Android screens edge to edge (up to 12:5) instead of boxing to 390x844.
 */
final class PhoneDisplay {
    static final int AUTO = -1;
    static final int[] WIDTHS = {320, 346, 390, 460, 520};
    final int points, quality, scale, heightPoints, width, height;

    PhoneDisplay(int requested, int quality) {
        this(requested, quality, false);
    }

    PhoneDisplay(int requested, int quality, boolean saving) {
        this(requested, quality, saving, 0, 0);
    }

    PhoneDisplay(int requested, int quality, int screenWidth, int screenHeight) {
        this(requested, quality, false, screenWidth, screenHeight);
    }

    PhoneDisplay(int requested, int quality, boolean saving, int screenWidth, int screenHeight) {
        int valid = 390;
        for (int w : WIDTHS) if (w == requested) valid = w;
        int shortSide = Math.min(screenWidth, screenHeight), longSide = Math.max(screenWidth, screenHeight);
        int hp = stockHeight(valid);
        if (shortSide > 0) {
            // Even in points, so both backing scales have the same layout and even pixels.
            hp = 2 * Math.round(valid * ((float) longSide / shortSide) / 2f);
            hp = Math.max(stockHeight(valid), Math.min(maxHeight(valid), hp));
            // A screen within a point of the iPhone's shape (19.5:9, most phones) keeps it.
            if (hp - stockHeight(valid) <= 2) hp = stockHeight(valid);
        }
        points = valid;
        this.quality = quality == AUTO || quality == 2 ? quality : 3;
        scale = this.quality == AUTO ? (saving ? 2 : 3) : this.quality;
        heightPoints = hp;
        width = points * scale;
        height = heightPoints * scale;
    }

    private PhoneDisplay(int points, int scale, int heightPoints) {
        this.points = points;
        this.quality = scale;
        this.scale = scale;
        this.heightPoints = heightPoints;
        width = points * scale;
        height = heightPoints * scale;
    }

    @SuppressWarnings("deprecation")
    static DisplayMetrics screenMetrics(Context c) {
        DisplayMetrics dm = new DisplayMetrics();
        DisplayManager dmService = c.getSystemService(DisplayManager.class);
        Display display = dmService != null ? dmService.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (display != null) display.getRealMetrics(dm);
        else dm = c.getResources().getDisplayMetrics();
        return dm;
    }

    static PhoneDisplay forScreen(Context c) {
        DisplayMetrics dm = screenMetrics(c);
        return new PhoneDisplay(390, 3, false, dm.widthPixels, dm.heightPixels);
    }

    static int stockHeight(int points) {
        return 2 * Math.round(points * 422f / 390f);
    }

    static int maxHeight(int points) {
        return points * 6 / 5 * 2;
    }

    String spec() { return mode() + "@" + scale; }

    PhoneDisplay effective(List<String> args) {
        int i = args.lastIndexOf("--phone-display");
        if (i < 0 && args.contains("--panel") && (quality == AUTO || (points == 390 && quality == 3))) return null;
        if (i < 0) return standard() ? null : this;
        PhoneDisplay asked = i + 1 < args.size() ? parse(args.get(i + 1)) : null;
        if (asked == null) throw new IllegalArgumentException("Invalid --phone-display");
        return asked;
    }

    static PhoneDisplay parse(String spec) {
        Matcher m = Pattern.compile("([1-9]\\d{0,4})x([1-9]\\d{0,4})@([23])").matcher(spec);
        if (!m.matches()) return null;
        int w = Integer.parseInt(m.group(1)), h = Integer.parseInt(m.group(2)), s = Integer.parseInt(m.group(3));
        if (w % s != 0 || h % s != 0) return null;
        int points = w / s, hp = h / s;
        boolean offered = false;
        for (int p : WIDTHS) if (p == points) offered = true;
        if (!offered || hp % 2 != 0 || hp < stockHeight(points) || hp > maxHeight(points)) return null;
        return new PhoneDisplay(points, s, hp);
    }

    static boolean refreshScale(File root, int previous, int scale) {
        if (previous == scale) return true;
        File cache = new File(root, "private/var/containers/Shared/SystemGroup/"
                + "systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist");
        return cache.delete() || !cache.exists();
    }

    boolean standard() { return points == 390 && scale == 3 && heightPoints == stockHeight(390); }
    String mode() { return width + "x" + height; }
}
