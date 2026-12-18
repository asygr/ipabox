// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Container process lifecycle manager: boots ikernel + GPU host, tracks running status,
 * and gracefully stops gpu-host via SIGTERM so Vulkan pipeline caches flush to disk.
 */
final class Kernel {
    private static final String TAG = "IpaBox";
    private static final long HOST_EXIT_MS = 3000;
    private static volatile File lastPanelSocket;
    private static final String AVC_DECODER = "--avc-decoder";
    private static final String HEVC_DECODER = "--hevc-decoder";
    private static Process process;
    private static VideoDecoderLink video;
    private static volatile boolean bootedWithGpu;
    private static volatile boolean bootedInSafeMode;
    private static int generation;
    static volatile BootStats stats;

    enum State { NO_FIRMWARE, RUNNING, FAILED }

    private Kernel() { }

    static boolean expectedExit(int code) {
        return code == 0 || code == 143;
    }

    static File home(Context c) {
        return ContainerDevice.current(c).home(c);
    }

    static boolean hasFirmware(Context c) {
        return new File(home(c), "root/sbin/launchd").exists();
    }

    static boolean isRunning() {
        File sock = lastPanelSocket;
        return process != null ? process.isAlive() : (sock != null && panelAnswers(sock));
    }

    static boolean isRunning(Context c) {
        return process != null ? process.isAlive() : panelAnswers(c);
    }

    static boolean isGpuHostRunning() {
        if (GpuHost.isHostAlive()) return true;
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return false;
        int self = android.os.Process.myPid();
        int uid = android.os.Process.myUid();
        for (File e : entries) {
            int pid;
            try {
                pid = Integer.parseInt(e.getName());
            } catch (NumberFormatException x) {
                continue;
            }
            if (pid == self) continue;
            try {
                if (Os.stat(e.getPath()).st_uid != uid) continue;
                String exe = Os.readlink("/proc/" + pid + "/exe");
                if (exe.endsWith("/" + GpuHost.HOST)) return true;
            } catch (ErrnoException ignored) { }
        }
        return false;
    }

    static boolean isHealthy(Context c) {
        if (!isRunning(c)) return false;
        boolean expectGpu = !bootedInSafeMode && (bootedWithGpu
                || (ContainerSettings.isGpuEnabled(c)
                    && new File(c.getApplicationInfo().nativeLibraryDir, GpuHost.HOST).exists()
                    && !new File(home(c), "no-gpu").exists()));
        return !expectGpu || isGpuHostRunning();
    }

    static PhoneDisplay phoneDisplay(Context c) {
        if (!ContainerDevice.current(c).isPhone()) return null;
        return phoneDisplay(c, lines(new File(home(c), "ikernel.args")));
    }

    private static PhoneDisplay phoneDisplay(Context c, List<String> extra) {
        if (!ContainerDevice.current(c).isPhone()) return null;
        return PhoneDisplay.configured(c).effective(extra);
    }

    static synchronized State boot(Context c) {
        return boot(c, false);
    }

    static synchronized State safeBoot(Context c) throws IOException {
        if (!hasFirmware(c) || Setup.needed(c)) {
            throw new IOException(c.getString(R.string.settings_safe_mode_setup));
        }
        if (DownloadService.running() || DownloadService.installing()) {
            throw new IOException(c.getString(R.string.settings_shutdown_busy));
        }
        shutdown(c);
        return boot(c, true);
    }

