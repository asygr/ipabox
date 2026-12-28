// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

/**
 * Opt-in Procursus rootless bootstrap and Sileo runtime management under {@code private/var/jb},
 * isolated from Android framework APIs so host unit tests can exercise extraction, upgrade
 * preservation and virtual package repair directly. Neither is part of IpaBox or of its APK:
 * SileoDownload fetches them from their projects when the user turns the setting on.
 */
final class SileoBootstrap {
    static final String ENABLED = "sileo_enabled_";
    static final String TWEAKS_ENABLED = "tweaks_enabled_";

    /**
     * Where the first installation comes from: the tar archive of what goes under
     * {@code private/var/jb}, made by {@code fwprep sileo tar} of the files SileoDownload
     * fetched. Its {@code close} fails for an archive that was not written whole.
     */
    interface Archive {
        InputStream open() throws IOException;
    }

    private static final String SHELL = "#!/var/jb/bin/sh\n"
            + "PATH=/var/jb/usr/bin:/var/jb/bin:/var/jb/usr/sbin:/var/jb/sbin:$PATH\n";
    // HomeReady.java restarts iOS when this comes.
    private static final String RESTART = "cd /private/var/idroid && echo restart > reboot-request.tmp"
            + " && exec mv -f reboot-request.tmp reboot-request\n";

    /**
     * Scripts in place of the bootstrap's commands: its launchctl wants a symbol iOS 27 no
     * longer has, apps are idroid-installd's to register (which has the uicache one as well),
     * and a restart is the Android app's to do. Its sbreload works as it is.
     */
    private static final String[][] SHIMS = {
        {"usr/bin/uicache", "if [ -p /private/var/mobile/Media/iDroidInbox/.wake ]; then\n"
                + "  printf '1' > /private/var/mobile/Media/iDroidInbox/.wake 2>/dev/null || true\n"
                + "fi\n"
                + "exit 0\n"},
        {"usr/bin/ldrestart", RESTART},
        {"sbin/reboot", RESTART},
        {"usr/bin/launchctl", "case \"$*\" in\n"
                + "  reboot*) exec /var/jb/sbin/reboot ;;\n"
                + "  kickstart*[Ss]pring[Bb]oard*|stop*[Ss]pring[Bb]oard*) exec /var/jb/usr/bin/sbreload ;;\n"
                + "esac\n"
                + "exit 0\n"},
    };

    interface ModeSetter {
        void setMode(File f, int mode, boolean directory) throws IOException;
    }

    private SileoBootstrap() { }

    /** Written last: a tree without it is not whole, or not this bootstrap. */
    private static File installed(File root) {
        return new File(root, "private/var/jb/.idroid-packages");
    }

    static boolean isInstalled(File root) {
        return installed(root).isFile();
    }

    /** Is there the bootstrap of an earlier version, with Sileo? Installing replaces it. */
    static boolean isOlder(File root) {
        return !isInstalled(root) && new File(root, "private/var/jb/.installed_dopamine").exists();
    }

    static void installOrRefresh(Archive archive, File root, boolean enabled) throws IOException {
        installOrRefresh(archive, root, enabled, SileoBootstrap::setPosixMode);
    }

    /**
     * Installs the downloaded rootless bootstrap on first opt-in ({@code archive}, null when
     * nothing is downloaded), or refreshes only IpaBox's managed runtime shims when
     * {@code private/var/jb} is already initialized so user-removed packages, repositories,
     * and even an uninstalled Sileo.app are never restored on upgrade.
     */
    static void installOrRefresh(Archive archive, File root, boolean enabled, ModeSetter modes)
            throws IOException {
        if (!enabled) return;
        File jb = new File(root, "private/var/jb");
        boolean initialized = isInstalled(root);

        if (!initialized) {
            if (archive == null) return;
            deleteTree(jb.toPath());
            if (!jb.mkdirs()) throw new IOException("cannot create " + jb);
            modes.setMode(jb, 0755, true);
            try (InputStream in = new BufferedInputStream(archive.open(), 65536)) {
                extractTar(in, jb, modes);
                // Read to the end, so that closing tells whether the archive was whole.
                byte[] tail = new byte[8192];
                while (in.read(tail) != -1) { }
            }
        }

        refreshManagedRuntime(root, jb, modes);
        if (!initialized) Files.createFile(installed(root).toPath());
    }

