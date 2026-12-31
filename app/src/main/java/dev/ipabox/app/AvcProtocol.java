// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collection;
import java.util.HashSet;

/** One admission byte followed by IAV1 (AVC) or IHV1 (HEVC) framing with big-endian u32s. */
final class AvcProtocol {
    static final int AVC = 1, HEVC = 2;

    // 首字节与旧版的固定回复 1 区分。工厂此时没有 SPS，不能先接管再判断位深。
    static int admission(boolean avc, boolean hevcMain, boolean hevcMain10P010) {
        return 0x80 | (avc ? AVC : 0) | (hevcMain && hevcMain10P010 ? HEVC : 0);
    }

    static int flexibleInputSize(ByteBuffer input, int packedSize) throws IOException {
        if (input == null || input.remaining() < packedSize)
            throw new IOException("Missing or short flexible YUV input buffer");
        return input.remaining();
    }

    // NV12 has one full-resolution Y plane followed by interleaved U,V pairs.
    static void copyPlane(byte[] nv12, int width, int height, int plane, ByteBuffer dst,
                          int rowStride, int pixelStride) throws IOException {
        int cols = plane == 0 ? width : width / 2;
        int rows = plane == 0 ? height : height / 2;
        int src = plane == 0 ? 0 : width * height + plane - 1;
        int start = dst.position();
        long span = (long) (cols - 1) * pixelStride + 1;
        if (pixelStride < 1 || rowStride < span || (long) (rows - 1) * rowStride + span > dst.remaining())
            throw new IOException("Invalid flexible YUV plane layout");
        for (int y = 0; y < rows; y++, src += width) {
            int row = start + y * rowStride;
            if (plane == 0 && pixelStride == 1) {
                dst.position(row);
                dst.put(nv12, src, width);
            } else {
                for (int x = 0; x < cols; x++)
                    dst.put(row + x * pixelStride, nv12[src + x * (plane == 0 ? 1 : 2)]);
            }
        }
    }

    static final class Player {
        final int type, instances;
        // Set only during the wait for input, including the first sample.
        volatile long waitingSince;

        Player(int type, int instances) {
            this.type = type;
            this.instances = instances;
        }
    }

    // A preloaded or paused player can retain its decoder for minutes. Leave room for
    // a handoff between two other players after a full second without input.
    // If it resumes, all three still count against the component's limit.
    static int offer(int available, Collection<Player> players, long nowMs) {
        int count = players.size();
        if (count == 0) return available;
        if (count >= 3) return 0;
        int common = available & (AVC | HEVC);
        boolean idle = false;
        for (Player p : players) {
            if (p == null || p.instances <= count) return 0;
            common &= p.type;
            long since = p.waitingSince;
            if (since != 0 && nowMs - since >= 1000) idle = true;
        }
        if (count == 2 && !idle) return 0;
        return common == AVC || common == HEVC ? 0x80 | common : 0;
    }

    private static final int MAX_SAMPLE = 4 * 1024 * 1024;
    private static final int MAX_PENDING = 64;
    private static final byte[] VIDEO_Y = videoLevels(235);
    private static final byte[] VIDEO_UV = videoLevels(240);
    final int width, height;
    final boolean hevc, tenBit;
    private final boolean reorderedHevc;
    final ByteBuffer sps, pps, csd0;
    private final DataInputStream in;
    private final HashSet<Long> pending = new HashSet<>();
    private byte[] data = new byte[0];
    private int size = -1; // -1 between samples, 0 after the drain request
    private long submitted;

    private static byte[] videoLevels(int peak) {
        byte[] table = new byte[256];
        for (int i = 0; i < table.length; i++) table[i] = (byte) (16 + (i * (peak - 16) + 127) / 255);
        return table;
    }

    // P010's Cb plane is interleaved Cb/Cr, but its view can end at the last Cb.
    // Read the last pair's Cr from its own view. No row padding crosses the wire.
    void packP010(byte[] dst, ByteBuffer y, int yRow, ByteBuffer u, int uRow,
                  ByteBuffer v, int vRow) throws IOException {
        int row = 2 * width;
        if (yRow < row || uRow < row || vRow < row ||
                y.remaining() < (long) (height - 1) * yRow + row ||
                u.remaining() < (long) (height / 2 - 1) * uRow + row - 2 ||
                v.remaining() < (long) (height / 2 - 1) * vRow + row - 2)
            throw new IOException("Short P010 plane");
        int y0 = y.position(), u0 = u.position(), v0 = v.position();
        for (int i = 0; i < height; i++) {
            y.position(y0 + i * yRow);
            y.get(dst, i * row, row);
        }
        for (int i = 0; i < height / 2; i++) {
            int dstRow = (height + i) * row;
            u.position(u0 + i * uRow);
            u.get(dst, dstRow, row - 2);
            v.position(v0 + i * vRow + row - 4);
            v.get(dst, dstRow + row - 2, 2);
        }
    }

