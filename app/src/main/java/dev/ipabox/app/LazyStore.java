// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.UUID;

/**
 * Manages the on-demand streamed firmware store (`libfwprep.so store`) when a container was
 * initialized in ~1.5 GB Streamed Mode or Local IPSW Lazy Mode (`files/store.source` present).
 * No-op for full IPSW roots.
 */
final class LazyStore {
    private static final String TAG = "IpaBox";
    static final String SOURCE_ONLINE = "ipsw";
    static final String SOURCE_LOCAL = "ipsw-local";
    static final String LOCAL_IPSW_URI_FILE = "store.ipsw.uri";
    private static Process running;
    private static volatile boolean localIpswMissing;

    private LazyStore() { }

    static boolean isStreamedRoot(Context c) {
        return new File(Kernel.home(c), "store.source").isFile();
    }

    static boolean isLocalIpswSource(Context c) {
        File f = new File(Kernel.home(c), "store.source");
        if (!f.isFile()) return false;
        try {
            String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            return SOURCE_LOCAL.equals(src);
        } catch (IOException e) {
            return false;
        }
    }

    static String readLocalIpswUri(Context c) {
        File f = new File(Kernel.home(c), LOCAL_IPSW_URI_FILE);
        if (!f.isFile()) return null;
        try {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            return raw.isEmpty() ? null : raw;
        } catch (IOException e) {
            return null;
        }
    }

    static boolean isLocalIpswMissing() {
        return localIpswMissing;
    }

