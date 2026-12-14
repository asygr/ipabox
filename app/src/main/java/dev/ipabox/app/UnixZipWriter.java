// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Streaming ZIP writer with Unix mode attributes ({@code versionMadeBy = 3}),
 * symlink support ({@code 0120777}), UTF-8 filenames, and ZIP64 extensions.
 */
final class UnixZipWriter implements Closeable {
    static final int MODE_DIR = 0040000;
    static final int MODE_REG = 0100000;
    static final int MODE_LNK = 0120000;

    private static final int METHOD_STORED = 0;
    private static final int METHOD_DEFLATED = 8;
    private static final int FLAG_DATA_DESCRIPTOR = 0x0008;
    private static final int FLAG_UTF8 = 0x0800;
    private static final long ZIP64_LIMIT = 0xFFFFFFFFL;
    private static final long ZIP64_DD_THRESHOLD = 0xFFF00000L;
    private static final int IO_BUF_SIZE = 64 << 10;

    static final class CancelledException extends IOException {
        CancelledException() {
            super("Export cancelled");
        }
    }

    interface ProgressCallback {
        void onBytes(int count);
    }

    private static final class Entry {
        final byte[] nameBytes;
        final int method;
        final int flags;
        final int versionNeeded;
        final int dosTime;
        final int dosDate;
        final long crc32;
        final long compSize;
        final long uncompSize;
        final int unixMode;
        final long localHeaderOffset;

        Entry(byte[] nameBytes, int method, int flags, int versionNeeded, int dosTime, int dosDate,
                long crc32, long compSize, long uncompSize, int unixMode, long localHeaderOffset) {
            this.nameBytes = nameBytes;
            this.method = method;
            this.flags = flags;
            this.versionNeeded = versionNeeded;
            this.dosTime = dosTime;
            this.dosDate = dosDate;
            this.crc32 = crc32;
            this.compSize = compSize;
            this.uncompSize = uncompSize;
            this.unixMode = unixMode;
            this.localHeaderOffset = localHeaderOffset;
        }
    }

    private final OutputStream out;
    private final List<Entry> entries = new ArrayList<>();
    private final byte[] buf = new byte[IO_BUF_SIZE];
    private final byte[] defBuf = new byte[IO_BUF_SIZE];
    private long written;
    private boolean closed;

    UnixZipWriter(OutputStream out) {
        this.out = out;
    }

    void addDirectory(String entryName, int unixPerms, long lastModifiedMs) throws IOException {
        String normalized = entryName.endsWith("/") ? entryName : entryName + "/";
        byte[] nameBytes = normalized.getBytes(StandardCharsets.UTF_8);
        int dosTime = toDosTime(lastModifiedMs);
        int dosDate = toDosDate(lastModifiedMs);
        long offset = written;
        int mode = MODE_DIR | (unixPerms & 07777);

        writeLocalHeader(nameBytes, METHOD_STORED, FLAG_UTF8, 20, dosTime, dosDate, 0L, 0L, 0L, null);
        entries.add(new Entry(nameBytes, METHOD_STORED, FLAG_UTF8, 20, dosTime, dosDate,
                0L, 0L, 0L, mode, offset));
    }