    private static synchronized State boot(Context c, boolean safe) {
        if (!hasFirmware(c)) return State.NO_FIRMWARE;
        ExitReport.finish();
        NetworkLink.start(c, home(c));
        AndroidFolder.start(c);
        WifiLink.start(c);
        boolean daemonUpdateNeeded = GuestFiles.needsDaemonUpdate(c, new File(home(c), "root"));
        if (!safe && !daemonUpdateNeeded && isHealthy(c)) {
            if (video == null) video = VideoDecoderLink.reattach(home(c));
            if (ContainerSettings.isKeepAliveEnabled(c)) ContainerKeepAliveService.start(c);
            return State.RUNNING;
        }
        killAll();
        generation++;
        BootStats boot = new BootStats(android.os.SystemClock.elapsedRealtime(), DisplayLink.frames());
        stats = boot;
        BatteryLink.start(c);
        ContainerDevice device = ContainerDevice.current(c);
        File home = device.home(c);
        home.mkdirs();
        List<String> extra = safe ? java.util.Collections.emptyList() : lines(new File(home, "ikernel.args"));
        List<String> decoders = takeDecoderOptions(extra);
        if (!safe && ContainerSettings.isHwVideoDecodeEnabled(c)) {
            if (!decoders.contains(AVC_DECODER)) decoders.add(AVC_DECODER);
            if (!decoders.contains(HEVC_DECODER)) decoders.add(HEVC_DECODER);
        }
        PhoneDisplay display = null;
        if (device.isPhone()) {
            try {
                display = phoneDisplay(c, extra);
            } catch (IllegalArgumentException e) {
                Log.w(TAG, "invalid --phone-display", e);
            }
            int scale = display == null ? 3 : display.scale;
            int previous = ContainerSettings.getDisplayBootScale(c);
            if (previous != scale) {
                if (PhoneDisplay.refreshScale(new File(home, "root"), previous, scale)) {
                    ContainerSettings.setDisplayBootScale(c, scale);
                } else {
                    Log.w(TAG, "could not refresh MobileGestalt scale");
                }
            }
        }
        SafeModeNotice.forget(c);
        HomeReady.forget(c);
        OrientationLockSync.forget(c);
        ContainerBridge.clearAllPendingCommands(c);
        ContainerBridge.clearLastLaunchResult(c);
        ContainerBridge.clearForegroundState(c);
        String ikernel = c.getApplicationInfo().nativeLibraryDir + "/libikernel.so";
        File panelSocket = PanelLink.socketPath(c);
        lastPanelSocket = panelSocket;
        List<String> cmd = new ArrayList<>();
        cmd.add(ikernel);
        cmd.add("--root");
        cmd.add(new File(home, "root").getPath());
        cmd.add("--panel-port");
        cmd.add("0");
        cmd.add("--panel-socket");
        cmd.add(panelSocket.getPath());
        cmd.add("--audio-socket");
        cmd.add(AudioLink.socketPath(c).getPath());
        cmd.add("--battery-socket");
        cmd.add(BatteryLink.socketPath(c).getPath());
        cmd.add("--wifi-socket");
        cmd.add(WifiLink.socketPath(c).getPath());
        if (display != null && !extra.contains("--phone-display")) {
            cmd.add("--phone-display");
            cmd.add(display.spec());
        }
        String deviceModel = ContainerSettings.getDeviceModel(c);
        if (!safe && !device.model.equals(deviceModel)
                && !extra.contains("--device-model")) {
            cmd.add("--device-model");
            cmd.add(deviceModel);
        }
        MicLink.prepare(c, home);
        File root = new File(home, "root");
        boolean sileo = !safe && ContainerSettings.isSileoEnabled(c);
        GuestFiles.install(c, root, !safe, sileo);
        sileo = sileo && SileoBootstrap.isInstalled(root);
        boolean tweaks = sileo && ContainerSettings.isTweaksEnabled(c);
        List<String> gpu = safe ? java.util.Collections.emptyList() : GpuHost.start(c, home, display);
        bootedInSafeMode = safe;
        bootedWithGpu = !gpu.isEmpty();
        cmd.addAll(gpu);
        if (gpu.isEmpty() || gpu.contains("backboardd")) {
            cmd.add("--system-env");
            cmd.add("CA_DISABLE_ASYNCHRONOUS=1");
        }
        if (sileo && !extra.contains("--sileo")) cmd.add("--sileo");
        if (tweaks && !extra.contains("--tweaks")) cmd.add("--tweaks");
        int beforeExtra = cmd.size();
        cmd.addAll(extra);
        Locales.apply(c, new File(home, "root"));
        List<String> program = safe ? java.util.Collections.emptyList() : lines(new File(home, "ikernel.run"));
        if (program.isEmpty()) cmd.add("/sbin/launchd"); else cmd.addAll(program);
        video = VideoDecoderLink.forBoot(home, !decoders.isEmpty());
        if (video != null) cmd.addAll(beforeExtra, decoders);
        try {
            process = new ProcessBuilder(cmd)
                    .directory(home)
                    .redirectErrorStream(true)
                    .redirectOutput(new File(home, "ikernel.log"))
                    .start();
            synchronized (boot) {
                boot.launched = android.os.SystemClock.elapsedRealtime();
                boot.child = process;
                boot.gpu = bootedWithGpu;
                boot.serviceGpu = gpu.contains("--gpu-only");
            }
            ExitReport.watch(c, process);
            Log.i(TAG, "booted: " + ikernel);
            if (ContainerSettings.isKeepAliveEnabled(c)) ContainerKeepAliveService.start(c);
            return State.RUNNING;
        } catch (IOException e) {
            synchronized (boot) {
                boot.failed = true;
            }
            ExitReport.save(c, 0, 0, 0);
            closeVideo();
            Log.e(TAG, "cannot start ikernel", e);
            return State.FAILED;
        }
    }

