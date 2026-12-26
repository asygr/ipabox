// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/** Read-only bridge for a user-chosen Android folder served to iOS Files (#1730). */
final class AndroidFolder {
    private static final String TAG = "IpaBox";
    private static final String PREF_KEY = "phone";
    private static final String HELPER_PREFIX = "assets/share/";
    private static final String PROVIDER_PREFIX = "assets/share/Payload/Install.app/PlugIns/Folder.appex/";
    private static final int READ = Intent.FLAG_GRANT_READ_URI_PERMISSION;
    private static final String[] COLUMNS = {
        Document.COLUMN_DOCUMENT_ID,
        Document.COLUMN_DISPLAY_NAME,
        Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE,
        Document.COLUMN_LAST_MODIFIED,
    };
    private static final ThreadPoolExecutor readers = new ThreadPoolExecutor(
            3, 3, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(6));
    private static LocalSocket active;

    private AndroidFolder() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("shared-folders", Context.MODE_PRIVATE);
    }

    static String savedUri(Context c) {
        return prefs(c).getString(PREF_KEY, null);
    }

    static String queryLabel(Context c) {
        String saved = savedUri(c);
        if (saved == null) return null;
        try {
            Uri tree = Uri.parse(saved);
            Uri root = DocumentsContract.buildDocumentUriUsingTree(
                    tree, DocumentsContract.getTreeDocumentId(tree));
            try (Cursor cur = c.getContentResolver().query(
                    root, new String[] {Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) return cur.getString(0);
            }
        } catch (SecurityException | IllegalArgumentException e) {
            Log.i(TAG, "Shared folder unavailable");
        }
        return null;
    }

    static boolean setTreeUri(Context c, Uri tree) {
        Context app = c.getApplicationContext();
        String newUri = null;
        if (tree != null) {
            if (!DocumentsContract.isTreeUri(tree)) return false;
            try {
                app.getContentResolver().takePersistableUriPermission(tree, READ);
            } catch (SecurityException e) {
                Log.w(TAG, "Cannot retain folder read access", e);
                return false;
            }
            newUri = tree.toString();
        }
        SharedPreferences p = prefs(app);
        String old = p.getString(PREF_KEY, null);
        SharedPreferences.Editor ed = p.edit();
        if (newUri == null) ed.remove(PREF_KEY); else ed.putString(PREF_KEY, newUri);
        ed.apply();
        if (newUri == null) {
            stop();
        } else {
            new Thread(() -> {
                ensureHelperInstalled(app);
                start(app);
            }, "Start shared folder").start();
        }
        if (old != null && !old.equals(newUri)) {
            try {
                app.getContentResolver().releasePersistableUriPermission(Uri.parse(old), READ);
            } catch (SecurityException e) {
                Log.i(TAG, "Folder permission already revoked");
            }
        }
        return true;
    }

    private static boolean isHelperInstalled(File root) {
        File apps = new File(root, "private/var/containers/Bundle/Application");
        File[] dirs = apps.listFiles();
        if (dirs == null) return false;
        for (File d : dirs) {
            if (new File(d, "Install.app/PlugIns/Folder.appex/Info.plist").isFile()) return true;
        }
        return false;
    }

    private static synchronized void ensureHelperInstalled(Context app) {
        if (!Kernel.hasFirmware(app)) return;
        File root = new File(Kernel.home(app), "root");
        if (isHelperInstalled(root)) return;
        File inbox = new File(root, "private/var/mobile/Media/iDroidInbox");
        if (!inbox.isDirectory() && !inbox.mkdirs()) return;
        File stage = new File(inbox, "ipabox-helper-install.part");
        File target = new File(inbox, "ipabox-helper-install");
        if (target.exists()) return;
        try {
            int copied = BundleAssets.install(
                    new File(app.getApplicationInfo().sourceDir),
                    HELPER_PREFIX,
                    stage,
                    false,
                    GuestFiles::chmod);
            if (copied >= 2 && stage.renameTo(target)) {
                ContainerBridge.wakeInbox(app);
            } else {
                FirmwareInstall.deleteTree(stage);
            }
        } catch (IOException e) {
            Log.w(TAG, "Cannot stage iDroid helper", e);
            FirmwareInstall.deleteTree(stage);
        }
    }

    static synchronized void stop() {
        LocalSocket socket = active;
        active = null;
        if (socket == null) return;
        try {
            android.system.Os.shutdown(socket.getFileDescriptor(), android.system.OsConstants.SHUT_RDWR);
        } catch (android.system.ErrnoException e) {
            Log.w(TAG, "Cannot shut down folder listener", e);
        }
    }

    static synchronized void start(Context context) {
        Context app = context.getApplicationContext();
        String saved = prefs(app).getString(PREF_KEY, null);
        if (saved == null || !app.getContentResolver().getPersistedUriPermissions().stream()
                .anyMatch(p -> p.isReadPermission() && saved.equals(p.getUri().toString()))) {
            stop();
            return;
        }
        File home = Kernel.home(app);
        File path = new File(home, "folder.sock");
        if (active != null && path.exists()) return;
        stop();
        ensureHelperInstalled(app);
        if (GuestFiles.copy(app, PROVIDER_PREFIX, new File(home, "folder-provider")) == 0) return;
        path.delete();
        LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_STREAM);
        LocalServerSocket server;
        try {
            socket.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            server = new LocalServerSocket(socket.getFileDescriptor());
        } catch (IOException e) {
            try {
                socket.close();
            } catch (IOException close) {
                e.addSuppressed(close);
            }
            Log.e(TAG, "Cannot start Android folder listener", e);
            return;
        }
        active = socket;
        new Thread(() -> {
            try {
                for (;;) {
                    LocalSocket client = server.accept();
                    try {
                        readers.execute(() -> serve(app, client));
                    } catch (RejectedExecutionException busy) {
                        try {
                            client.close();
                        } catch (IOException e) {
                            Log.w(TAG, "Closing excess client", e);
                        }
                    }
                }
            } catch (IOException e) {
                synchronized (AndroidFolder.class) {
                    if (active == socket) {
                        active = null;
                        Log.e(TAG, "Android folder listener stopped", e);
                    }
                }
            } finally {
                try {
                    socket.close();
                } catch (IOException e) {
                    Log.w(TAG, "Closing folder listener", e);
                }
            }
        }, "Android folder").start();
    }

    private static void frame(DataOutputStream out, byte[] bytes) throws IOException {
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static void serve(Context app, LocalSocket peer) {
        try (LocalSocket socket = peer) {
            socket.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            int length = in.readInt();
            if (length < 1 || length > 65536) return;
            byte[] bytes = new byte[length];
            in.readFully(bytes);
            String saved = prefs(app).getString(PREF_KEY, null);
            if (saved == null) {
                frame(out, "{\"error\":\"offline\"}".getBytes(StandardCharsets.UTF_8));
            } else {
                JSONObject request = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                try {
                    respond(app, saved, request, out);
                } catch (FileNotFoundException e) {
                    frame(out, "{\"error\":\"missing\"}".getBytes(StandardCharsets.UTF_8));
                }
            }
            out.flush();
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Folder request failed: " + e.getClass().getSimpleName());
        }
    }

    private static void respond(Context app, String saved, JSONObject request,
                                DataOutputStream out) throws IOException, JSONException {
        Uri tree = Uri.parse(saved);
        ContentResolver resolver = app.getContentResolver();
        String op = request.getString("op");
        JSONArray path = request.getJSONArray("path");
        String id = DocumentsContract.getTreeDocumentId(tree);
        if (path.length() == 0 && "item".equals(op)) {
            Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            try (Cursor c = resolver.query(root, new String[] {Document.COLUMN_MIME_TYPE}, null, null, null)) {
                if (c == null || !c.moveToFirst() || !Document.MIME_TYPE_DIR.equals(c.getString(0)))
                    throw new FileNotFoundException();
            } catch (FileNotFoundException | SecurityException | IllegalArgumentException e) {
                frame(out, "{\"error\":\"offline\"}".getBytes(StandardCharsets.UTF_8));
                return;
            }
        }
        JSONObject item = new JSONObject().put("name", "Android").put("folder", true);
        for (int i = 0; i < path.length(); i++) {
            String child = path.getString(i);
            item = children(resolver, tree, id, child).getJSONObject(0);
            id = child;
        }
        JSONObject result = new JSONObject().put("item", item);
        if ("list".equals(op)) result.put("children", children(resolver, tree, id, null));
        if (!"get".equals(op)) {
            frame(out, result.toString().getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (item.getBoolean("folder")) throw new FileNotFoundException();
        try (InputStream source = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))) {
            if (source == null) throw new FileNotFoundException();
            frame(out, result.toString().getBytes(StandardCharsets.UTF_8));
            streamFile(source, out, () -> saved.equals(prefs(app).getString(PREF_KEY, null)));
        }
    }

    static void streamFile(InputStream source, DataOutputStream out, BooleanSupplier allowed)
            throws IOException {
        byte[] buffer = new byte[65536];
        for (int n; (n = source.read(buffer)) != -1; ) {
            if (!allowed.getAsBoolean()) throw new IOException("revoked");
            if (n == 0) continue;
            out.writeInt(n);
            out.write(buffer, 0, n);
        }
        out.writeInt(0);
    }

    private static JSONArray children(ContentResolver resolver, Uri tree, String parent, String wanted)
            throws IOException, JSONException {
        Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        JSONArray rows = new JSONArray();
        try (Cursor c = resolver.query(uri, COLUMNS, null, null, null)) {
            if (c == null) throw new IOException("No directory listing");
            while (c.moveToNext()) {
                String id = c.getString(0);
                if (wanted != null && !wanted.equals(id)) continue;
                JSONObject entry = new JSONObject().put("id", id).put("name", c.getString(1))
                        .put("folder", Document.MIME_TYPE_DIR.equals(c.getString(2)));
                if (!c.isNull(3)) entry.put("size", c.getLong(3));
                if (!c.isNull(4)) entry.put("modified", c.getLong(4));
                rows.put(entry);
                if (wanted != null) return rows;
            }
        }
        if (wanted != null) throw new FileNotFoundException();
        return rows;
    }
}
