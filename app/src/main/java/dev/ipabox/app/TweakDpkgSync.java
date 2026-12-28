// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * Pure-Java filesystem & {@code dpkg} synchronization helper keeping IpaBox's Tweak Manager
 * ("插件管家") and the in-container Irisin / Sileo package manager 100% consistent across both
 * RootHide ({@code .jbroot-*}) and Rootless ({@code /var/jb}) layouts.
 */
public final class TweakDpkgSync {
    public static final String LAYOUT_ROOTHIDE = "roothide";
    public static final String LAYOUT_ROOTLESS = "rootless";
    public static final String ROOTHIDE_DEFAULT_GUEST_PATH =
            "/private/var/containers/Bundle/Application/.jbroot-000114514191980C";
    public static final String ROOTLESS_DEFAULT_GUEST_PATH = "/var/jb";
    public static final String REL_DYNLIBS_TO_TWEAKINJECT = "../../usr/lib/TweakInject";
    public static final String LOCAL_PKG_PREFIX = "local.ipabox.tweak.";
    public static final String SIDECAR_PKG_PREFIX = ".ipabox-pkg-";

    private static final Set<String> PROTECTED_PACKAGES = new HashSet<>(Arrays.asList(
            "firmware", "base", "dpkg", "apt", "ellekit", "roothide",
            "wiki.qaq.irisin", "org.coolstar.sileo", "preferenceloader",
            "owngoal-bootstrap-vphone", "libellekit", "roothide-patcher"
    ));

    private TweakDpkgSync() { }

    public static final class ResolvedBootstrap {
        public final String layout;
        public final String guestJbRoot;
        public final File hostJbDir;

        ResolvedBootstrap(String layout, String guestJbRoot, File hostJbDir) {
            this.layout = layout;
            this.guestJbRoot = guestJbRoot;
            this.hostJbDir = hostJbDir;
        }

        public boolean isRootHide() {
            return LAYOUT_ROOTHIDE.equals(layout);
        }
    }

    public static final class DpkgPackageMeta {
        public final String packageId;
        public final String displayName;
        public final String version;
        public final String description;
        public final String architecture;
        public final List<String> ownedDylibIds;
        public final Map<String, File> dylibFilesById;

        DpkgPackageMeta(String packageId, String displayName, String version,
                        String description, String architecture,
                        List<String> ownedDylibIds, Map<String, File> dylibFilesById) {
            this.packageId = packageId;
            this.displayName = displayName;
            this.version = version;
            this.description = description;
            this.architecture = architecture;
            this.ownedDylibIds = ownedDylibIds;
            this.dylibFilesById = dylibFilesById;
        }
    }

    public static final class DpkgSnapshot {
        public final boolean hasStatusFile;
        public final Map<String, DpkgPackageMeta> installedPackages;
        public final Map<String, DpkgPackageMeta> byTweakId;

        DpkgSnapshot(boolean hasStatusFile,
                     Map<String, DpkgPackageMeta> installedPackages,
                     Map<String, DpkgPackageMeta> byTweakId) {
            this.hasStatusFile = hasStatusFile;
            this.installedPackages = installedPackages;
            this.byTweakId = byTweakId;
        }
    }

