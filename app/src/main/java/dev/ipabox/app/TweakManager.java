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
import java.util.zip.GZIPInputStream;

/**
 * Manages rootless tweaks (.dylib + Filter .plist) under /private/var/jb/usr/lib/TweakInject:
 * listing, enabling/disabling without deletion, editing target app bundle filters, deleting,
 * and importing standalone .dylib or .tar(.gz) .deb packages.
 */
public final class TweakManager {
    private static final String TAG = "IpaBox";
    private static final String DISABLED_SUFFIX = ".disabled";
    private static final Set<String> CORE_INJECTORS = new HashSet<>(Arrays.asList(
            "tweakInject.dylib".toLowerCase(Locale.ROOT),
            "libellekit.dylib",
            "libinjector.dylib",
            "substrateloader.dylib"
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

        TweakItem(String id, String fileName, boolean enabled, long sizeBytes, long lastModified,
                  List<String> bundles, List<String> executables, List<String> classes, boolean hasPlist) {
            this.id = id;
            this.fileName = fileName;
            this.enabled = enabled;
            this.sizeBytes = sizeBytes;
            this.lastModified = lastModified;
            this.bundles = bundles;
            this.executables = executables;
            this.classes = classes;
            this.hasPlist = hasPlist;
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

    public static File tweakDir(Context c) {
        File root = new File(Kernel.home(c), "root");
        DaemonClient.BootstrapInfo info = DaemonClient.readLocalBootstrap(root);
        File jb;
        if (info != null && info.isCompleted()) {
            String rel = info.jbroot.startsWith("/") ? info.jbroot.substring(1) : info.jbroot;
            jb = new File(root, rel);
        } else {
            jb = new File(root, "private/var/jb");
        }
        try {
            SileoBootstrap.normalizeTweakInjectLayout(jb, SileoBootstrap::setPosixMode);
        } catch (IOException e) {
            Log.w(TAG, "normalizeTweakInjectLayout warning", e);
        }
        return new File(jb, "usr/lib/TweakInject");
    }

    private static boolean isCoreInjector(String baseName) {
        String lower = baseName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(DISABLED_SUFFIX)) {
            lower = lower.substring(0, lower.length() - DISABLED_SUFFIX.length());
        }
        return CORE_INJECTORS.contains(lower);
    }

    public static List<TweakItem> listTweaks(Context c) {
        File dir = tweakDir(c);
        File[] files = dir.listFiles();
        if (files == null) return Collections.emptyList();

        List<TweakItem> out = new ArrayList<>();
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
            if (id.isEmpty()) continue;

            File plistFile = new File(dir, id + ".plist");
            boolean hasPlist = plistFile.isFile();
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
            out.add(new TweakItem(id, name, enabled, f.length(), f.lastModified(),
                    bundles, executables, classes, hasPlist));
        }

        Collections.sort(out, (a, b) -> {
            if (a.enabled != b.enabled) return a.enabled ? -1 : 1;
            return a.id.compareToIgnoreCase(b.id);
        });
        return out;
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
        File dir = tweakDir(c);
        File active = new File(dir, id + ".dylib");
        File disabled = new File(dir, id + ".dylib" + DISABLED_SUFFIX);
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
        File dir = tweakDir(c);
        boolean ok = true;
        File active = new File(dir, id + ".dylib");
        File disabled = new File(dir, id + ".dylib" + DISABLED_SUFFIX);
        File plist = new File(dir, id + ".plist");
        if (active.exists() && !active.delete()) ok = false;
        if (disabled.exists() && !disabled.delete()) ok = false;
        if (plist.exists() && !plist.delete()) ok = false;
        return ok;
    }

    public static ImportResult importFromUri(Context c, Uri uri, String displayName, List<String> initialBundles) {
        if (uri == null) return new ImportResult(Collections.emptyList(), "Missing URI");
        String name = displayName != null ? displayName.trim() : "";
        String lower = name.toLowerCase(Locale.ROOT);
        try {
            File dir = ensureTweakDir(c);
            if (lower.endsWith(".deb")) {
                return importDebFromUri(c, uri, dir);
            }
            String baseName = name.isEmpty() ? "ImportedTweak.dylib" : new File(name).getName();
            if (!baseName.toLowerCase(Locale.ROOT).endsWith(".dylib")) {
                return new ImportResult(Collections.emptyList(), c.getString(R.string.tweak_mgr_bad_file, baseName));
            }
            String id = sanitizeId(baseName.substring(0, baseName.length() - 6));
            if (id.isEmpty() || isCoreInjector(id + ".dylib")) {
                return new ImportResult(Collections.emptyList(), c.getString(R.string.tweak_mgr_bad_file, baseName));
            }
            File dst = new File(dir, id + ".dylib");
            File tmp = new File(dir, id + ".dylib.tmp");
            try (InputStream raw = c.getContentResolver().openInputStream(uri)) {
                if (raw == null) throw new IOException("Cannot open URI");
                try (OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    for (int n; (n = raw.read(buf)) > 0; ) out.write(buf, 0, n);
                }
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

            if (initialBundles != null && !initialBundles.isEmpty()) {
                updateTweakBundles(c, id, initialBundles);
            }
            return new ImportResult(Collections.singletonList(id), null);
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "Failed to import tweak " + name, e);
            return new ImportResult(Collections.emptyList(), e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
    }

    private static File ensureTweakDir(Context c) throws IOException {
        File root = new File(Kernel.home(c), "root");
        File jb = new File(root, "private/var/jb");
        if (!jb.isDirectory() && !jb.mkdirs()) throw new IOException("Cannot create /var/jb");
        SileoBootstrap.setPosixMode(jb, 0755, true);
        File dir = tweakDir(c);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create TweakInject directory");
        SileoBootstrap.setPosixMode(dir, 0755, true);
        return dir;
    }

    private static String sanitizeId(String raw) {
        return raw.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static ImportResult importDebFromUri(Context c, Uri uri, File tweakDir) throws IOException {
        byte[] debBytes;
        try (InputStream raw = c.getContentResolver().openInputStream(uri)) {
            if (raw == null) throw new IOException("Cannot open .deb");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int total = 0;
            for (int n; (n = raw.read(buf)) > 0; ) {
                total += n;
                if (total > (64 << 20)) throw new IOException("Package too large (>64 MiB)");
                bos.write(buf, 0, n);
            }
            debBytes = bos.toByteArray();
        }
        if (debBytes.length < 8 || !"!<arch>\n".equals(new String(debBytes, 0, 8, StandardCharsets.US_ASCII))) {
            throw new IOException("Not a valid Unix ar/.deb archive");
        }

        int pos = 8;
        String dataEntryName = null;
        byte[] dataEntryPayload = null;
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
            if (memberName.startsWith("data.tar")) {
                dataEntryName = memberName;
                dataEntryPayload = Arrays.copyOfRange(debBytes, pos, pos + size);
                break;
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
                    c.getString(R.string.tweak_mgr_deb_unsupported_compression, dataEntryName));
        }

        LinkedHashSet<String> imported = new LinkedHashSet<>();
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
                    if (isDylib) {
                        String id = targetBase.substring(0, targetBase.length() - 6);
                        imported.add(id);
                        File dis = new File(tweakDir, targetBase + DISABLED_SUFFIX);
                        if (dis.exists()) dis.delete();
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
        return new ImportResult(new ArrayList<>(imported), null);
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
