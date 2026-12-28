// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.Normalizer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;

/**
 * Unpacks Payload/ from IPA archives into /private/var/mobile/Media/iDroidInbox and wakes
 * the guest daemon via its FIFO.
 */
final class IpaInstaller {
    private static final String TAG = "IpaBox";
    static final String ACTION = "dev.ipabox.app.INSTALL";
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

    static <T> T between(Kernel.OfflineTask<T> task) throws IOException, InterruptedException {
        java.util.concurrent.Future<T> future = worker.submit(task::run);
        try {
            return future.get();
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            if (cause instanceof InterruptedException) {
                Thread.currentThread().interrupt();
                throw (InterruptedException) cause;
            }
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IOException(cause != null ? cause.getMessage() : "Offline maintenance failed", cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        }
    }

    static final class InstallResult {
        final boolean ok;
        final String error;
        final String bundleId;
        final String displayName;
        final String inboxEntry;
        final Bitmap icon;

        InstallResult(boolean ok, String error, String bundleId, String displayName) {
            this(ok, error, bundleId, displayName, null, null);
        }

        InstallResult(boolean ok, String error, String bundleId, String displayName,
                      String inboxEntry, Bitmap icon) {
            this.ok = ok;
            this.error = error;
            this.bundleId = bundleId;
            this.displayName = displayName;
            this.inboxEntry = inboxEntry;
            this.icon = icon;
        }
    }

    private IpaInstaller() { }

    static String displayName(Context c, Uri u) {
        if ("file".equals(u.getScheme())) return u.getLastPathSegment();
        try (Cursor cur = c.getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) return cur.getString(0);
        } catch (RuntimeException e) {
            Log.w(TAG, "no name for " + u, e);
        }
        return null;
    }

    static void handle(Context c, Intent intent, Runnable onComplete) {
        if (intent == null || !ACTION.equals(intent.getAction()) || intent.getClipData() == null) return;
        Context app = c.getApplicationContext();
        ClipData clip = intent.getClipData();
        for (int i = 0; i < clip.getItemCount(); i++) {
            Uri u = clip.getItemAt(i).getUri();
            if (u != null) {
                worker.execute(() -> {
                    boolean ok = install(app, u);
                    if (ok && onComplete != null) onComplete.run();
                });
            }
        }
    }

    private static boolean install(Context c, Uri uri) {
        String name = displayName(c, uri);
        if (name == null) name = String.valueOf(uri.getLastPathSegment());
        String taskId = InstallProgressStore.begin(
                InstallProgressStore.cleanDisplayName(name), null, null, InstallPhase.WAITING);
        File tmpIpa = null;
        try {
            long size = size(c, uri), free = new StatFs(c.getCacheDir().getPath()).getAvailableBytes();
            if (size > free) {
                InstallProgressStore.fail(taskId);
                toast(c, c.getString(R.string.ipa_no_space, Setup.bytes(size), Setup.bytes(free)));
                return false;
            }
            tmpIpa = File.createTempFile("ipa-import-", ".ipa", c.getCacheDir());
            copyUriToFile(c, uri, tmpIpa, size, taskId);
            InstallResult result = installFile(c, tmpIpa, name, taskId, 0.35f, 0.92f);
            if (!result.ok) toast(c, result.error);
            return result.ok;
        } catch (IOException | SecurityException e) {
            InstallProgressStore.fail(taskId);
            Log.e(TAG, "cannot unpack " + uri, e);
            toast(c, c.getString(R.string.ipa_read_failed, name));
            return false;
        } finally {
            if (tmpIpa != null) tmpIpa.delete();
        }
    }

    static InstallResult installFile(Context c, File ipaFile, String displayName) {
        String taskId = InstallProgressStore.begin(
                InstallProgressStore.cleanDisplayName(displayName), null, null, InstallPhase.EXTRACTING);
        return installFile(c, ipaFile, displayName, taskId, 0.05f, 0.92f);
    }