    /**
     * Resolves a guest path (such as {@code /var/jb} or {@code /private/preboot/...}) inside
     * {@code guestRoot}, following symlinks relative to {@code guestRoot} rather than the Android
     * host's {@code /}.
     */
    public static File resolveInGuest(File guestRoot, String guestPath) {
        if (guestRoot == null) return new File(guestPath == null ? "" : guestPath);
        Path rootPath = guestRoot.toPath().toAbsolutePath().normalize();
        if (guestPath == null || guestPath.isEmpty() || "/".equals(guestPath)) {
            return rootPath.toFile();
        }
        String normalizedInput = guestPath.replace('\\', '/');
        if (normalizedInput.equals("/var") || normalizedInput.startsWith("/var/")) {
            // In 1.5 GB Streamed Firmware, root/var symlink may not be materialized yet;
            // /private/var is always the canonical iOS directory.
            Path varLink = rootPath.resolve("var");
            if (!Files.exists(varLink, LinkOption.NOFOLLOW_LINKS)) {
                normalizedInput = "/private" + normalizedInput;
            }
        }

        Deque<String> queue = new ArrayDeque<>();
        for (String seg : normalizedInput.split("/")) {
            if (!seg.isEmpty() && !".".equals(seg)) queue.addLast(seg);
        }

        Path cur = rootPath;
        int symlinkHops = 0;
        while (!queue.isEmpty()) {
            String seg = queue.removeFirst();
            if ("..".equals(seg)) {
                if (!cur.equals(rootPath) && cur.getParent() != null && cur.getParent().startsWith(rootPath)) {
                    cur = cur.getParent();
                }
                continue;
            }
            Path next = cur.resolve(seg);
            if (Files.isSymbolicLink(next) && symlinkHops < 20) {
                try {
                    String linkTarget = Files.readSymbolicLink(next).toString().replace('\\', '/');
                    symlinkHops++;
                    List<String> targetSegs = new ArrayList<>();
                    for (String ts : linkTarget.split("/")) {
                        if (!ts.isEmpty() && !".".equals(ts)) targetSegs.add(ts);
                    }
                    for (int i = targetSegs.size() - 1; i >= 0; i--) {
                        queue.addFirst(targetSegs.get(i));
                    }
                    if (linkTarget.startsWith("/")) {
                        cur = rootPath;
                    }
                    continue;
                } catch (IOException ignored) { }
            }
            cur = next;
        }
        return cur.toFile();
    }

