// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.Context;
import android.os.FileObserver;

import java.io.File;

/**
 * Watches /private/var/idroid/home-ready to notify PanelView and ContainerActivity once
 * guest SpringBoard/BackBoard has finished startup.
 */
final class HomeReady {
    private static final String NAME = "home-ready";
    private static final String REBOOT_REQUEST = "reboot-request";

    private static File dir(Context c) {
        return new File(Kernel.home(c), "root/private/var/idroid");
    }

    static void forget(Context c) {
        new File(dir(c), NAME).delete();
        new File(dir(c), REBOOT_REQUEST).delete();
    }

    static boolean isReady(Context c) {
        return new File(dir(c), NAME).exists();
    }

    /** Has the Home Screen of the system that runs been up for {@code ms}? */
    static boolean isSince(Context c, long ms) {
        long at = new File(dir(c), NAME).lastModified();
        long age = System.currentTimeMillis() - at;
        return at != 0 && (age >= ms || age < 0);
    }

    private final File dir;
    private final PanelView panel;
    private final Runnable onReadyCallback;
    private final Activity activity;
    private FileObserver observer;
    private long lastNotifiedStamp = -1L;

    HomeReady(Context c, PanelView panel, Runnable onReadyCallback) {
        this.dir = dir(c);
        this.panel = panel;
        this.onReadyCallback = onReadyCallback;
        this.activity = c instanceof Activity ? (Activity) c : null;
    }

    boolean isReadyNow() {
        return new File(dir, NAME).exists();
    }

    @SuppressWarnings("deprecation")
    synchronized void start() {
        stop();
        dir.mkdirs();
        observer = new FileObserver(dir.getPath(), FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE | FileObserver.CREATE) {
            @Override
            public void onEvent(int event, String path) {
                if (NAME.equals(path)) check();
                else if (REBOOT_REQUEST.equals(path) && (event & FileObserver.MOVED_TO) != 0)
                    checkRebootRequest();
                else if (SafeModeNotice.NAME.equals(path)
                        && (event & (FileObserver.MOVED_TO | FileObserver.CLOSE_WRITE)) != 0)
                    SafeModeNotice.checkAndShow(activity);
            }
        };
        observer.startWatching();
        checkRebootRequest();
        check();
    }

    synchronized void stop() {
        if (observer != null) observer.stopWatching();
        observer = null;
    }

    private synchronized void checkRebootRequest() {
        if (observer == null || activity == null) return;
        if (!new File(dir, REBOOT_REQUEST).delete()) return;
        int boot = Kernel.generation();
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            // Let pkgd return the command result to Sileo before ending its guest process.
            android.os.SystemClock.sleep(250);
            if (!Kernel.restartIfCurrent(app, boot)) return;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) activity.recreate();
            });
        }, "package guest reboot").start();
    }

    private synchronized void check() {
        if (observer == null) return;
        File f = new File(dir, NAME);
        boolean ready = f.exists();
        long stamp = ready ? f.lastModified() : 0L;
        panel.onReady(ready, stamp);
        SafeModeNotice.checkAndShow(activity);
        if (ready) {
            if (stamp != lastNotifiedStamp) {
                lastNotifiedStamp = stamp;
                if (onReadyCallback != null) onReadyCallback.run();
            }
        } else {
            lastNotifiedStamp = -1L;
        }
    }
}