    void addSymlink(String entryName, String target, long lastModifiedMs) throws IOException {
        String normalized = entryName.endsWith("/") ? entryName.substring(0, entryName.length() - 1) : entryName;
        byte[] nameBytes = normalized.getBytes(StandardCharsets.UTF_8);
        byte[] targetBytes = target.getBytes(StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        crc.update(targetBytes, 0, targetBytes.length);
        long crcVal = crc.getValue();
        long size = targetBytes.length;
        int dosTime = toDosTime(lastModifiedMs);
        int dosDate = toDosDate(lastModifiedMs);
        long offset = written;
        int mode = MODE_LNK | 0777;

        writeLocalHeader(nameBytes, METHOD_STORED, FLAG_UTF8, 20, dosTime, dosDate,
                crcVal, size, size, null);
        writeRaw(targetBytes, 0, targetBytes.length);
        entries.add(new Entry(nameBytes, METHOD_STORED, FLAG_UTF8, 20, dosTime, dosDate,
                crcVal, size, size, mode, offset));
    }

    void addFile(String entryName, File file, int unixPerms, boolean compress,
            ProgressCallback onBytes, AtomicBoolean cancelled) throws IOException {
        checkCancelled(cancelled);
        byte[] nameBytes = entryName.getBytes(StandardCharsets.UTF_8);
        long fileLen = file.length();
        long lastModifiedMs = file.lastModified();
        int dosTime = toDosTime(lastModifiedMs);
        int dosDate = toDosDate(lastModifiedMs);
        int mode = MODE_REG | (unixPerms & 07777);
        long offset = written;

        if (!compress || fileLen == 0) {
            long crcVal = 0L;
            long actualLen = 0L;
            if (fileLen > 0) {
                CRC32 crc = new CRC32();
                try (InputStream in = new FileInputStream(file)) {
                    for (int n; (n = in.read(buf)) > 0; ) {
                        checkCancelled(cancelled);
                        crc.update(buf, 0, n);
                        actualLen += n;
                    }
                }
                crcVal = crc.getValue();
            }

            boolean zip64 = actualLen >= ZIP64_LIMIT;
            int ver = zip64 ? 45 : 20;
            byte[] extra = null;
            long hdrComp = actualLen;
            long hdrUncomp = actualLen;
            if (zip64) {
                hdrComp = ZIP64_LIMIT;
                hdrUncomp = ZIP64_LIMIT;
                ByteArrayOutputStream ex = new ByteArrayOutputStream(20);
                writeShortLe(ex, 0x0001);
                writeShortLe(ex, 16);
                writeLongLe(ex, actualLen);
                writeLongLe(ex, actualLen);
                extra = ex.toByteArray();
            }

            writeLocalHeader(nameBytes, METHOD_STORED, FLAG_UTF8, ver, dosTime, dosDate,
                    crcVal, hdrComp, hdrUncomp, extra);

            long streamed = 0L;
            if (actualLen > 0) {
                try (InputStream in = new FileInputStream(file)) {
                    for (int n; (n = in.read(buf)) > 0; ) {
                        checkCancelled(cancelled);
                        writeRaw(buf, 0, n);
                        streamed += n;
                        if (onBytes != null) onBytes.onBytes(n);
                    }
                }
            }
            if (streamed != actualLen) {
                throw new IOException("File size changed while exporting: " + file.getName());
            }

            entries.add(new Entry(nameBytes, METHOD_STORED, FLAG_UTF8, ver, dosTime, dosDate,
                    crcVal, actualLen, actualLen, mode, offset));
            return;
        }

        boolean zip64Desc = fileLen >= ZIP64_DD_THRESHOLD;
        int ver = zip64Desc ? 45 : 20;
        int flags = FLAG_UTF8 | FLAG_DATA_DESCRIPTOR;
        writeLocalHeader(nameBytes, METHOD_DEFLATED, flags, ver, dosTime, dosDate, 0L, 0L, 0L, null);

        CRC32 crc = new CRC32();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED, true);
        long uncompSize = 0L;
        long compSize = 0L;
        try (InputStream in = new FileInputStream(file)) {
            for (int n; (n = in.read(buf)) > 0; ) {
                checkCancelled(cancelled);
                crc.update(buf, 0, n);
                uncompSize += n;
                deflater.setInput(buf, 0, n);
                while (!deflater.needsInput()) {
                    int c = deflater.deflate(defBuf, 0, defBuf.length);
                    if (c > 0) {
                        writeRaw(defBuf, 0, c);
                        compSize += c;
                    }
                }
                if (onBytes != null) onBytes.onBytes(n);
            }
            deflater.finish();
            while (!deflater.finished()) {
                checkCancelled(cancelled);
                int c = deflater.deflate(defBuf, 0, defBuf.length);
                if (c > 0) {
                    writeRaw(defBuf, 0, c);
                    compSize += c;
                } else if (!deflater.finished()) {
                    break;
                }
            }
        } finally {
            deflater.end();
        }

        long crcVal = crc.getValue();
        writeIntLeBytes(0x08074b50);
        writeIntLeBytes((int) crcVal);
        if (zip64Desc) {
            writeLongLeBytes(compSize);
            writeLongLeBytes(uncompSize);
        } else {
            writeIntLeBytes((int) compSize);
            writeIntLeBytes((int) uncompSize);
        }

        int finalVer = (uncompSize >= ZIP64_LIMIT || compSize >= ZIP64_LIMIT) ? 45 : ver;
        entries.add(new Entry(nameBytes, METHOD_DEFLATED, flags, finalVer, dosTime, dosDate,
                crcVal, compSize, uncompSize, mode, offset));
    }