    private static int optionWidth(String arg) {
        return "--no-qos-nice".equals(arg)
                || "--sileo".equals(arg)
                || "--tweaks".equals(arg)
                || "--avc-decoder".equals(arg)
                || "--hevc-decoder".equals(arg)
                || "--pacga-trap".equals(arg)
                ? 1
                : 2;
    }

    private static List<String> takeDecoderOptions(List<String> args) {
        List<String> requested = new ArrayList<>();
        for (int i = 0; i < args.size() && args.get(i).startsWith("-"); ) {
            if (AVC_DECODER.equals(args.get(i)) || HEVC_DECODER.equals(args.get(i))) {
                requested.add(args.remove(i));
            } else i += optionWidth(args.get(i));
        }
        return requested;
    }

    private static void closeVideo() {
        if (video != null) {
            video.close();
            video = null;
        }
    }

    static synchronized int generation() {
        return generation;
    }

    static void end(int boot) {
        synchronized (Kernel.class) {
            if (boot != generation) return;
        }
        shutdown();
    }

    static boolean started() {
        return process != null;
    }

    static boolean ended() {
        return process != null && !process.isAlive();
    }

    static String why(Context c) {
        File log = new File(home(c), "ikernel.log");
        final int tail = 64 * 1024;
        try (RandomAccessFile f = new RandomAccessFile(log, "r")) {
            long from = Math.max(0, f.length() - tail);
            f.seek(from);
            byte[] b = new byte[(int) (f.length() - from)];
            f.readFully(b);
            String[] lines = new String(b, StandardCharsets.UTF_8).split("\n");
            for (int i = lines.length - 1; i >= 0; i--) {
                String line = lines[i].trim();
                if (line.isEmpty()) continue;
                if (line.contains("guest breakpoint") || line.contains("exits, status")
                        || line.contains("panic") || line.contains("abort")) {
                    return line.length() > 200 ? line.substring(0, 200) : line;
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "cannot read the end of " + log, e);
        }
        return null;
    }

    static List<String> lines(File f) {
        List<String> args = new ArrayList<>();
        if (!f.exists()) return args;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            for (String line; (line = r.readLine()) != null; )
                if (!line.trim().isEmpty()) args.add(line.trim());
        } catch (IOException e) {
            Log.w(TAG, "cannot read " + f, e);
        }
        return args;
    }

    static synchronized void shutdown() {
        AudioLink.stopLive();
        ContainerKeepAliveService.stopRunningInstance();
        WifiLink.stop();
        VolumeSync.stop();
        AndroidFolder.stop();
        ContainerActivity.clearTrackedSessions();
        ExitReport.suppress();
        killAll();
        process = null;
        bootedWithGpu = false;
        bootedInSafeMode = false;
    }

    static synchronized void shutdown(Context c) {
        shutdown();
        SafeModeNotice.forget(c);
        HomeReady.forget(c);
        OrientationLockSync.forget(c);
        ContainerBridge.clearAllPendingCommands(c);
        ContainerBridge.clearLastLaunchResult(c);
        ContainerBridge.clearForegroundState(c);
    }

    /** Accepts a delayed package reboot only while its original guest boot still owns it. */
    static synchronized boolean restartIfCurrent(Context c, int expectedGeneration) {
        if (generation != expectedGeneration || !hasFirmware(c)) return false;
        shutdown(c);
        boot(c);
        return true;
    }

