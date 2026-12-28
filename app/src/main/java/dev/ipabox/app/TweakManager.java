// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

/**
 * Manages tweaks (.dylib + Filter .plist) across both RootHide ({@code .jbroot-*}) and Rootless
 * ({@code /var/jb}) bootstraps while synchronizing bidirectionally with Irisin / {@code dpkg}.
 */
public final class TweakManager {
    private static final String TAG = "IpaBox";
    private static final String DISABLED_SUFFIX = ".disabled";
    private static final Set<String> CORE_INJECTORS = new HashSet<>(Arrays.asList(
            "tweakinject.dylib",
            "tweakloader.dylib",
            "libellekit.dylib",
            "libinjector.dylib",
            "substrateloader.dylib",
            "libroothide.dylib",
            "oldabi.dylib"
    ));

    public static final class TweakItem {
        public final String id;
        public final String fileName;
        public final boolean enabled;
        public final long sizeBytes;
        public final long lastModified;
        public final List<String> bundles;
        public final List<String> executables;
        public final List<String> classes;
        public final boolean hasPlist;
        public final String packageId;
        public final String packageName;
        public final String packageVersion;

        TweakItem(String id, String fileName, boolean enabled, long sizeBytes, long lastModified,
                  List<String> bundles, List<String> executables, List<String> classes, boolean hasPlist,
                  String packageId, String packageName, String packageVersion) {
            this.id = id;
            this.fileName = fileName;
            this.enabled = enabled;
            this.sizeBytes = sizeBytes;
            this.lastModified = lastModified;
            this.bundles = bundles;
            this.executables = executables;
            this.classes = classes;
            this.hasPlist = hasPlist;
            this.packageId = packageId;
            this.packageName = packageName;
            this.packageVersion = packageVersion;
        }
    }

    public static final class ImportResult {
        public final List<String> importedIds;
        public final String error;

        ImportResult(List<String> importedIds, String error) {
            this.importedIds = importedIds;
            this.error = error;
        }
    }

    private TweakManager() { }

    private static TweakDpkgSync.ResolvedBootstrap resolveActiveBootstrap(Context c) {
        File guestRoot = new File(Kernel.home(c), "root");
        DaemonClient.BootstrapInfo info = DaemonClient.readLocalBootstrap(guestRoot);
        if ((info == null || !info.isCompleted()) && DaemonClient.socketFile(guestRoot).exists()) {
            try {
                DaemonClient.BootstrapInfo live =
                        DaemonClient.forRoot(guestRoot).installedBootstrap(DaemonClient.PROBE_TIMEOUT_MS);
                if (live != null && live.installed && live.isCompleted()) {
                    info = live;
                }
            } catch (IOException ignored) { }
        }
        TweakDpkgSync.ResolvedBootstrap resolved = TweakDpkgSync.resolveBootstrap(
                guestRoot,
                info != null ? info.layout : null,
                info != null ? info.jbroot : null);
        try {
            TweakDpkgSync.healAndNormalizeLayout(guestRoot, resolved.hostJbDir, resolved.isRootHide());
            File tiDir = new File(resolved.hostJbDir, "usr/lib/TweakInject");
            if (tiDir.isDirectory()) {
                SileoBootstrap.setPosixMode(tiDir, 0755, true);
            }
        } catch (IOException e) {
            Log.w(TAG, "healAndNormalizeLayout warning", e);
        }
        return resolved;
    }

    public static File tweakDir(Context c) {
        TweakDpkgSync.ResolvedBootstrap bs = resolveActiveBootstrap(c);
        return new File(bs.hostJbDir, "usr/lib/TweakInject");
    }