    @Override
    public void close() throws IOException {
        if (closed) return;
        closed = true;

        long cdOffset = written;
        for (Entry e : entries) {
            boolean needUncomp64 = e.uncompSize >= ZIP64_LIMIT;
            boolean needComp64 = e.compSize >= ZIP64_LIMIT;
            boolean needOffset64 = e.localHeaderOffset >= ZIP64_LIMIT;
            boolean needZip64 = needUncomp64 || needComp64 || needOffset64;

            byte[] extra = null;
            if (needZip64) {
                ByteArrayOutputStream ex = new ByteArrayOutputStream(28);
                int dataLen = (needUncomp64 ? 8 : 0) + (needComp64 ? 8 : 0) + (needOffset64 ? 8 : 0);
                writeShortLe(ex, 0x0001);
                writeShortLe(ex, dataLen);
                if (needUncomp64) writeLongLe(ex, e.uncompSize);
                if (needComp64) writeLongLe(ex, e.compSize);
                if (needOffset64) writeLongLe(ex, e.localHeaderOffset);
                extra = ex.toByteArray();
            }

            int verNeeded = needZip64 ? Math.max(e.versionNeeded, 45) : e.versionNeeded;
            int versionMadeBy = (3 << 8) | verNeeded;
            int extraLen = extra == null ? 0 : extra.length;

            writeIntLeBytes(0x02014b50);
            writeShortLeBytes(versionMadeBy);
            writeShortLeBytes(verNeeded);
            writeShortLeBytes(e.flags);
            writeShortLeBytes(e.method);
            writeShortLeBytes(e.dosTime);
            writeShortLeBytes(e.dosDate);
            writeIntLeBytes((int) e.crc32);
            writeIntLeBytes(needComp64 ? (int) ZIP64_LIMIT : (int) e.compSize);
            writeIntLeBytes(needUncomp64 ? (int) ZIP64_LIMIT : (int) e.uncompSize);
            writeShortLeBytes(e.nameBytes.length);
            writeShortLeBytes(extraLen);
            writeShortLeBytes(0); // comment length
            writeShortLeBytes(0); // disk number start
            writeShortLeBytes(0); // internal file attrs
            writeIntLeBytes((e.unixMode & 0xFFFF) << 16);
            writeIntLeBytes(needOffset64 ? (int) ZIP64_LIMIT : (int) e.localHeaderOffset);
            writeRaw(e.nameBytes, 0, e.nameBytes.length);
            if (extra != null) writeRaw(extra, 0, extra.length);
        }

        long cdSize = written - cdOffset;
        long count = entries.size();
        boolean needZip64Eocd = count >= 0xFFFFL || cdSize >= ZIP64_LIMIT || cdOffset >= ZIP64_LIMIT;

        if (needZip64Eocd) {
            long zip64EocdOffset = written;
            writeIntLeBytes(0x06064b50);
            writeLongLeBytes(44L);
            writeShortLeBytes((3 << 8) | 45);
            writeShortLeBytes(45);
            writeIntLeBytes(0);
            writeIntLeBytes(0);
            writeLongLeBytes(count);
            writeLongLeBytes(count);
            writeLongLeBytes(cdSize);
            writeLongLeBytes(cdOffset);

            writeIntLeBytes(0x07064b50);
            writeIntLeBytes(0);
            writeLongLeBytes(zip64EocdOffset);
            writeIntLeBytes(1);
        }

        writeIntLeBytes(0x06054b50);
        writeShortLeBytes(0);
        writeShortLeBytes(0);
        writeShortLeBytes(count >= 0xFFFFL ? 0xFFFF : (int) count);
        writeShortLeBytes(count >= 0xFFFFL ? 0xFFFF : (int) count);
        writeIntLeBytes(cdSize >= ZIP64_LIMIT ? (int) ZIP64_LIMIT : (int) cdSize);
        writeIntLeBytes(cdOffset >= ZIP64_LIMIT ? (int) ZIP64_LIMIT : (int) cdOffset);
        writeShortLeBytes(0);

        out.flush();
        out.close();
    }

