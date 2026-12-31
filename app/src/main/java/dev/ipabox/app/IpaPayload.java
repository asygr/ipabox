// SPDX-License-Identifier: GPL-3.0-or-later
package dev.ipabox.app;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * The app an unpacked IPA holds, checked before iOS is asked to install it.
 */
public final class IpaPayload {
    static final String ONE_APP = "The IPA file does not have one app in it.";
    static final String BAD_INFO = "Its Info.plist cannot be read (it is not a property list).";
    static final String NO_NAMES = "Its Info.plist has no bundle identifier or executable.";
    static final String NO_EXECUTABLE = "Its executable is missing.";
    static final String NO_ARM64 = "It has no 64-bit ARM code.";
    static final String CUT_SHORT = "Its executable is cut short.";
    static final String ENCRYPTED =
            "It is encrypted by the App Store. Only decrypted IPA files can be installed.";
    private static final long MAX_INFO = 16L << 20;

    private IpaPayload() { }

    /**
     * macOS's ._NAME beside NAME: AppleDouble extended attributes, not an app file.
     */
    static boolean sidecar(String name) {
        int end = name.endsWith("/") ? name.length() - 1 : name.length();
        int slash = name.lastIndexOf('/', end - 1);
        return name.startsWith("._", slash + 1);
    }

    /** What the daemon would say about the app in `staging`, or null when it can install it. */
    static String check(File staging) {
        if (staging == null) return ONE_APP;
        File payload = new File(staging, "Payload");
        if (!Files.isDirectory(payload.toPath(), LinkOption.NOFOLLOW_LINKS)) return ONE_APP;
        String[] names = payload.list();
        if (names == null) return ONE_APP;
        File app = null;
        int apps = 0;
        for (String name : names) {
            if (!name.endsWith(".app")) continue;
            if (++apps > 1) return ONE_APP;
            app = new File(payload, name);
        }
        if (apps != 1 || app == null || !Files.isDirectory(app.toPath(), LinkOption.NOFOLLOW_LINKS)) return ONE_APP;
        byte[] plistBytes = readBounded(new File(app, "Info.plist").toPath(), MAX_INFO);
        if (plistBytes == null || plistBytes.length == 0) return BAD_INFO;
        Map<String, String> info = read(plistBytes);
        if (info == null) return BAD_INFO;
        String bundle = info.get("CFBundleIdentifier"), exe = info.get("CFBundleExecutable");
        if (bundle == null || bundle.isEmpty()) return NO_NAMES;
        if (exe == null || exe.isEmpty() || exe.equals(".") || exe.equals("..")
                || exe.indexOf('/') >= 0 || exe.indexOf('\0') >= 0)
            return NO_NAMES;
        if (!isRegularFileNoFollow(new File(app, exe).toPath())) return NO_EXECUTABLE;
        return checkExecutable(new File(app, exe));
    }

