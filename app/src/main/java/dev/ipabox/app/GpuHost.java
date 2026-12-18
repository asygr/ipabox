// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.Log;
import android.view.Display;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Hardware Vulkan GPU host launcher (libgpuhost.so + libreims_vgpu.so + libreims_vgpu_compile.so)
 * using isolated IpaBox sockets, Mali-G925 / Adreno Turnip fallback, and 120 Hz options.
 */
final class GpuHost {
    private static final String TAG = "IpaBox";
    private static final String SOCKET = "@dev.ipabox.app.gpu";
    private static final String BUNDLE = "assets/gpu/reims-graphics.bundle/";
    static final String HOST = "libgpuhost.so";
    static final String[] PROGRAMS = {HOST, "libreims_vgpu_compile.so", "libipaboxrelay.so"};
    static final String TURNIP = "libvulkan_freedreno.so";
    private static final String SHIM = "libidroid_vulkan.so";
    private static final String DRIVER = "gpu-driver";
    private static final String BUNDLE_STAMP = "gpu-bundle.stamp";
    private static volatile Process hostProcess;

    private GpuHost() { }

    static boolean isHostAlive() {
        Process p = hostProcess;
        return p != null && p.isAlive();
    }

    static void clearHostProcess() {
        hostProcess = null;
    }

    static List<String> start(Context c, File home) {
        return start(c, home, null);
    }

    static List<String> start(Context c, File home, PhoneDisplay display) {
        if (!ContainerSettings.isGpuEnabled(c)) return Collections.emptyList();
        String libs = c.getApplicationInfo().nativeLibraryDir;
        File host = new File(libs, HOST);
        if (!host.exists() || new File(home, "no-gpu").exists()) return Collections.emptyList();
        File dir = new File(home, "gpu"), log = new File(home, "gpu-host.log");
        new File(dir, "tmp").mkdirs();
        try {
            File bundleDst = new File(home, "root/System/Library/Extensions/reims-graphics.bundle");
            installBundle(c, bundleDst);
            invalidateStaleCache(c, dir, host, bundleDst);
            log.delete();
            boolean timedOut = false;
            for (Attempt a : attempts(c, home)) {
                List<String> cmd = a.command(c, host);
                cmd.addAll(hostFlags(home));
                if (display != null) {
                    Collections.addAll(cmd, "--mode", display.mode());
                } else {
                    int[] panel = panel(home);
                    if (panel != null) {
                        Collections.addAll(cmd, "--mode", panel[0] + "x" + panel[1]);
                    }
                }
                if (a.probe != Probe.SERVICES) {
                    Collections.addAll(cmd, "--display", libs + "/libipaboxrelay.so");
                }
                cmd.add(SOCKET);
                long from = log.length();
                Process p = launch(cmd, dir, log, a.small);
                if (listens(p, log, from, SOCKET)) {
                    hostProcess = p;
                    Probe probe = a.effectiveProbe(ContainerDevice.current(c), home, log, from);
                    Log.i(TAG, "GPU host is up (" + a.name() + ", " + probe + ")");
                    remember(c, home, a, !timedOut);
                    if (a.probe == Probe.SERVICES) return serviceOptions(c, home);
                    List<String> o = options(c, home, a, probe);
                    if (probe == Probe.APPS) Collections.addAll(o, "--gpu-not", "backboardd");
                    return o;
                }
                if (p.isAlive()) timedOut = true;
                boolean ended = end(p);
                Log.w(TAG, "GPU host failed to start with " + a.name());
                if (!ended) break;
            }
            Log.w(TAG, "GPU host failed to start; falling back to CPU");
        } catch (IOException | InterruptedException e) {
            Log.w(TAG, "GPU host error; falling back to CPU", e);
        }
        return Collections.emptyList();
    }

    enum Probe { YES, APPS, SERVICES, NO_HOST, REFUSED }