    private static boolean isCoreInjector(String baseName) {
        String lower = baseName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(DISABLED_SUFFIX)) {
            lower = lower.substring(0, lower.length() - DISABLED_SUFFIX.length());
        }
        return CORE_INJECTORS.contains(lower);
    }

    public static List<TweakItem> listTweaks(Context c) {
        File guestRoot = new File(Kernel.home(c), "root");
        TweakDpkgSync.ResolvedBootstrap bs = resolveActiveBootstrap(c);
        TweakDpkgSync.DpkgSnapshot dpkg = TweakDpkgSync.readDpkgSnapshot(
                guestRoot, bs.hostJbDir, bs.isRootHide(), CORE_INJECTORS);

        File primaryDir = new File(bs.hostJbDir, "usr/lib/TweakInject");
        File secondaryDir = TweakDpkgSync.resolveInBootstrap(
                guestRoot, bs.hostJbDir, bs.isRootHide(), "Library/MobileSubstrate/DynamicLibraries");

        List<File> scanDirs = new ArrayList<>(2);
        if (primaryDir.isDirectory()) scanDirs.add(primaryDir);
        if (secondaryDir != null && secondaryDir.isDirectory()) {
            try {
                if (!primaryDir.isDirectory()
                        || !secondaryDir.getCanonicalPath().equals(primaryDir.getCanonicalPath())) {
                    scanDirs.add(secondaryDir);
                }
            } catch (IOException ignored) { }
        }

        Map<String, TweakItem> itemsById = new LinkedHashMap<>();
        for (File dir : scanDirs) {
            File[] files = dir.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.isFile()) continue;
                String name = f.getName();
                if (isCoreInjector(name)) continue;

                boolean enabled;
                String id;
                if (name.endsWith(".dylib")) {
                    enabled = true;
                    id = name.substring(0, name.length() - 6);
                } else if (name.endsWith(".dylib" + DISABLED_SUFFIX)) {
                    enabled = false;
                    id = name.substring(0, name.length() - (6 + DISABLED_SUFFIX.length()));
                } else {
                    continue;
                }
                if (id.isEmpty() || itemsById.containsKey(id)) continue;

                // If a disabled tweak's owning package was uninstalled in Irisin, clean up the
                // leftover .disabled file so both managers stay consistent.
                File sidecar = new File(dir, TweakDpkgSync.SIDECAR_PKG_PREFIX + id);
                String sidecarPkg = readSidecarPkg(sidecar);
                if (!enabled && dpkg.hasStatusFile && sidecarPkg != null
                        && !dpkg.installedPackages.containsKey(sidecarPkg)) {
                    f.delete();
                    new File(dir, id + ".plist").delete();
                    sidecar.delete();
                    continue;
                }

                TweakDpkgSync.DpkgPackageMeta meta = dpkg.byTweakId.get(id);
                if (meta == null && sidecarPkg != null) {
                    meta = dpkg.installedPackages.get(sidecarPkg);
                }
                if (meta == null) {
                    meta = dpkg.installedPackages.get(TweakDpkgSync.localPackageId(id));
                }
                itemsById.put(id, buildTweakItem(dir, f, id, name, enabled, meta));
            }
        }

        // Include any dpkg-installed tweak dylibs whose .list path was outside the primary scan
        // or not yet seen (e.g. custom symlinked subdirectories).
        for (Map.Entry<String, TweakDpkgSync.DpkgPackageMeta> entry : dpkg.byTweakId.entrySet()) {
            String id = entry.getKey();
            if (itemsById.containsKey(id)) continue;
            TweakDpkgSync.DpkgPackageMeta meta = entry.getValue();
            File dylib = meta.dylibFilesById.get(id);
            if (dylib == null) continue;
            File parent = dylib.getParentFile();
            if (dylib.isFile()) {
                itemsById.put(id, buildTweakItem(parent, dylib, id, dylib.getName(), true, meta));
            } else {
                File dis = new File(parent, id + ".dylib" + DISABLED_SUFFIX);
                if (dis.isFile()) {
                    itemsById.put(id, buildTweakItem(parent, dis, id, dis.getName(), false, meta));
                }
            }
        }

        List<TweakItem> out = new ArrayList<>(itemsById.values());
        Collections.sort(out, (a, b) -> {
            if (a.enabled != b.enabled) return a.enabled ? -1 : 1;
            return a.id.compareToIgnoreCase(b.id);
        });
        return out;
    }

    private static TweakItem buildTweakItem(File dir, File dylibFile, String id, String fileName,
                                            boolean enabled, TweakDpkgSync.DpkgPackageMeta meta) {
        File plistFile = dir != null ? new File(dir, id + ".plist") : null;
        boolean hasPlist = plistFile != null && plistFile.isFile();
        List<String> bundles = Collections.emptyList();
        List<String> executables = Collections.emptyList();
        List<String> classes = Collections.emptyList();
        if (hasPlist) {
            try {
                Map<String, Object> doc = BinaryPlist.parse(plistFile);
                Object filterObj = doc.get("Filter");
                if (filterObj instanceof Map<?, ?>) {
                    Map<?, ?> filter = (Map<?, ?>) filterObj;
                    bundles = stringList(filter.get("Bundles"));
                    executables = stringList(filter.get("Executables"));
                    classes = stringList(filter.get("Classes"));
                }
            } catch (Exception e) {
                Log.w(TAG, "Cannot parse tweak plist " + plistFile.getName(), e);
            }
        }
        String pkgId = meta != null ? meta.packageId : null;
        String pkgName = meta != null ? meta.displayName : null;
        String pkgVer = meta != null ? meta.version : null;
        return new TweakItem(id, fileName, enabled, dylibFile.length(), dylibFile.lastModified(),
                bundles, executables, classes, hasPlist, pkgId, pkgName, pkgVer);
    }

    private static String readSidecarPkg(File sidecar) {
        if (sidecar == null || !sidecar.isFile()) return null;
        try {
            String s = new String(Files.readAllBytes(sidecar.toPath()), StandardCharsets.UTF_8).trim();
            return s.isEmpty() ? null : s;
        } catch (IOException e) {
            return null;
        }
    }

    private static List<String> stringList(Object raw) {
        if (!(raw instanceof List<?>)) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (Object item : (List<?>) raw) {
            if (item instanceof String) {
                String s = ((String) item).trim();
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    public static boolean setTweakEnabled(Context c, String id, boolean enabled) {
        if (id == null || id.isEmpty() || id.contains("/") || id.contains("..")) return false;
        File guestRoot = new File(Kernel.home(c), "root");
        TweakDpkgSync.ResolvedBootstrap bs = resolveActiveBootstrap(c);
        File dir = new File(bs.hostJbDir, "usr/lib/TweakInject");
        File active = new File(dir, id + ".dylib");
        File disabled = new File(dir, id + ".dylib" + DISABLED_SUFFIX);
        File sidecar = new File(dir, TweakDpkgSync.SIDECAR_PKG_PREFIX + id);

        if (!active.isFile() && !disabled.isFile()) {
            TweakDpkgSync.DpkgSnapshot dpkg = TweakDpkgSync.readDpkgSnapshot(
                    guestRoot, bs.hostJbDir, bs.isRootHide(), CORE_INJECTORS);
            TweakDpkgSync.DpkgPackageMeta meta = dpkg.byTweakId.get(id);
            File tracked = meta != null ? meta.dylibFilesById.get(id) : null;
            if (tracked != null && tracked.getParentFile() != null) {
                dir = tracked.getParentFile();
                active = new File(dir, id + ".dylib");
                disabled = new File(dir, id + ".dylib" + DISABLED_SUFFIX);
                sidecar = new File(dir, TweakDpkgSync.SIDECAR_PKG_PREFIX + id);
            }
        }

        if (!enabled) {
            TweakDpkgSync.DpkgSnapshot dpkg = TweakDpkgSync.readDpkgSnapshot(
                    guestRoot, bs.hostJbDir, bs.isRootHide(), CORE_INJECTORS);
            TweakDpkgSync.DpkgPackageMeta meta = dpkg.byTweakId.get(id);
            if (meta != null && meta.packageId != null) {
                try {
                    Files.write(sidecar.toPath(), meta.packageId.getBytes(StandardCharsets.UTF_8));
                } catch (IOException ignored) { }
            }
        }

        File src = enabled ? disabled : active;
        File dst = enabled ? active : disabled;
        if (!src.isFile()) {
            return dst.isFile();
        }
        if (dst.exists() && !dst.delete()) return false;
        boolean renamed = src.renameTo(dst);
        if (!renamed) {
            try {
                Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
                renamed = true;
            } catch (IOException e) {
                Log.w(TAG, "Cannot toggle tweak " + id, e);
                return false;
            }
        }
        if (renamed && enabled) {
            sidecar.delete();
            try {
                SileoBootstrap.setPosixMode(dst, 0755, false);
            } catch (IOException ignored) { }
        }
        return renamed;
    }

    public static String disableByCulpritName(Context c, String culprit) {
        if (culprit == null) return null;
        String base = new File(culprit.trim()).getName();
        if (base.isEmpty()) return null;
        if (base.endsWith(DISABLED_SUFFIX)) {
            base = base.substring(0, base.length() - DISABLED_SUFFIX.length());
        }
        if (base.endsWith(".dylib")) {
            base = base.substring(0, base.length() - 6);
        }
        if (base.isEmpty() || isCoreInjector(base + ".dylib")) return null;

        for (TweakItem item : listTweaks(c)) {
            if (item.id.equals(base) || item.id.equalsIgnoreCase(base)) {
                if (!item.enabled) return item.id;
                return setTweakEnabled(c, item.id, false) ? item.id : null;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public static void updateTweakBundles(Context c, String id, List<String> bundles) throws IOException {
        if (id == null || id.isEmpty() || id.contains("/") || id.contains("..")) {
            throw new IOException("Invalid tweak id");
        }
        File dir = ensureTweakDir(c);
        File plistFile = new File(dir, id + ".plist");

        Map<String, Object> root = new LinkedHashMap<>();
        if (plistFile.isFile()) {
            try {
                root.putAll(BinaryPlist.parse(plistFile));
            } catch (Exception ignored) { }
        }

        Map<String, Object> filter = new LinkedHashMap<>();
        Object existingFilter = root.get("Filter");
        if (existingFilter instanceof Map<?, ?>) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) existingFilter).entrySet()) {
                if (entry.getKey() instanceof String) {
                    filter.put((String) entry.getKey(), entry.getValue());
                }
            }
        }

        LinkedHashSet<String> clean = new LinkedHashSet<>();
        if (bundles != null) {
            for (String b : bundles) {
                if (b != null) {
                    String s = b.trim();
                    if (!s.isEmpty()) clean.add(s);
                }
            }
        }
        if (clean.isEmpty()) {
            filter.remove("Bundles");
        } else {
            filter.put("Bundles", new ArrayList<>(clean));
        }
        root.put("Filter", filter);

        String xml = writeXmlPlist(root);
        File tmp = new File(dir, id + ".plist.tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(xml.getBytes(StandardCharsets.UTF_8));
        }
        SileoBootstrap.setPosixMode(tmp, 0644, false);
        if (!tmp.renameTo(plistFile)) {
            Files.move(tmp.toPath(), plistFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static boolean deleteTweak(Context c, String id) {
        if (id == null || id.isEmpty() || id.contains("/") || id.contains("..")) return false;
        File guestRoot = new File(Kernel.home(c), "root");
        TweakDpkgSync.ResolvedBootstrap bs = resolveActiveBootstrap(c);
        TweakDpkgSync.DpkgSnapshot dpkg = TweakDpkgSync.readDpkgSnapshot(
                guestRoot, bs.hostJbDir, bs.isRootHide(), CORE_INJECTORS);

        File dir = new File(bs.hostJbDir, "usr/lib/TweakInject");
        TweakDpkgSync.DpkgPackageMeta meta = dpkg.byTweakId.get(id);
        if (meta != null && meta.dylibFilesById.get(id) != null
                && meta.dylibFilesById.get(id).getParentFile() != null) {
            File candDir = meta.dylibFilesById.get(id).getParentFile();
            if (!new File(dir, id + ".dylib").exists()
                    && !new File(dir, id + ".dylib" + DISABLED_SUFFIX).exists()
                    && candDir.isDirectory()) {
                dir = candDir;
            }
        }

        File active = new File(dir, id + ".dylib");
        File disabled = new File(dir, id + ".dylib" + DISABLED_SUFFIX);
        File plist = new File(dir, id + ".plist");
        File sidecar = new File(dir, TweakDpkgSync.SIDECAR_PKG_PREFIX + id);

        String removePkg = null;
        if (meta != null && meta.ownedDylibIds.size() <= 1 && !TweakDpkgSync.isProtectedPackage(meta.packageId)) {
            removePkg = meta.packageId;
        } else {
            String sidePkg = readSidecarPkg(sidecar);
            if (sidePkg != null && !TweakDpkgSync.isProtectedPackage(sidePkg)) {
                TweakDpkgSync.DpkgPackageMeta sm = dpkg.installedPackages.get(sidePkg);
                if (sm == null || sm.ownedDylibIds.size() <= 1) {
                    removePkg = sidePkg;
                }
            } else {
                String synth = TweakDpkgSync.localPackageId(id);
                if (dpkg.installedPackages.containsKey(synth)) {
                    removePkg = synth;
                }
            }
        }

        // Restore .disabled -> .dylib before dpkg -r so dpkg cleanly removes its tracked file.
        if (!active.exists() && disabled.isFile()) {
            disabled.renameTo(active);
        }

        if (removePkg != null) {
            boolean guestRemoved = tryRunGuestDpkgRemove(guestRoot, bs, removePkg);
            if (!guestRemoved) {
                try {
                    TweakDpkgSync.removeOfflineDpkgRecord(bs.hostJbDir, removePkg);
                } catch (IOException e) {
                    Log.w(TAG, "Offline dpkg record cleanup warning for " + removePkg, e);
                }
            }
        }

        boolean ok = true;
        if (active.exists() && !active.delete()) ok = false;
        if (disabled.exists() && !disabled.delete()) ok = false;
        if (plist.exists() && !plist.delete()) ok = false;
        sidecar.delete();
        return ok;
    }

    public static ImportResult importFromUri(Context c, Uri uri, String displayName, List<String> initialBundles) {
        if (uri == null) return new ImportResult(Collections.emptyList(), "Missing URI");
        String name = displayName != null ? displayName.trim() : "";
        String lower = name.toLowerCase(Locale.ROOT);
        try {
            File guestRoot = new File(Kernel.home(c), "root");
            TweakDpkgSync.ResolvedBootstrap bs = ensureBootstrapTweakDirs(c);
            File dir = new File(bs.hostJbDir, "usr/lib/TweakInject");
            if (lower.endsWith(".deb")) {
                return importDebFromUri(c, uri, guestRoot, bs, dir);
            }
            String baseName = name.isEmpty() ? "ImportedTweak.dylib" : new File(name).getName();
            if (!baseName.toLowerCase(Locale.ROOT).endsWith(".dylib")) {
                return new ImportResult(Collections.emptyList(), c.getString(R.string.tweak_mgr_bad_file, baseName));
            }
            String id = sanitizeId(baseName.substring(0, baseName.length() - 6));
            if (id.isEmpty() || isCoreInjector(id + ".dylib")) {
                return new ImportResult(Collections.emptyList(), c.getString(R.string.tweak_mgr_bad_file, baseName));
            }
            byte[] dylibBytes = readUriBytesBounded(c, uri, 64 << 20);
            File dst = new File(dir, id + ".dylib");
            File tmp = new File(dir, id + ".dylib.tmp");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(dylibBytes);
            } catch (IOException e) {
                tmp.delete();
                throw e;
            }
            SileoBootstrap.setPosixMode(tmp, 0755, false);
            if (!tmp.renameTo(dst)) {
                Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            File disabled = new File(dir, id + ".dylib" + DISABLED_SUFFIX);
            if (disabled.exists()) disabled.delete();
            new File(dir, TweakDpkgSync.SIDECAR_PKG_PREFIX + id).delete();

            if (initialBundles != null && !initialBundles.isEmpty()) {
                updateTweakBundles(c, id, initialBundles);
            }

            File plistFile = new File(dir, id + ".plist");
            byte[] plistBytes = plistFile.isFile() ? Files.readAllBytes(plistFile.toPath()) : null;
            registerImportedDylibWithDpkg(guestRoot, bs, id, dylibBytes, plistBytes);

            return new ImportResult(Collections.singletonList(id), null);
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Failed to import tweak " + name, e);
            return new ImportResult(Collections.emptyList(), e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    private static byte[] readUriBytesBounded(Context c, Uri uri, int maxBytes) throws IOException {
        try (InputStream raw = c.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("Cannot open URI");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int total = 0;
            for (int n; (n = raw.read(buf)) > 0; ) {
                total += n;
                if (total > maxBytes) throw new IOException("File too large (>64 MiB)");
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    private static void registerImportedDylibWithDpkg(File guestRoot,
                                                      TweakDpkgSync.ResolvedBootstrap bs,
                                                      String id,
                                                      byte[] dylibBytes,
                                                      byte[] plistBytes) {
        try {
            byte[] synthDeb = TweakDpkgSync.buildSyntheticDeb(id, dylibBytes, plistBytes, bs.isRootHide());
            DaemonClient.GuestExecResult res = tryRunGuestDpkgInstallBytes(guestRoot, bs, synthDeb);
            if (res != null && res.status == 0) {
                TweakDpkgSync.healAndNormalizeLayout(guestRoot, bs.hostJbDir, bs.isRootHide());
                return;
            }
        } catch (IOException e) {
            Log.w(TAG, "Guest dpkg registration fallback for " + id, e);
        }
        try {
            String prefix = bs.isRootHide() ? "/usr/lib/TweakInject/" : "/var/jb/usr/lib/TweakInject/";
            List<String> paths = new ArrayList<>(2);
            paths.add(prefix + id + ".dylib");
            if (plistBytes != null) paths.add(prefix + id + ".plist");
            TweakDpkgSync.upsertOfflineDpkgRecord(
                    bs.hostJbDir,
                    bs.isRootHide(),
                    TweakDpkgSync.localPackageId(id),
                    id,
                    "1.0.0",
                    bs.isRootHide() ? "iphoneos-arm64e" : "iphoneos-arm64",
                    "IpaBox Tweak Manager <ipabox@localhost>",
                    "Imported via IpaBox Tweak Manager (" + id + ".dylib)",
                    paths);
        } catch (IOException e) {
            Log.w(TAG, "Offline dpkg registration failed for " + id, e);
        }
    }

    private static DaemonClient.GuestExecResult tryRunGuestDpkgInstallBytes(
            File guestRoot,
            TweakDpkgSync.ResolvedBootstrap bs,
            byte[] debBytes) throws IOException {
        File hostDpkg = new File(bs.hostJbDir, "usr/bin/dpkg");
        if (!hostDpkg.isFile() || !DaemonClient.isReachable(guestRoot)) {
            return null;
        }
        File tmpDir = new File(bs.hostJbDir, "tmp");
        if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) {
            return null;
        }
        SileoBootstrap.setPosixMode(tmpDir, 01777, false);
        String fileName = "ipabox-pkg-" + UUID.randomUUID() + ".deb";
        File staged = new File(tmpDir, fileName);
        try {
            try (OutputStream out = new FileOutputStream(staged)) {
                out.write(debBytes);
            }
            SileoBootstrap.setPosixMode(staged, 0644, false);
            String guestDebArg = bs.isRootHide()
                    ? ("/tmp/" + fileName)
                    : (bs.guestJbRoot + "/tmp/" + fileName);
            return runGuestDpkgCommand(guestRoot, bs, Arrays.asList("-i", "--force-depends", guestDebArg), 120_000);
        } finally {
            staged.delete();
        }
    }

    private static boolean tryRunGuestDpkgRemove(File guestRoot,
                                                 TweakDpkgSync.ResolvedBootstrap bs,
                                                 String packageId) {
        File hostDpkg = new File(bs.hostJbDir, "usr/bin/dpkg");
        if (!hostDpkg.isFile() || !DaemonClient.isReachable(guestRoot)) {
            return false;
        }
        try {
            DaemonClient.GuestExecResult res = runGuestDpkgCommand(
                    guestRoot, bs, Arrays.asList("-r", "--force-depends", packageId), 60_000);
            return res != null && res.status == 0;
        } catch (IOException e) {
            Log.w(TAG, "Guest dpkg -r failed for " + packageId, e);
            return false;
        }
    }

    private static DaemonClient.GuestExecResult runGuestDpkgCommand(
            File guestRoot,
            TweakDpkgSync.ResolvedBootstrap bs,
            List<String> dpkgArgs,
            int timeoutMs) throws IOException {
        File hostEnv = new File(bs.hostJbDir, "usr/bin/env");
        String jb = bs.guestJbRoot;
        if (hostEnv.isFile()) {
            String envProgram = jb + "/usr/bin/env";
            String pathVar = bs.isRootHide()
                    ? "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
                    : ("PATH=" + jb + "/usr/local/sbin:" + jb + "/usr/local/bin:"
                            + jb + "/usr/sbin:" + jb + "/usr/bin:"
                            + jb + "/sbin:" + jb + "/bin:/usr/bin:/bin:/usr/sbin:/sbin");
            String dpkgProgram = bs.isRootHide() ? "/usr/bin/dpkg" : (jb + "/usr/bin/dpkg");
            List<String> cmdArgs = new ArrayList<>(3 + dpkgArgs.size());
            cmdArgs.add(pathVar);
            cmdArgs.add("DEBIAN_FRONTEND=noninteractive");
            cmdArgs.add(dpkgProgram);
            cmdArgs.addAll(dpkgArgs);
            return DaemonClient.forRoot(guestRoot).runGuestProgram(envProgram, cmdArgs, timeoutMs);
        }
        return DaemonClient.forRoot(guestRoot).runGuestProgram(jb + "/usr/bin/dpkg", dpkgArgs, timeoutMs);
    }

    private static TweakDpkgSync.ResolvedBootstrap ensureBootstrapTweakDirs(Context c) throws IOException {
        File guestRoot = new File(Kernel.home(c), "root");
        TweakDpkgSync.ResolvedBootstrap bs = resolveActiveBootstrap(c);
        if (!bs.hostJbDir.isDirectory() && !bs.hostJbDir.mkdirs()) {
            throw new IOException("Cannot create bootstrap root " + bs.hostJbDir);
        }
        SileoBootstrap.setPosixMode(bs.hostJbDir, 0755, true);
        File dir = new File(bs.hostJbDir, "usr/lib/TweakInject");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create TweakInject directory");
        }
        SileoBootstrap.setPosixMode(dir, 0755, true);
        TweakDpkgSync.healAndNormalizeLayout(guestRoot, bs.hostJbDir, bs.isRootHide());
        return bs;
    }

    private static File ensureTweakDir(Context c) throws IOException {
        TweakDpkgSync.ResolvedBootstrap bs = ensureBootstrapTweakDirs(c);
        return new File(bs.hostJbDir, "usr/lib/TweakInject");
    }

    private static String sanitizeId(String raw) {
        return raw.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static ImportResult importDebFromUri(Context c,
                                                 Uri uri,
                                                 File guestRoot,
                                                 TweakDpkgSync.ResolvedBootstrap bs,
                                                 File tweakDir) throws IOException {
        byte[] debBytes = readUriBytesBounded(c, uri, 64 << 20);
        if (debBytes.length < 8 || !"!<arch>\n".equals(new String(debBytes, 0, 8, StandardCharsets.US_ASCII))) {
            throw new IOException("Not a valid Unix ar/.deb archive");
        }

        // 1. Prefer running real guest `dpkg -i` when the container is running so .xz/.zst
        //    archives, maintainer scripts, Irisin dpkg status, and RootHide relinking all run natively.
        TweakDpkgSync.DpkgSnapshot beforeSnap = TweakDpkgSync.readDpkgSnapshot(
                guestRoot, bs.hostJbDir, bs.isRootHide(), CORE_INJECTORS);
        Set<String> beforeIds = new HashSet<>();
        for (TweakItem item : listTweaks(c)) beforeIds.add(item.id);

        DaemonClient.GuestExecResult guestRes = tryRunGuestDpkgInstallBytes(guestRoot, bs, debBytes);
        if (guestRes != null) {
            TweakDpkgSync.healAndNormalizeLayout(guestRoot, bs.hostJbDir, bs.isRootHide());
            if (guestRes.status != 0) {
                String combined = (guestRes.stderr + "\n" + guestRes.stdout).trim();
                if (combined.contains("does not match system")) {
                    String expectedArch = bs.isRootHide() ? "RootHide (iphoneos-arm64e)" : "Rootless (iphoneos-arm64)";
                    return new ImportResult(Collections.emptyList(),
                            c.getString(R.string.tweak_mgr_deb_arch_mismatch, expectedArch));
                }
                return new ImportResult(Collections.emptyList(),
                        combined.isEmpty() ? ("dpkg exited with status " + guestRes.status) : combined);
            }
            TweakDpkgSync.DpkgSnapshot afterSnap = TweakDpkgSync.readDpkgSnapshot(
                    guestRoot, bs.hostJbDir, bs.isRootHide(), CORE_INJECTORS);
            LinkedHashSet<String> added = new LinkedHashSet<>();
            for (TweakItem item : listTweaks(c)) {
                if (!beforeIds.contains(item.id)) added.add(item.id);
            }
            if (added.isEmpty()) {
                for (Map.Entry<String, TweakDpkgSync.DpkgPackageMeta> e : afterSnap.installedPackages.entrySet()) {
                    if (!beforeSnap.installedPackages.containsKey(e.getKey())) {
                        if (!e.getValue().ownedDylibIds.isEmpty()) {
                            added.addAll(e.getValue().ownedDylibIds);
                        } else {
                            added.add(e.getValue().displayName);
                        }
                    }
                }
            }
            if (added.isEmpty()) {
                added.add("deb");
            }
            return new ImportResult(new ArrayList<>(added), null);
        }

        // 2. Offline fallback: unpack data.tar(.gz) and control.tar(.gz) directly and sync dpkg/status.
        int pos = 8;
        String dataEntryName = null;
        byte[] dataEntryPayload = null;
        String controlEntryName = null;
        byte[] controlEntryPayload = null;
        while (pos + 60 <= debBytes.length) {
            String memberName = new String(debBytes, pos, 16, StandardCharsets.US_ASCII).trim();
            if (memberName.endsWith("/")) memberName = memberName.substring(0, memberName.length() - 1);
            String sizeStr = new String(debBytes, pos + 48, 10, StandardCharsets.US_ASCII).trim();
            int size;
            try {
                size = Integer.parseInt(sizeStr);
            } catch (NumberFormatException e) {
                throw new IOException("Malformed .deb member header");
            }
            pos += 60;
            if (size < 0 || pos + size > debBytes.length) throw new IOException("Truncated .deb member");
            if (memberName.startsWith("control.tar")) {
                controlEntryName = memberName;
                controlEntryPayload = Arrays.copyOfRange(debBytes, pos, pos + size);
            } else if (memberName.startsWith("data.tar")) {
                dataEntryName = memberName;
                dataEntryPayload = Arrays.copyOfRange(debBytes, pos, pos + size);
            }
            pos += size + (size & 1);
        }
        if (dataEntryName == null || dataEntryPayload == null) {
            throw new IOException("No data.tar member found in .deb");
        }

        InputStream tarStream;
        if ("data.tar".equals(dataEntryName)) {
            tarStream = new ByteArrayInputStream(dataEntryPayload);
        } else if ("data.tar.gz".equals(dataEntryName)) {
            tarStream = new GZIPInputStream(new ByteArrayInputStream(dataEntryPayload));
        } else {
            return new ImportResult(Collections.emptyList(),
                    c.getString(R.string.tweak_mgr_deb_need_running_container, dataEntryName));
        }

        Map<String, String> controlFields = parseOfflineControlMember(controlEntryName, controlEntryPayload);
        String debArch = controlFields.get("Architecture");
        if (debArch != null && !debArch.isEmpty() && !"all".equalsIgnoreCase(debArch)) {
            boolean wantArm64e = bs.isRootHide();
            boolean isArm64e = "iphoneos-arm64e".equalsIgnoreCase(debArch);
            boolean isArm64 = "iphoneos-arm64".equalsIgnoreCase(debArch);
            if ((wantArm64e && isArm64) || (!wantArm64e && isArm64e)) {
                String expectedArch = wantArm64e ? "RootHide (iphoneos-arm64e)" : "Rootless (iphoneos-arm64)";
                return new ImportResult(Collections.emptyList(),
                        c.getString(R.string.tweak_mgr_deb_arch_mismatch, expectedArch));
            }
        }

        LinkedHashSet<String> imported = new LinkedHashSet<>();
        List<String> installedPaths = new ArrayList<>();
        String listPrefix = bs.isRootHide() ? "/usr/lib/TweakInject/" : "/var/jb/usr/lib/TweakInject/";
        try (InputStream in = new BufferedInputStream(tarStream, 65536)) {
            byte[] hdr = new byte[512];
            byte[] buf = new byte[65536];
            String nextPath = null;
            for (;;) {
                if (!readFully(in, hdr)) break;
                if (allZero(hdr)) break;
                String name = tarString(hdr, 0, 100);
                String prefix = tarString(hdr, 345, 155);
                if (!prefix.isEmpty()) name = prefix + "/" + name;
                long size = tarOctal(hdr, 124, 12);
                byte type = hdr[156];
                if (type == 'L' || type == 'K') {
                    String val = readTarText(in, size);
                    if (type == 'L') nextPath = val;
                    continue;
                }
                if (type == 'x' || type == 'g') {
                    byte[] pax = readTarBytes(in, size);
                    if (type == 'x') {
                        String p = parsePaxPath(pax);
                        if (p != null) nextPath = p;
                    }
                    continue;
                }
                if (nextPath != null) {
                    name = nextPath;
                    nextPath = null;
                }
                while (name.startsWith("./")) name = name.substring(2);
                while (name.startsWith("/")) name = name.substring(1);

                String targetBase = matchTweakTarEntry(name);
                if ((type == '0' || type == 0) && targetBase != null) {
                    File dst = new File(tweakDir, targetBase);
                    File tmp = new File(tweakDir, targetBase + ".tmp");
                    try (OutputStream out = new FileOutputStream(tmp)) {
                        long rem = size;
                        while (rem > 0) {
                            int want = (int) Math.min(buf.length, rem);
                            int n = in.read(buf, 0, want);
                            if (n < 0) throw new EOFException("Truncated tar entry");
                            out.write(buf, 0, n);
                            rem -= n;
                        }
                    } catch (IOException e) {
                        tmp.delete();
                        throw e;
                    }
                    boolean isDylib = targetBase.endsWith(".dylib");
                    SileoBootstrap.setPosixMode(tmp, isDylib ? 0755 : 0644, false);
                    if (!tmp.renameTo(dst)) {
                        Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                    installedPaths.add(listPrefix + targetBase);
                    if (isDylib) {
                        String id = targetBase.substring(0, targetBase.length() - 6);
                        imported.add(id);
                        File dis = new File(tweakDir, targetBase + DISABLED_SUFFIX);
                        if (dis.exists()) dis.delete();
                        new File(tweakDir, TweakDpkgSync.SIDECAR_PKG_PREFIX + id).delete();
                    }
                    skipExact(in, (512 - (size % 512)) % 512);
                } else {
                    if (size > 0) {
                        skipExact(in, size + ((512 - (size % 512)) % 512));
                    }
                }
            }
        }
        if (imported.isEmpty()) {
            return new ImportResult(Collections.emptyList(), c.getString(R.string.tweak_mgr_deb_no_dylib));
        }

        String firstId = imported.iterator().next();
        String pkgId = controlFields.get("Package");
        if (pkgId == null || pkgId.isEmpty()) pkgId = TweakDpkgSync.localPackageId(firstId);
        TweakDpkgSync.upsertOfflineDpkgRecord(
                bs.hostJbDir,
                bs.isRootHide(),
                pkgId,
                controlFields.get("Name") != null ? controlFields.get("Name") : firstId,
                controlFields.get("Version"),
                debArch,
                controlFields.get("Maintainer"),
                controlFields.get("Description"),
                installedPaths);

        return new ImportResult(new ArrayList<>(imported), null);
    }

    private static Map<String, String> parseOfflineControlMember(String entryName, byte[] payload) {
        if (entryName == null || payload == null) return Collections.emptyMap();
        try {
            InputStream raw;
            if ("control.tar".equals(entryName)) {
                raw = new ByteArrayInputStream(payload);
            } else if ("control.tar.gz".equals(entryName)) {
                raw = new GZIPInputStream(new ByteArrayInputStream(payload));
            } else {
                return Collections.emptyMap();
            }
            try (InputStream in = new BufferedInputStream(raw, 16384)) {
                byte[] hdr = new byte[512];
                for (;;) {
                    if (!readFully(in, hdr) || allZero(hdr)) break;
                    String name = tarString(hdr, 0, 100);
                    long size = tarOctal(hdr, 124, 12);
                    byte type = hdr[156];
                    while (name.startsWith("./")) name = name.substring(2);
                    while (name.startsWith("/")) name = name.substring(1);
                    if ((type == '0' || type == 0) && "control".equals(name) && size > 0 && size <= 65536) {
                        String text = readTarText(in, size);
                        return TweakDpkgSync.parseDebControlFields(text);
                    }
                    if (size > 0) {
                        skipExact(in, size + ((512 - (size % 512)) % 512));
                    }
                }
            }
        } catch (IOException ignored) { }
        return Collections.emptyMap();
    }

    private static String matchTweakTarEntry(String relPath) {
        if (relPath == null || relPath.isEmpty() || relPath.contains("..")) return null;
        String base = null;
        int ti = relPath.indexOf("usr/lib/TweakInject/");
        int ms = relPath.indexOf("Library/MobileSubstrate/DynamicLibraries/");
        if (ti >= 0) {
            base = relPath.substring(ti + "usr/lib/TweakInject/".length());
        } else if (ms >= 0) {
            base = relPath.substring(ms + "Library/MobileSubstrate/DynamicLibraries/".length());
        }
        if (base == null || base.isEmpty() || base.contains("/")) return null;
        if (base.endsWith(".dylib") && !isCoreInjector(base)) return base;
        if (base.endsWith(".plist")) return base;
        return null;
    }

    private static String writeXmlPlist(Map<String, Object> root) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n");
        sb.append("<plist version=\"1.0\">\n");
        appendXmlNode(sb, root, 0);
        sb.append("</plist>\n");
        return sb.toString();
    }

    private static void appendIndent(StringBuilder sb, int depth) {
        for (int i = 0; i < depth; i++) sb.append('\t');
    }

    private static void appendXmlNode(StringBuilder sb, Object node, int depth) {
        if (node instanceof Map<?, ?>) {
            Map<?, ?> m = (Map<?, ?>) node;
            appendIndent(sb, depth);
            if (m.isEmpty()) {
                sb.append("<dict/>\n");
                return;
            }
            sb.append("<dict>\n");
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getKey() instanceof String)) continue;
                appendIndent(sb, depth + 1);
                sb.append("<key>").append(xmlEscape((String) e.getKey())).append("</key>\n");
                appendXmlNode(sb, e.getValue(), depth + 1);
            }
            appendIndent(sb, depth);
            sb.append("</dict>\n");
        } else if (node instanceof List<?>) {
            List<?> list = (List<?>) node;
            appendIndent(sb, depth);
            if (list.isEmpty()) {
                sb.append("<array/>\n");
                return;
            }
            sb.append("<array>\n");
            for (Object item : list) {
                appendXmlNode(sb, item, depth + 1);
            }
            appendIndent(sb, depth);
            sb.append("</array>\n");
        } else if (node instanceof Boolean) {
            appendIndent(sb, depth);
            sb.append(((Boolean) node) ? "<true/>\n" : "<false/>\n");
        } else if (node instanceof Integer || node instanceof Long) {
            appendIndent(sb, depth);
            sb.append("<integer>").append(node).append("</integer>\n");
        } else if (node instanceof Float || node instanceof Double) {
            appendIndent(sb, depth);
            sb.append("<real>").append(node).append("</real>\n");
        } else if (node instanceof byte[]) {
            appendIndent(sb, depth);
            sb.append("<data>").append(Base64.getEncoder().encodeToString((byte[]) node)).append("</data>\n");
        } else {
            appendIndent(sb, depth);
            sb.append("<string>").append(xmlEscape(String.valueOf(node))).append("</string>\n");
        }
    }

    private static String xmlEscape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': out.append("&amp;"); break;
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '"': out.append("&quot;"); break;
                default: out.append(c); break;
            }
        }
        return out.toString();
    }

    private static boolean readFully(InputStream in, byte[] dst) throws IOException {
        int off = 0;
        while (off < dst.length) {
            int n = in.read(dst, off, dst.length - off);
            if (n < 0) return off > 0;
            off += n;
        }
        return true;
    }

    private static boolean allZero(byte[] b) {
        for (byte x : b) if (x != 0) return false;
        return true;
    }

    private static String tarString(byte[] b, int off, int len) {
        int end = off;
        while (end < off + len && b[end] != 0) end++;
        return new String(b, off, end - off, StandardCharsets.UTF_8);
    }

    private static long tarOctal(byte[] b, int off, int len) {
        long v = 0;
        int end = off + len;
        while (off < end && (b[off] == ' ' || b[off] == 0)) off++;
        while (off < end && b[off] >= '0' && b[off] <= '7') {
            v = (v << 3) + (b[off] - '0');
            off++;
        }
        return v;
    }

    private static byte[] readTarBytes(InputStream in, long size) throws IOException {
        if (size < 0 || size > 65536) throw new IOException("Invalid tar metadata size");
        byte[] data = new byte[(int) size];
        if (data.length > 0 && !readFully(in, data)) throw new EOFException("Truncated tar metadata");
        skipExact(in, (512 - (size % 512)) % 512);
        return data;
    }

    private static String readTarText(InputStream in, long size) throws IOException {
        byte[] data = readTarBytes(in, size);
        int end = data.length;
        while (end > 0 && (data[end - 1] == 0 || data[end - 1] == '\n')) end--;
        return new String(data, 0, end, StandardCharsets.UTF_8);
    }

    private static String parsePaxPath(byte[] pax) {
        int i = 0, n = pax.length;
        while (i < n) {
            int sp = i, len = 0;
            while (sp < n && pax[sp] >= '0' && pax[sp] <= '9') {
                len = len * 10 + pax[sp++] - '0';
                if (len > n - i) return null;
            }
            if (len <= sp - i + 2 || pax[sp] != ' ' || pax[i + len - 1] != '\n') return null;
            String rec = new String(pax, sp + 1, i + len - sp - 2, StandardCharsets.UTF_8);
            if (rec.startsWith("path=")) return rec.substring(5);
            i += len;
        }
        return null;
    }

    private static void skipExact(InputStream in, long n) throws IOException {
        byte[] tmp = new byte[4096];
        while (n > 0) {
            long s = in.skip(n);
            if (s > 0) {
                n -= s;
            } else {
                int r = in.read(tmp, 0, (int) Math.min(tmp.length, n));
                if (r < 0) throw new EOFException("Unexpected EOF while skipping tar data");
                n -= r;
            }
        }
    }
}
