// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.FileTime;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Bundles container, GPU host, setup, and logcat diagnostics into a ZIP file.
 */
final class LogShare {
    private static final long LOG_TAIL = 16L << 20, LOGCAT_TAIL = 4L << 20, CRASH_TAIL = 1L << 20;
    private static final long IKERNEL_HEAD = 16L << 20, IKERNEL_TAIL = 32L << 20;
    private static final int CRASH_REPORTS = 30;
    static final String LOST_GPU = "gpu-host.lost.log";
    private static final String[] LOGS = {
        "ikernel.log", "ikernel.log.prev", "gpu-host.log", "gpu-host.log.prev", LOST_GPU,
        "gpu-probe.log", "fwprep.log", "fwprep-job.log", "fwprep-perms.log",
        "fwprep-registry.log", "fwprep-camera.log", "fwprep-locale.log",
        "store.log", "store-fetch.log", "store-names.log",
    };
    private static final String[] SETTINGS = {"ikernel.args", "ikernel.run", "gpu-host.args", "gpu-driver"};
    private static final String[] CRASH_DIRS = {
        "root/private/var/mobile/Library/Logs/CrashReporter", "root/private/var/root/Library/Logs/CrashReporter",
    };

    private LogShare() { }

    static File collect(Context c) throws IOException {
        return archive(LogProvider.dir(c), out -> {
            File home = Kernel.home(c);
            text(out, "device.txt", "Collected " + new Date() + "\n\n" + SettingsActivity.device(c)
                    + ThermalSnapshot.describe(new File("/sys"), thermalStatus(c)) + "\n"
                    + "- Saved IPv4 default route: " + NetworkSummary.ipv4(new File(home, "network-v4"))
                    + "\n- GPU driver: " + GpuHost.driverSummary(c, home)
                    + ExitReport.archiveDetail(c, ExitReport.guestSystem(c))
                    + "\n\n" + listing(home));
            String threadsSnapshot = captureRuntimeSnapshot();
            text(out, "threads-snapshot.txt", threadsSnapshot);
            for (String name : LOGS) {
                File f = new File(home, name);
                if ("ikernel.log".equals(name)) ends(out, name, f, IKERNEL_HEAD, IKERNEL_TAIL);
                else tail(out, name, f, LOG_TAIL);
            }
            for (String name : SETTINGS) tail(out, name, new File(home, name), LOG_TAIL);
            tail(out, "ipabox-daemon.log", new File(home, "root/private/var/mobile/Media/IpaBoxControl/.daemon.log"), CRASH_TAIL);
            tail(out, "ipa-register.log", new File(home, "root/private/var/tmp/ipa-register.log"), 64 << 10);
            tail(out, "ipa-board.log", new File(home, "root/private/var/tmp/ipa-board.log"), 128 << 10);
            tail(out, "last-launch.txt", new File(home, "root/private/var/mobile/Media/IpaBoxControl/.last-launch"), 4096);
            tail(out, "foreground.txt", new File(home, "root/private/var/mobile/Media/IpaBoxControl/.foreground"), 4096);
            logcat(out);
            for (String d : CRASH_DIRS) crashReports(out, new File(home, d));
        });
    }

    private static final long SNAPSHOT_WINDOW_MS = 250L;
    private static final long DUMP_WAIT_MS = 1500L;
    private static final int SIGPWR = 30;
    private static final int MAX_EXEC_MAP_LINES = 256;
    private static final int SNAPSHOT_TOP_THREADS = 30;
    private static final int SNAPSHOT_MAX_THREADS_PER_PROC = 96;

    private static final class ProcStat {
        char state = '?';
        long ticks = -1L;
        int cpu = -1;
    }

    private static final class ThreadSnap {
        int pid;
        int tid;
        String procLabel;
        String comm;
        char state = '?';
        long ticks1 = -1L;
        long ticks2 = -1L;
        long delta = 0L;
        int cpu = -1;
        String wchan = "-";
    }