    private static String checkExecutable(File file) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            long size = in.length();
            if (size < 32) return NO_EXECUTABLE;
            byte[] head = new byte[32];
            in.readFully(head);
            if (unsigned(head, 0, 4) == 0xCAFEBABEL) {
                byte[] arch = new byte[20];
                boolean any = false;
                for (long i = 0, count = unsigned(head, 4, 4); i < count; i++) {
                    long at = 8 + 20 * i;
                    if (at + arch.length > size) break;
                    in.seek(at);
                    in.readFully(arch);
                    if (unsigned(arch, 0, 4) != 0x0100000CL) continue;
                    any = true;
                    String problem = checkSlice(in, unsigned(arch, 8, 4), size);
                    if (problem != null) return problem;
                }
                return any ? null : NO_ARM64;
            }
            if (le32Unsigned(head, 0) != 0xFEEDFACFL || le32Unsigned(head, 4) != 0x0100000CL) return NO_ARM64;
            return checkSlice(in, 0, size);
        } catch (IOException | RuntimeException unreadable) {
            return NO_EXECUTABLE;
        }
    }

    private static String checkSlice(RandomAccessFile in, long at, long size) throws IOException {
        if (at + 32 > size) return CUT_SHORT;
        in.seek(at);
        byte[] mach = new byte[32];
        in.readFully(mach);
        long end = at + 32 + le32Unsigned(mach, 20);
        if (end > size) return CUT_SHORT;
        byte[] command = new byte[24];
        for (long i = 0, count = le32Unsigned(mach, 16), offset = at + 32;
                i < count && offset + command.length <= end; i++) {
            in.seek(offset);
            in.readFully(command);
            long length = le32Unsigned(command, 4);
            if (length < 8) break;
            if (le32Unsigned(command, 0) == LC_ENCRYPTION_INFO_64 && le32Unsigned(command, 16) != 0) {
                return ENCRYPTED;
            }
            offset += length;
        }
        return null;
    }

    private static long le32Unsigned(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }

    private static final int FAT_MAGIC = 0xcafebabe;
    private static final int MACHO_MAGIC_64 = 0xfeedfacf;
    private static final int CPU_ARM64 = 0x0100000c;
    private static final int LC_ENCRYPTION_INFO_64 = 0x2c;
    private static final int MAX_COMMANDS = 16 << 20;

    /**
     * Returns any App Store–encrypted {@code .appex} extension bundles under {@code PlugIns/} or
     * {@code Extensions/} inside {@code staging/Payload/*.app} so the installer can strip them
     * instead of failing the whole app installation.
     */
    public static List<File> encryptedExtensions(File staging) {
        List<File> found = new ArrayList<>();
        if (staging == null) return found;
        File[] apps = new File(staging, "Payload").listFiles((dir, name) -> name.endsWith(".app"));
        if (apps == null) return found;
        for (File app : apps) {
            for (String folder : new String[] {"PlugIns", "Extensions"}) {
                File[] bundles = new File(app, folder).listFiles((dir, name) -> name.endsWith(".appex"));
                if (bundles == null) continue;
                Arrays.sort(bundles);
                for (File bundle : bundles) {
                    File binary = executable(bundle);
                    if (binary != null && isEncryptedMachO(binary)) found.add(bundle);
                }
            }
        }
        return found;
    }

    static File executable(File bundle) {
        if (bundle == null) return null;
        byte[] raw = readBounded(new File(bundle, "Info.plist").toPath(), MAX_INFO);
        if (raw == null || raw.length == 0) return null;
        Map<String, String> info = read(raw);
        String exe = info == null ? null : info.get("CFBundleExecutable");
        if (exe == null || exe.isEmpty() || exe.equals(".") || exe.equals("..")
                || exe.indexOf('/') >= 0 || exe.indexOf('\0') >= 0) {
            return null;
        }
        return new File(bundle, exe);
    }

    public static boolean isEncryptedMachO(File binary) {
        if (binary == null || !isRegularFileNoFollow(binary.toPath())) return false;
        try (RandomAccessFile f = new RandomAccessFile(binary, "r")) {
            if (f.length() < 32) return false;
            if (f.readInt() != FAT_MAGIC) return isEncryptedSliceAt(f, 0);
            int slices = f.readInt();
            for (int i = 0; i < slices && 8 + (i + 1) * 20L <= f.length(); i++) {
                f.seek(8 + i * 20L);
                int cpu = f.readInt();
                f.readInt();
                long offset = f.readInt() & 0xffffffffL;
                if (cpu == CPU_ARM64 && isEncryptedSliceAt(f, offset)) return true;
            }
            return false;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean isEncryptedSliceAt(RandomAccessFile f, long offset) throws IOException {
        if (offset < 0 || offset + 32 > f.length()) return false;
        f.seek(offset);
        byte[] head = new byte[32];
        f.readFully(head);
        ByteBuffer b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != MACHO_MAGIC_64 || b.getInt(4) != CPU_ARM64) return false;
        int commands = b.getInt(16), size = b.getInt(20);
        if (size < 0 || size > MAX_COMMANDS || size > f.length() - offset - head.length) return false;
        byte[] data = new byte[size];
        f.readFully(data);
        b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int at = 0;
        for (int i = 0; i < commands && at <= size - 8; i++) {
            int length = b.getInt(at + 4);
            if (length < 8 || length > size - at) return false;
            if (b.getInt(at) == LC_ENCRYPTION_INFO_64 && length >= 20 && b.getInt(at + 16) != 0) {
                return true;
            }
            at += length;
        }
        return false;
    }

    private static boolean isRegularFileNoFollow(Path path) {
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return attrs.isRegularFile() && attrs.size() > 0;
        } catch (IOException | RuntimeException unavailable) {
            return false;
        }
    }

    /** Reads a non-symlink regular file up to {@code maxBytes}, or returns null if rejected or unreadable. */
    static byte[] readBounded(Path path, long maxBytes) {
        if (path == null || maxBytes < 0) return null;
        try {
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attrs.isRegularFile() || attrs.size() > maxBytes) return null;
            try (InputStream in = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
                 ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(Math.max(attrs.size(), 64L), 65536L))) {
                byte[] buf = new byte[8192];
                long total = 0;
                for (int n; (n = in.read(buf)) >= 0; ) {
                    if (n == 0) continue;
                    total += n;
                    if (total > maxBytes) return null;
                    out.write(buf, 0, n);
                }
                return out.toByteArray();
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** The top-level dictionary of a property list, in either binary or XML format. */
    static Map<String, String> read(byte[] data) {
        byte[] binary = {'b', 'p', 'l', 'i', 's', 't', '0', '0'};
        boolean binaryFormat = data.length > binary.length;
        for (int i = 0; binaryFormat && i < binary.length; i++) binaryFormat = data[i] == binary[i];
        return binaryFormat ? binary(data) : xml(data);
    }

    private static Map<String, String> xml(byte[] data) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setExpandEntityReferences(false);
            try {
                factory.setXIncludeAware(false);
            } catch (UnsupportedOperationException unsupported) {
                // Parsers differ in XInclude support.
            }
            feature(factory, XMLConstants.FEATURE_SECURE_PROCESSING, true);
            feature(factory, "http://xml.org/sax/features/external-general-entities", false);
            feature(factory, "http://xml.org/sax/features/external-parameter-entities", false);
            feature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver((id, system) -> new InputSource(new ByteArrayInputStream(new byte[0])));
            builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
                @Override public void fatalError(org.xml.sax.SAXParseException e) throws org.xml.sax.SAXException {
                    throw e;
                }
            });
            Document document = builder.parse(new ByteArrayInputStream(data));
            Element dict = dictionary(document.getDocumentElement());
            if (dict == null) return null;
            Map<String, String> values = new HashMap<>();
            String key = null;
            for (Node n = dict.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() != Node.ELEMENT_NODE) continue;
                Element e = (Element) n;
                if (e.getTagName().equals("key")) {
                    if (key != null) return null;
                    key = e.getTextContent();
                } else {
                    if (key == null) return null;
                    if (e.getTagName().equals("string")) values.put(key, e.getTextContent());
                    key = null;
                }
            }
            if (key != null) return null;
            return values;
        } catch (Exception unreadable) {
            return null;
        }
    }

    private static void feature(DocumentBuilderFactory factory, String name, boolean value) {
        try {
            factory.setFeature(name, value);
        } catch (Exception ignored) { }
    }

    private static Element dictionary(Element root) {
        if (root == null) return null;
        Element top = root;
        if (root.getTagName().equals("plist")) {
            for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n.getNodeType() == Node.ELEMENT_NODE) { top = (Element) n; break; }
            }
        }
        return top.getTagName().equals("dict") ? top : null;
    }

    private static Map<String, String> binary(byte[] data) {
        int trailer = data.length - 32;
        if (trailer < 8) return null;
        int offsetSize = data[trailer + 6] & 0xff, refSize = data[trailer + 7] & 0xff;
        if (offsetSize < 1 || offsetSize > 8 || refSize < 1 || refSize > 8) return null;
        long objects = unsigned(data, trailer + 8, 8), top = unsigned(data, trailer + 16, 8),
                table = unsigned(data, trailer + 24, 8);
        if (objects < 1 || top < 0 || top >= objects || table < 8 || table > trailer) return null;
        if (objects > (trailer - table) / offsetSize) return null;
        long start = position(data, table, offsetSize, top);
        if (start < 0) return null;
        int marker = data[(int) start] & 0xff;
        if ((marker & 0xf0) != 0xd0) return null;
        int[] next = new int[1];
        long count = length(data, marker, (int) start + 1, next);
        if (count < 0 || next[0] < 0 || next[0] > table || count > (table - next[0]) / refSize / 2) return null;
        int keys = next[0], values = keys + (int) count * refSize;
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < count; i++) {
            long keyRef = unsigned(data, keys + i * refSize, refSize);
            long valueRef = unsigned(data, values + i * refSize, refSize);
            if (keyRef < 0 || keyRef >= objects || valueRef < 0 || valueRef >= objects) return null;
            long keyAt = position(data, table, offsetSize, keyRef);
            if (keyAt < 0) return null;
            String key = string(data, table, keyAt);
            if (key == null) return null;
            long valueAt = position(data, table, offsetSize, valueRef);
            if (valueAt < 0) return null;
            int valueMarker = data[(int) valueAt] & 0xff, type = valueMarker & 0xf0;
            if (type != 0x50 && type != 0x60) continue;
            String value = string(data, table, valueAt);
            if (value == null) return null;
            out.put(key, value);
        }
        return out;
    }

    private static long position(byte[] data, long table, int offsetSize, long ref) {
        if (ref < 0) return -1;
        long at = table + ref * offsetSize;
        if (at < 0 || at + offsetSize > data.length) return -1;
        long pos = unsigned(data, (int) at, offsetSize);
        return pos >= 8 && pos < table ? pos : -1;
    }

    private static String string(byte[] data, long table, long pos) {
        int marker = data[(int) pos] & 0xff, type = marker & 0xf0;
        if (type != 0x50 && type != 0x60) return null;
        int[] next = new int[1];
        long length = length(data, marker, (int) pos + 1, next);
        if (length < 0 || next[0] < 0 || next[0] > table) return null;
        long avail = table - next[0];
        if (type == 0x60 ? length > avail / 2 : length > avail) return null;
        int bytes = (int) (type == 0x60 ? length * 2 : length);
        return new String(data, next[0], bytes,
                type == 0x60 ? StandardCharsets.UTF_16BE : StandardCharsets.US_ASCII);
    }

    private static long length(byte[] data, int marker, int pos, int[] next) {
        int n = marker & 0x0f;
        if (n != 0x0f) { next[0] = pos; return n; }
        if (pos < 0 || pos >= data.length) return -1;
        int extended = data[pos] & 0xff, power = extended & 0x0f;
        if ((extended & 0xf0) != 0x10 || power > 3) return -1;
        int width = 1 << power;
        long value = unsigned(data, pos + 1, width);
        if (value < 0) return -1;
        next[0] = pos + 1 + width;
        return value;
    }

    private static long unsigned(byte[] data, int pos, int size) {
        if (pos < 0 || size < 1 || size > 8 || pos + size > data.length) return -1;
        long value = 0;
        for (int i = 0; i < size; i++) value = (value << 8) | (data[pos + i] & 0xffL);
        return value;
    }
}