    private static void deleteTree(Path tree) throws IOException {
        if (!Files.exists(tree, LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(tree, new SimpleFileVisitor<Path>() {  // (does not follow links)
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes a) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override public FileVisitResult postVisitDirectory(Path dir, IOException e) throws IOException {
                if (e != null) throw e;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    static void refreshManagedRuntime(File root, File jb, ModeSetter modes) throws IOException {
        if (!jb.isDirectory()) return;
        String[] rootOwnedDirs = {
            "var/lib/apt",
            "var/lib/apt/lists",
            "var/lib/apt/lists/partial",
            "var/cache/apt",
            "var/cache/apt/archives",
            "var/cache/apt/archives/partial",
            "var/log/apt",
            "Library/dpkg",
            "Library/dpkg/info",
            "Library/dpkg/updates",
            "Library/dpkg/triggers",
        };
        for (String rel : rootOwnedDirs) {
            File dir = new File(jb, rel);
            if (!dir.isDirectory()) dir.mkdirs();
            if (dir.isDirectory()) modes.setMode(dir, 0755, true);
        }
        File tmp = new File(jb, "tmp");
        if (!tmp.isDirectory()) tmp.mkdirs();
        if (tmp.isDirectory()) modes.setMode(tmp, 0777, true);
        File marker = new File(jb, ".installed_dopamine");
        if (!marker.exists()) {
            if (marker.createNewFile()) modes.setMode(marker, 0644, false);
        }

        ensureVirtualPackages(new File(jb, "Library/dpkg/status"));
        normalizeTweakInjectLayout(jb, modes);

        for (String[] shim : SHIMS) {
            File dst = new File(jb, shim[0]);
            File dir = dst.getParentFile();
            if (!dir.isDirectory()) dir.mkdirs();
            if (dir.isDirectory()) modes.setMode(dir, 0755, true);
            writeWrapper(dst, (SHELL + shim[1]).getBytes(StandardCharsets.UTF_8), modes);
        }

        if (new File(jb, "bin/sh").exists()) {
            File rootBin = new File(root, "bin");
            if (!rootBin.isDirectory()) rootBin.mkdirs();
            if (rootBin.isDirectory()) modes.setMode(rootBin, 0755, true);
            Path binSh = new File(rootBin, "sh").toPath();
            if (!Files.exists(binSh, LinkOption.NOFOLLOW_LINKS)) {
                Files.createSymbolicLink(binSh, Paths.get("/var/jb/bin/sh"));
            }
        }
    }

    /**
     * Resumably normalizes {@code usr/lib/TweakInject} to be the real directory and
     * {@code Library/MobileSubstrate/DynamicLibraries} to be a symlink pointing to it.
     * Safe to retry if interrupted at any step.
     */
    static void normalizeTweakInjectLayout(File jb, ModeSetter modes) throws IOException {
        Path tweakInject = new File(jb, "usr/lib/TweakInject").toPath();
        Path dynLibs = new File(jb, "Library/MobileSubstrate/DynamicLibraries").toPath();

        if (Files.isSymbolicLink(tweakInject)) {
            String target = Files.readSymbolicLink(tweakInject).toString();
            if (target.contains("DynamicLibraries")) {
                Files.delete(tweakInject);
            } else {
                return;
            }
        }

        boolean dynExists = Files.exists(dynLibs, LinkOption.NOFOLLOW_LINKS);
        boolean dynIsSymlink = Files.isSymbolicLink(dynLibs);
        if (!dynExists || dynIsSymlink) {
            return;
        }
        if (!Files.isDirectory(dynLibs, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }

        File tiFile = tweakInject.toFile();
        if (!tiFile.isDirectory() && !tiFile.mkdirs()) {
            throw new IOException("cannot create " + tiFile);
        }
        modes.setMode(tiFile, 0755, true);

        File[] children = dynLibs.toFile().listFiles();
        if (children != null) {
            for (File child : children) {
                Path dst = tweakInject.resolve(child.getName());
                Files.move(child.toPath(), dst, StandardCopyOption.REPLACE_EXISTING);
            }
        }
        File[] remaining = dynLibs.toFile().listFiles();
        if (remaining == null || remaining.length == 0) {
            Files.deleteIfExists(dynLibs);
            Files.createSymbolicLink(dynLibs, Paths.get("/var/jb/usr/lib/TweakInject"));
        }
    }

    static void ensureVirtualPackages(File statusFile) throws IOException {
        if (!statusFile.isFile()) return;
        String raw = new String(readAll(statusFile), StandardCharsets.UTF_8);
        String[] lines = raw.split("\n", -1);
        StringBuilder repaired = new StringBuilder(raw.length() + 512);
        String prev = "";
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i > 0 && line.startsWith("Package: ") && !prev.isEmpty()) {
                repaired.append('\n');
            }
            if (i > 0) repaired.append('\n');
            repaired.append(line);
            prev = line;
        }
        String txt = repaired.toString();

        String[][] pkgs = {
            {"firmware", "27.2.1", "Virtual iOS firmware version package"},
            {"cy+os.ios", "27.2.1", "Virtual iOS operating system package"},
            {"cy+cpu.arm64", "0", "Virtual arm64 CPU architecture package"},
            {"org.swift.libswift", "5.0", "Virtual Swift runtime package"},
            {"libkrw0-plugin", "1.0", "Virtual libkrw plugin placeholder"},
        };
        StringBuilder add = new StringBuilder();
        for (String[] pkg : pkgs) {
            String header = "Package: " + pkg[0] + "\n";
            if (!txt.startsWith(header) && !txt.contains("\n" + header)) {
                add.append("\nPackage: ").append(pkg[0])
                   .append("\nStatus: install ok installed\nPriority: required\nSection: System\nMaintainer: iDroid\nArchitecture: iphoneos-arm64\nVersion: ")
                   .append(pkg[1])
                   .append("\nDescription: ").append(pkg[2]).append("\n");
            }
        }
        String updated = holdLaunchctl(txt);
        if (add.length() > 0) {
            if (!updated.isEmpty() && !updated.endsWith("\n")) updated += "\n";
            updated += add.toString();
        }
        if (!updated.equals(raw)) {
            File tmp = new File(statusFile.getPath() + ".new");
            try (OutputStream out = new FileOutputStream(tmp)) {
                out.write(updated.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(statusFile)) {
                Files.move(tmp.toPath(), statusFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }

    // Matches tools/fwprep/sileo.go:holdLaunchctl so real Procursus stanzas (where Status: sits
    // several fields below Package:) are held without touching neighboring packages.
    private static String holdLaunchctl(String txt) {
        String[] lines = txt.split("\n", -1);
        boolean in = false;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isEmpty()) {
                in = false;
            } else if (line.startsWith("Package: ")) {
                in = "Package: launchctl".equals(line);
            } else if (in && "Status: install ok installed".equals(line)) {
                lines[i] = "Status: hold ok installed";
            } else if (in && line.startsWith("Version: ")) {
                lines[i] = "Version: 99:1.2.0-idroid";
            }
        }
        return String.join("\n", lines);
    }

    private static void writeWrapper(File file, byte[] wrapper, ModeSetter modes) throws IOException {
        File parent = file.getParentFile();
        if (parent == null || !parent.isDirectory()) return;
        Path p = file.toPath();
        if (!Files.isSymbolicLink(p) && file.isFile() && file.length() == wrapper.length) {
            if (Arrays.equals(readAll(file), wrapper)) {
                modes.setMode(file, 0755, false);
                return;
            }
        }
        File tmp = new File(file.getPath() + ".new");
        try (OutputStream out = new FileOutputStream(tmp)) {
            out.write(wrapper);
        }
        modes.setMode(tmp, 0755, false);
        Files.deleteIfExists(p);
        if (!tmp.renameTo(file)) {
            Files.move(tmp.toPath(), p, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static boolean hasParentTraversal(String rel) {
        for (String seg : rel.split("/")) {
            if ("..".equals(seg)) return true;
        }
        return false;
    }

    private static boolean parentInsideRoot(File dst, File destRoot, String rootCanon) throws IOException {
        File ancestor = dst.getParentFile();
        while (ancestor != null && !Files.exists(ancestor.toPath(), LinkOption.NOFOLLOW_LINKS)
                && !ancestor.equals(destRoot)) {
            ancestor = ancestor.getParentFile();
        }
        if (ancestor == null) return false;
        if (Files.isSymbolicLink(ancestor.toPath()) && !Files.exists(ancestor.toPath())) {
            return false;
        }
        String canon = RealPath.canonical(ancestor);
        return canon.equals(rootCanon) || canon.startsWith(rootCanon + File.separator);
    }

    private static void mkdirs0755(File dir, File stopAt, ModeSetter modes) throws IOException {
        if (dir == null) return;
        if (!dir.isDirectory()) dir.mkdirs();
        for (File d = dir; d != null; d = d.getParentFile()) {
            if (d.isDirectory()) modes.setMode(d, 0755, true);
            if (d.equals(stopAt)) break;
        }
    }

    static void extractTar(InputStream in, File destRoot, ModeSetter modes) throws IOException {
        String rootCanon = RealPath.canonical(destRoot);
        byte[] hdr = new byte[512];
        byte[] buf = new byte[65536];
        String nextPath = null;
        String nextLink = null;
        for (;;) {
            if (!readFully(in, hdr)) throw new EOFException("missing tar terminator");
            if (allZero(hdr)) break;
            String name = tarString(hdr, 0, 100);
            String prefix = tarString(hdr, 345, 155);
            if (!prefix.isEmpty()) name = prefix + "/" + name;
            int mode = (int) (tarOctal(hdr, 100, 8) & 07777L);
            long size = tarOctal(hdr, 124, 12);
            byte type = hdr[156];
            String link = tarString(hdr, 157, 100);

            if (type == 'L' || type == 'K') {
                String val = readTarText(in, size);
                if (type == 'L') nextPath = val; else nextLink = val;
                continue;
            }
            if (type == 'x' || type == 'g') {
                byte[] pax = readMetadata(in, size);
                if (type == 'x') {
                    String[] parsed = parsePax(pax);
                    if (parsed[0] != null) nextPath = parsed[0];
                    if (parsed[1] != null) nextLink = parsed[1];
                }
                continue;
            }

            if (nextPath != null) { name = nextPath; nextPath = null; }
            if (nextLink != null) { link = nextLink; nextLink = null; }
            while (name.startsWith("./") || name.startsWith("/")) {
                name = name.startsWith("./") ? name.substring(2) : name.substring(1);
            }
            if (name.isEmpty() || name.equals(".")) {
                skipTarPayload(in, size);
                continue;
            }

            File dst = new File(destRoot, name);
            if (hasParentTraversal(name)
                    || !dst.getPath().startsWith(destRoot.getPath() + File.separator)
                    || !parentInsideRoot(dst, destRoot, rootCanon)) {
                skipTarPayload(in, size);
                continue;
            }

            if (type == '5') {
                if (Files.isSymbolicLink(dst.toPath())) Files.deleteIfExists(dst.toPath());
                mkdirs0755(dst, destRoot, modes);
                if (mode > 0) modes.setMode(dst, mode, true);
                skipTarPayload(in, size);
            } else if (type == '2') {
                mkdirs0755(dst.getParentFile(), destRoot, modes);
                Files.deleteIfExists(dst.toPath());
                Files.createSymbolicLink(dst.toPath(), Paths.get(link));
                skipTarPayload(in, size);
            } else if (type == '1') {
                String relLink = link;
                while (relLink.startsWith("./")) relLink = relLink.substring(2);
                while (relLink.startsWith("/")) relLink = relLink.substring(1);
                File target = new File(destRoot, relLink);
                boolean targetInside;
                try {
                    targetInside = !hasParentTraversal(relLink)
                            && RealPath.canonical(target).startsWith(rootCanon + File.separator);
                } catch (NoSuchFileException e) {
                    skipTarPayload(in, size);
                    continue;
                }
                if (!Files.isSymbolicLink(dst.toPath())
                        && Files.exists(dst.toPath(), LinkOption.NOFOLLOW_LINKS)
                        && Files.exists(target.toPath())
                        && Files.isSameFile(dst.toPath(), target.toPath())) {
                    skipTarPayload(in, size);
                    continue;
                }
                mkdirs0755(dst.getParentFile(), destRoot, modes);
                Files.deleteIfExists(dst.toPath());
                if (targetInside) {
                    try {
                        Files.createLink(dst.toPath(), target.toPath());
                    } catch (IOException | UnsupportedOperationException e) {
                        if (target.isFile()) {
                            copyFile(target, dst, buf, mode > 0 ? mode : 0755, modes);
                        }
                    }
                }
                skipTarPayload(in, size);
            } else if (type == '0' || type == 0) {
                mkdirs0755(dst.getParentFile(), destRoot, modes);
                Files.deleteIfExists(dst.toPath());
                File tmp = new File(dst.getPath() + ".new");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    long rem = size;
                    while (rem > 0) {
                        int want = (int) Math.min(buf.length, rem);
                        int n = in.read(buf, 0, want);
                        if (n < 0) throw new EOFException("truncated tar entry " + name);
                        out.write(buf, 0, n);
                        rem -= n;
                    }
                }
                modes.setMode(tmp, mode > 0 ? mode : 0644, false);
                if (!tmp.renameTo(dst)) {
                    Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                long pad = (512 - (size % 512)) % 512;
                skipExact(in, pad);
            } else {
                skipTarPayload(in, size);
            }
        }
    }

    private static void copyFile(File src, File dst, byte[] buf, int mode, ModeSetter modes)
            throws IOException {
        File tmp = new File(dst.getPath() + ".new");
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(tmp)) {
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        modes.setMode(tmp, mode, false);
        if (!tmp.renameTo(dst)) {
            Files.move(tmp.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void setPosixMode(File f, int mode, boolean directory) throws IOException {
        int host = (mode & 0777) | (directory ? 0700 : 0600);
        Set<PosixFilePermission> perms = EnumSet.noneOf(PosixFilePermission.class);
        if ((host & 0400) != 0) perms.add(PosixFilePermission.OWNER_READ);
        if ((host & 0200) != 0) perms.add(PosixFilePermission.OWNER_WRITE);
        if ((host & 0100) != 0) perms.add(PosixFilePermission.OWNER_EXECUTE);
        if ((host & 0040) != 0) perms.add(PosixFilePermission.GROUP_READ);
        if ((host & 0020) != 0) perms.add(PosixFilePermission.GROUP_WRITE);
        if ((host & 0010) != 0) perms.add(PosixFilePermission.GROUP_EXECUTE);
        if ((host & 0004) != 0) perms.add(PosixFilePermission.OTHERS_READ);
        if ((host & 0002) != 0) perms.add(PosixFilePermission.OTHERS_WRITE);
        if ((host & 0001) != 0) perms.add(PosixFilePermission.OTHERS_EXECUTE);
        Files.setPosixFilePermissions(f.toPath(), perms);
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
        if ((b[off] & 0x80) != 0) {
            long v = b[off] & 0x7f;
            for (int i = 1; i < len; i++) v = (v << 8) | (b[off + i] & 0xff);
            return v;
        }
        long v = 0;
        int end = off + len;
        while (off < end && (b[off] == ' ' || b[off] == 0)) off++;
        while (off < end && b[off] >= '0' && b[off] <= '7') {
            v = (v << 3) + (b[off] - '0');
            off++;
        }
        return v;
    }

    private static byte[] readMetadata(InputStream in, long size) throws IOException {
        if (size < 0 || size > 65536) throw new IOException("invalid tar metadata size");
        byte[] data = new byte[(int) size];
        if (data.length > 0 && !readFully(in, data)) throw new EOFException("truncated tar metadata");
        long pad = (512 - (size % 512)) % 512;
        skipExact(in, pad);
        return data;
    }

    private static String readTarText(InputStream in, long size) throws IOException {
        byte[] data = readMetadata(in, size);
        int end = data.length;
        while (end > 0 && (data[end - 1] == 0 || data[end - 1] == '\n')) end--;
        return new String(data, 0, end, StandardCharsets.UTF_8);
    }

    // Length includes its decimal prefix and the newline, in bytes even for UTF-8.
    private static String[] parsePax(byte[] pax) throws IOException {
        String path = null, link = null;
        int i = 0, n = pax.length;
        while (i < n) {
            int sp = i, len = 0;
            while (sp < n && pax[sp] >= '0' && pax[sp] <= '9') {
                len = len * 10 + pax[sp++] - '0';
                if (len > n - i) throw new IOException("oversized PAX record");
            }
            if (len <= sp - i + 2 || pax[sp] != ' ' || pax[i + len - 1] != '\n')
                throw new IOException("invalid PAX record");
            String rec = new String(pax, sp + 1, i + len - sp - 2, StandardCharsets.UTF_8);
            int eq = rec.indexOf('=');
            if (eq > 0) {
                String k = rec.substring(0, eq), v = rec.substring(eq + 1);
                if ("path".equals(k)) path = v;
                else if ("linkpath".equals(k)) link = v;
            }
            i += len;
        }
        return new String[] {path, link};
    }

    private static void skipTarPayload(InputStream in, long size) throws IOException {
        if (size <= 0) return;
        long total = size + ((512 - (size % 512)) % 512);
        skipExact(in, total);
    }

    private static void skipExact(InputStream in, long n) throws IOException {
        byte[] tmp = new byte[4096];
        while (n > 0) {
            long s = in.skip(n);
            if (s > 0) {
                n -= s;
            } else {
                int r = in.read(tmp, 0, (int) Math.min(tmp.length, n));
                if (r < 0) throw new EOFException("unexpected EOF while skipping tar data");
                n -= r;
            }
        }
    }

    static byte[] readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
            return all.toByteArray();
        }
    }
}
