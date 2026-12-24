// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import java.io.IOException;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Foreground service hosting {@link DevBridgeServer} while developer debugging is enabled.
 */
public final class DevBridgeService extends Service {
    private static final String TAG = "IpaBoxDev";
    private static final String ACTION_START = "dev.ipabox.app.devbridge.START";
    private static final String ACTION_STOP = "dev.ipabox.app.devbridge.STOP";
    private static final String ACTION_RESTART = "dev.ipabox.app.devbridge.RESTART";
    private static final String CHANNEL = "ipabox_dev_bridge";
    private static final int NOTIFICATION_ID = 2;

    private static final ExecutorService bridgeExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ipabox-dev-svc");
        t.setDaemon(true);
        return t;
    });
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final CopyOnWriteArraySet<Runnable> listeners = new CopyOnWriteArraySet<>();
    private static final AtomicInteger opSeq = new AtomicInteger();

    private static volatile DevBridgeService instance;
    private static volatile DevBridgeServer activeServer;
    private static volatile String activeBind;
    private static volatile String lastError;

    static void addListener(Runnable listener) {
        if (listener != null) listeners.add(listener);
    }

    static void removeListener(Runnable listener) {
        if (listener != null) listeners.remove(listener);
    }

    private static void notifyListeners() {
        mainHandler.post(() -> {
            for (Runnable r : listeners) {
                try {
                    r.run();
                } catch (RuntimeException ignored) { }
            }
        });
    }

    static String lastError() {
        return lastError;
    }

    static String lanIp(Context c) {
        return DevBridgeServer.findLanIpv4(c);
    }

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, DevBridgeService.class).setAction(ACTION_START));
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot start DevBridgeService", e);
            lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            notifyListeners();
        }
    }

    static void stop(Context c) {
        try {
            c.startService(new Intent(c, DevBridgeService.class).setAction(ACTION_STOP));
        } catch (RuntimeException e) {
            Log.w(TAG, "cannot send STOP to DevBridgeService", e);
            stopRunningInstance();
        }
    }

    static void stopRunningInstance() {
        opSeq.incrementAndGet();
        DevBridgeService svc = instance;
        bridgeExecutor.execute(() -> {
            stopBridgeInternal();
            notifyListeners();
        });
        if (svc != null) {
            try {
                svc.stopForeground(STOP_FOREGROUND_REMOVE);
                svc.stopSelf();
            } catch (RuntimeException ignored) { }
        }
    }

    static void restartIfRunning(Context c) {
        if (isRunning()) {
            try {
                c.startForegroundService(new Intent(c, DevBridgeService.class).setAction(ACTION_RESTART));
            } catch (RuntimeException e) {
                Log.w(TAG, "cannot restart DevBridgeService", e);
                lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                notifyListeners();
            }
        }
    }

    static boolean isRunning() {
        return activeServer != null;
    }

    static String bindSummary(Context c) {
        if (activeBind != null) return activeBind;
        boolean lan = ContainerSettings.isDevBridgeLanAllowed(c);
        if (lan) {
            String ip = DevBridgeServer.findLanIpv4(c);
            if (ip != null) return ip + ":" + ContainerSettings.DEV_BRIDGE_PORT;
            return "0.0.0.0:" + ContainerSettings.DEV_BRIDGE_PORT;
        }
        return "127.0.0.1:" + ContainerSettings.DEV_BRIDGE_PORT;
    }

    private void enterForeground() {
        Notification n = notification();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        instance = this;
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            ContainerSettings.setDevBridgeEnabled(this, false);
            lastError = null;
            final int seq = opSeq.incrementAndGet();
            bridgeExecutor.execute(() -> {
                if (seq != opSeq.get()) return;
                stopBridgeInternal();
                notifyListeners();
            });
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }

        enterForeground();
        final boolean forceRestart = ACTION_RESTART.equals(action);
        final int seq = opSeq.incrementAndGet();
        final Context appCtx = getApplicationContext();
        final DevBridgeService self = this;
        bridgeExecutor.execute(() -> {
            if (seq != opSeq.get()) return;
            if (forceRestart) {
                stopBridgeInternal();
            }
            if (activeServer == null) {
                startBridgeInternal(appCtx, self, seq);
            }
            if (seq == opSeq.get() && instance == self && activeServer != null) {
                NotificationManager nm = self.getSystemService(NotificationManager.class);
                if (nm != null) {
                    try {
                        nm.notify(NOTIFICATION_ID, self.notification());
                    } catch (RuntimeException ignored) { }
                }
            }
            notifyListeners();
        });
        return START_STICKY;
    }

    private static void startBridgeInternal(Context appCtx, DevBridgeService self, int seq) {
        boolean lan = ContainerSettings.isDevBridgeLanAllowed(appCtx);
        String token = ContainerSettings.getDevBridgeToken(appCtx);
        int port = ContainerSettings.DEV_BRIDGE_PORT;
        DevBridgeServer srv = new DevBridgeServer(appCtx, port, lan, token);
        try {
            srv.start();
            if (seq != opSeq.get()) {
                srv.stop();
                return;
            }
            activeServer = srv;
            lastError = null;
            String lanIp = lan ? DevBridgeServer.findLanIpv4(appCtx) : null;
            activeBind = (lan ? (lanIp != null ? lanIp : "0.0.0.0") : "127.0.0.1") + ":" + port;
        } catch (IOException e) {
            Log.e(TAG, "cannot start DevBridgeServer", e);
            activeServer = null;
            activeBind = null;
            lastError = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            ContainerSettings.setDevBridgeEnabled(appCtx, false);
            mainHandler.post(() -> {
                Toast.makeText(
                        appCtx,
                        appCtx.getString(R.string.settings_dev_start_failed, String.valueOf(lastError)),
                        Toast.LENGTH_LONG).show();
                if (instance == self) {
                    try {
                        self.stopForeground(STOP_FOREGROUND_REMOVE);
                        self.stopSelf();
                    } catch (RuntimeException ignored) { }
                }
            });
        }
    }

    private static void stopBridgeInternal() {
        DevBridgeServer srv = activeServer;
        activeServer = null;
        activeBind = null;
        if (srv != null) {
            srv.stop();
        }
    }

    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL,
                getString(R.string.notification_channel_dev_bridge),
                NotificationManager.IMPORTANCE_LOW));

        PendingIntent openSettings = PendingIntent.getActivity(
                this,
                10,
                new Intent(this, SettingsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stopIntent = PendingIntent.getService(
                this,
                11,
                new Intent(this, DevBridgeService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE);

        String endpoint = bindSummary(this);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ipabox)
                .setLargeIcon(Icon.createWithResource(this, R.mipmap.ic_launcher))
                .setContentTitle(getString(R.string.notification_title_dev_bridge))
                .setContentText(getString(R.string.notification_text_dev_bridge, endpoint))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openSettings)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, R.drawable.ic_stat_ipabox),
                        getString(R.string.btn_stop_container),
                        stopIntent).build())
                .build();
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        opSeq.incrementAndGet();
        bridgeExecutor.execute(() -> {
            stopBridgeInternal();
            notifyListeners();
        });
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