    static Probe probe(Context c) {
        File host = new File(c.getApplicationInfo().nativeLibraryDir, HOST);
        if (!host.exists()) return Probe.NO_HOST;
        File home = Kernel.home(c);
        File dir = new File(home, "gpu"), log = new File(home, "gpu-probe.log");
        new File(dir, "tmp").mkdirs();
        log.delete();
        try {
            boolean timedOut = false;
            for (Attempt a : attempts(c, home)) {
                List<String> cmd = a.command(c, host);
                Collections.addAll(cmd, "-v", SOCKET + "-probe");
                long from = log.length();
                Process p = launch(cmd, dir, log, a.small);
                boolean up = listens(p, log, from, SOCKET + "-probe");
                if (!up && p.isAlive()) timedOut = true;
                boolean ended = end(p);
                if (up) {
                    remember(c, home, a, !timedOut);
                    return a.effectiveProbe(ContainerDevice.current(c), home, log, from);
                }
                if (!ended) break;
            }
            Log.w(TAG, "GPU probe failed (files/gpu-probe.log)");
        } catch (IOException | InterruptedException e) {
            Log.w(TAG, "GPU probe error", e);
        }
        return Probe.REFUSED;
    }

    static final class Attempt {
        final boolean turnip, small, adapt;
        final Probe probe;

        Attempt(boolean turnip, boolean small, boolean adapt, Probe probe) {
            this.turnip = turnip;
            this.small = small;
            this.adapt = adapt;
            this.probe = probe;
        }

        // A phone's adapter that bridges ordered attachment access gives the iOS
        // compositor its blends: backboardd draws with the GPU too.
        Probe effectiveProbe(ContainerDevice device, File home, File log, long from) {
            boolean full = probe == Probe.APPS && adapt && device == ContainerDevice.PHONE
                    && home != null && !new File(home, "gpu-apps-only").exists()
                    && says(log, from, "ordered attachment access bridged");
            return full ? Probe.YES : probe;
        }

        List<String> command(Context c, File host) {
            List<String> cmd = new ArrayList<>();
            cmd.add(host.getPath());
            cmd.addAll(driver(c, turnip));
            if (adapt) cmd.add("--adapt");
            return cmd;
        }

        String name() {
            return (turnip ? "Turnip" : "system driver") + (adapt ? " through the 1.3 adapter" : "");
        }

        String driverId() {
            return turnip ? "turnip" : "system";
        }

        String mode() {
            return adapt ? "adapt" : small ? "small" : "";
        }
    }

    private static List<Attempt> attempts(Context c, File home) {
        boolean shim = new File(c.getApplicationInfo().nativeLibraryDir, SHIM).isFile();
        boolean appsOnly = new File(home, "gpu-apps-only").exists();
        List<Boolean> drvs = drivers(c, home);
        List<Attempt> order = new ArrayList<>();
        for (boolean turnip : drvs) {
            order.add(new Attempt(turnip, false, false, appsOnly ? Probe.APPS : Probe.YES));
        }
        // Native Vulkan 1.3+ drivers that pass the small floor (e.g. Mali-G57/G68) run full
        // GPU composition without the adapter; Vulkan 1.1/1.2 drivers fail and fall through to --adapt.
        order.add(new Attempt(false, true, false, appsOnly ? Probe.APPS : Probe.YES));
        // Try the system driver with the 1.3 adapter on small floor before falling back to services-only.
        if (shim) order.add(new Attempt(false, true, true, Probe.APPS));
        for (boolean turnip : drvs) {
            if (turnip) order.add(new Attempt(true, true, false, Probe.SERVICES));
        }
        if (home != null) {
            promoteRemembered(order, Kernel.lines(new File(home, DRIVER)), stamp(c));
        }
        return order;
    }

    static void promoteRemembered(List<Attempt> order, List<String> record, String currentStamp) {
        if (order.isEmpty() || record.size() < 3 || !currentStamp.equals(record.get(1))) return;
        String savedDriver = record.get(0), savedMode = record.get(2);
        if (savedMode.isEmpty() || !order.get(0).driverId().equals(savedDriver)) return;
        for (int i = 1; i < order.size(); i++) {
            Attempt a = order.get(i);
            if (a.driverId().equals(savedDriver) && a.mode().equals(savedMode)) {
                order.remove(i);
                order.add(0, a);
                return;
            }
        }
    }