    private static final class ProcSnap {
        int pid;
        String kind;
        String comm;
        String cmdline;
        char state = '?';
        long deltaTicks = 0L;
        boolean hasNonSleeping = false;
        final List<ThreadSnap> threads = new ArrayList<>();
    }

    private static String captureRuntimeSnapshot() {
        StringBuilder sb = new StringBuilder(8192);
        int myUid = android.os.Process.myUid();
        int myPid = android.os.Process.myPid();
        long startMs = SystemClock.elapsedRealtime();
        List<ProcSnap> procs = new ArrayList<>();
        List<Integer> gpuHostPids = new ArrayList<>();
        List<Integer> backboardPids = new ArrayList<>();
        String[] entries = null;
        try {
            entries = new File("/proc").list();
        } catch (RuntimeException ignored) {
            // /proc listing unavailable.
        }
        if (entries != null) {
            for (String entry : entries) {
                int pid = parsePositiveInt(entry);
                if (pid <= 0) continue;
                String dir = "/proc/" + entry;
                try {
                    if (Os.stat(dir).st_uid != myUid) continue;
                    String exe = null;
                    try {
                        exe = Os.readlink(dir + "/exe");
                    } catch (ErrnoException | RuntimeException ignored) {
                        // Ignore processes whose exe link is unreadable.
                    }
                    boolean isGpuHost = exe != null && exe.contains("/libgpuhost.so");
                    boolean isKernel = exe != null && exe.contains("/libikernel.so");
                    if (!isGpuHost && !isKernel && pid != myPid) continue;

                    ProcSnap ps = new ProcSnap();
                    ps.pid = pid;
                    ps.kind = isGpuHost ? "gpu-host" : (isKernel ? "ikernel" : "app");
                    ps.comm = safeReadLine(new File(dir, "comm"), 128);
                    if (ps.comm == null || ps.comm.isEmpty()) ps.comm = "?";
                    ps.cmdline = safeReadCmdline(new File(dir, "cmdline"), 160);
                    ProcStat pstat = parseProcStat(safeReadText(new File(dir, "stat"), 1024));
                    if (pstat != null) ps.state = pstat.state;

                    String procLabel = shortProcLabel(ps);
                    String[] tids = new File(dir, "task").list();
                    if (tids != null) {
                        for (String tidStr : tids) {
                            int tid = parsePositiveInt(tidStr);
                            if (tid <= 0) continue;
                            File tdir = new File(dir + "/task/" + tidStr);
                            ProcStat tstat = parseProcStat(safeReadText(new File(tdir, "stat"), 1024));
                            if (tstat == null) continue;
                            ThreadSnap ts = new ThreadSnap();
                            ts.pid = pid;
                            ts.tid = tid;
                            ts.procLabel = procLabel;
                            String tcomm = safeReadLine(new File(tdir, "comm"), 64);
                            ts.comm = (tcomm != null && !tcomm.isEmpty()) ? tcomm : "?";
                            ts.state = tstat.state;
                            ts.ticks1 = tstat.ticks;
                            ts.ticks2 = tstat.ticks;
                            ts.cpu = tstat.cpu;
                            String w = safeReadLine(new File(tdir, "wchan"), 96);
                            ts.wchan = (w != null && !w.isEmpty()) ? w : "-";
                            ps.threads.add(ts);
                        }
                    }
                    procs.add(ps);
                    if (isGpuHost) gpuHostPids.add(pid);
                    if (isKernel && "backboardd".equals(ps.comm)) backboardPids.add(pid);
                } catch (ErrnoException | RuntimeException ignored) {
                    // Process exited or restricted concurrently.
                }
            }
        }

        if (!procs.isEmpty()) {
            SystemClock.sleep(SNAPSHOT_WINDOW_MS);
        }
        long elapsedMs = Math.max(0L, SystemClock.elapsedRealtime() - startMs);

        List<ThreadSnap> allThreads = new ArrayList<>();
        for (ProcSnap ps : procs) {
            Map<Integer, ThreadSnap> byTid = new HashMap<>(ps.threads.size() * 2 + 1);
            for (ThreadSnap ts : ps.threads) {
                byTid.put(ts.tid, ts);
            }
            String taskPath = "/proc/" + ps.pid + "/task";
            String[] tids = null;
            try {
                tids = new File(taskPath).list();
            } catch (RuntimeException ignored) {
                // Process exited during window.
            }
            if (tids != null) {
                for (String tidStr : tids) {
                    int tid = parsePositiveInt(tidStr);
                    ThreadSnap ts = byTid.get(tid);
                    if (ts == null) continue;
                    File tdir = new File(taskPath + "/" + tidStr);
                    ProcStat tstat = parseProcStat(safeReadText(new File(tdir, "stat"), 1024));
                    if (tstat != null) {
                        ts.state = tstat.state;
                        ts.ticks2 = tstat.ticks;
                        ts.cpu = tstat.cpu;
                        if (ts.ticks1 >= 0L && ts.ticks2 >= ts.ticks1) {
                            ts.delta = ts.ticks2 - ts.ticks1;
                        }
                    }
                    String w = safeReadLine(new File(tdir, "wchan"), 96);
                    if (w != null && !w.isEmpty()) ts.wchan = w;
                }
            }
            ps.deltaTicks = 0L;
            ps.hasNonSleeping = false;
            for (ThreadSnap ts : ps.threads) {
                ps.deltaTicks += ts.delta;
                if (isInterestingState(ts.state)) ps.hasNonSleeping = true;
                allThreads.add(ts);
            }
        }

        // Send dump signals after the CPU sampling window so dump overhead does not skew dTicks.
        List<String> gpuUsr1Results = new ArrayList<>();
        List<String> gpuUsr2Results = new ArrayList<>();
        for (int gpid : gpuHostPids) {
            try {
                Os.kill(gpid, OsConstants.SIGUSR1);
                gpuUsr1Results.add(gpid + ":ok");
            } catch (ErrnoException | RuntimeException e) {
                gpuUsr1Results.add(gpid + ":err(" + e.getMessage() + ")");
            }
            try {
                Os.kill(gpid, OsConstants.SIGUSR2);
                gpuUsr2Results.add(gpid + ":ok");
            } catch (ErrnoException | RuntimeException e) {
                gpuUsr2Results.add(gpid + ":err(" + e.getMessage() + ")");
            }
        }

        List<String> bbPwrResults = new ArrayList<>();
        StringBuilder bbMaps = new StringBuilder();
        for (int bpid : backboardPids) {
            try {
                // ikernel maps kDumpSignal to SIGPWR (30) to dump guest and host stacks safely.
                Os.kill(bpid, SIGPWR);
                bbPwrResults.add(bpid + ":ok");
            } catch (ErrnoException | RuntimeException e) {
                bbPwrResults.add(bpid + ":err(" + e.getMessage() + ")");
            }
            String execMaps = readExecutableMaps(bpid);
            if (!execMaps.isEmpty()) {
                bbMaps.append("--- pid ").append(bpid).append(" ---\n").append(execMaps);
            }
        }

        if (!gpuHostPids.isEmpty() || !backboardPids.isEmpty()) {
            SystemClock.sleep(DUMP_WAIT_MS);
        }

        sb.append("Collected: ").append(new Date()).append('\n');
        sb.append("Sample window: ").append(elapsedMs).append(" ms\n");
        sb.append("Processes: ").append(procs.size()).append(", Threads: ").append(allThreads.size()).append('\n');
        sb.append("gpu-host SIGUSR1: ").append(gpuUsr1Results.isEmpty() ? "none" : String.join(", ", gpuUsr1Results)).append('\n');
        sb.append("gpu-host SIGUSR2: ").append(gpuUsr2Results.isEmpty() ? "none" : String.join(", ", gpuUsr2Results)).append('\n');
        sb.append("backboardd SIGPWR: ").append(bbPwrResults.isEmpty() ? "none" : String.join(", ", bbPwrResults)).append('\n');

        allThreads.sort((a, b) -> {
            int cmp = Long.compare(b.delta, a.delta);
            if (cmp != 0) return cmp;
            cmp = Boolean.compare(isInterestingState(b.state), isInterestingState(a.state));
            if (cmp != 0) return cmp;
            return Long.compare(b.ticks2, a.ticks2);
        });

        sb.append("\n=== Top Active / Non-Sleeping Threads ===\n");
        int shown = 0;
        for (ThreadSnap ts : allThreads) {
            if (ts.delta <= 0L && !isInterestingState(ts.state)) continue;
            appendThreadLine(sb, ts, true);
            if (++shown >= SNAPSHOT_TOP_THREADS) break;
        }
        if (shown == 0) sb.append("(none)\n");

        procs.sort((a, b) -> {
            int cmp = Long.compare(b.deltaTicks, a.deltaTicks);
            if (cmp != 0) return cmp;
            return Integer.compare(a.pid, b.pid);
        });

        sb.append("\n=== Processes ===\n");
        for (ProcSnap ps : procs) {
            sb.append("pid=").append(ps.pid)
                    .append(" kind=").append(ps.kind)
                    .append(" state=").append(ps.state)
                    .append(" threads=").append(ps.threads.size())
                    .append(" dTicks=").append(ps.deltaTicks)
                    .append(" comm=").append(ps.comm);
            if (!ps.cmdline.isEmpty()) sb.append(" cmd=").append(ps.cmdline);
            sb.append('\n');
            if (shouldDumpProcThreads(ps)) {
                ps.threads.sort(Comparator.<ThreadSnap>comparingLong(t -> t.delta).reversed()
                        .thenComparing(t -> !isInterestingState(t.state))
                        .thenComparingLong(t -> -Math.max(0L, t.ticks2)));
                int limit = Math.min(ps.threads.size(), SNAPSHOT_MAX_THREADS_PER_PROC);
                for (int i = 0; i < limit; i++) {
                    sb.append("  ");
                    appendThreadLine(sb, ps.threads.get(i), false);
                }
                if (ps.threads.size() > limit) {
                    sb.append("  ... (").append(ps.threads.size() - limit).append(" more threads)\n");
                }
            }
        }
        if (bbMaps.length() > 0) {
            sb.append("\n=== backboardd executable maps ===\n").append(bbMaps);
        }
        return sb.toString();
    }