    static InstallResult installFile(Context c, File ipaFile, String displayName,
                                     String taskId, float startProgress, float endProgress) {
        String effectiveId = (taskId != null && !taskId.isEmpty())
                ? taskId
                : InstallProgressStore.begin(
                        InstallProgressStore.cleanDisplayName(displayName), null, null, InstallPhase.EXTRACTING);
        if (ipaFile == null || !ipaFile.isFile()) {
            InstallProgressStore.fail(effectiveId);
            return new InstallResult(false, "Missing IPA file", null, null);
        }
        String name = (displayName != null && !displayName.isEmpty()) ? displayName : ipaFile.getName();
        File inbox = new File(Kernel.home(c), "root/private/var/mobile/Media/iDroidInbox");
        String entry = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date()) + "-" + UUID.randomUUID();
        File part = new File(inbox, entry + ".part");
        try {
            if (!inbox.isDirectory() && !inbox.mkdirs()) {
                InstallProgressStore.fail(effectiveId);
                return new InstallResult(false, "Cannot create inbox directory", null, null);
            }
            InstallProgressStore.updateProgress(effectiveId, InstallPhase.EXTRACTING, startProgress);
            int found = unpackZipFile(c, ipaFile, part, effectiveId, startProgress, endProgress);
            if (found != 0) {
                deleteAll(part);
                InstallProgressStore.fail(effectiveId);
                return new InstallResult(false, c.getString(found < 0 ? R.string.ipa_not_zip : R.string.ipa_no_payload, name), null, null);
            }
            File payloadDir = new File(part, "Payload");
            normalizeExtractedAppPlists(payloadDir);
            String incomplete = IpaPayload.check(part);
            if (incomplete != null) {
                deleteAll(part);
                InstallProgressStore.fail(effectiveId);
                return new InstallResult(false, incomplete, null, null);
            }
            stripEncryptedExtensions(c, part);
            String[] meta = readBundleMetadata(payloadDir);
            Bitmap icon = loadBundleIcon(payloadDir);
            String resolvedName = meta[1] != null ? meta[1] : InstallProgressStore.cleanDisplayName(name);
            if (!part.renameTo(new File(inbox, entry))) {
                deleteAll(part);
                InstallProgressStore.fail(effectiveId);
                return new InstallResult(false, "Cannot finalize inbox entry", null, null);
            }
            InstallProgressStore.markAwaitingRegistration(effectiveId, entry, meta[0], resolvedName, icon);
            wake(new File(inbox, ".wake"));
            return new InstallResult(true, null, meta[0], resolvedName, entry, icon);
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "cannot install uploaded IPA " + name, e);
            deleteAll(part);
            InstallProgressStore.fail(effectiveId);
            return new InstallResult(false, String.valueOf(e.getMessage()), null, null);
        }
    }

    private static String[] readBundleMetadata(File payloadDir) {
        String[] out = new String[] {null, null};
        File[] items = payloadDir.listFiles();
        if (items == null) return out;
        for (File item : items) {
            if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
            File plist = new File(item, "Info.plist");
            if (!plist.isFile()) continue;
            try {
                Map<String, Object> map = BinaryPlist.parse(plist);
                out[0] = BinaryPlist.getString(map, "CFBundleIdentifier");
                String dn = BinaryPlist.getString(map, "CFBundleDisplayName");
                if (dn == null || dn.isEmpty()) dn = BinaryPlist.getString(map, "CFBundleName");
                if (dn == null || dn.isEmpty()) {
                    String n = item.getName();
                    dn = n.endsWith(".app") ? n.substring(0, n.length() - 4) : n;
                }
                out[1] = dn;
                return out;
            } catch (IOException | RuntimeException ignored) { }
        }
        return out;
    }

    private static void normalizeExtractedAppPlists(File payloadDir) {
        File[] items = payloadDir.listFiles();
        if (items == null) return;
        for (File item : items) {
            if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
            File plist = new File(item, "Info.plist");
            if (!plist.isFile()) {
                File[] appFiles = item.listFiles();
                if (appFiles != null) {
                    for (File cand : appFiles) {
                        if (cand.isFile() && "Info.plist".equalsIgnoreCase(cand.getName())) {
                            if (cand.renameTo(plist)) break;
                        }
                    }
                }
            }
            if (plist.isFile()) {
                try {
                    if (BinaryPlist.convertXmlToBinaryInPlace(plist)) {
                        Log.i(TAG, "Converted XML Info.plist to binary for " + item.getName());
                    }
                } catch (IOException | RuntimeException e) {
                    Log.w(TAG, "Could not convert Info.plist for " + item.getName(), e);
                }
            }
        }
    }

    private static Bitmap loadBundleIcon(File payloadDir) {
        File[] items = payloadDir.listFiles();
        if (items == null) return null;
        for (File item : items) {
            if (!item.isDirectory() || !item.getName().endsWith(".app")) continue;
            File plist = new File(item, "Info.plist");
            List<String> iconNames = Collections.emptyList();
            if (plist.isFile()) {
                try {
                    Map<String, Object> map = BinaryPlist.parse(plist);
                    iconNames = BinaryPlist.getIconNames(map);
                } catch (IOException | RuntimeException ignored) { }
            }
            Bitmap bmp = AppRegistry.loadIcon(item, iconNames);
            if (bmp != null) return bmp;
        }
        return null;
    }

    private static void copyUriToFile(Context c, Uri uri, File dst, long expectedSize, String taskId)
            throws IOException {
        try (InputStream raw = c.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("no stream");
            BufferedInputStream in = new BufferedInputStream(raw, 1 << 16);
            try (OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[1 << 16];
                long copied = 0L;
                long lastReport = 0L;
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    copied += n;
                    if (taskId != null && (copied - lastReport >= (128 << 10))) {
                        lastReport = copied;
                        float frac = expectedSize > 0
                                ? Math.min(1f, (float) copied / expectedSize)
                                : (0.85f * (1f - (float) Math.exp(-copied / (32f * 1024f * 1024f))));
                        InstallProgressStore.updateProgress(taskId, InstallPhase.DOWNLOADING, 0.35f * frac);
                    }
                }
                if (taskId != null) {
                    InstallProgressStore.updateProgress(taskId, InstallPhase.DOWNLOADING, 0.35f);
                }
            }
        }
    }

    private static int unpackZipFile(Context c, File ipaFile, File to,
                                     String taskId, float startProgress, float endProgress) throws IOException {
        try {
            return tryUnpackWithCharset(c, ipaFile, to, StandardCharsets.UTF_8, taskId, startProgress, endProgress);
        } catch (IllegalArgumentException utf8Malformed) {
            deleteAll(to);
            Charset fallback = Charset.isSupported("GBK")
                    ? Charset.forName("GBK")
                    : StandardCharsets.ISO_8859_1;
            return tryUnpackWithCharset(c, ipaFile, to, fallback, taskId, startProgress, endProgress);
        } catch (ZipException badZip) {
            Log.w(TAG, "Invalid ZIP archive: " + ipaFile.getName(), badZip);
            return -1;
        }
    }

    private static String payloadPath(ZipEntry entry) {
        String name = entry.getName().replace('\\', '/');
        while (name.startsWith("./")) name = name.substring(2);
        while (name.startsWith("/")) name = name.substring(1);
        if (!name.regionMatches(true, 0, "Payload/", 0, 8)) return null;
        String rel = name.substring(8);
        if (rel.isEmpty() || IpaPayload.sidecar(name)) return null;
        return "Payload/" + Normalizer.normalize(rel, Normalizer.Form.NFD);
    }

    private static int tryUnpackWithCharset(Context c, File ipaFile, File to, Charset charset,
                                            String taskId, float startProgress, float endProgress) throws IOException {
        boolean any = false, payload = false;
        if (!to.isDirectory() && !to.mkdirs()) throw new IOException("cannot make " + to);
        File canonToDir = to.getCanonicalFile();
        String canonTo = canonToDir.getPath();
        Path canonToPath = canonToDir.toPath();
        Set<String> symlinks = UnixZipWriter.readSymlinkEntries(ipaFile, charset);
        byte[] buf = new byte[1 << 16];
        try (ZipFile zip = new ZipFile(ipaFile, charset)) {
            long needed = 0;
            String topAppPrefix = null;
            ZipEntry infoPlistEntry = null;
            List<ZipEntry> iconCandidates = new ArrayList<>();
            for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                String np = entry.isDirectory() ? null : payloadPath(entry);
                if (np != null) {
                    needed = Math.addExact(needed, Math.max(0L, entry.getSize()));
                    if (np.startsWith("Payload/")) {
                        String rest = np.substring(8);
                        int slash = rest.indexOf('/');
                        if (slash > 0) {
                            String appSeg = rest.substring(0, slash);
                            if (appSeg.endsWith(".app") && topAppPrefix == null) {
                                topAppPrefix = "Payload/" + appSeg + "/";
                            }
                            if (topAppPrefix != null && np.startsWith(topAppPrefix)) {
                                String relInApp = np.substring(topAppPrefix.length());
                                if (!relInApp.contains("/")) {
                                    if ("Info.plist".equalsIgnoreCase(relInApp)) {
                                        infoPlistEntry = entry;
                                    } else if (relInApp.toLowerCase(Locale.ROOT).endsWith(".png")) {
                                        iconCandidates.add(entry);
                                    }
                                }
                            }
                        }
                    }
                }
            }
            long free = new StatFs(to.getPath()).getAvailableBytes();
            if (needed > free) {
                throw new IOException(c.getString(R.string.ipa_no_space, Setup.bytes(needed), Setup.bytes(free)));
            }
            if (taskId != null) {
                peekZipMetadataAndIcon(zip, infoPlistEntry, iconCandidates, taskId);
            }
            long written = 0L;
            long lastReported = 0L;
            for (Enumeration<? extends ZipEntry> all = zip.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement();
                any = true;
                String normalized = payloadPath(e);
                if (normalized == null) continue;
                File f = new File(canonToDir, normalized);
                Path destLex = f.toPath().normalize();
                if (!destLex.startsWith(canonToPath) || destLex.equals(canonToPath)) continue;
                payload = true;
                if (e.isDirectory()) {
                    if (!f.getCanonicalPath().startsWith(canonTo + File.separator)) continue;
                    f.mkdirs();
                    continue;
                }
                File parent = f.getParentFile();
                if (parent != null) {
                    parent.mkdirs();
                    String parentCanon = parent.getCanonicalPath();
                    if (!parentCanon.equals(canonTo) && !parentCanon.startsWith(canonTo + File.separator)) continue;
                }
                if (symlinks.contains(e.getName())) {
                    String linkTarget = readSymlinkTarget(zip, e);
                    Path linkParent = destLex.getParent();
                    if (linkTarget == null || linkTarget.isEmpty() || linkTarget.indexOf('\0') >= 0
                            || linkTarget.startsWith("/") || linkParent == null
                            || !linkParent.resolve(linkTarget).normalize().startsWith(canonToPath)) {
                        continue;
                    }
                    if (Files.isSymbolicLink(f.toPath()) || f.isFile()) f.delete();
                    try {
                        Os.symlink(linkTarget, f.getPath());
                    } catch (ErrnoException err) {
                        throw new IOException("Cannot create symlink " + f.getName() + ": " + err.getMessage(), err);
                    }
                    continue;
                }
                if (!f.getCanonicalPath().startsWith(canonTo + File.separator)) continue;
                if (Files.isSymbolicLink(f.toPath())) f.delete();
                try (InputStream in = zip.getInputStream(e); OutputStream out = new FileOutputStream(f)) {
                    for (int n; (n = in.read(buf)) > 0; ) {
                        while (n < buf.length) {
                            int more = in.read(buf, n, buf.length - n);
                            if (more <= 0) break;
                            n += more;
                        }
                        out.write(buf, 0, n);
                        written += n;
                        if (taskId != null && (written - lastReported >= (256 << 10))) {
                            lastReported = written;
                            float frac = needed > 0 ? Math.min(1f, (float) written / needed) : 0.5f;
                            float p = startProgress + (endProgress - startProgress) * frac;
                            InstallProgressStore.updateProgress(taskId, InstallPhase.EXTRACTING, p);
                        }
                    }
                }
            }
            if (taskId != null && payload) {
                InstallProgressStore.updateProgress(taskId, InstallPhase.EXTRACTING, endProgress);
            }
        }
        return !any ? -1 : payload ? 0 : 1;
    }

    @SuppressWarnings("unchecked")
    private static void peekZipMetadataAndIcon(ZipFile zip, ZipEntry infoPlistEntry,
                                               List<ZipEntry> iconCandidates, String taskId) {
        String bundleId = null;
        String displayName = null;
        List<String> iconPrefixes = Collections.emptyList();
        if (infoPlistEntry != null) {
            try {
                byte[] raw = readZipEntryBytes(zip, infoPlistEntry, 4 << 20);
                if (raw != null) {
                    Object parsed = BinaryPlist.parse(raw);
                    if (parsed instanceof Map) {
                        Map<String, Object> map = (Map<String, Object>) parsed;
                        bundleId = BinaryPlist.getString(map, "CFBundleIdentifier");
                        displayName = BinaryPlist.getString(map, "CFBundleDisplayName");
                        if (displayName == null || displayName.isEmpty()) {
                            displayName = BinaryPlist.getString(map, "CFBundleName");
                        }
                        iconPrefixes = BinaryPlist.getIconNames(map);
                    }
                }
            } catch (IOException | RuntimeException ignored) { }
        }
        Bitmap icon = null;
        if (!iconCandidates.isEmpty()) {
            ZipEntry best = pickBestIconEntry(iconCandidates, iconPrefixes);
            if (best != null) {
                try {
                    byte[] rawIcon = readZipEntryBytes(zip, best, 4 << 20);
                    if (rawIcon != null) {
                        icon = AppRegistry.decodeIconBytes(rawIcon);
                    }
                } catch (IOException | RuntimeException ignored) { }
            }
        }
        InstallProgressStore.updateMeta(taskId, displayName, bundleId, icon);
    }

    private static ZipEntry pickBestIconEntry(List<ZipEntry> candidates, List<String> prefixes) {
        List<String> lowerPrefixes = new ArrayList<>();
        if (prefixes != null) {
            for (String p : prefixes) {
                if (p != null && !p.isEmpty()) lowerPrefixes.add(p.toLowerCase(Locale.ROOT));
            }
        }
        ZipEntry best = null;
        int bestScore = Integer.MIN_VALUE;
        for (ZipEntry e : candidates) {
            String full = e.getName().replace('\\', '/');
            int slash = full.lastIndexOf('/');
            String fileName = slash >= 0 ? full.substring(slash + 1) : full;
            String lower = fileName.toLowerCase(Locale.ROOT);
            if (lower.contains("launch") || lower.contains("default")) continue;
            int score = 0;
            boolean matchedPrefix = false;
            for (String lp : lowerPrefixes) {
                if (lower.equals(lp + "@3x.png")) { score = 100; matchedPrefix = true; break; }
                if (lower.equals(lp + "@2x.png")) { score = 90; matchedPrefix = true; break; }
                if (lower.equals(lp + ".png") || lower.equals(lp)) { score = 80; matchedPrefix = true; break; }
                if (lower.startsWith(lp)) { score = 70; matchedPrefix = true; }
            }
            if (!matchedPrefix) {
                if (lower.startsWith("appicon60x60@3x")) score = 65;
                else if (lower.startsWith("appicon60x60@2x")) score = 60;
                else if (lower.startsWith("appicon")) score = 50;
                else if (lower.startsWith("icon")) score = 40;
                else continue;
            }
            if (lower.contains("@3x")) score += 6;
            else if (lower.contains("@2x")) score += 3;
            if (score > bestScore || (score == bestScore && best != null && e.getSize() > best.getSize())) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    private static byte[] readZipEntryBytes(ZipFile zip, ZipEntry entry, int maxBytes) throws IOException {
        try (InputStream in = zip.getInputStream(entry)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int total = 0;
            for (int n; (n = in.read(buf)) > 0; ) {
                total += n;
                if (total > maxBytes) return null;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String readSymlinkTarget(ZipFile zip, ZipEntry e) throws IOException {
        try (InputStream in = zip.getInputStream(e)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream(128);
            byte[] b = new byte[512];
            int total = 0;
            for (int n; (n = in.read(b)) > 0; ) {
                total += n;
                if (total > 4096) return null;
                out.write(b, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static long size(Context c, Uri u) {
        try (Cursor cur = c.getContentResolver().query(u, new String[] {OpenableColumns.SIZE}, null, null, null)) {
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) return cur.getLong(0);
        } catch (RuntimeException e) {
            Log.w(TAG, "no size for " + u, e);
        }
        return -1;
    }

    static boolean quickAction(Context c, byte command) {
        return signal(new File(ContainerDevice.PHONE.home(c), "quick-actions.fifo"), command);
    }

    private static boolean signal(File fifo, byte command) {
        try {
            FileDescriptor fd = Os.open(fifo.getPath(),
                    OsConstants.O_WRONLY | OsConstants.O_NONBLOCK | OsConstants.O_NOFOLLOW, 0);
            try {
                return OsConstants.S_ISFIFO(Os.fstat(fd).st_mode) && Os.write(fd, new byte[] {command}, 0, 1) == 1;
            } finally {
                Os.close(fd);
            }
        } catch (ErrnoException | IOException e) {
            Log.i(TAG, "Guest FIFO unavailable: " + e.getMessage());
            return false;
        }
    }

    private static void wake(File fifo) {
        try {
            FileDescriptor fd = Os.open(fifo.getPath(), OsConstants.O_WRONLY | OsConstants.O_NONBLOCK, 0);
            try {
                Os.write(fd, new byte[] {'\n'}, 0, 1);
            } finally {
                Os.close(fd);
            }
        } catch (ErrnoException | IOException e) {
            Log.i(TAG, "daemon not reading yet (" + e.getMessage() + "): will install on start");
        }
    }

    private static void toast(Context c, String text) {
        Log.w(TAG, text);
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, text, Toast.LENGTH_LONG).show());
    }

    private static void stripEncryptedExtensions(Context c, File staging) {
        List<File> encrypted = IpaPayload.encryptedExtensions(staging);
        if (encrypted.isEmpty()) return;
        StringBuilder names = new StringBuilder();
        for (File ext : encrypted) {
            deleteAll(ext);
            String extName = ext.getName().replaceFirst("\\.appex$", "");
            Log.i(TAG, "Stripped App Store-encrypted extension: " + extName);
            if (names.length() > 0) names.append(", ");
            names.append(extName);
        }
        if (names.length() > 0) {
            toast(c, c.getString(R.string.ipa_stripped_encrypted_ext, names.toString()));
        }
    }

    private static void deleteAll(File f) {
        if (!Files.isSymbolicLink(f.toPath())) {
            File[] children = f.listFiles();
            if (children != null) for (File ch : children) deleteAll(ch);
        }
        f.delete();
    }
}
