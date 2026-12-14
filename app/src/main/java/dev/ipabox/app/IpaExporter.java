// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.system.ErrnoException;
import android.system.Os;

import androidx.core.content.FileProvider;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Packages an installed third-party iOS {@code .app} bundle into a shareable {@code .ipa} archive
 * ({@code Payload/<AppName>.app/...}) without including private app data.
 */
final class IpaExporter {
    static final String PROVIDER_AUTHORITY = "dev.ipabox.app.updates";
    private static final int BUFFER_BYTES = 128 << 10;
    private static final long PROGRESS_STEP_BYTES = 256L << 10;
    private static final Set<String> NO_COMPRESS_EXTS = new HashSet<>(Arrays.asList(
            "png", "jpg", "jpeg", "webp", "gif",
            "mp3", "mp4", "m4a", "mov", "aac", "ogg",
            "zip", "gz", "bz2", "xz", "7z",
            "car", "pvr", "ktx", "astc", "pak", "fsb", "bank"
    ));

    interface ProgressListener {
        void onProgress(long doneBytes, long totalBytes, String currentEntry);
    }

    private enum Kind { DIR, SYMLINK, FILE }

    private static final class ExportEntry {
        final File file;
        final String zipPath;
        final Kind kind;
        final int perms;
        final String linkTarget;
        final long lastModifiedMs;

        ExportEntry(File file, String zipPath, Kind kind, int perms, String linkTarget, long lastModifiedMs) {
            this.file = file;
            this.zipPath = zipPath;
            this.kind = kind;
            this.perms = perms;
            this.linkTarget = linkTarget;
            this.lastModifiedMs = lastModifiedMs;
        }
    }

    private IpaExporter() { }

    static File exportCacheDir(Context c) {
        return new File(c.getCacheDir(), "exports");
    }

    static String suggestedFileName(AppRegistry.AppInfo app) {
        String rawName = (app.displayName != null && !app.displayName.trim().isEmpty())
                ? app.displayName : app.bundleId;
        String safeName = sanitizeSegment(rawName);
        if (safeName.isEmpty()) safeName = "App";
        String safeVer = sanitizeSegment(app.version);
        return safeVer.isEmpty() ? (safeName + ".ipa") : (safeName + "-" + safeVer + ".ipa");
    }