    private static String readExecutableMaps(int pid) {
        StringBuilder out = new StringBuilder(4096);
        int count = 0;
        try (BufferedReader br = new BufferedReader(new FileReader("/proc/" + pid + "/maps"))) {
            String line;
            while ((line = br.readLine()) != null) {
                int sp1 = line.indexOf(' ');
                if (sp1 < 0 || sp1 + 4 >= line.length()) continue;
                String perms = line.substring(sp1 + 1, sp1 + 5);
                if (!perms.startsWith("r-xp") && !perms.startsWith("--xp")) continue;
                out.append(line).append('\n');
                if (++count >= MAX_EXEC_MAP_LINES) break;
            }
        } catch (IOException | RuntimeException ignored) {
            // Process exited or maps unreadable.
        }
        return out.toString();
    }

    private static boolean shouldDumpProcThreads(ProcSnap ps) {
        if ("gpu-host".equals(ps.kind)) return true;
        if (ps.deltaTicks > 0L || ps.hasNonSleeping) return true;
        String label = ps.comm + " " + ps.cmdline;
        return label.contains("backboardd")
                || label.contains("SpringBoard")
                || label.contains("ipabox-daemon")
                || label.contains("ipa-board");
    }

    private static boolean isInterestingState(char state) {
        return state == 'R' || state == 'D' || state == 'T' || state == 't' || state == 'Z';
    }