    // Only a full-range Main 10 stream needs the two 1024-entry tables.
    private static final class P010 {
        static final short[] Y = levels(876), UV = levels(896);

        private static short[] levels(int span) {
            short[] table = new short[1024];
            for (int i = 0; i < table.length; i++)
                table[i] = (short) ((64 + (i * span + 511) / 1023) << 6);
            return table;
        }

        // P010 and x420 use the high ten bits of each little-endian word.
        static void convert(byte[] data, int start, int end, short[] table) {
            for (int i = start; i < end; i += 2) {
                int sample = ((data[i] & 255) >> 6) | ((data[i + 1] & 255) << 2);
                short word = table[sample];
                data[i] = (byte) word;
                data[i + 1] = (byte) (word >> 8);
            }
        }
    }

    // The guest publishes 420v or x420. Only rescale explicitly full-range decoder output.
    void toVideoRange(byte[] nv12, boolean fullRange) {
        if (!fullRange) return;
        int chroma = width * height;
        if (tenBit) {
            P010.convert(nv12, 0, 2 * chroma, P010.Y);
            P010.convert(nv12, 2 * chroma, nv12.length, P010.UV);
            return;
        }
        for (int i = 0; i < chroma; i++) nv12[i] = VIDEO_Y[nv12[i] & 255];
        for (int i = chroma; i < nv12.length; i++) nv12[i] = VIDEO_UV[nv12[i] & 255];
    }

    AvcProtocol(DataInputStream in) throws IOException {
        this.in = in;
        int magic = in.readInt();
        hevc = magic == 0x49485631;
        if (!hevc && magic != 0x49415631) throw new IOException("Bad video header");
        width = in.readInt();
        height = in.readInt();
        if (width <= 0 || height <= 0 || ((width | height) & 1) != 0 ||
                width > 4096 || height > 4096 || width * height > 4096 * 2304)
            throw new IOException("Bad dimensions");
        boolean reordered = false;
        if (hevc) {
            ByteBuffer vps = parameter(32);
            sps = parameter(33);
            pps = parameter(34);
            HevcSps header = new HevcSps(sps.array());
            tenBit = header.tenBit(width, height);
            reordered = header.reordered;
            csd0 = ByteBuffer.allocate(vps.remaining() + sps.remaining() + pps.remaining());
            csd0.put(vps).put(sps.duplicate()).put(pps.duplicate());
            csd0.flip();
        } else {
            sps = parameter(7);
            pps = parameter(8);
            csd0 = sps;
            tenBit = false;
        }
        reorderedHevc = reordered;
    }

    // Camera mode 8 accepts exactly one SPS/PPS pair. Only a missing or
    // empty csd-1 lets the PPS follow the SPS in csd-0. Consume duplicates
    // of the codec buffers so their positions, limits and byte order stay intact.
    static byte[][] encoderParameterSets(ByteBuffer csd0, ByteBuffer csd1) throws IOException {
        if (csd0 == null) throw new IOException("Missing AVC configuration");
        ByteBuffer first = csd0.duplicate();
        ByteBuffer second = csd1 == null || !csd1.hasRemaining() ? first : csd1.duplicate();
        byte[] sps = readEncoderParameter(first, 7);
        byte[] pps = readEncoderParameter(second, 8);
        if (first.hasRemaining() || second.hasRemaining()) throw new IOException("Extra AVC parameter set");
        return new byte[][]{sps, pps};
    }

    // H.264 Annex B: start codes and trailing zero bytes are outside each NAL.
    private static byte[] readEncoderParameter(ByteBuffer data, int type) throws IOException {
        int pos = data.position(), end = data.limit();
        while (pos < end && data.get(pos) == 0) ++pos;
        if (pos - data.position() < 2 || pos == end || data.get(pos) != 1)
            throw new IOException("Expected Annex B parameter set");
        int start = ++pos, zeros = 0;
        while (pos < end) {
            byte b = data.get(pos);
            if (b == 1 && zeros >= 2) break;
            zeros = b == 0 ? zeros + 1 : 0;
            ++pos;
        }
        int size = pos - zeros - start;
        if (size < 2 || size > 65535) throw new IOException("Bad AVC parameter size");
        int header = data.get(start) & 255;
        if ((header & 0x9f) != type || (header & 0x60) == 0) throw new IOException("Unexpected AVC parameter set");
        byte[] result = new byte[size];
        data.position(start);
        data.get(result);
        if (pos == end) data.position(end);  // discard trailing padding at the end of the buffer
        return result;
    }