    private static String sanitizeSegment(String input) {
        if (input == null) return "";
        String cleaned = input.replaceAll("[/\\\\:*?\"<>|\\r\\n\\t]+", "_").trim();
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1).trim();
        return cleaned;
    }

    static long exportToStream(
            AppRegistry.AppInfo app,
            OutputStream rawOut,
            ProgressListener listener,
            AtomicBoolean cancelled
    ) throws IOException {
        if (app == null || app.system) {
            throw new IOException("Only third-party installed apps can be exported.");
        }
        File appDir = app.bundleDir;
        if (appDir == null || !appDir.isDirectory() || !appDir.getName().endsWith(".app")) {
            throw new IOException("App bundle directory is missing.");
        }

        String appName = appDir.getName();
        String rootZipPath = "Payload/" + appName;
        List<ExportEntry> entries = new ArrayList<>();
        long[] totalHolder = { 0L };
        collect(appDir, rootZipPath, entries, totalHolder, cancelled);

        long totalBytes = totalHolder[0];
        if (listener != null) listener.onProgress(0L, totalBytes, appName);

        long[] doneHolder = { 0L };
        long[] lastReportedHolder = { -PROGRESS_STEP_BYTES };

        try (UnixZipWriter zip = new UnixZipWriter(new BufferedOutputStream(rawOut, BUFFER_BYTES))) {
            long rootTime = appDir.lastModified();
            zip.addDirectory("Payload/", 0755, rootTime);
            zip.addDirectory(rootZipPath + "/", lstatPerms(appDir, 0755), rootTime);

            for (ExportEntry entry : entries) {
                checkCancelled(cancelled);
                if (entry.kind == Kind.DIR) {
                    zip.addDirectory(entry.zipPath, entry.perms, entry.lastModifiedMs);
                } else if (entry.kind == Kind.SYMLINK) {
                    zip.addSymlink(entry.zipPath, entry.linkTarget, entry.lastModifiedMs);
                } else {
                    if (listener != null) {
                        listener.onProgress(doneHolder[0], totalBytes, entry.file.getName());
                        lastReportedHolder[0] = doneHolder[0];
                    }
                    boolean compress = shouldCompress(entry.file.getName());
                    zip.addFile(entry.zipPath, entry.file, entry.perms, compress, count -> {
                        doneHolder[0] += count;
                        if (listener != null && doneHolder[0] - lastReportedHolder[0] >= PROGRESS_STEP_BYTES) {
                            lastReportedHolder[0] = doneHolder[0];
                            listener.onProgress(doneHolder[0], totalBytes, entry.file.getName());
                        }
                    }, cancelled);
                }
            }
        }

        if (listener != null) listener.onProgress(totalBytes, totalBytes, appName);
        return totalBytes;
    }

    static File exportForShare(
            Context c,
            AppRegistry.AppInfo app,
            ProgressListener listener,
            AtomicBoolean cancelled
    ) throws IOException {
        File dir = exportCacheDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create export cache directory");
        }
        File[] old = dir.listFiles();
        if (old != null) {
            for (File f : old) {
                f.delete();
            }
        }
        String fileName = suggestedFileName(app);
        File target = new File(dir, fileName);
        File part = new File(dir, fileName + ".part");
        boolean ok = false;
        try (OutputStream out = new FileOutputStream(part)) {
            exportToStream(app, out, listener, cancelled);
            ok = true;
        } finally {
            if (!ok) {
                part.delete();
            }
        }
        if (target.exists() && !target.delete()) {
            part.delete();
            throw new IOException("Cannot replace previous export file");
        }
        if (!part.renameTo(target)) {
            part.delete();
            throw new IOException("Cannot finalize exported IPA file");
        }
        return target;
    }

    static void exportToUri(
            Context c,
            AppRegistry.AppInfo app,
            Uri targetUri,
            ProgressListener listener,
            AtomicBoolean cancelled
    ) throws IOException {
        boolean ok = false;
        try (OutputStream out = c.getContentResolver().openOutputStream(targetUri, "w")) {
            if (out == null) {
                throw new IOException("Cannot open destination URI");
            }
            exportToStream(app, out, listener, cancelled);
            ok = true;
        } finally {
            if (!ok) {
                try {
                    DocumentsContract.deleteDocument(c.getContentResolver(), targetUri);
                } catch (Exception ignored) { }
            }
        }
    }

    static void shareExportedFile(Activity activity, File ipaFile) {
        Uri uri = FileProvider.getUriForFile(activity, PROVIDER_AUTHORITY, ipaFile);
        Intent send = new Intent(Intent.ACTION_SEND)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .putExtra(Intent.EXTRA_SUBJECT, ipaFile.getName())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(ClipData.newRawUri(ipaFile.getName(), uri));
        Intent chooser = Intent.createChooser(send, ipaFile.getName());
        chooser.putExtra(
                Intent.EXTRA_EXCLUDE_COMPONENTS,
                new ComponentName[] { new ComponentName(activity, InstallActivity.class) }
        );
        activity.startActivity(chooser);
    }

    private static void collect(
            File dir,
            String zipBase,
            List<ExportEntry> entries,
            long[] totalBytes,
            AtomicBoolean cancelled
    ) throws IOException {
        checkCancelled(cancelled);
        File[] children = dir.listFiles();
        if (children == null) return;
        Arrays.sort(children, (a, b) -> a.getName().compareTo(b.getName()));

        for (File child : children) {
            checkCancelled(cancelled);
            String name = child.getName();
            if (shouldSkip(name)) continue;

            String childZip = zipBase + "/" + name;
            Path childPath = child.toPath();
            if (Files.isSymbolicLink(childPath)) {
                String linkTarget = readLinkTarget(child, childPath);
                if (linkTarget != null) {
                    entries.add(new ExportEntry(child, childZip, Kind.SYMLINK, 0777, linkTarget, child.lastModified()));
                }
                continue;
            }
            if (child.isDirectory()) {
                int perms = lstatPerms(child, 0755);
                entries.add(new ExportEntry(child, childZip + "/", Kind.DIR, perms, null, child.lastModified()));
                collect(child, childZip, entries, totalBytes, cancelled);
            } else if (child.isFile()) {
                int fallbackPerms = child.canExecute() ? 0755 : 0644;
                int perms = lstatPerms(child, fallbackPerms);
                long len = child.length();
                if (len > 0) totalBytes[0] += len;
                entries.add(new ExportEntry(child, childZip, Kind.FILE, perms, null, child.lastModified()));
            }
        }
    }

    private static boolean shouldSkip(String name) {
        return ".DS_Store".equals(name)
                || ".com.apple.mobile_container_manager.metadata.plist".equals(name)
                || name.startsWith("._");
    }

    private static boolean shouldCompress(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot + 1 >= name.length()) return true;
        String ext = name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return !NO_COMPRESS_EXTS.contains(ext);
    }

    private static int lstatPerms(File f, int fallback) {
        try {
            return Os.lstat(f.getPath()).st_mode & 07777;
        } catch (ErrnoException e) {
            return fallback;
        }
    }

    private static String readLinkTarget(File f, Path p) {
        try {
            return Os.readlink(f.getPath());
        } catch (ErrnoException e) {
            try {
                return Files.readSymbolicLink(p).toString();
            } catch (IOException ignored) {
                return null;
            }
        }
    }

    private static void checkCancelled(AtomicBoolean cancelled) throws UnixZipWriter.CancelledException {
        if (cancelled != null && cancelled.get()) throw new UnixZipWriter.CancelledException();
    }
}
