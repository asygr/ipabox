// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Watches for /private/var/idroid/safe-mode.txt written by ikernel when SpringBoard
 * falls back to safe mode after consecutive tweak-injected startup crashes, and surfaces
 * both an Android notification and an in-app AlertDialog identifying the culprit tweak .dylib.
 */
final class SafeModeNotice {
    static final String NAME = "safe-mode.txt";
    private static final String CHANNEL = "safemode";
    private static final int NOTIFICATION = 3;

    private SafeModeNotice() { }

    private static File file(Context c) {
        return new File(new File(Kernel.home(c), "root/private/var/idroid"), NAME);
    }

    /** Removes any notice left from a previous boot before starting a fresh system. */
    static synchronized void forget(Context c) {
        file(c).delete();
        NotificationManager nm = c.getApplicationContext().getSystemService(NotificationManager.class);
        if (nm != null) nm.cancel(NOTIFICATION);
    }

    /** Reads and consumes safe-mode.txt if present, then shows notification and dialog. */
    static synchronized void checkAndShow(Activity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        File f = file(activity);
        if (!f.isFile()) return;

        String culprit = "";
        boolean exact = false;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("culprit=")) {
                    culprit = line.substring(8).trim();
                } else if (line.startsWith("exact=")) {
                    exact = "1".equals(line.substring(6).trim());
                }
            }
        } catch (Exception ignored) {
        }
        // Consume once so concurrent FileObserver events or resume cycles do not duplicate it.
        if (!f.delete() && f.exists()) return;

        final Context app = activity.getApplicationContext();
        final String title = app.getString(R.string.safemode_title);
        final String message;
        if (culprit.isEmpty() || "unknown".equals(culprit)) {
            message = app.getString(R.string.safemode_body_unknown);
        } else if (exact) {
            message = app.getString(R.string.safemode_body_culprit, culprit);
        } else {
            message = app.getString(R.string.safemode_body_loaded, culprit);
        }

        postNotification(app, title, message);
        final String culpritFinal = culprit;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            AlertDialog.Builder dlg = new AlertDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.safemode_open_manager, (d, w) ->
                            activity.startActivity(new Intent(activity, TweakManagerActivity.class)));
            if (!culpritFinal.isEmpty() && !"unknown".equals(culpritFinal)) {
                dlg.setNegativeButton(R.string.safemode_disable_tweak, (d, w) -> {
                    String disabledId = TweakManager.disableByCulpritName(app, culpritFinal);
                    String toastText = disabledId != null
                            ? app.getString(R.string.safemode_disabled_toast, disabledId)
                            : app.getString(R.string.safemode_disable_not_found);
                    android.widget.Toast.makeText(activity, toastText, android.widget.Toast.LENGTH_LONG).show();
                });
            }
            dlg.show();
        });
    }

    private static void postNotification(Context app, String title, String message) {
        if (Build.VERSION.SDK_INT >= 33
                && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        NotificationManager nm = app.getApplicationContext().getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, app.getString(R.string.safemode_channel),
                NotificationManager.IMPORTANCE_HIGH));

        PendingIntent open = PendingIntent.getActivity(
                app, 2,
                new Intent(app, LauncherActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE);

        Notification n = new Notification.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_ipabox)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setAutoCancel(true)
                .setContentIntent(open)
                .build();
        nm.notify(NOTIFICATION, n);
    }
}