    /**
     * Resolves a path inside a bootstrap root (handling RootHide vroot paths like
     * {@code /Library/MobileSubstrate/DynamicLibraries} where {@code /} means {@code hostJbDir}).
     */
    public static File resolveInBootstrap(File guestRoot, File hostJbDir, boolean isRootHide, String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) return hostJbDir;
        String p = rawPath.replace('\\', '/');
        if (p.startsWith("/var/jb/")) {
            return resolveInBootstrap(guestRoot, hostJbDir, isRootHide, p.substring("/var/jb/".length()));
        }
        if (p.startsWith("/private/var/jb/")) {
            return resolveInBootstrap(guestRoot, hostJbDir, isRootHide, p.substring("/private/var/jb/".length()));
        }
        String jbName = hostJbDir.getName();
        if (jbName.startsWith(".jbroot-")) {
            int idx = p.indexOf("/" + jbName + "/");
            if (idx >= 0) {
                String tail = p.substring(idx + jbName.length() + 2);
                return resolveInBootstrap(guestRoot, hostJbDir, true, tail);
            }
        }
        if (p.startsWith("/")) {
            if (isRootHide || guestRoot == null) {
                return resolveInGuest(hostJbDir, p);
            }
            return resolveInGuest(guestRoot, p);
        }
        return resolveInGuest(hostJbDir, "/" + p);
    }

    public static ResolvedBootstrap resolveBootstrap(File guestRoot, String recordLayout, String recordJbroot) {
        if (recordJbroot != null && !recordJbroot.isEmpty()) {
            String layout = (LAYOUT_ROOTHIDE.equals(recordLayout) || recordJbroot.contains("/.jbroot-"))
                    ? LAYOUT_ROOTHIDE
                    : LAYOUT_ROOTLESS;
            return new ResolvedBootstrap(layout, recordJbroot, resolveInGuest(guestRoot, recordJbroot));
        }
        if (guestRoot != null) {
            File bundleParent = new File(guestRoot, "private/var/containers/Bundle/Application");
            File[] candidates = bundleParent.listFiles((dir, name) -> name.startsWith(".jbroot-") && name.length() == 24);
            if (candidates != null && candidates.length > 0) {
                Arrays.sort(candidates);
                File rh = candidates[0];
                return new ResolvedBootstrap(
                        LAYOUT_ROOTHIDE,
                        "/private/var/containers/Bundle/Application/" + rh.getName(),
                        rh);
            }
        }
        return new ResolvedBootstrap(
                LAYOUT_ROOTLESS,
                ROOTLESS_DEFAULT_GUEST_PATH,
                resolveInGuest(guestRoot, "/private/var/jb"));
    }

    /**
     * Normalizes {@code usr/lib/TweakInject} as the single physical tweak directory inside
     * {@code hostJbDir}, points {@code Library/MobileSubstrate/DynamicLibraries} to it via the
     * portable relative symlink {@code ../../usr/lib/TweakInject}, rescues any files stranded by
     * older absolute symlinks, and maintains RootHide's {@code .jbroot} loader symlink.
     */
    public static void healAndNormalizeLayout(File guestRoot, File hostJbDir, boolean isRootHide)
            throws IOException {
        if (hostJbDir == null) return;
        Path jbPath = hostJbDir.toPath();
        if (!Files.exists(jbPath, LinkOption.NOFOLLOW_LINKS)) return;

        Path tweakInject = jbPath.resolve("usr/lib/TweakInject");
        Path dynLibs = jbPath.resolve("Library/MobileSubstrate/DynamicLibraries");

        // 1. If usr/lib/TweakInject itself is a symlink (e.g. pointing to DynamicLibraries),
        //    rescue files from its target and convert TweakInject into a real directory.
        if (Files.isSymbolicLink(tweakInject)) {
            String rawTarget = Files.readSymbolicLink(tweakInject).toString().replace('\\', '/');
            File resolvedTarget = rawTarget.startsWith("/")
                    ? resolveInBootstrap(guestRoot, hostJbDir, isRootHide, rawTarget)
                    : tweakInject.getParent().resolve(rawTarget).normalize().toFile();
            Files.delete(tweakInject);
            File tiDir = tweakInject.toFile();
            if (!tiDir.isDirectory() && !tiDir.mkdirs()) {
                throw new IOException("Cannot create " + tiDir);
            }
            if (resolvedTarget != null
                    && !resolvedTarget.equals(tiDir)
                    && Files.isDirectory(resolvedTarget.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                moveDirectoryContents(resolvedTarget, tiDir, true);
            }
        }

        // 2. Rescue files stranded by earlier absolute /var/jb/usr/lib/TweakInject symlink on RootHide.
        if (isRootHide) {
            File vrootOrphan = new File(hostJbDir, "var/jb/usr/lib/TweakInject");
            if (Files.isDirectory(vrootOrphan.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                ensureDir(tweakInject.toFile());
                moveTweakFilesOnly(vrootOrphan, tweakInject.toFile(), false);
                pruneEmptyParents(vrootOrphan, new File(hostJbDir, "var"));
            }
            if (guestRoot != null) {
                File legacyJb = new File(guestRoot, "private/var/jb");
                boolean separateRootless = new File(legacyJb, "Library/dpkg/status").isFile()
                        || new File(legacyJb, "Applications/irisin.app").isDirectory();
                File hostOrphan = new File(legacyJb, "usr/lib/TweakInject");
                if (!separateRootless && Files.isDirectory(hostOrphan.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    ensureDir(tweakInject.toFile());
                    moveTweakFilesOnly(hostOrphan, tweakInject.toFile(), false);
                }
            }
        }

        // 3. Normalize Library/MobileSubstrate/DynamicLibraries -> ../../usr/lib/TweakInject.
        if (Files.isSymbolicLink(dynLibs)) {
            String curTarget = Files.readSymbolicLink(dynLibs).toString().replace('\\', '/');
            if (!REL_DYNLIBS_TO_TWEAKINJECT.equals(curTarget)) {
                File oldTarget = curTarget.startsWith("/")
                        ? resolveInBootstrap(guestRoot, hostJbDir, isRootHide, curTarget)
                        : dynLibs.getParent().resolve(curTarget).normalize().toFile();
                ensureDir(tweakInject.toFile());
                if (oldTarget != null
                        && !oldTarget.equals(tweakInject.toFile())
                        && Files.isDirectory(oldTarget.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    moveTweakFilesOnly(oldTarget, tweakInject.toFile(), false);
                }
                Files.delete(dynLibs);
                tryCreateRelativeSymlink(dynLibs, REL_DYNLIBS_TO_TWEAKINJECT);
            }
        } else if (Files.isDirectory(dynLibs, LinkOption.NOFOLLOW_LINKS)) {
            ensureDir(tweakInject.toFile());
            moveDirectoryContents(dynLibs.toFile(), tweakInject.toFile(), true);
            File[] rem = dynLibs.toFile().listFiles();
            if (rem == null || rem.length == 0) {
                if (canCreateSymlinks(dynLibs.getParent())) {
                    Files.deleteIfExists(dynLibs);
                    Files.createSymbolicLink(dynLibs, Paths.get(REL_DYNLIBS_TO_TWEAKINJECT));
                }
            }
        } else if (!Files.exists(dynLibs, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isDirectory(tweakInject, LinkOption.NOFOLLOW_LINKS)
                    || Files.isDirectory(jbPath.resolve("Library"), LinkOption.NOFOLLOW_LINKS)) {
                ensureDir(tweakInject.toFile());
                ensureDir(dynLibs.getParent().toFile());
                tryCreateRelativeSymlink(dynLibs, REL_DYNLIBS_TO_TWEAKINJECT);
            }
        }

        // 4. Maintain RootHide @loader_path/.jbroot link inside usr/lib/TweakInject.
        if (isRootHide && Files.isDirectory(tweakInject, LinkOption.NOFOLLOW_LINKS)
                && Files.exists(jbPath.resolve(".jbroot"), LinkOption.NOFOLLOW_LINKS)) {
            Path tiJbroot = tweakInject.resolve(".jbroot");
            if (!Files.exists(tiJbroot, LinkOption.NOFOLLOW_LINKS)) {
                tryCreateRelativeSymlink(tiJbroot, "../../..");
            }
        }
    }

    private static boolean canCreateSymlinks(Path dir) {
        if (dir == null) return false;
        Path probe = dir.resolve(".ipabox-ln-probe-" + System.nanoTime());
        try {
            Files.createSymbolicLink(probe, Paths.get("."));
            Files.deleteIfExists(probe);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            return false;
        }
    }

    private static void tryCreateRelativeSymlink(Path link, String relTarget) {
        try {
            Files.createSymbolicLink(link, Paths.get(relTarget));
        } catch (IOException | UnsupportedOperationException ignored) { }
    }

    private static void ensureDir(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("Cannot create directory " + dir);
        }
    }

    private static void moveDirectoryContents(File srcDir, File dstDir, boolean overwrite) throws IOException {
        File[] children = srcDir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (".jbroot".equals(child.getName()) && Files.isSymbolicLink(child.toPath())) {
                Files.deleteIfExists(child.toPath());
                continue;
            }
            Path dst = dstDir.toPath().resolve(child.getName());
            if (!overwrite && Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) continue;
            Files.move(child.toPath(), dst, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void moveTweakFilesOnly(File srcDir, File dstDir, boolean overwrite) throws IOException {
        File[] children = srcDir.listFiles();
        if (children == null) return;
        for (File child : children) {
            String n = child.getName();
            if (!n.endsWith(".dylib") && !n.endsWith(".dylib.disabled") && !n.endsWith(".plist")) {
                continue;
            }
            Path dst = dstDir.toPath().resolve(n);
            if (!overwrite && Files.exists(dst, LinkOption.NOFOLLOW_LINKS)) {
                child.delete();
                continue;
            }
            Files.move(child.toPath(), dst, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void pruneEmptyParents(File leaf, File stopAt) {
        File cur = leaf;
        while (cur != null && !cur.equals(stopAt)) {
            String[] list = cur.list();
            if (list != null && list.length == 0 && cur.delete()) {
                cur = cur.getParentFile();
            } else {
                break;
            }
        }
    }

    /**
     * Parses {@code <hostJbDir>/Library/dpkg/status} and {@code info/*.list} to discover all
     * installed packages and map tweak {@code .dylib} IDs to their owning package metadata.
     */
    public static DpkgSnapshot readDpkgSnapshot(File guestRoot, File hostJbDir, boolean isRootHide,
                                                Set<String> ignoredCoreDylibsLower) {
        if (hostJbDir == null) {
            return new DpkgSnapshot(false, Collections.emptyMap(), Collections.emptyMap());
        }
        File statusFile = new File(hostJbDir, "Library/dpkg/status");
        if (!statusFile.isFile()) {
            return new DpkgSnapshot(false, Collections.emptyMap(), Collections.emptyMap());
        }
        String raw;
        try {
            raw = new String(Files.readAllBytes(statusFile.toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return new DpkgSnapshot(false, Collections.emptyMap(), Collections.emptyMap());
        }

        File infoDir = new File(hostJbDir, "Library/dpkg/info");
        Map<String, DpkgPackageMeta> installed = new LinkedHashMap<>();
        Map<String, DpkgPackageMeta> byTweakId = new LinkedHashMap<>();

        String[] stanzas = raw.replace("\r\n", "\n").split("\n\n+");
        for (String stanza : stanzas) {
            String trimmed = stanza.trim();
            if (trimmed.isEmpty()) continue;
            Map<String, String> fields = parseDebControlFields(trimmed);
            String pkg = fields.get("Package");
            String status = fields.get("Status");
            if (pkg == null || pkg.isEmpty() || status == null) continue;
            // Match exact dpkg third word "installed" (e.g. "install ok installed").
            String[] sw = status.trim().split("\\s+");
            if (sw.length < 3 || !"installed".equals(sw[2])) continue;

            String name = fields.get("Name");
            if (name == null || name.isEmpty()) name = pkg;
            String version = fields.get("Version");
            String desc = fields.get("Description");
            String arch = fields.get("Architecture");

            List<String> ownedIds = new ArrayList<>();
            Map<String, File> dylibFiles = new LinkedHashMap<>();
            File listFile = findPackageListFile(infoDir, pkg, arch);
            if (listFile != null && listFile.isFile()) {
                try {
                    String listText = new String(Files.readAllBytes(listFile.toPath()), StandardCharsets.UTF_8);
                    for (String line : listText.split("\r?\n")) {
                        String entry = line.trim();
                        if (!entry.endsWith(".dylib")) continue;
                        if (!isTweakLibraryPath(entry)) continue;
                        int slash = entry.lastIndexOf('/');
                        String base = slash >= 0 ? entry.substring(slash + 1) : entry;
                        if (ignoredCoreDylibsLower != null
                                && ignoredCoreDylibsLower.contains(base.toLowerCase(Locale.ROOT))) {
                            continue;
                        }
                        String id = base.substring(0, base.length() - 6);
                        if (id.isEmpty()) continue;
                        File resolved = resolveInBootstrap(guestRoot, hostJbDir, isRootHide, entry);
                        if (!ownedIds.contains(id)) ownedIds.add(id);
                        dylibFiles.put(id, resolved);
                    }
                } catch (IOException ignored) { }
            }

            DpkgPackageMeta meta = new DpkgPackageMeta(pkg, name, version, desc, arch, ownedIds, dylibFiles);
            installed.put(pkg, meta);
            for (String id : ownedIds) {
                byTweakId.put(id, meta);
            }
        }
        return new DpkgSnapshot(true, installed, byTweakId);
    }

    private static File findPackageListFile(File infoDir, String pkg, String arch) {
        if (infoDir == null || !infoDir.isDirectory()) return null;
        File direct = new File(infoDir, pkg + ".list");
        if (direct.isFile()) return direct;
        if (arch != null && !arch.isEmpty()) {
            File withArch = new File(infoDir, pkg + ":" + arch + ".list");
            if (withArch.isFile()) return withArch;
        }
        return null;
    }

    public static boolean isTweakLibraryPath(String path) {
        if (path == null) return false;
        String p = path.replace('\\', '/');
        return p.contains("/TweakInject/")
                || p.contains("/MobileSubstrate/DynamicLibraries/")
                || (p.startsWith("usr/lib/TweakInject/") || p.startsWith("Library/MobileSubstrate/DynamicLibraries/"));
    }

    public static boolean isProtectedPackage(String packageId) {
        if (packageId == null) return true;
        return PROTECTED_PACKAGES.contains(packageId.toLowerCase(Locale.ROOT));
    }

    public static String localPackageId(String tweakId) {
        String lower = (tweakId == null ? "tweak" : tweakId).toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '.' || ch == '+' || ch == '-') {
                sb.append(ch);
            } else {
                sb.append('-');
            }
        }
        String slug = sb.toString().replaceAll("^[^a-z0-9]+", "").replaceAll("[^a-z0-9]+$", "");
        if (slug.isEmpty()) slug = "tweak";
        return LOCAL_PKG_PREFIX + slug;
    }

    public static Map<String, String> parseDebControlFields(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        if (text == null) return out;
        String curKey = null;
        StringBuilder curVal = new StringBuilder();
        for (String line : text.replace("\r\n", "\n").split("\n")) {
            if (line.isEmpty()) continue;
            if ((line.charAt(0) == ' ' || line.charAt(0) == '\t') && curKey != null) {
                curVal.append('\n').append(line.trim());
                continue;
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                if (curKey != null) out.put(curKey, curVal.toString().trim());
                curKey = line.substring(0, colon).trim();
                curVal.setLength(0);
                curVal.append(line.substring(colon + 1).trim());
            }
        }
        if (curKey != null) out.put(curKey, curVal.toString().trim());
        return out;
    }

    /**
     * Upserts an installed package record into {@code <hostJbDir>/Library/dpkg/status} and writes
     * {@code <hostJbDir>/Library/dpkg/info/<packageId>.list} so Irisin displays the package when
     * imported while the container is offline.
     */
    public static void upsertOfflineDpkgRecord(File hostJbDir,
                                               boolean isRootHide,
                                               String packageId,
                                               String displayName,
                                               String version,
                                               String architecture,
                                               String maintainer,
                                               String description,
                                               List<String> installedPaths) throws IOException {
        if (hostJbDir == null || packageId == null || packageId.isEmpty()) return;
        File dpkgDir = new File(hostJbDir, "Library/dpkg");
        File infoDir = new File(dpkgDir, "info");
        ensureDir(dpkgDir);
        ensureDir(infoDir);

        String arch = (architecture != null && !architecture.isEmpty())
                ? architecture
                : (isRootHide ? "iphoneos-arm64e" : "iphoneos-arm64");
        String ver = (version != null && !version.isEmpty()) ? version : "1.0.0";
        String name = (displayName != null && !displayName.isEmpty()) ? displayName : packageId;
        String maint = (maintainer != null && !maintainer.isEmpty())
                ? maintainer
                : "IpaBox Tweak Manager <ipabox@localhost>";
        String desc = (description != null && !description.isEmpty())
                ? description.replace("\n", "\n ")
                : "Imported via IpaBox Tweak Manager";

        String newStanza = "Package: " + packageId + "\n"
                + "Name: " + name + "\n"
                + "Status: install ok installed\n"
                + "Priority: optional\n"
                + "Section: Tweaks\n"
                + "Architecture: " + arch + "\n"
                + "Version: " + ver + "\n"
                + "Maintainer: " + maint + "\n"
                + "Description: " + desc;

        File statusFile = new File(dpkgDir, "status");
        List<String> kept = new ArrayList<>();
        boolean replaced = false;
        if (statusFile.isFile()) {
            String existing = new String(Files.readAllBytes(statusFile.toPath()), StandardCharsets.UTF_8);
            for (String s : existing.replace("\r\n", "\n").split("\n\n+")) {
                String t = s.trim();
                if (t.isEmpty()) continue;
                Map<String, String> f = parseDebControlFields(t);
                if (packageId.equals(f.get("Package"))) {
                    kept.add(newStanza);
                    replaced = true;
                } else {
                    kept.add(t);
                }
            }
        }
        if (!replaced) kept.add(newStanza);
        String outText = String.join("\n\n", kept) + "\n\n";
        writeAtomicUtf8(statusFile, outText);

        LinkedHashSet<String> listLines = new LinkedHashSet<>();
        listLines.add("/.");
        if (installedPaths != null) {
            for (String p : installedPaths) {
                if (p == null || p.isEmpty()) continue;
                String norm = p.startsWith("/") ? p : ("/" + p);
                addParentDirsToList(norm, listLines);
                listLines.add(norm);
            }
        }
        StringBuilder listBuf = new StringBuilder();
        for (String line : listLines) listBuf.append(line).append('\n');
        writeAtomicUtf8(new File(infoDir, packageId + ".list"), listBuf.toString());
    }

    private static void addParentDirsToList(String path, Set<String> out) {
        String[] parts = path.split("/");
        StringBuilder cur = new StringBuilder();
        for (int i = 1; i < parts.length - 1; i++) {
            if (parts[i].isEmpty()) continue;
            cur.append('/').append(parts[i]);
            out.add(cur.toString());
        }
    }

    /**
     * Removes a package stanza from {@code <hostJbDir>/Library/dpkg/status} and deletes its
     * {@code info/<packageId>.*} metadata files when uninstalling offline.
     */
    public static void removeOfflineDpkgRecord(File hostJbDir, String packageId) throws IOException {
        if (hostJbDir == null || packageId == null || packageId.isEmpty() || isProtectedPackage(packageId)) {
            return;
        }
        File dpkgDir = new File(hostJbDir, "Library/dpkg");
        File statusFile = new File(dpkgDir, "status");
        if (statusFile.isFile()) {
            String existing = new String(Files.readAllBytes(statusFile.toPath()), StandardCharsets.UTF_8);
            List<String> kept = new ArrayList<>();
            boolean changed = false;
            for (String s : existing.replace("\r\n", "\n").split("\n\n+")) {
                String t = s.trim();
                if (t.isEmpty()) continue;
                Map<String, String> f = parseDebControlFields(t);
                if (packageId.equals(f.get("Package"))) {
                    changed = true;
                } else {
                    kept.add(t);
                }
            }
            if (changed) {
                String outText = kept.isEmpty() ? "" : (String.join("\n\n", kept) + "\n\n");
                writeAtomicUtf8(statusFile, outText);
            }
        }
        File infoDir = new File(dpkgDir, "info");
        File[] infos = infoDir.listFiles((dir, name) ->
                name.startsWith(packageId + ".") || name.startsWith(packageId + ":"));
        if (infos != null) {
            for (File f : infos) f.delete();
        }
    }

    private static void writeAtomicUtf8(File target, String content) throws IOException {
        File tmp = new File(target.getParentFile(), target.getName() + ".ipabox-tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(target)) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Synthesizes a valid Debian binary package ({@code .deb} ar archive with {@code debian-binary},
     * {@code control.tar.gz}, and {@code data.tar.gz}) for a standalone {@code .dylib} (+ optional
     * {@code .plist}) so guest {@code dpkg -i} can install and register it natively for Irisin and
     * RootHide relinking.
     */
    public static byte[] buildSyntheticDeb(String tweakId,
                                           byte[] dylibBytes,
                                           byte[] plistBytes,
                                           boolean isRootHide) throws IOException {
        String pkgId = localPackageId(tweakId);
        String arch = isRootHide ? "iphoneos-arm64e" : "iphoneos-arm64";
        long sizeKb = Math.max(1L, ((dylibBytes.length + (plistBytes != null ? plistBytes.length : 0)) + 1023L) / 1024L);
        String control = "Package: " + pkgId + "\n"
                + "Name: " + tweakId + "\n"
                + "Version: 1.0.0\n"
                + "Architecture: " + arch + "\n"
                + "Maintainer: IpaBox Tweak Manager <ipabox@localhost>\n"
                + "Section: Tweaks\n"
                + "Priority: optional\n"
                + "Installed-Size: " + sizeKb + "\n"
                + "Description: Imported via IpaBox Tweak Manager (" + tweakId + ".dylib)\n";

        byte[] controlTarGz;
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                writeTarDirectory(gz, "./", 0755);
                writeTarFile(gz, "./control", control.getBytes(StandardCharsets.UTF_8), 0644);
                gz.write(new byte[1024]);
            }
            controlTarGz = bos.toByteArray();
        }

        String prefix = isRootHide ? "./usr/lib/TweakInject/" : "./var/jb/usr/lib/TweakInject/";
        byte[] dataTarGz;
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            try (GZIPOutputStream gz = new GZIPOutputStream(bos)) {
                writeTarDirectory(gz, "./", 0755);
                if (!isRootHide) {
                    writeTarDirectory(gz, "./var/", 0755);
                    writeTarDirectory(gz, "./var/jb/", 0755);
                    writeTarDirectory(gz, "./var/jb/usr/", 0755);
                    writeTarDirectory(gz, "./var/jb/usr/lib/", 0755);
                    writeTarDirectory(gz, "./var/jb/usr/lib/TweakInject/", 0755);
                } else {
                    writeTarDirectory(gz, "./usr/", 0755);
                    writeTarDirectory(gz, "./usr/lib/", 0755);
                    writeTarDirectory(gz, "./usr/lib/TweakInject/", 0755);
                }
                writeTarFile(gz, prefix + tweakId + ".dylib", dylibBytes, 0755);
                if (plistBytes != null) {
                    writeTarFile(gz, prefix + tweakId + ".plist", plistBytes, 0644);
                }
                gz.write(new byte[1024]);
            }
            dataTarGz = bos.toByteArray();
        }

        ByteArrayOutputStream ar = new ByteArrayOutputStream();
        ar.write("!<arch>\n".getBytes(StandardCharsets.US_ASCII));
        writeArMember(ar, "debian-binary", "2.0\n".getBytes(StandardCharsets.US_ASCII));
        writeArMember(ar, "control.tar.gz", controlTarGz);
        writeArMember(ar, "data.tar.gz", dataTarGz);
        return ar.toByteArray();
    }

    private static void writeArMember(OutputStream out, String name, byte[] payload) throws IOException {
        long nowSec = System.currentTimeMillis() / 1000L;
        String header = String.format(Locale.ROOT,
                "%-16s%-12d%-6d%-6d%-8s%-10d`\n",
                name, nowSec, 0, 0, "100644", payload.length);
        byte[] hdrBytes = header.getBytes(StandardCharsets.US_ASCII);
        if (hdrBytes.length != 60) {
            throw new IOException("Invalid ar header width: " + hdrBytes.length);
        }
        out.write(hdrBytes);
        out.write(payload);
        if ((payload.length & 1) != 0) out.write('\n');
    }

    private static void writeTarDirectory(OutputStream out, String name, int mode) throws IOException {
        String dirName = name.endsWith("/") ? name : (name + "/");
        out.write(buildTarHeader(dirName, mode, 0L, (byte) '5'));
    }

    private static void writeTarFile(OutputStream out, String name, byte[] data, int mode) throws IOException {
        out.write(buildTarHeader(name, mode, data.length, (byte) '0'));
        out.write(data);
        int pad = (512 - (data.length % 512)) % 512;
        if (pad > 0) out.write(new byte[pad]);
    }

    private static byte[] buildTarHeader(String name, int mode, long size, byte typeFlag) throws IOException {
        byte[] hdr = new byte[512];
        byte[] nameBytes = name.getBytes(StandardCharsets.UTF_8);
        if (nameBytes.length <= 100) {
            System.arraycopy(nameBytes, 0, hdr, 0, nameBytes.length);
        } else {
            int slash = name.lastIndexOf('/', Math.min(name.length() - 1, 155));
            if (slash <= 0) throw new IOException("Tar entry path too long: " + name);
            byte[] prefixBytes = name.substring(0, slash).getBytes(StandardCharsets.UTF_8);
            byte[] baseBytes = name.substring(slash + 1).getBytes(StandardCharsets.UTF_8);
            if (prefixBytes.length > 155 || baseBytes.length > 100) {
                throw new IOException("Tar entry path exceeds ustar limits: " + name);
            }
            System.arraycopy(baseBytes, 0, hdr, 0, baseBytes.length);
            System.arraycopy(prefixBytes, 0, hdr, 345, prefixBytes.length);
        }
        putOctal(hdr, 100, 8, mode);
        putOctal(hdr, 108, 8, 0);
        putOctal(hdr, 116, 8, 0);
        putOctal(hdr, 124, 12, size);
        putOctal(hdr, 136, 12, System.currentTimeMillis() / 1000L);
        Arrays.fill(hdr, 148, 156, (byte) ' ');
        hdr[156] = typeFlag;
        System.arraycopy("ustar\0".getBytes(StandardCharsets.US_ASCII), 0, hdr, 257, 6);
        System.arraycopy("00".getBytes(StandardCharsets.US_ASCII), 0, hdr, 263, 2);
        long sum = 0;
        for (byte b : hdr) sum += (b & 0xff);
        String chk = String.format(Locale.ROOT, "%06o\0 ", sum);
        System.arraycopy(chk.getBytes(StandardCharsets.US_ASCII), 0, hdr, 148, 8);
        return hdr;
    }

    private static void putOctal(byte[] dst, int off, int len, long val) {
        String s = String.format(Locale.ROOT, "%0" + (len - 1) + "o", val);
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        int copy = Math.min(len - 1, b.length);
        System.arraycopy(b, b.length - copy, dst, off, copy);
        dst[off + len - 1] = 0;
    }
}