    // Only the parameter sets arrive without Annex B start codes.
    private ByteBuffer parameter(int type) throws IOException {
        int length = in.readInt();
        if (length < 2 || length > 65535) throw new IOException("Bad parameter size");
        byte[] bytes = new byte[4 + length];
        bytes[3] = 1;
        in.readFully(bytes, 4, length);
        if (hevc) {
            if (length < 3 || (bytes[4] & 255) != type * 2 || bytes[5] != 1)
                throw new IOException("Bad HEVC parameter header");
        } else if ((bytes[4] & 0x9f) != type) throw new IOException("Bad parameter type");
        return ByteBuffer.wrap(bytes);
    }

    // H.265 sections 7.3.2.2 and 7.3.3. A Main 10 profile may still carry 8-bit pictures;
    // read the actual sample depths before committing to a frame size in the handshake.
    private static final class HevcSps {
        private final byte[] rbsp;
        private int pos, bits;
        private boolean reordered;

        HevcSps(byte[] nal) throws IOException {
            rbsp = new byte[nal.length];
            // Skip the Annex B prefix, two-byte NAL header and emulation prevention bytes.
            int count = 0, zeros = 0;
            for (int i = 6; i < nal.length; i++) {
                if (zeros == 2 && nal[i] == 3) {
                    if (i + 1 == nal.length || (nal[i + 1] & 255) > 3) throw new IOException("Bad SPS escape");
                    zeros = 0;
                    continue;
                }
                rbsp[count++] = nal[i];
                zeros = nal[i] == 0 ? zeros + 1 : 0;
            }
            bits = count * 8;
        }

        private int read(int n) throws IOException {
            if (pos + n > bits) throw new IOException("Short HEVC SPS");
            int value = 0;
            for (int i = 0; i < n; i++, pos++)
                value = (value << 1) | ((rbsp[pos >> 3] >> (7 - (pos & 7))) & 1);
            return value;
        }

        private int ue() throws IOException {
            int n = 0;
            while (read(1) == 0) if (++n > 16) throw new IOException("Oversized SPS field");
            return (1 << n) - 1 + read(n);
        }

        boolean tenBit(int width, int height) throws IOException {
            int layers = (read(8) >> 1) & 7;
            if (layers > 6) throw new IOException("Bad HEVC sub-layer count");
            pos += 96; // general profile, compatibility, constraints and level
            int subBits = 0;
            for (int i = 0; i < layers; i++) subBits += read(1) * 88 + read(1) * 8;
            if (layers != 0) pos += 2 * (8 - layers) + subBits;
            if (ue() > 15 || ue() != 1) throw new IOException("Expected HEVC 4:2:0");
            int w = ue(), h = ue();
            if (read(1) != 0) {
                w -= 2 * (ue() + ue());
                h -= 2 * (ue() + ue());
            }
            int depth = ue();
            if (w != width || h != height || depth != ue() || (depth != 0 && depth != 2))
                throw new IOException("Unsupported HEVC geometry or bit depth");
            // Sub-layer ordering follows the bit depths. This is only a
            // scheduling hint. Keep the longer wait if it is unavailable.
            try {
                reordered = readOrdering(layers);
            } catch (IOException ignored) {
                // The decoder still validates the complete SPS.
            }
            return depth == 2;
        }

        private boolean readOrdering(int layers) throws IOException {
            if (ue() > 12) return false; // log2_max_pic_order_cnt_lsb_minus4
            int first = read(1) == 0 ? layers : 0;
            int reorder = 0;
            for (int i = first; i <= layers; i++) {
                int buffer = ue();
                reorder = ue(); // sps_max_num_reorder_pics
                if (buffer > 15 || reorder > buffer) return false;
                ue(); // sps_max_latency_increase_plus1
            }
            return reorder > 0;
        }
    }