    static String relinkLocalIpsw(Context c, Uri uri) {
        if (uri == null) return "no file selected";
        try {
            try {
                c.getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException e) {
                Log.w(TAG, "persistable read permission unavailable for relinked IPSW", e);
            }
            try (ParcelFileDescriptor fd = c.getContentResolver().openFileDescriptor(uri, "r")) {
                if (fd == null) return "cannot open selected IPSW";
                FirmwareInstall.ensureSeekable(fd);
            }
            File home = Kernel.home(c);
            Files.write(new File(home, LOCAL_IPSW_URI_FILE).toPath(),
                    (uri.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            Files.write(new File(home, "store.source").toPath(),
                    (SOURCE_LOCAL + "\n").getBytes(StandardCharsets.UTF_8));
            localIpswMissing = false;
            restartIfRunning(c);
            return null;
        } catch (IOException | RuntimeException e) {
            return e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        }
    }

    static void switchToOnlineStream(Context c) {
        File home = Kernel.home(c);
        try {
            Files.write(new File(home, "store.source").toPath(),
                    (SOURCE_ONLINE + "\n").getBytes(StandardCharsets.UTF_8));
            new File(home, LOCAL_IPSW_URI_FILE).delete();
            localIpswMissing = false;
            restartIfRunning(c);
        } catch (IOException e) {
            Log.w(TAG, "cannot switch lazy store to online", e);
        }
    }

    static synchronized void restartIfRunning(Context c) {
        if (!Kernel.isRunning(c)) return;
        stop();
        start(c, new File(Kernel.home(c), "root"));
    }

    static synchronized void start(Context c, File root) {
        File files = root.getParentFile();
        File sourceFile = new File(files, "store.source");
        if (!sourceFile.isFile()) return;
        if (running != null && running.isAlive()) return;
        File fwprep = new File(c.getApplicationInfo().nativeLibraryDir, "libfwprep.so");
        if (!fwprep.isFile()) return;
        File sock = new File(files, "store.sock");
        File ipswSock = null;
        ParcelFileDescriptor localFd = null;
        try {
            String source = new String(Files.readAllBytes(sourceFile.toPath()), StandardCharsets.UTF_8).trim();
            if (source.isEmpty()) return;
            boolean isLocal = SOURCE_LOCAL.equals(source);
            if (isLocal) {
                String uriStr = readLocalIpswUri(c);
                if (uriStr == null) {
                    localIpswMissing = true;
                    Log.w(TAG, "lazy store local IPSW URI missing");
                    return;
                }
                try {
                    localFd = c.getContentResolver().openFileDescriptor(Uri.parse(uriStr), "r");
                    if (localFd == null) throw new IOException("null descriptor");
                    FirmwareInstall.ensureSeekable(localFd);
                } catch (IOException | RuntimeException e) {
                    localIpswMissing = true;
                    Log.w(TAG, "lazy store cannot open local IPSW (" + uriStr + ")", e);
                    return;
                }
                ipswSock = new File(files, "lazy-ipsw-" + UUID.randomUUID().toString().substring(0, 12) + ".sock");
            }
            sock.delete();
            syncProfileAsset(c, files, "web.profile");
            syncProfileAsset(c, files, "keyboard.profile");
            syncProfileAsset(c, files, "symbols.profile");
            new File(files, "store.progress").delete();
            java.util.List<String> cmd = new java.util.ArrayList<>(
                    Arrays.asList(fwprep.getPath(), "store", "-root", root.getPath(), "-source", source));
            if (ipswSock != null) {
                cmd.add("-local-ipsw-socket");
                cmd.add(ipswSock.getAbsolutePath());
            }
            Pin.wrap(cmd);
            Process p = new ProcessBuilder(cmd)
                    .directory(files)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(new File(files, "store.log")))
                    .start();
            running = p;
            if (localFd != null) {
                FirmwareInstall.sendFirmwareFd(ipswSock, localFd, p::isAlive);
                localFd.close();
                localFd = null;
                localIpswMissing = false;
            }
            for (int i = 0; i < 50 && !sock.exists() && p.isAlive(); i++) {
                Thread.sleep(100L);
            }
            if (!sock.exists()) {
                if (isLocal) localIpswMissing = true;
                Log.w(TAG, "lazy store socket did not appear (files/store.log)");
            } else {
                Log.i(TAG, "lazy store started (" + source + ")");
            }
        } catch (IOException e) {
            if (isLocalIpswSource(c)) localIpswMissing = true;
            Log.w(TAG, "cannot start lazy store", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (localFd != null) {
                try { localFd.close(); } catch (IOException ignored) { }
            }
            if (ipswSock != null) ipswSock.delete();
        }
    }

    static synchronized void stop() {
        if (running != null) {
            running.destroy();
            running = null;
        }
    }

    private static void syncProfileAsset(Context c, File filesDir, String name) {
        File target = new File(filesDir, name);
        try (InputStream in = c.getAssets().open("ios/" + name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            byte[] raw = out.toByteArray();
            if (target.isFile() && target.length() == raw.length
                    && Arrays.equals(Files.readAllBytes(target.toPath()), raw)) {
                return;
            }
            Files.write(target.toPath(), raw);
        } catch (IOException e) {
            Log.w(TAG, "cannot stage ios/" + name, e);
        }
    }

    /**
     * Triggers background prefetch on unmetered Wi-Fi once an app opens:
     * 1. {@code keyboard.profile} (number keypad & SFSymbols glyphs, ~2.7 MB)
     * 2. {@code symbols.profile} (stack-trace symbol tables in dyldlinkedit, ~10 MB)
     * 3. {@code web.profile} (WebKit frameworks, only when the app links WebKit)
     */
    static void prefetchWebIfNeeded(Context c, String bundleId) {
        if (bundleId == null || bundleId.isEmpty() || !isStreamedRoot(c)) return;
        if (!isLocalIpswSource(c)) {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            if (cm == null || cm.isActiveNetworkMetered()) return;
        }
        File sock = new File(Kernel.home(c), "store.sock");
        if (!sock.exists()) return;
        new Thread(() -> {
            AppRegistry.AppInfo app = AppRegistry.findApp(c, bundleId);
            if (app == null || app.bundleDir == null) return;
            askSoon(sock, "keyboard");
            askSoon(sock, "symbols");
            if (linksWebKit(app.bundleDir)) {
                askSoon(sock, "web");
            }
        }, "lazy-ahead-prefetch").start();
    }

    private static void askSoon(File sock, String profile) {
        try (HostSocket s = HostSocket.connect(sock)) {
            OutputStream os = s.getOutputStream();
            os.write(("soon " + profile + "\n").getBytes(StandardCharsets.US_ASCII));
            os.flush();
            byte[] reply = new byte[32];
            int n = s.getInputStream().read(reply);
            if (n < 2 || reply[0] != 'o') {
                Log.w(TAG, "lazy store rejected soon " + profile);
            }
        } catch (IOException ignored) { }
    }

    private static boolean linksWebKit(File appDir) {
        File[] files = appDir.listFiles();
        if (files == null) return false;
        byte[] needle = "WebKit.framework/WebKit".getBytes(StandardCharsets.US_ASCII);
        for (File f : files) {
            if (f.isFile() && f.length() > 0 && f.length() <= (32L << 20)) {
                try {
                    byte[] head = Files.readAllBytes(f.toPath());
                    if (indexOf(head, Math.min(head.length, 65536), needle) >= 0) return true;
                } catch (IOException ignored) { }
            }
        }
        File fw = new File(appDir, "Frameworks");
        File[] sub = fw.listFiles();
        if (sub != null) {
            for (File d : sub) {
                String name = d.getName();
                if (name.endsWith(".framework")) {
                    File bin = new File(d, name.substring(0, name.length() - 10));
                    if (bin.isFile() && bin.length() <= (16L << 20)) {
                        try {
                            byte[] head = Files.readAllBytes(bin.toPath());
                            if (indexOf(head, Math.min(head.length, 65536), needle) >= 0) return true;
                        } catch (IOException ignored) { }
                    }
                }
            }
        }
        return false;
    }

    private static int indexOf(byte[] data, int limit, byte[] needle) {
        outer:
        for (int i = 0; i <= limit - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    static final class Progress {
        final long doneBytes;
        final long totalBytes;
        final long fetchedBytes;
        final long failedAtMs;
        final boolean prefetchDone;

        Progress(long doneBytes, long totalBytes, long fetchedBytes, long failedAtMs, boolean prefetchDone) {
            this.doneBytes = doneBytes;
            this.totalBytes = totalBytes;
            this.fetchedBytes = fetchedBytes;
            this.failedAtMs = failedAtMs;
            this.prefetchDone = prefetchDone;
        }

        boolean isPrefetching() {
            return !prefetchDone && totalBytes > 0 && doneBytes < totalBytes;
        }

        boolean isFailing() {
            if (failedAtMs <= 0L) return false;
            long ageMs = System.currentTimeMillis() - failedAtMs;
            return ageMs >= -5_000L && ageMs <= 6_000L;
        }
    }

    static Progress readProgress(Context c) {
        File f = new File(Kernel.home(c), "store.progress");
        if (!f.isFile()) return null;
        try {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            String[] w = raw.split("\\s+");
            if (w.length < 5) return null;
            return new Progress(
                    Long.parseLong(w[0]),
                    Long.parseLong(w[1]),
                    Long.parseLong(w[2]),
                    Long.parseLong(w[3]),
                    "1".equals(w[4]));
        } catch (IOException | NumberFormatException e) {
            return null;
        }
    }

    /** Non-intrusive top pill showing on-demand iOS streaming progress when LazyStore is active. */
    static final class Badge {
        private static final long POLL_MS = 600L;
        private static final long PAUSE_MS = 3000L;
        private static final long SHOW_AFTER_MS = 1500L;
        private static final long SHOW_AFTER_BYTES = 1L << 20;

        private final Activity activity;
        private final Handler main = new Handler(Looper.getMainLooper());
        private LinearLayout view;
        private TextView label;
        private long firstBytes = -1L, lastBytes, startedAt, grewAt;
        private boolean active;

        Badge(Activity activity) {
            this.activity = activity;
        }

        void start() {
            if (!isStreamedRoot(activity)) return;
            active = true;
            main.removeCallbacks(tick);
            main.post(tick);
        }

        void stop() {
            active = false;
            main.removeCallbacks(tick);
            hide();
        }

        private final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (!active || activity.isFinishing() || activity.isDestroyed()) return;
                boolean local = isLocalIpswSource(activity);
                Progress p = readProgress(activity);
                if (local && isLocalIpswMissing()) {
                    show(activity.getString(R.string.lazy_fetch_local_missing));
                } else if (p == null) {
                    hide();
                } else if (p.isFailing()) {
                    firstBytes = lastBytes = p.fetchedBytes;
                    grewAt = 0L;
                    show(activity.getString(local ? R.string.lazy_fetch_local_missing : R.string.lazy_fetch_offline));
                } else if (p.isPrefetching()) {
                    firstBytes = lastBytes = p.fetchedBytes;
                    grewAt = 0L;
                    int pct = (int) Math.min(99L, (p.doneBytes * 100L) / Math.max(1L, p.totalBytes));
                    show(activity.getString(local ? R.string.lazy_fetch_local_percent : R.string.lazy_fetch_percent, pct));
                } else {
                    long delta = computeActiveBurst(p.fetchedBytes);
                    if (delta >= (1L << 20)) {
                        show(activity.getString(local ? R.string.lazy_fetch_local_mb : R.string.lazy_fetch_mb, delta >> 20));
                    } else if (delta >= 0L) {
                        show(activity.getString(local ? R.string.lazy_fetch_local_active : R.string.lazy_fetch_active));
                    } else {
                        hide();
                    }
                }
                main.postDelayed(this, POLL_MS);
            }
        };

        private long computeActiveBurst(long fetched) {
            long now = SystemClock.uptimeMillis();
            if (firstBytes < 0L || fetched < lastBytes) {
                firstBytes = lastBytes = fetched;
                grewAt = 0L;
            }
            if (fetched > lastBytes) {
                if (grewAt == 0L || now - grewAt >= PAUSE_MS) {
                    firstBytes = lastBytes;
                    startedAt = now;
                }
                lastBytes = fetched;
                grewAt = now;
            }
            if (grewAt == 0L || now - grewAt >= PAUSE_MS) return -1L;
            return (grewAt - startedAt >= SHOW_AFTER_MS || lastBytes - firstBytes >= SHOW_AFTER_BYTES)
                    ? (lastBytes - firstBytes) : -1L;
        }

        private int dp(int v) {
            return Math.round(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, v, activity.getResources().getDisplayMetrics()));
        }

        private void show(String text) {
            if (view == null) buildView();
            label.setText(text);
            if (view.getVisibility() == View.VISIBLE) return;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) view.getLayoutParams();
            lp.topMargin = topInset() + dp(8);
            view.requestLayout();
            view.setVisibility(View.VISIBLE);
            view.animate().alpha(1f).setDuration(180L).start();
        }

        private void hide() {
            if (view == null || view.getVisibility() != View.VISIBLE) return;
            view.animate().alpha(0f).setDuration(180L)
                    .withEndAction(() -> view.setVisibility(View.GONE))
                    .start();
        }

        private void buildView() {
            view = new LinearLayout(activity);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(dp(10), dp(5), dp(12), dp(5));
            view.setClickable(false);
            view.setFocusable(false);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xCC1C1C1E);
            bg.setCornerRadius(dp(16));
            view.setBackground(bg);
            ProgressBar spin = new ProgressBar(activity);
            spin.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(14), dp(14));
            slp.setMarginEnd(dp(8));
            view.addView(spin, slp);
            label = new TextView(activity);
            label.setTextSize(12f);
            label.setTextColor(Color.WHITE);
            label.setSingleLine();
            view.addView(label);
            view.setAlpha(0f);
            view.setVisibility(View.GONE);
            activity.addContentView(view, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        }

        @SuppressWarnings("deprecation")
        private int topInset() {
            WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
            if (insets == null) return 0;
            return Build.VERSION.SDK_INT >= 30
                    ? insets.getInsetsIgnoringVisibility(
                            WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top
                    : insets.getStableInsetTop();
        }
    }
}
