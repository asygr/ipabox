// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.BatteryManager;
import android.os.Build;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Bridges Android BatteryManager readings over a Unix local socket to ikernel so guest
 * powerd and apps observe live device battery level and charging state.
 */
final class BatteryLink {
    private static final int MAGIC = 0x54424449;  // 'IDBT'
    private static BatteryLink instance;

    private final Context app;
    private final Object lock = new Object();
    private final java.util.LinkedHashMap<Integer, byte[]> last = new java.util.LinkedHashMap<>();
    private final java.util.LinkedHashSet<Integer> fresh = new java.util.LinkedHashSet<>();
    private LocalSocket socket;
    private boolean started;

    private BatteryLink(Context c) {
        app = c;
    }

    static File socketPath(Context c) {
        return new File(Kernel.home(c), "battery.sock");
    }

    static synchronized void start(Context c) {
        if (instance == null) instance = new BatteryLink(c.getApplicationContext());
        instance.begin();
    }

    /** A record of another type (its magic first, little-endian; kernel/hostlink.h) for ikernel. */
    static void post(Context c, byte[] record) {
        BatteryLink link;
        synchronized (BatteryLink.class) {
            if (instance == null) instance = new BatteryLink(c.getApplicationContext());
            link = instance;
        }
        link.put(record);
    }

    private void put(byte[] record) {
        int magic = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN).getInt(0);
        synchronized (lock) {
            byte[] was = last.get(magic);
            if (was != null && java.util.Arrays.equals(was, record)) return;
            last.put(magic, record);
            fresh.add(magic);
            lock.notifyAll();
        }
    }

    private void begin() {
        if (started) return;
        started = true;
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                publish(intent);
            }
        };
        IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            app.registerReceiver(receiver, filter);
        }
        Intent now = app.registerReceiver(null, filter);
        if (now != null) publish(now);
        new Thread(this::run, "battery-link").start();
    }

    private void publish(Intent i) {
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level < 0 || scale <= 0) return;
        int percent = Math.max(0, Math.min(100, level * 100 / scale));
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN);
        BatteryManager bm = app.getSystemService(BatteryManager.class);
        int current = 0;
        int charge = -1;
        if (bm != null) {
            int microamps = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            current = microamps == Integer.MIN_VALUE ? 0 : Math.abs(microamps / 1000);
            if (status != BatteryManager.BATTERY_STATUS_CHARGING) current = -current;
            int microampHours = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            charge = microampHours == Integer.MIN_VALUE || microampHours <= 0 ? -1 : microampHours / 1000;
        }
        int cycles = Build.VERSION.SDK_INT >= 34 ? i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1) : -1;
        ByteBuffer b = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC);
        b.putInt(percent);
        b.putInt(status);
        b.putInt(i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0));
        b.putInt(i.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true) ? 1 : 0);
        b.putInt(i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0));
        b.putInt(i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0));
        b.putInt(current);
        b.putInt(charge);
        b.putInt(cycles);
        put(b.array());
    }

    private void run() {
        while (true) {
            java.io.ByteArrayOutputStream reports = new java.io.ByteArrayOutputStream();
            LocalSocket s;
            synchronized (lock) {
                while (fresh.isEmpty()) {
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                // Always send the battery record first (#5315).
                byte[] battery = fresh.contains(MAGIC) ? last.get(MAGIC) : null;
                if (battery != null) {
                    reports.write(battery, 0, battery.length);
                }
                for (java.util.Map.Entry<Integer, byte[]> e : last.entrySet()) {
                    int key = e.getKey();
                    if (key == MAGIC || !fresh.contains(key)) continue;
                    byte[] record = e.getValue();
                    reports.write(record, 0, record.length);
                }
                fresh.clear();
                if (reports.size() == 0) continue;
                s = socket;
            }
            try {
                if (s == null) s = connect();
                OutputStream out = s.getOutputStream();
                reports.writeTo(out);
                out.flush();
            } catch (IOException e) {
                lost(s);
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException x) {
                    return;
                }
            }
        }
    }

    private LocalSocket connect() throws IOException {
        LocalSocket s = new LocalSocket();
        try {
            s.connect(new LocalSocketAddress(socketPath(app).getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            if (s.getPeerCredentials().getUid() != android.os.Process.myUid()) {
                throw new IOException("unexpected battery socket peer");
            }
        } catch (IOException e) {
            s.close();
            throw e;
        }
        synchronized (lock) {
            socket = s;
        }
        new Thread(() -> {
            try {
                java.io.InputStream in = new LocalSocketInput(s.getInputStream());
                while (in.read() >= 0) {
                }
            } catch (IOException ignored) {
            }
            lost(s);
        }, "battery-link-watch").start();
        return s;
    }

    private void lost(LocalSocket s) {
        synchronized (lock) {
            if (socket != s) return;
            socket = null;
            fresh.addAll(last.keySet());
            lock.notifyAll();
        }
        if (s != null) {
            try { s.shutdownInput(); } catch (IOException ignored) { }
            try { s.shutdownOutput(); } catch (IOException ignored) { }
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }
}