    /** Switches the active guest device profile, stopping any running container first. */
    static synchronized void switchDevice(Context c, ContainerDevice target) {
        if (target == null || target == ContainerDevice.current(c)) return;
        shutdown(c);
        ContainerActivity.finishAllTasks();
        ContainerDevice.select(c, target);
        generation++;
    }

    /** Staging directory for deferred/retried deletion of a removed iOS system root. */
    static File trash(Context c) {
        return new File(c.getFilesDir(), "deleting");
    }

    /**
     * Stops the running container and moves installed iOS system directories aside into {@link #trash}
     * so setup sees no firmware immediately; {@link #finishDeleting} then frees the disk space.
     */
    static synchronized boolean deleteSystem(Context c) {
        shutdown(c);
        ContainerActivity.finishAllTasks();
        Setup.clearDone(c);
        File home = home(c), trash = trash(c);
        trash.mkdirs();
        boolean moved = true;
        for (String name : new String[] {"root", "root.new", "firmware", "setup-by-script"}) {
            File f = new File(home, name);
            if (!f.exists()) continue;
            File to = new File(trash, name + "-" + System.nanoTime());
            if (!f.renameTo(to)) {
                Log.w(TAG, "cannot move " + f + " aside");
                moved = false;
            }
        }
        return moved;
    }

    /** Removes anything {@link #deleteSystem} moved aside, including leftovers from an interrupted delete. */
    static boolean finishDeleting(Context c) {
        File trash = trash(c);
        return !trash.exists() || FirmwareInstall.deleteTree(trash);
    }

    private static boolean panelAnswers(Context c) {
        return panelAnswers(PanelLink.socketPath(c));
    }

    private static boolean panelAnswers(File path) {
        if (path == null) return false;
        lastPanelSocket = path;
        if (!path.exists()) return false;
        if (DisplayLink.LOADED) return DisplayLink.listening(path.getPath());
        try {
            HostSocket.connect(path).close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static void killAll() {
        closeVideo();
        AudioLink.stopLive();
        long began = android.os.SystemClock.uptimeMillis();
        GpuHost.clearHostProcess();
        File[] entries = new File("/proc").listFiles();
        if (entries == null) return;
        int self = android.os.Process.myPid();
        int uid = android.os.Process.myUid();
        int mine = 0;
        List<Integer> hosts = new ArrayList<>();
        for (File e : entries) {
            int pid;
            try {
                pid = Integer.parseInt(e.getName());
            } catch (NumberFormatException x) {
                continue;
            }
            if (pid == self) continue;
            try {
                if (Os.stat(e.getPath()).st_uid != uid) continue;
            } catch (ErrnoException x) {
                continue;
            }
            ++mine;
            try {
                String exe = Os.readlink("/proc/" + pid + "/exe");
                if (exe.endsWith(" (deleted)")) {
                    exe = exe.substring(0, exe.length() - " (deleted)".length());
                }
                if (exe.endsWith("/libikernel.so")) {
                    android.os.Process.killProcess(pid);
                } else if (exe.endsWith("/" + GpuHost.HOST)) {
                    hosts.add(pid);
                } else {
                    for (String program : GpuHost.PROGRAMS)
                        if (exe.endsWith("/" + program)) android.os.Process.killProcess(pid);
                }
            } catch (ErrnoException x) {
                // ignore
            }
        }
        Log.i(TAG, "killAll: " + entries.length + " entries, " + mine + " ours, "
                + (android.os.SystemClock.uptimeMillis() - began) + " ms");
        for (int pid : hosts) {
            try {
                Os.kill(pid, OsConstants.SIGTERM);
            } catch (ErrnoException ignored) { }
        }
        long deadline = android.os.SystemClock.uptimeMillis() + HOST_EXIT_MS;
        for (int pid : hosts) {
            while (new File("/proc/" + pid).exists() && android.os.SystemClock.uptimeMillis() < deadline) {
                try {
                    Thread.sleep(50);
                } catch (InterruptedException x) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (new File("/proc/" + pid).exists()) {
                android.os.Process.killProcess(pid);
                long killDeadline = android.os.SystemClock.uptimeMillis() + 500;
                while (new File("/proc/" + pid).exists() && android.os.SystemClock.uptimeMillis() < killDeadline) {
                    try {
                        Thread.sleep(25);
                    } catch (InterruptedException x) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }
}
