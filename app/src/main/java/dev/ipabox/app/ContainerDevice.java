// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.content.res.Configuration;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Supported guest device profiles (iOS on iPhone14,7 and iPadOS on iPad14,1).
 * Phone keeps its legacy root in {@code files/}; iPad lives isolated under {@code files/pad/}.
 */
public enum ContainerDevice {
    PHONE(
            "iPhone14,7",
            "iPhone 14",
            "iPhone",
            "iOS",
            "27.2.1",
            "24B156",
            null,
            "https://updates.cdn-apple.com/2026FallFCS/c88fcdd7-5c0b-4f57-81f3-42fc081327fc/"
                    + "iPhone14,7_27.2.1_24B156_Restore.ipsw",
            11435790353L,
            new String[]{
                    "Firmware/all_flash/DeviceTree.d27ap.im4p",
                    "141-08824-252.dmg",
                    "141-09773-235.dmg.aea",
                    "141-10327-223.dmg.aea",
            },
            // The App cryptex (141-08824-252.dmg) inflates to 16777216 bytes.
            new long[]{51588L, 8965061L, 2415919104L, 8388608000L},
            new long[]{51568L, 16777216L},
            new long[]{14_487_942_246L, 6_388_701_698L, 10_000_000L, 10_000_000L, 300_000_000L},
            50_000_000_000L,
            1170f / 2532f,
            1170,
            2532
    ),
    PAD(
            "iPad14,1",
            "iPad mini (6th generation)",
            "iPad",
            "iPadOS",
            "27.2.1",
            "24B156",
            "pad",
            "https://updates.cdn-apple.com/2026FallFCS/3817acb0-03ca-45b0-9e74-e37622c5d7a6/"
                    + "iPad_Fall_2021_27.2.1_24B156_Restore.ipsw",
            11076975641L,
            new String[]{
                    "Firmware/all_flash/DeviceTree.j310ap.im4p",
                    "141-08824-252.dmg",
                    "141-09336-234.dmg.aea",
                    "141-10472-224.dmg.aea",
            },
            // The App cryptex is the phone's image, stored in 8965061 bytes here too.
            new long[]{40094L, 8965061L, 2415919104L, 8053063680L},
            new long[]{40079L, 16777216L},
            new long[]{14_487_942_246L, 6_388_701_698L, 10_000_000L, 10_000_000L, 300_000_000L},
            50_000_000_000L,
            1488f / 2266f,
            1488,
            2266
    );

    public final String model;
    public final String name;
    public final String kind;
    public final String system;
    public final String version;
    public final String build;
    private final String subdir;
    final String ipswUrl;
    final long ipswSize;
    final String[] members;
    final long[] sizes;
    /** Expected on-disk lengths after inflating compressed members (fwprep checks uncompressed tree). */
    final long[] fileSizes;
    final long[] installWeights;
    public final long storageNeeded;
    public final float aspect;
    public final int defaultWidth;
    public final int defaultHeight;

    private static final String SELECTION_FILE = "device";
    private static ContainerDevice cachedCurrent;

    ContainerDevice(
            String model,
            String name,
            String kind,
            String system,
            String version,
            String build,
            String subdir,
            String ipswUrl,
            long ipswSize,
            String[] members,
            long[] sizes,
            long[] inflated,
            long[] installWeights,
            long storageNeeded,
            float aspect,
            int defaultWidth,
            int defaultHeight
    ) {
        this.model = model;
        this.name = name;
        this.kind = kind;
        this.system = system;
        this.version = version;
        this.build = build;
        this.subdir = subdir;
        this.ipswUrl = ipswUrl;
        this.ipswSize = ipswSize;
        this.members = members;
        this.sizes = sizes;
        this.fileSizes = sizes.clone();
        System.arraycopy(inflated, 0, this.fileSizes, 0, inflated.length);
        this.installWeights = installWeights;
        this.storageNeeded = storageNeeded;
        this.aspect = aspect;
        this.defaultWidth = defaultWidth;
        this.defaultHeight = defaultHeight;
    }