    int readSample() throws IOException {
        if (size != -1) throw new IOException("Unexpected video request");
        size = in.readInt();
        if (size == 0) return 0; // no tag or payload
        if (size < 4 || size > MAX_SAMPLE) throw new IOException("Bad access unit size");
        if (Integer.toUnsignedLong(in.readInt()) != submitted + 1) throw new IOException("Bad input tag");
        if (size > data.length) data = new byte[Math.min(MAX_SAMPLE, size * 2)];
        in.readFully(data, 0, size);
        if (data[0] != 0 || data[1] != 0 ||
                !(data[2] == 1 || (size >= 5 && data[2] == 0 && data[3] == 1)))
            throw new IOException("Expected Annex B access unit");
        if (hevc) {
            int start = data[2] == 1 ? 3 : 4;
            if (size < start + 3 || (data[start] & 0x81) != 0 ||
                    (data[start + 1] & 0xf8) != 0 || (data[start + 1] & 7) == 0)
                throw new IOException("Bad HEVC NAL header");
        } else {
            size = stripTrailingNonVcl(data, size);
        }
        return size;
    }

    // Per ITU-T H.264 7.4.1.2.3, SEI (6), AUD (9), and filler (12) NALs after VCL slices
    // start a new Annex B access unit. Some AVCC/MP4 streams append a trailing SEI after
    // an IDR slice, which stalls Samsung Exynos s5p-mfc-dec on the first picture.
    // Strip only trailing SEI/AUD/filler suffixes that follow the last VCL slice.
    static int stripTrailingNonVcl(byte[] buf, int len) {
        boolean seenVcl = false;
        int trailingStart = -1;
        int i = 0;
        while (i + 3 < len) {
            int sc = 0;
            if (i + 4 < len && buf[i] == 0 && buf[i + 1] == 0 && buf[i + 2] == 0 && buf[i + 3] == 1)
                sc = 4;
            else if (buf[i] == 0 && buf[i + 1] == 0 && buf[i + 2] == 1)
                sc = 3;
            if (sc == 0) {
                i++;
                continue;
            }
            int type = buf[i + sc] & 31;
            if (type >= 1 && type <= 5) {
                seenVcl = true;
                trailingStart = -1;
            } else if (seenVcl && (type == 6 || type == 9 || type == 12)) {
                if (trailingStart < 0) trailingStart = i;
            } else {
                trailingStart = -1;
            }
            i += sc + 1;
        }
        return trailingStart > 0 ? trailingStart : len;
    }

    // The decoder can return older frames while we wait for an input buffer. Register
    // the new tag only once the buffer is available.
    long putSample(ByteBuffer buffer) throws IOException {
        if (size <= 0 || buffer == null || size > buffer.remaining() || pending.size() >= MAX_PENDING)
            throw new IOException("Decoder capacity exceeded");
        buffer.put(data, 0, size);
        size = -1;
        long pts = ++submitted * 1000;
        pending.add(pts);
        return pts;
    }

    long submitted() { return submitted; }

    // An HEVC decoder reordering pictures may need more input before it
    // can return the first one. Use the ordinary sample budget in that case.
    // Its tag stays pending until a later request or the explicit drain.
    long outputWaitMs(boolean decodeOrder) {
        if (decodeOrder && !hevc) return 1000;
        return submitted == 1 && (decodeOrder || !reorderedHevc) ? 250 : 18;
    }

    // 旧帧迟到时仍要等当前请求的帧，播放器可能在回调前不再送包。
    boolean awaitingLatest() { return pending.contains(submitted * 1000); }

    int takeTag(long pts) throws IOException {
        // B 帧可能改变输出顺序，按原时间戳找回 tag，禁止重复回传。
        if (!pending.remove(pts)) throw new IOException("Unmatched output timestamp");
        return (int) (pts / 1000);
    }

    static int carPlayBitrate(int w, int h) {
        long target = (long) w * h * 4L;
        if (target < 2_500_000L) return 2_500_000;
        if (target > 5_500_000L) return 5_500_000;
        return (int) target;
    }

    static int clampBitrate(int requested, int min, int max) {
        if (max <= 0 || min > max) return requested;
        if (requested < min) return min;
        if (requested > max) return max;
        return requested;
    }

    static long nextCarPlayPtsUs(long lastPtsUs, long elapsedUs) {
        long delta = elapsedUs;
        if (delta < 1_000L) delta = 1_000L;
        else if (delta > 250_000L) delta = 250_000L;
        return lastPtsUs + delta;
    }

    void checkReply(boolean outputEos, boolean decodeOrder) throws IOException {
        // 按解码顺序出帧时，空回复会让等待回调的播放器和等下一包的线程相互等待。
        if (decodeOrder && size != 0 && awaitingLatest())
            throw new IOException("Timed out waiting for the current AVC picture");
        if (outputEos != (size == 0) || (outputEos && !pending.isEmpty()))
            throw new IOException("Incomplete video drain");
    }
}