    private static void checkCancelled(AtomicBoolean cancelled) throws CancelledException {
        if (cancelled != null && cancelled.get()) throw new CancelledException();
    }

    private void writeLocalHeader(byte[] nameBytes, int method, int flags, int versionNeeded,
            int dosTime, int dosDate, long crc32, long compSize, long uncompSize, byte[] extra)
            throws IOException {
        int extraLen = extra == null ? 0 : extra.length;
        writeIntLeBytes(0x04034b50);
        writeShortLeBytes(versionNeeded);
        writeShortLeBytes(flags);
        writeShortLeBytes(method);
        writeShortLeBytes(dosTime);
        writeShortLeBytes(dosDate);
        writeIntLeBytes((int) crc32);
        writeIntLeBytes((int) compSize);
        writeIntLeBytes((int) uncompSize);
        writeShortLeBytes(nameBytes.length);
        writeShortLeBytes(extraLen);
        writeRaw(nameBytes, 0, nameBytes.length);
        if (extra != null) writeRaw(extra, 0, extra.length);
    }

    private void writeRaw(byte[] b, int off, int len) throws IOException {
        out.write(b, off, len);
        written += len;
    }

    private void writeShortLeBytes(int v) throws IOException {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        written += 2;
    }

    private void writeIntLeBytes(int v) throws IOException {
        out.write(v & 0xFF);
        out.write((v >>> 8) & 0xFF);
        out.write((v >>> 16) & 0xFF);
        out.write((v >>> 24) & 0xFF);
        written += 4;
    }

    private void writeLongLeBytes(long v) throws IOException {
        writeIntLeBytes((int) v);
        writeIntLeBytes((int) (v >>> 32));
    }

    private static void writeShortLe(OutputStream s, int v) throws IOException {
        s.write(v & 0xFF);
        s.write((v >>> 8) & 0xFF);
    }

    private static void writeLongLe(OutputStream s, long v) throws IOException {
        for (int i = 0; i < 8; i++) {
            s.write((int) ((v >>> (8 * i)) & 0xFF));
        }
    }

    private static int toDosTime(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        if (c.get(Calendar.YEAR) < 1980) return 0;
        return (c.get(Calendar.HOUR_OF_DAY) << 11)
                | (c.get(Calendar.MINUTE) << 5)
                | (c.get(Calendar.SECOND) >> 1);
    }