    private static void appendThreadLine(StringBuilder sb, ThreadSnap ts, boolean withProc) {
        if (withProc) {
            sb.append(ts.pid).append('/').append(ts.tid).append(' ').append(ts.procLabel).append(' ');
        } else {
            sb.append("tid=").append(ts.tid).append(' ');
        }
        sb.append('[').append(ts.comm).append("] state=").append(ts.state)
                .append(" dTicks=").append(ts.delta)
                .append(" total=").append(ts.ticks2)
                .append(" cpu=").append(ts.cpu)
                .append(" wchan=").append(ts.wchan)
                .append('\n');
    }

    private static String shortProcLabel(ProcSnap ps) {
        String cmd = ps.cmdline;
        if (!cmd.isEmpty()) {
            int sp = cmd.indexOf(' ');
            String first = sp > 0 ? cmd.substring(0, sp) : cmd;
            int slash = first.lastIndexOf('/');
            if (slash >= 0 && slash + 1 < first.length()) first = first.substring(slash + 1);
            if (!first.isEmpty()) return first;
        }
        return ps.comm;
    }

    private static int parsePositiveInt(String s) {
        if (s == null || s.isEmpty()) return -1;
        int v = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return -1;
            v = v * 10 + (c - '0');
            if (v < 0) return -1;
        }
        return v;
    }

    private static String safeReadText(File f, int maxBytes) {
        byte[] buf = new byte[maxBytes];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n <= 0) break;
                off += n;
            }
            if (off <= 0) return null;
            return new String(buf, 0, off, StandardCharsets.US_ASCII);
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    private static String safeReadLine(File f, int maxBytes) {
        String text = safeReadText(f, maxBytes);
        if (text == null) return null;
        int end = 0;
        while (end < text.length() && text.charAt(end) != '\n' && text.charAt(end) != '\r' && text.charAt(end) != '\0') {
            end++;
        }
        return text.substring(0, end).trim();
    }

    private static String safeReadCmdline(File f, int maxBytes) {
        byte[] buf = new byte[maxBytes];
        try (FileInputStream in = new FileInputStream(f)) {
            int n = in.read(buf);
            if (n <= 0) return "";
            StringBuilder sb = new StringBuilder(n);
            boolean prevSpace = true;
            for (int i = 0; i < n; i++) {
                int b = buf[i] & 0xff;
                if (b == 0 || b == '\n' || b == '\r' || b == '\t') {
                    if (!prevSpace) {
                        sb.append(' ');
                        prevSpace = true;
                    }
                } else {
                    sb.append(b >= 32 && b < 127 ? (char) b : '?');
                    prevSpace = false;
                }
            }
            return sb.toString().trim();
        } catch (IOException | RuntimeException ignored) {
            return "";
        }
    }

    private static ProcStat parseProcStat(String text) {
        if (text == null) return null;
        int closeParen = text.lastIndexOf(')');
        if (closeParen < 0 || closeParen + 2 >= text.length()) return null;
        String[] fields = text.substring(closeParen + 2).trim().split("\\s+");
        if (fields.length <= 12 || fields[0].isEmpty()) return null;
        ProcStat s = new ProcStat();
        s.state = fields[0].charAt(0);
        try {
            s.ticks = Long.parseLong(fields[11]) + Long.parseLong(fields[12]);
        } catch (NumberFormatException ignored) {
            s.ticks = -1L;
        }
        if (fields.length > 36) {
            try {
                s.cpu = Integer.parseInt(fields[36]);
            } catch (NumberFormatException ignored) {
                s.cpu = -1;
            }
        }
        return s;
    }

    private static int thermalStatus(Context c) {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                PowerManager power = c.getSystemService(PowerManager.class);
                if (power != null) return power.getCurrentThermalStatus();
            } catch (RuntimeException ignored) {
                // Failure of the thermal service must not prevent sharing the logs.
            }
        }
        return -1;
    }

    interface Contents {
        void write(ZipOutputStream out) throws IOException;
    }

    private static File lastArchive;  // break ties on filesystems with coarse modification times

    // A recipient may still be opening the previous URI. Serialize collectors across
    // activity recreations, never reuse a name and rotate only after a successful close.
    static synchronized File archive(File dir, Contents contents) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no " + dir);
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date());
        File zip = File.createTempFile("ipabox-logs-" + stamp + "-", ".zip", dir);
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            contents.write(out);
        } catch (IOException | RuntimeException e) {
            zip.delete();
            throw e;
        }
        File previous = null;
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            String name = f.getName();
            if (f.equals(zip) || !name.startsWith("ipabox-logs-") || !name.endsWith(".zip")) continue;
            if (previous == null || f.equals(lastArchive)
                    || (!previous.equals(lastArchive) && f.lastModified() > previous.lastModified())) {
                if (previous != null) previous.delete();
                previous = f;
            } else {
                f.delete();
            }
        }
        lastArchive = zip;
        return zip;
    }

    static void share(Activity a, File zip) {
        Uri uri = LogProvider.uri(zip);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, zip.getName())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(zip.getName(), uri));
        Intent chooser = Intent.createChooser(send, a.getString(R.string.settings_logs));
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                new ComponentName[] {new ComponentName(a, InstallActivity.class)});
        a.startActivity(chooser);
    }

    static void shareSummary(Activity a, String text) {
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text);
        Intent chooser = Intent.createChooser(send, a.getString(R.string.exit_share));
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,
                new ComponentName[] {new ComponentName(a, InstallActivity.class)});
        a.startActivity(chooser);
    }

    private static String listing(File home) {
        StringBuilder s = new StringBuilder("files/:\n");
        File[] files = home.listFiles();
        if (files == null) return s.append("  (cannot list)\n").toString();
        Arrays.sort(files);
        SimpleDateFormat time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT);
        for (File f : files)
            s.append("  ").append(f.getName()).append(f.isDirectory() ? "/"
                    : "  " + f.length() + " bytes  " + time.format(new Date(f.lastModified()))).append('\n');
        return s.toString();
    }

    private static void text(ZipOutputStream out, String name, String text) throws IOException {
        out.putNextEntry(new ZipEntry(name));
        out.write(text.getBytes("UTF-8"));
        out.closeEntry();
    }

    // A new boot may already have replaced the path. Date the file we actually opened.
    private static long modified(RandomAccessFile file, File fallback) {
        try {
            return android.system.Os.fstat(file.getFD()).st_mtime * 1000L;
        } catch (android.system.ErrnoException | IOException ignored) {
            return 0;
        } catch (RuntimeException ignored) {
            return fallback != null ? fallback.lastModified() : 0;
        }
    }

    /** Keeps the last bytes of a log, in whole lines, under another name. */
    static void keepTail(File home, String log, String as, int bytes) {
        File previous = new File(home, as);
        File src = new File(home, log);
        File tmp = null;
        try (RandomAccessFile in = new RandomAccessFile(src, "r")) {
            long time = modified(in, src);
            long end = in.length();
            long start = Math.max(0, end - bytes);
            in.seek(start == 0 ? 0 : start - 1);
            int preceding = start == 0 ? '\n' : in.read();
            byte[] data = new byte[(int) (end - start)];
            in.readFully(data);
            int at = 0;
            if (preceding != '\n') {
                while (at < data.length && data[at] != '\n') at++;
                at++;
            }
            if (at >= data.length) {
                previous.delete();
                return;
            }
            tmp = File.createTempFile(as + ".", ".tmp", home);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(data, at, data.length - at);
            }
            // Copying the tail on restart should not date the old failure to this boot.
            if (time > 0) tmp.setLastModified(time);
            if (!tmp.renameTo(previous)) tmp.delete();
            tmp = null;
        } catch (IOException e) {
            if (tmp != null) tmp.delete();
            previous.delete();
        }
    }

    /** Copies a file's head and tail bytes into the archive, noting any omitted middle section. */
    static void ends(ZipOutputStream out, String name, File f, long head, long tail) throws IOException {
        if (!f.isFile()) return;
        if (f.length() <= head + tail) {
            tail(out, name, f, head + tail);
            return;
        }
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            if (len <= head + tail) {
                r.seek(0);
                ZipEntry entry = new ZipEntry(name);
                long time = modified(r, f);
                if (time > 0) entry.setLastModifiedTime(FileTime.fromMillis(time));
                out.putNextEntry(entry);
                byte[] buf = new byte[64 << 10];
                for (long left = len; left > 0; ) {
                    int n = r.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n <= 0) break;
                    left -= n;
                    out.write(buf, 0, n);
                }
                out.closeEntry();
                return;
            }
            long from = len - tail;
            ZipEntry entry = new ZipEntry(name);
            long time = modified(r, f);
            if (time > 0) entry.setLastModifiedTime(FileTime.fromMillis(time));
            out.putNextEntry(entry);
            byte[] buf = new byte[64 << 10];
            for (long left = head; left > 0; ) {
                int n = r.read(buf, 0, (int) Math.min(buf.length, left));
                if (n <= 0) break;
                left -= n;
                out.write(buf, 0, n);
            }
            out.write(("\n[" + (from - head) + " of " + len + " bytes are left out here]\n").getBytes(StandardCharsets.UTF_8));
            long start = from > 0 ? from - 1 : 0;
            boolean skip = from > 0;
            r.seek(start);
            for (long left = len - start; left > 0; ) {
                int n = r.read(buf, 0, (int) Math.min(buf.length, left));
                if (n <= 0) break;
                left -= n;
                int i = 0;
                while (skip && i < n) skip = buf[i++] != '\n';
                if (i < n) out.write(buf, i, n - i);
            }
            out.closeEntry();
        } catch (IOException e) {
            out.closeEntry();
        }
    }

    static void tail(ZipOutputStream out, String name, File f, long max) throws IOException {
        if (!f.isFile()) return;
        RandomAccessFile opened;
        try {
            opened = new RandomAccessFile(f, "r");
        } catch (IOException ignored) {
            return;  // (one unreadable file does not spoil the rest)
        }
        try {
            long len;
            try {
                len = opened.length();
            } catch (IOException ignored) {
                return;
            }
            long from = Math.max(0, len - max);
            ZipEntry entry = new ZipEntry(name);
            long time = modified(opened, f);
            if (time > 0) entry.setLastModifiedTime(FileTime.fromMillis(time));
            out.putNextEntry(entry);
            if (from > 0) out.write(("[the first " + from + " of " + len + " bytes are left out]\n").getBytes("UTF-8"));
            // A boot can truncate the file and a running guest can keep appending.
            // Stop at EOF or the original end. Include the preceding byte in the scan
            // so a line starting exactly at the limit is kept.
            boolean skip = from > 0;
            long start = skip ? from - 1 : from;
            boolean readable = true;
            try {
                opened.seek(start);
            } catch (IOException ignored) {
                readable = false;
            }
            byte[] buf = new byte[64 << 10];
            for (long left = len - start; readable && left > 0; ) {
                int n;
                try {
                    n = opened.read(buf, 0, (int) Math.min(buf.length, left));
                } catch (IOException ignored) {
                    break;  // (one unreadable file does not spoil the rest)
                }
                if (n <= 0) break;
                left -= n;
                int i = 0;
                while (skip && i < n) skip = buf[i++] != '\n';
                if (i < n) out.write(buf, i, n - i);
            }
            out.closeEntry();
        } finally {
            try {
                opened.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static void logcat(ZipOutputStream out) throws IOException {
        Process p;
        try {
            p = new ProcessBuilder("logcat", "-d", "-v", "threadtime").redirectErrorStream(true).start();
        } catch (IOException | SecurityException e) {
            text(out, "logcat.txt", "logcat did not start: " + e + "\n");
            return;
        }
        collectLogcat(out, p, 2000L);
    }

    static void collectLogcat(ZipOutputStream out, Process p, long reapMs) throws IOException {
        boolean completed = false;
        try {
            closeQuietly(p.getOutputStream());
            writeLogcat(out, p.getInputStream(), (int) LOGCAT_TAIL);
            completed = true;
        } finally {
            closeQuietly(p.getInputStream());
            closeQuietly(p.getErrorStream());
            closeQuietly(p.getOutputStream());
            reapProcess(p, completed, reapMs);
        }
    }

    private static void closeQuietly(java.io.Closeable c) {
        if (c == null) return;
        try { c.close(); } catch (IOException ignored) { }
    }

    private static void reapProcess(Process p, boolean completed, long reapMs) {
        boolean[] interrupted = { Thread.interrupted() };
        try {
            if (!completed && p.isAlive()) {
                p.destroy();
            } else if (awaitExit(p, reapMs, interrupted)) {
                return;
            } else {
                p.destroy();
            }
            if (!awaitExit(p, reapMs, interrupted)) {
                p.destroyForcibly();
                awaitExit(p, reapMs, interrupted);
            }
        } catch (RuntimeException ignored) {
        } finally {
            if (interrupted[0]) Thread.currentThread().interrupt();
        }
    }

    private static boolean awaitExit(Process p, long timeoutMs, boolean[] interrupted) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
        while (true) {
            long left = Math.max(0L, deadline - System.nanoTime());
            try {
                return p.waitFor(left, java.util.concurrent.TimeUnit.NANOSECONDS);
            } catch (InterruptedException e) {
                interrupted[0] = true;
                if (deadline - System.nanoTime() <= 0) return !p.isAlive();
            }
        }
    }

    static void writeLogcat(ZipOutputStream out, InputStream source, int limit) throws IOException {
        byte[] ring = new byte[limit];
        long total = 0;
        boolean complete = true, startsLine = true;
        try (InputStream in = source) {
            byte[] buf = new byte[64 << 10];
            for (int n; (n = in.read(buf)) > 0; total += n)
                for (int i = 0; i < n; ) {
                    int at = (int) ((total + i) % ring.length), k = Math.min(n - i, ring.length - at);
                    // The last overwritten byte immediately precedes the retained tail.
                    if (total + i >= limit) startsLine = ring[at + k - 1] == '\n';
                    System.arraycopy(buf, i, ring, at, k);
                    i += k;
                }
        } catch (IOException ignored) {
            complete = false;  // Keep the bytes already read and the other files in the ZIP.
        }
        int size = (int) Math.min(total, limit);
        int start = total > limit ? (int) (total % limit) : 0;
        out.putNextEntry(new ZipEntry("logcat.txt"));
        out.write(ring, start, size - start);
        if (start > 0) out.write(ring, 0, start);
        out.closeEntry();

        String range;
        try {
            range = logcatRange(ring, start, size, startsLine);
        } catch (RuntimeException ignored) {
            range = "unavailable"; // Optional diagnostics must never cost the raw log.
        }
        text(out, "logcat-coverage.txt", "Bytes omitted by IpaBox: " + (total - size)
                + "\nRead completed: " + complete + "\nFirst and last threadtime (device local): " + range
                + "\nAndroid may already have discarded earlier entries.\n");
    }

    // Only inspect fixed-width threadtime prefixes of complete lines. Never decode the log body.
    private static String logcatRange(byte[] ring, int start, int size, boolean startsLine) {
        String mask = "##-## ##:##:##.### ";
        byte[] stamp = new byte[mask.length()];
        byte[] first = null, last = new byte[mask.length() - 1];
        int length = startsLine ? 0 : -1;
        int at = start;
        for (int i = 0; i < size; i++) {
            byte b = ring[at++];
            if (at == ring.length) at = 0;
            if (b == '\n') {
                if (length == stamp.length) {
                    System.arraycopy(stamp, 0, last, 0, last.length);
                    if (first == null) first = last.clone();
                }
                length = 0;
            } else if (length >= 0 && length < stamp.length) {
                char expected = mask.charAt(length);
                if (expected == '#' ? b >= '0' && b <= '9' : b == expected) stamp[length++] = b;
                else length = -1;
            }
        }
        if (first == null) return "unavailable";
        return new String(first, java.nio.charset.StandardCharsets.US_ASCII) + " to "
                + new String(last, java.nio.charset.StandardCharsets.US_ASCII);
    }

    private static void crashReports(ZipOutputStream out, File dir) throws IOException {
        File[] files = dir.listFiles(File::isFile);
        if (files == null || files.length == 0) return;
        Arrays.sort(files, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        String prefix = "crash/" + dir.getParentFile().getParentFile().getParentFile().getName() + "/";
        for (int i = 0; i < Math.min(files.length, CRASH_REPORTS); i++)
            tail(out, prefix + files[i].getName(), files[i], CRASH_TAIL);
    }
}
