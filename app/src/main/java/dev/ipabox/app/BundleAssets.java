// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Unpacks APK bundle/asset subtrees into the guest filesystem with world-readable/executable
 * modes so non-root guest processes can traverse and read them under guest access(2) checks.
 */
final class BundleAssets {
    private BundleAssets() { }

    interface ModeSetter {
        void chmod(File f, int mode) throws IOException;
    }

    interface Flush {
        void flush(FileOutputStream out) throws IOException;
    }

    static Flush flush = out -> out.getFD().sync();

    static int install(File archive, String prefix, File to, boolean executableFiles) throws IOException {
        return install(archive, prefix, to, executableFiles, BundleAssets::setPosixMode, null);
    }

    static int install(File archive, String prefix, File to, boolean executableFiles, ModeSetter chmod)
            throws IOException {
        return install(archive, prefix, to, executableFiles, chmod, null);
    }

    /**
     * Copies every file entry under {@code prefix} from {@code archive} into {@code to},
     * returning the number of matching file entries.
     */
    static int install(File archive, String prefix, File to, boolean executableFiles, ModeSetter chmod,
                       File stampFile) throws IOException {
        int files = 0;
        File root = new File(RealPath.canonical(to));
        String rootPrefix = root.getPath() + File.separator;
        Set<File> verifiedDirs = new HashSet<>();
        try (ZipFile apk = new ZipFile(archive)) {
            for (Enumeration<? extends ZipEntry> all = apk.entries(); all.hasMoreElements(); ) {
                ZipEntry e = all.nextElement();
                if (e.isDirectory() || !e.getName().startsWith(prefix)) continue;
                String rel = e.getName().substring(prefix.length());
                if (rel.indexOf('\0') >= 0) continue;
                File f = new File(to, rel);
                File parent = f.getParentFile();
                if (!isParentInsideRoot(parent, root, rootPrefix)) continue;
                try {
                    if (!RealPath.canonical(f).startsWith(rootPrefix)) continue;
                } catch (InvalidPathException | NoSuchFileException unresolved) {
                    continue;
                }
                files++;
                if (!parent.isDirectory() && !parent.mkdirs())
                    throw new IOException("cannot create bundle directory: " + parent);
                ensureDirModes(parent, to, verifiedDirs, chmod);
                byte[] bytes;
                try (InputStream in = apk.getInputStream(e)) {
                    bytes = readAll(in, e.getSize());
                }
                int mode = (executableFiles || isMachO(bytes)) ? 0755 : 0644;
                if (Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)
                        && f.length() == bytes.length && Arrays.equals(bytes, readAll(f, bytes.length))) {
                    chmod.chmod(f, mode);
                    continue;
                }
                // A new file, not the old one written over: a process that has it mapped keeps its own.
                File fresh = File.createTempFile(".bundle-", ".new", parent);
                try {
                    try (FileOutputStream out = new FileOutputStream(fresh)) {
                        out.write(bytes);
                        // Flush before rename when a stamp file vouches for length and mtime (#5311).
                        if (stampFile != null) flush.flush(out);
                    }
                    chmod.chmod(fresh, mode);
                    if (!fresh.renameTo(f)) throw new IOException("cannot put " + f + " in place");
                } catch (IOException | RuntimeException failure) {
                    try {
                        Files.deleteIfExists(fresh.toPath());
                    } catch (IOException cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                    throw failure;
                }
            }
        }
        return files;
    }

    private static boolean isParentInsideRoot(File parent, File root, String rootPrefix) throws IOException {
        if (parent == null) return false;
        try {
            String canonicalParent = RealPath.canonical(parent);
            return canonicalParent.equals(root.getPath()) || canonicalParent.startsWith(rootPrefix);
        } catch (InvalidPathException | NoSuchFileException e) {
            return false;
        }
    }

    private static void ensureDirModes(File dir, File stopAt, Set<File> verifiedDirs, ModeSetter chmod)
            throws IOException {
        for (File cur = dir; cur != null; cur = cur.getParentFile()) {
            if (verifiedDirs.add(cur)) chmod.chmod(cur, 0755);
            if (cur.equals(stopAt)) break;
        }
    }

    private static void setPosixMode(File f, int mode) throws IOException {
        Set<PosixFilePermission> perms = EnumSet.of(
                PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE,
                PosixFilePermission.GROUP_READ,
                PosixFilePermission.OTHERS_READ);
        if ((mode & 0111) != 0) {
            perms.add(PosixFilePermission.OWNER_EXECUTE);
            perms.add(PosixFilePermission.GROUP_EXECUTE);
            perms.add(PosixFilePermission.OTHERS_EXECUTE);
        }
        Files.setPosixFilePermissions(f.toPath(), perms);
    }

    private static boolean isMachO(byte[] b) {
        if (b.length < 4) return false;
        int m = ((b[0] & 0xff) << 24) | ((b[1] & 0xff) << 16) | ((b[2] & 0xff) << 8) | (b[3] & 0xff);
        return m == 0xFEEDFACE || m == 0xCEFAEDFE || m == 0xFEEDFACF || m == 0xCFFAEDFE
                || m == 0xCAFEBABE || m == 0xBEBAFECA;
    }

    private static byte[] readAll(InputStream in, long size) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        if (size >= 0 && size <= (8 << 20)) {
            byte[] bytes = new byte[(int) size];
            for (int off = 0; off < bytes.length; ) {
                int n = in.read(bytes, off, bytes.length - off);
                if (n <= 0) return Arrays.copyOf(bytes, off);
                off += n;
            }
            int extra = in.read();
            if (extra < 0) return bytes;
            all.write(bytes);
            all.write(extra);
        }
        byte[] buf = new byte[65536];
        for (int n; (n = in.read(buf)) > 0; ) all.write(buf, 0, n);
        return all.toByteArray();
    }

    private static byte[] readAll(File f, int size) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            return readAll(in, size);
        }
    }
}