    private static int toDosDate(long ms) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ms);
        int year = c.get(Calendar.YEAR);
        if (year < 1980) return (1 << 5) | 1;
        return ((year - 1980) << 9)
                | ((c.get(Calendar.MONTH) + 1) << 5)
                | c.get(Calendar.DAY_OF_MONTH);
    }

    /**
     * Scans Central Directory entries (including ZIP64) and returns raw entry names whose
     * Unix mode indicates a symbolic link ({@code 0120000}). Malformed archives return an
     * empty/partial set without throwing so normal ZIP extraction can still proceed.
     */
    static Set<String> readSymlinkEntries(File zipFile, Charset fallbackCharset) {
        Set<String> symlinks = new HashSet<>();
        if (zipFile == null || !zipFile.isFile()) return symlinks;
        Charset fallback = fallbackCharset != null ? fallbackCharset : StandardCharsets.UTF_8;
        try (RandomAccessFile raf = new RandomAccessFile(zipFile, "r")) {
            long fileLen = raf.length();
            if (fileLen < 22) return symlinks;

            int searchLen = (int) Math.min(fileLen, 65557L);
            long searchStart = fileLen - searchLen;
            byte[] tail = new byte[searchLen];
            raf.seek(searchStart);
            raf.readFully(tail);

            int eocdRel = -1;
            for (int i = searchLen - 22; i >= 0; i--) {
                if (tail[i] == 0x50 && tail[i + 1] == 0x4b && tail[i + 2] == 0x05 && tail[i + 3] == 0x06) {
                    int commentLen = getU16(tail, i + 20);
                    if (i + 22 + commentLen == searchLen) {
                        eocdRel = i;
                        break;
                    }
                }
            }
            if (eocdRel < 0) return symlinks;

            long eocdPos = searchStart + eocdRel;
            long cdCount = getU16(tail, eocdRel + 10);
            long cdSize = getU32(tail, eocdRel + 12);
            long cdOffset = getU32(tail, eocdRel + 16);

            if ((cdCount == 0xFFFFL || cdSize == 0xFFFFFFFFL || cdOffset == 0xFFFFFFFFL) && eocdPos >= 20) {
                byte[] loc = new byte[20];
                raf.seek(eocdPos - 20);
                raf.readFully(loc);
                if (getU32(loc, 0) == 0x07064b50L) {
                    long z64Pos = getU64(loc, 8);
                    if (z64Pos >= 0 && z64Pos + 56 <= eocdPos) {
                        byte[] z64 = new byte[56];
                        raf.seek(z64Pos);
                        raf.readFully(z64);
                        if (getU32(z64, 0) == 0x06064b50L) {
                            cdCount = getU64(z64, 32);
                            cdSize = getU64(z64, 40);
                            cdOffset = getU64(z64, 48);
                        }
                    }
                }
            }

            if (cdOffset < 0 || cdSize < 0 || cdOffset > fileLen || cdSize > fileLen - cdOffset) {
                return symlinks;
            }

            long cdEnd = cdOffset + cdSize;
            long pos = cdOffset;
            byte[] hdr = new byte[46];
            for (long idx = 0; idx < cdCount && pos + 46 <= cdEnd; idx++) {
                raf.seek(pos);
                raf.readFully(hdr);
                if (getU32(hdr, 0) != 0x02014b50L) break;
                int versionMadeBy = getU16(hdr, 4);
                int flags = getU16(hdr, 8);
                int nameLen = getU16(hdr, 28);
                int extraLen = getU16(hdr, 30);
                int commentLen = getU16(hdr, 32);
                long extAttrs = getU32(hdr, 38);
                pos += 46;
                if (pos + nameLen + extraLen + commentLen > cdEnd) break;

                if ((versionMadeBy >>> 8) == 3) {
                    int unixType = (int) ((extAttrs >>> 16) & 0170000);
                    if (unixType == MODE_LNK && nameLen > 0) {
                        byte[] nameBytes = new byte[nameLen];
                        raf.readFully(nameBytes);
                        Charset cs = (flags & FLAG_UTF8) != 0 ? StandardCharsets.UTF_8 : fallback;
                        symlinks.add(new String(nameBytes, cs));
                    }
                }
                pos += (long) nameLen + extraLen + commentLen;
            }
        } catch (IOException | RuntimeException ignored) { }
        return symlinks;
    }

    private static int getU16(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8);
    }

    private static long getU32(byte[] b, int off) {
        return (b[off] & 0xFFL)
                | ((b[off + 1] & 0xFFL) << 8)
                | ((b[off + 2] & 0xFFL) << 16)
                | ((b[off + 3] & 0xFFL) << 24);
    }

    private static long getU64(byte[] b, int off) {
        return getU32(b, off) | (getU32(b, off + 4) << 32);
    }
}
