// SPDX-License-Identifier: GPL-3.0-or-later
package dev.ipabox.app;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.PowerManager;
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
    static final int AUTO = -1, IPHONE_14 = -2;
    static final float TALL_MAX = 5f / 2;
    // 360 pt at 3x is 1080 pixels wide: on 1080 x 2340 phones, it matches the panel's own pixels.
    static final int[] WIDTHS = {320, 346, 360, 390, 406, 460, 520};
    private final int shortSide, longSide;
    final int requestedWidth, points, quality, scale, heightPoints, width, height;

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
        this(requested, quality, saving, screenWidth, screenHeight, false);
    }

    PhoneDisplay(int requested, int quality, boolean saving, int screenWidth, int screenHeight,
                 boolean fillTall) {
        int shortSide = Math.min(screenWidth, screenHeight), longSide = Math.max(screenWidth, screenHeight);
        int valid = 390;
        int hp;
        if (requested == IPHONE_14) {
            // Some apps estimate keyboard height from a table of known screen sizes.
            // A 390 pt width alone can still be taller than the iPhone 14 (#3834).
            requestedWidth = IPHONE_14;
            hp = 844;
        } else {
            for (int w : WIDTHS) if (w == requested) valid = w;
            requestedWidth = valid;
            // Extend the iPhone layout on tall phones, up to 22.5:9 when Immersive is on.
            // Keep the stock layout on tablets, foldable inner displays, and unusually long screens.
            float ratio = shortSide > 0 ? (float) longSide / shortSide : 0f;
            if (fillTall && ratio > 21f / 9f) ratio = Math.min(ratio, TALL_MAX);
            else if (ratio < 844f / 390f || ratio > 21f / 9f) ratio = 844f / 390f;
            hp = 2 * Math.round(valid * ratio / 2f);
        }
        this.shortSide = shortSide;
        this.longSide = longSide;
        points = valid;
        this.quality = quality == AUTO || quality == 2 ? quality : 3;
        scale = this.quality == AUTO ? (saving ? 2 : 3) : this.quality;
        heightPoints = hp;
        width = points * scale;
        height = heightPoints * scale;
    }

    private PhoneDisplay(int points, int scale, int heightPoints) {
        this.shortSide = 0;
        this.longSide = 0;
        this.requestedWidth = points;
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

    static PhoneDisplay configured(Context c) {
        return preview(c, ContainerSettings.getDisplayPoints(c), ContainerSettings.getDisplayScale(c),
                ContainerSettings.isImmersiveDisplayEnabled(c));
    }

    static PhoneDisplay preview(Context c, int points, int quality) {
        return preview(c, points, quality, ContainerSettings.isImmersiveDisplayEnabled(c));
    }

    static PhoneDisplay preview(Context c, int points, int quality, boolean fillTall) {
        PowerManager pm = c.getSystemService(PowerManager.class);
        DisplayMetrics dm = screenMetrics(c);
        int shortSide = Math.min(dm.widthPixels, dm.heightPixels);
        boolean prefer2x = quality == AUTO
                && ((pm != null && pm.isPowerSaveMode())
                        || DeviceTier.preferLightDisplay(Setup.totalMemory(c), shortSide,
                                GpuHost.rememberedSmallFloor(c), DeviceTier.isMidLowCpu()));
        return new PhoneDisplay(points, quality, prefer2x, dm.widthPixels, dm.heightPixels, fillTall);
    }

    static float snapToHostRim(float y, int hostHeight, float top, float bottom, float band) {
        if (y >= hostHeight - band) return bottom;
        if (y <= band) return top;
        return y;
    }

    static int stockHeight(int points) {
        return 2 * Math.round(points * 422f / 390f);
    }

    static int maxHeight(int points) {
        return 2 * ((points * 5 + 2) / 4);
    }

    /** A rectangle in the panel's top edge is a window from this many times its width deep. The
     * drops drawn square that are known are 1.2 to 1.4 times as deep, the window 2.1 times. */
    private static final float WINDOW_DEPTH = 1.75f;

    /**
     * The camera hole in the middle of the panel's top edge as "centre,width,height" in the
     * guest's points, the centre from the top; or null: there is none, or a picture of this shape
     * does not reach the panel's top edge.
     */
    static String cameraHole(int width, int height, int scale, int navigation, int turns,
            int panelWidth, int panelHeight, float left, float top, float right, float bottom) {
        return cameraHole(width, height, scale, navigation, turns, panelWidth, panelHeight,
                left, top, right, bottom, false);
    }

    /** {@link #cameraHole(int, int, int, int, int, int, int, float, float, float, float)} of a
     * cutout whose own outline is a rectangle in the panel's top edge. */
    static String cameraHole(int width, int height, int scale, int navigation, int turns,
            int panelWidth, int panelHeight, float left, float top, float right, float bottom,
            boolean rectangle) {
        if (turns > 0) {
            return cameraHole(width, height, scale, navigation, turns - 1, panelHeight, panelWidth,
                    panelHeight - bottom, left, panelHeight - top, right, rectangle);
        }
        if (width <= 0 || height <= 0 || scale <= 0 || panelWidth <= 0 || panelHeight <= panelWidth) return null;
        int area = panelHeight - navigation;
        if (area <= 0) return null;
        float ratio = Math.min((float) panelWidth / width, (float) area / height);
        float point = scale * ratio;
        if (area - height * ratio > 2 * point || panelWidth - width * ratio > 2 * point) return null;
        float across = right - left;
        if (across <= 0) return null;
        // The camera is a circle as wide as the hole. A hole that reaches the panel's top edge
        // otherwise ends at the camera's bottom, so the camera is the round end of it: that is what
        // the rectangle Android reports and a notch both say. A cutout whose own outline is a
        // rectangle may be that as well, a drop drawn square (116 x 140 px, #5884). Only one much
        // deeper than it is wide (68 x 144 px, #5583) is a window in the edge, with its camera in
        // the middle of its depth.
        boolean window = rectangle && bottom > WINDOW_DEPTH * across;
        float cameraTop = top > 0 ? top : (window ? (bottom - across) / 2 : bottom - across);
        float cameraBottom = top > 0 ? bottom : cameraTop + across;
        float centrePt = (cameraTop + cameraBottom) / 2 / point;
        float heightPt = (cameraBottom - cameraTop) / point;
        // Reject cutouts whose padded island (max(28 pt content min, holeHeight + 4 pt)) cannot fit
        // with a 2 pt top margin below the display edge, or whose height exceeds stock 36.67 pt (#5128).
        if (cameraTop <= 0 || cameraBottom <= cameraTop || across > panelWidth * 0.3f
                || heightPt > 36.67f || Math.max(28f, heightPt + 4f) > 2f * (centrePt - 2f)
                || bottom > panelHeight * 0.08f
                || Math.abs((left + right) / 2 - panelWidth / 2f) > 2 * point) return null;
        return String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f",
                centrePt, across / point, heightPt);
    }

    /** Whether args gives the screen's size as --panel, which leaves no PhoneDisplay to know it by. */
    static boolean panel(List<String> args) {
        return scan(args).panel;
    }

    String spec() { return mode() + "@" + scale; }

    /** View pixels to drawing pixels on one axis, including a surface still at its old size. */
    static float surfaceScale(int view, int surface) {
        return view > 0 && surface > 0 && view != surface ? (float) surface / view : 1f;
    }

    private static final class Args {
        boolean panel, display;
        String spec;
    }

    private static Args scan(List<String> args) {
        Args found = new Args();
        for (int i = 0; i < args.size(); ) {
            String option = args.get(i++);
            if (option == null || !option.startsWith("-")) break;
            int width = BootStats.optionWidth(option);
            if (width == 1) continue;
            if (i + width - 1 > args.size()) {
                if ("--phone-display".equals(option)) throw new IllegalArgumentException("Invalid --phone-display");
                break;
            }
            if (width > 2) {
                i += width - 1;
                continue;
            }
            String value = args.get(i++);
            if ("--panel".equals(option)) found.panel = true;
            else if ("--phone-display".equals(option)) {
                found.display = true;
                found.spec = value;
            }
        }
        return found;
    }

    /** Whether args carries a real --phone-display option before the guest executable (#3734). */
    static boolean overrides(List<String> args) {
        return scan(args).display;
    }

    PhoneDisplay effective(List<String> args) {
        Args found = scan(args);
        if (!found.display) {
            if (found.panel && (quality == AUTO || (points == 390 && quality == 3))) return null;
            return standard() ? null : this;
        }
        PhoneDisplay asked = found.spec != null ? parse(found.spec) : null;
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

    boolean standard() { return width == 1170 && height == 2532; }

    /** Whether the iPhone's pixels are exactly the host panel's, in portrait. */
    boolean nativeFit() { return shortSide > 0 && width == shortSide && height == longSide; }

    String mode() { return width + "x" + height; }
}