    static List<String> hostFlags(File home) {
        return Kernel.lines(new File(home, "gpu-host.args"));
    }

    /** Short GPU probe log summary for SetupActivity failure diagnosis. */
    static String probeDetail(Context c, Probe outcome) {
        StringBuilder detail = new StringBuilder();
        if (outcome != Probe.NO_HOST) {
            File log = new File(Kernel.home(c), "gpu-probe.log");
            try (RandomAccessFile r = new RandomAccessFile(log, "r")) {
                byte[] b = new byte[(int) Math.min(r.length(), 65536)];
                r.readFully(b);
                for (String line : new String(b, java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                    line = line.trim();
                    if (!line.contains("the device is below the runtime floor: it lacks")
                            && !line.contains("the device is below the runtime's floor: it lacks")
                            && !line.startsWith("gpu-host:")
                            && !line.startsWith("vulkan_adapt:")
                            && !line.startsWith("libidroid_vulkan:")) continue;
                    int limit = Math.min(1024, 4096 - detail.length() - (detail.length() > 0 ? 1 : 0));
                    if (limit < 2) break;
                    if (detail.length() > 0) detail.append('\n');
                    detail.append(line.length() > limit ? line.substring(0, limit - 1) + "…" : line);
                    if (detail.length() >= 4096) break;
                }
            } catch (IOException ignored) { }
        }
        return outcome.name() + "\n" + (detail.length() == 0
                ? c.getString(R.string.gpu_detail_missing) : detail.toString());
    }

    static boolean carriesTurnip(Context c) {
        File libs = new File(c.getApplicationInfo().nativeLibraryDir);
        return new File(libs, TURNIP).exists() && new File(libs, SHIM).exists();
    }

    private static boolean prefersTurnipSoc() {
        return Build.VERSION.SDK_INT >= 31 && "SM6475".equalsIgnoreCase(Build.SOC_MODEL);
    }

    /**
     * Whether RenderBox GPU rendering (RB_DISABLE_GPU=0) is enabled by default for a boot attempt:
     * requires the full Vulkan runtime floor (not small-floor or the 1.3 adapter) on the device's
     * system driver with full compositor acceleration ({@link Probe#YES}). Bundled Mesa fallbacks
     * (Turnip) and reduced-floor or apps-only modes keep RB_DISABLE_GPU=1.
     */
    static boolean supportsRenderBoxGpu(Attempt a) {
        return a != null && !a.small && !a.adapt
                && !a.turnip
                && a.probe == Probe.YES;
    }

    static boolean preferTurnip(File home, String stamp, boolean preferSoc) {
        List<String> record = home != null ? Kernel.lines(new File(home, DRIVER)) : Collections.emptyList();
        boolean stamped = record.size() >= 2 && stamp.equals(record.get(1));
        if (preferSoc && !stamped) return true;
        return stamped && "turnip".equals(record.get(0));
    }

    private static List<Boolean> drivers(Context c, File home) {
        if (!carriesTurnip(c)) {
            return Collections.singletonList(false);
        }
        int mode = ContainerSettings.getGpuDriverMode(c);
        boolean turnipFirst;
        if (mode == ContainerSettings.GPU_DRIVER_TURNIP) {
            turnipFirst = true;
        } else if (mode == ContainerSettings.GPU_DRIVER_SYSTEM) {
            turnipFirst = false;
        } else {
            turnipFirst = preferTurnip(home, stamp(c), prefersTurnipSoc());
        }
        return Arrays.asList(turnipFirst, !turnipFirst);
    }

    private static List<String> driver(Context c, boolean turnip) {
        List<String> o = new ArrayList<>();
        if (!turnip) return o;
        Collections.addAll(o, "--env", "IDROID_VULKAN_DRIVER_NAME=" + TURNIP);
        for (String env : ContainerSettings.turnipEnvArgs(c)) {
            Collections.addAll(o, "--env", env);
        }
        Collections.addAll(o, "--driver", c.getApplicationInfo().nativeLibraryDir);
        return o;
    }

    static String formatRecord(Attempt a, String stamp, boolean persistMode) {
        String mode = persistMode ? a.mode() : "";
        return a.driverId() + "\n" + stamp + "\n" + (mode.isEmpty() ? "" : mode + "\n");
    }

    private static void remember(Context c, File home, Attempt a, boolean persistMode) {
        if (home == null) return;
        String record = formatRecord(a, stamp(c), persistMode);
        try (OutputStream out = new FileOutputStream(new File(home, DRIVER))) {
            out.write(record.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "cannot record GPU driver", e);
        }
    }

    private static String stamp(Context c) {
        long installed = 0;
        try {
            installed = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            Log.w(TAG, "no package info", e);
        }
        return installed + " " + android.os.Build.FINGERPRINT;
    }

    private static boolean end(Process p) throws InterruptedException {
        p.destroy();
        if (p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) return true;
        p.destroyForcibly();
        return p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
    }

    private static Process launch(List<String> cmd, File dir, File log, boolean small) throws IOException {
        ProcessBuilder b = new ProcessBuilder(cmd)
                .directory(dir)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log));
        b.environment().put("HOME", dir.getPath());
        b.environment().put("MESA_SHADER_CACHE_MAX_SIZE", "512M");
        b.environment().put("TMPDIR", new File(dir, "tmp").getPath());
        b.environment().put(ShaderPrecompile.ENV, ShaderPrecompile.dir(dir).getPath());
        if (small) b.environment().put("M2V_SMALL_FLOOR", "1");
        return b.start();
    }

    private static boolean listens(Process p, File log, long from, String socket)
            throws InterruptedException {
        String ready = "gpu-host: listening on " + socket + "\n";
        return BootWait.await(p, 15, () -> says(log, from, ready));
    }

    private static int[] panel(File home) {
        int w = 0, h = 0;
        for (String line : Kernel.lines(new File(home, "root/System/Library/Caches/idroid/identity"))) {
            try {
                if (line.startsWith("panel_width=")) w = Integer.parseInt(line.substring(12).trim());
                else if (line.startsWith("panel_height=")) h = Integer.parseInt(line.substring(13).trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return w > 0 && h > 0 ? new int[]{w, h} : null;
    }

    private static List<String> serviceOptions(Context c, File home) {
        List<String> o = new ArrayList<>();
        Collections.addAll(o, "--gpu", SOCKET,
                "--gpu-only", "MercuryPosterExtension",
                "--gpu-only", "CollectionsPoster");
        File cameraProvider = new File(home, "root/System/Library/MediaCapture/ISP.mediacapture");
        if (ContainerSettings.isCameraEnabled(c) && cameraProvider.isFile()) {
            Collections.addAll(o, "--gpu-only", "cameracaptured");
        }
        return o;
    }

    private static List<String> options(Context c, File home, Attempt a, Probe probe) {
        boolean small = a.small;
        List<String> o = new ArrayList<>();
        Collections.addAll(o, "--gpu", SOCKET);
        // cameracaptured is off the GPU when disabled or without an ISP provider; ikernel's
        // IOKit (#1695) omits the synthetic camera so cameracaptured does not crash-loop.
        File cameraProvider = new File(home, "root/System/Library/MediaCapture/ISP.mediacapture");
        boolean capture = ContainerSettings.isCameraEnabled(c) && cameraProvider.isFile();
        if (!capture) {
            Collections.addAll(o, "--gpu-not", "cameracaptured");
        }
        String rbDisable = supportsRenderBoxGpu(a) ? "RB_DISABLE_GPU=0" : "RB_DISABLE_GPU=1";
        // Clamp vibrancy before blending into the 8-bit framebuffer.
        // Otherwise the press highlight turns a light button and its glyph white together.
        if (probe == Probe.YES) {
            Collections.addAll(o, "--system-env", "CA_VIBRANT_CLAMP_LIMIT=1");
        }
        Collections.addAll(o,
                "--system-env", "CA_DISABLE_PRECOMPILED_PIPELINES=1",
                "--system-env", "CA_DISABLE_COMPRESSED_CG_IMAGES=1",
                "--system-env", "CA_DISABLE_DETACHED=1",
                "--system-env", rbDisable,
                "--system-env", "CA_DISABLE_COMPUTE_BLUR=1",
                "--system-env", "CA_DISABLE_COMPUTE_COPY_BASE_MIP=1",
                "--system-env", "CA_DISABLE_COMPUTE_DOWNSAMPLE_BLUR=1");
        if (ContainerSettings.isDisableBackdropCompute(c)) {
            Collections.addAll(o, "--system-env", "CA_DISABLE_BACKDROP_COMPUTE=1");
        }
        // Sample at boot ignoring low_power so battery saver doesn't latch the guest at 60 Hz
        // for the entire session; PanelView caps at 60 Hz dynamically while saver is active.
        float allowed = 0;
        DisplayManager dm = c.getSystemService(DisplayManager.class);
        Display d = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (d != null) {
            float peak = android.provider.Settings.System.getFloat(c.getContentResolver(), "peak_refresh_rate", 0);
            Display.Mode cur = d.getMode();
            float active = cur != null ? cur.getRefreshRate() : 60f;
            for (Display.Mode m : d.getSupportedModes()) {
                if ((cur == null || (m.getPhysicalWidth() == cur.getPhysicalWidth()
                        && m.getPhysicalHeight() == cur.getPhysicalHeight()))
                        && (peak == 0 || m.getRefreshRate() <= peak + 1)
                        && (!small || m.getRefreshRate() <= 60 + 1)) {
                    allowed = Math.max(allowed, m.getRefreshRate());
                }
            }
            if (allowed == 0) allowed = peak == 0 ? active : Math.min(active, peak);
            if (small && allowed > 60) allowed = 60;
        }
        if (allowed <= 0) allowed = 60f;
        int limit = ContainerSettings.getRefreshMode(c);
        if (limit > 0 && allowed > limit) allowed = limit;
        if (allowed >= 10) Collections.addAll(o, "--refresh", String.valueOf(Math.round(allowed)));
        return o;
    }

    private static void installBundle(Context c, File to) throws IOException {
        File stampFile = new File(Kernel.home(c), BUNDLE_STAMP);
        String expected = GuestFiles.installStamp(c);
        if (stampFile.isFile() && new File(to, "reims-graphics").isFile()) {
            try {
                String saved = new String(readAll(stampFile), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (expected.equals(saved)) return;
            } catch (IOException ignored) { }
        }
        BundleAssets.install(new File(c.getApplicationInfo().sourceDir), BUNDLE, to, false, GuestFiles::chmod);
        try {
            File fresh = new File(stampFile.getPath() + ".new");
            try (OutputStream out = new FileOutputStream(fresh)) {
                out.write((expected + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            fresh.renameTo(stampFile);
        } catch (IOException ignored) { }
    }

    /** An APK reinstall can change all the timestamps without changing any GPU code. */
    private static void invalidateStaleCache(Context c, File dir, File host, File bundleDst) {
        File bundleBin = new File(bundleDst, "reims-graphics");
        if (!bundleBin.exists()) bundleBin = new File(bundleDst, "Contents/MacOS/reims-graphics");
        File apk = new File(c.getApplicationInfo().sourceDir);
        String fp = "v2|" + apk.getPath() + "|" + apk.length() + ":" + apk.lastModified()
                + "|" + host.length() + ":" + host.lastModified()
                + "|" + bundleBin.length() + ":" + bundleBin.lastModified()
                + "|" + Build.FINGERPRINT;
        File marker = new File(dir, ".cache-version");
        List<String> prev = Kernel.lines(marker);
        if (prev.size() == 2 && fp.equals(prev.get(0))) return;
        String key = null;
        try {
            key = GpuCacheKey.content(host, bundleBin, Build.FINGERPRINT);
        } catch (IOException e) {
            Log.w(TAG, "cannot verify GPU cache compatibility", e);
        }
        try {
            updateCaches(dir, marker, prev, fp, key);
        } catch (IOException e) {
            Log.w(TAG, "GPU cache invalidation incomplete; will retry", e);
        }
    }

    static void updateCaches(File dir, File marker, List<String> prev, String fp, String key) throws IOException {
        if (key == null || prev.size() != 2 || !key.equals(prev.get(1))) {
            // A failed cleanup must never leave a reusable key for a later rollback.
            Files.deleteIfExists(marker.toPath());
            resetCaches(dir);
            ShaderPrecompile.start(ShaderPrecompile.dir(dir));
            if (key == null) return;
        }
        try (FileOutputStream out = new FileOutputStream(marker)) {
            out.write((fp + "\n" + key + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void resetCaches(File dir) throws IOException {
        File cacheDir = new File(dir, ".cache");
        if (!Files.notExists(cacheDir.toPath(), LinkOption.NOFOLLOW_LINKS)
                && !Files.isDirectory(cacheDir.toPath(), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("invalid GPU cache directory " + cacheDir);
        deleteTree(new File(cacheDir, "reims-vgpu-rt"));
        deleteTree(new File(cacheDir, "mesa"));
    }

    private static void deleteTree(File f) throws IOException {
        if (Files.isDirectory(f.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            File[] children = f.listFiles();
            if (children == null) throw new IOException("cannot enumerate " + f);
            for (File child : children) deleteTree(child);
        }
        Files.deleteIfExists(f.toPath());
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
        return all.toByteArray();
    }

    private static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in);
        }
    }

    private static final int LOST_DEVICE_OVERLAP = 128;

    /**
     * Whether this boot's GPU's host log says the device was lost: reads incrementally from
     * offset[0] (resetting to 0 if truncated) with a small overlap so markers straddling reads
     * are still caught. Returns false without reading if the log has not grown.
     */
    static boolean lostDevice(File home, long[] offset) {
        File log = new File(home, "gpu-host.log");
        long len = log.length();
        long from = offset != null && offset.length > 0 ? offset[0] : 0;
        if (len < from) from = 0;
        if (len == from) {
            if (offset != null && offset.length > 0) offset[0] = from;
            return false;
        }
        boolean lost = saysRange(log, Math.max(0, from - LOST_DEVICE_OVERLAP), len, "(rt-device-lost)");
        if (offset != null && offset.length > 0) offset[0] = len;
        return lost;
    }

    private static boolean saysRange(File log, long from, long to, String what) {
        try (RandomAccessFile r = new RandomAccessFile(log, "r")) {
            long end = Math.min(to, r.length());
            long pos = Math.max(0, from);
            int overlap = Math.max(0, what.length() - 1);
            while (pos < end) {
                r.seek(pos);
                byte[] b = new byte[(int) Math.min(65536, end - pos)];
                r.readFully(b);
                if (new String(b, java.nio.charset.StandardCharsets.ISO_8859_1).contains(what)) {
                    return true;
                }
                if (pos + b.length >= end) break;
                pos += b.length - overlap;
            }
            return false;
        } catch (IOException e) {
            return false;
        }
    }

    private static boolean says(File log, long from, String what) {
        try (RandomAccessFile r = new RandomAccessFile(log, "r")) {
            r.seek(Math.min(from, r.length()));
            byte[] b = new byte[(int) Math.min(r.length() - r.getFilePointer(), 65536)];
            r.readFully(b);
            return new String(b, java.nio.charset.StandardCharsets.ISO_8859_1).contains(what);
        } catch (IOException e) {
            return false;
        }
    }
}