    public static synchronized ContainerDevice current(Context c) {
        if (cachedCurrent != null) return cachedCurrent;
        File f = new File(c.getApplicationContext().getFilesDir(), SELECTION_FILE);
        ContainerDevice found = PHONE;
        if (f.isFile()) {
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[64];
                int n = in.read(buf);
                if (n > 0) {
                    String s = new String(buf, 0, n, StandardCharsets.UTF_8).trim();
                    if (PAD.model.equals(s)) found = PAD;
                }
            } catch (IOException ignored) { }
        }
        cachedCurrent = found;
        return found;
    }

    public static boolean hasExplicitSelection(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), SELECTION_FILE).isFile()
                || PHONE.isInstalled(c);
    }

    public static boolean isAndroidTablet(Context c) {
        Configuration cfg = c.getResources().getConfiguration();
        return cfg.smallestScreenWidthDp >= 600;
    }

    public static ContainerDevice recommended(Context c) {
        return isAndroidTablet(c) ? PAD : PHONE;
    }

    public static synchronized void select(Context c, ContainerDevice d) {
        if (d == null) d = PHONE;
        File base = c.getApplicationContext().getFilesDir();
        base.mkdirs();
        File target = new File(base, SELECTION_FILE);
        File tmp = new File(base, SELECTION_FILE + ".new");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write((d.model + "\n").getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
            tmp.renameTo(target);
        } catch (IOException ignored) {
            tmp.delete();
        }
        cachedCurrent = d;
    }

    public File home(Context c) {
        File base = c.getApplicationContext().getFilesDir();
        if (subdir == null) return base;
        File dir = new File(base, subdir);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public boolean isInstalled(Context c) {
        return new File(home(c), "root/sbin/launchd").exists();
    }

    public boolean isPhone() {
        return this == PHONE;
    }

    public boolean isPad() {
        return this == PAD;
    }

    /** {@link PhoneDisplay#cameraHole} of this phone, for a picture that begins at the panel's top. */
    @SuppressWarnings("deprecation")
    static String cameraHole(Context c, PhoneDisplay display) {
        if (android.os.Build.VERSION.SDK_INT < 29) return null;
        android.hardware.display.DisplayManager dm =
                c.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display d = dm == null ? null : dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
        android.view.DisplayCutout cutout = d == null ? null : d.getCutout();
        if (cutout == null) return null;
        java.util.List<android.graphics.Rect> rects = cutout.getBoundingRects();
        if (rects.size() != 1) return null;
        android.graphics.Point real = new android.graphics.Point();
        d.getRealSize(real);
        if (real.x <= 0 || real.y <= 0) return null;
        android.graphics.RectF hole = new android.graphics.RectF();
        // The rectangles go up to the edge; only the path has the hole's own outline.
        // Rasterize through Region so standalone leading move-to anchors (e.g. "M 0,0 M ..."
        // in OEM cutoutSpec strings) do not pull hole.top down to 0 in Path.computeBounds().
        android.graphics.Path outline = android.os.Build.VERSION.SDK_INT >= 31 ? cutout.getCutoutPath() : null;
        // A rectangle in the edge can be a window the camera sits in the middle of; any other
        // outline, and the rectangles Android reports, end at the camera (#5583).
        boolean rectangle = false;
        if (outline != null) {
            android.graphics.Region region = new android.graphics.Region();
            if (region.setPath(outline, new android.graphics.Region(0, 0, real.x, real.y))) {
                hole.set(region.getBounds());
                rectangle = region.isRect();
            } else {
                hole.set(rects.get(0));
            }
        } else {
            hole.set(rects.get(0));
        }
        int width = display == null ? 1170 : display.width;
        int height = display == null ? 2532 : display.height;
        int scale = display == null ? 3 : display.scale;
        return PhoneDisplay.cameraHole(width, height, scale, 0, d.getRotation(),
                real.x, real.y, hole.left, hole.top, hole.right, hole.bottom, rectangle);
    }

    public long downloadTotal() {
        long t = 0;
        for (long s : sizes) t += s;
        return t;
    }

    public long installTotal() {
        long t = 0;
        for (long w : installWeights) t += w;
        return t;
    }

    public long storageNeededLocal() {
        return storageNeeded - downloadTotal();
    }

    public String deviceTreeName() {
        String dt = members[0];
        return dt.substring(dt.lastIndexOf('/') + 1);
    }

    public String prefsSuffix() {
        return this == PAD ? "_pad" : "";
    }
}
