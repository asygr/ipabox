// SPDX-License-Identifier: GPL-3.0-or-later

package dev.ipabox.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Host JVM verification suite for upstream mainline sync (2e849b6..ab9709a) and 10 ported PRs. */
public final class UpstreamSyncTestSuite {
    public static void main(String[] args) throws Exception {
        testBootStatsPr3470();
        testPhoneDisplayPr3471();
        testGpuHostPanvkAndPr3425();
        testTorchLinkStatePr3444();
        testHapticDetectorPr3414();
        testScrollPacingPr3095();
        testContainerDatabasePr2681();
        testDeviceIdentityAndSerialPr2967();
        testCameraSelectionPr2529();
        testFirmwareDownloadSizesPr2206();
        System.out.println("PASS: UpstreamSyncTestSuite (all 10 PRs + PanVK + DeviceIdentity verified)");
    }

    private static void testBootStatsPr3470() {
        assertEq(7, BootStats.optionWidth("--keyboard"), "keyboard optionWidth");
        assertEq(7, BootStats.optionWidth("--mouse"), "mouse optionWidth");
        assertEq(7, BootStats.optionWidth("--gamepad"), "gamepad optionWidth");
        assertEq(1, BootStats.optionWidth("--sileo"), "sileo optionWidth");
        assertEq(1, BootStats.optionWidth("--pacga-trap"), "pacga optionWidth");
        assertEq(2, BootStats.optionWidth("--gpu"), "gpu optionWidth");

        List<String> args = Arrays.asList(
                "--sileo", "--keyboard", "0", "1", "--tweaks", "3", "4", "5", "--tweaks", "--gpu", "@sock", "/sbin/launchd");
        List<String> filtered = BootStats.withoutPhonePackageFlags(args);
        assertEq(
                Arrays.asList("--keyboard", "0", "1", "--tweaks", "3", "4", "5", "--gpu", "@sock", "/sbin/launchd"),
                filtered,
                "withoutPhonePackageFlags keeps keyboard values and drops standalone flags");

        assertTrue(!BootStats.requestsGpu(Arrays.asList(
                "ikernel", "--keyboard", "0", "1", "--gpu", "@fake", "4", "5", "/sbin/launchd")),
                "requestsGpu ignores --gpu inside keyboard args");
        assertTrue(BootStats.requestsGpu(Arrays.asList(
                "ikernel", "--keyboard", "0", "1", "2", "3", "4", "5", "--gpu", "@sock", "/sbin/launchd")),
                "requestsGpu detects top-level --gpu");
    }

    private static void testPhoneDisplayPr3471() {
        PhoneDisplay custom = new PhoneDisplay(460, 3);
        PhoneDisplay kept = custom.effective(Arrays.asList("--gpu-only", "--panel", "/sbin/launchd"));
        assertTrue(kept != null && kept.width == 460 * 3, "effective ignores --panel as value of --gpu-only");

        PhoneDisplay standard = new PhoneDisplay(390, 3);
        assertTrue(standard.effective(Arrays.asList("--panel", "1170x2532", "/sbin/launchd")) == null,
                "effective treats real --panel flag as panel override");

        PhoneDisplay explicit = standard.effective(Arrays.asList("--phone-display", "1380x2988@3", "/sbin/launchd"));
        assertTrue(explicit != null && explicit.width == 1380 && explicit.height == 2988,
                "effective applies --phone-display spec");

        boolean threw = false;
        try {
            standard.effective(Arrays.asList("--phone-display", "--panel"));
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        assertTrue(threw, "truncated --phone-display throws");
    }

    private static void testGpuHostPanvkAndPr3425() {
        assertTrue(!GpuHost.includePanvk(true, false, ContainerSettings.GPU_DRIVER_AUTO),
                "PanVK excluded in Auto without mali_kbase");
        assertTrue(GpuHost.includePanvk(true, true, ContainerSettings.GPU_DRIVER_AUTO),
                "PanVK included in Auto with mali_kbase");
        assertTrue(GpuHost.includePanvk(true, false, ContainerSettings.GPU_DRIVER_PANVK),
                "PanVK included when explicitly chosen");

        List<GpuHost.Driver> avail = Arrays.asList(GpuHost.Driver.SYSTEM, GpuHost.Driver.TURNIP, GpuHost.Driver.PANVK);
        List<GpuHost.Driver> autoRemembered = GpuHost.orderDrivers(
                avail, ContainerSettings.GPU_DRIVER_AUTO, false, Arrays.asList("panvk", "stamp1"), "stamp1");
        assertEq(GpuHost.Driver.PANVK, autoRemembered.get(0), "Auto promotes remembered PanVK");

        List<GpuHost.Driver> autoPreferTurnip = GpuHost.orderDrivers(
                avail, ContainerSettings.GPU_DRIVER_AUTO, true, Collections.emptyList(), "stamp1");
        assertEq(GpuHost.Driver.TURNIP, autoPreferTurnip.get(0), "Auto promotes Turnip when preferred");

        List<GpuHost.Attempt> panvkFirst = GpuHost.attempts(
                ContainerDevice.PHONE,
                Arrays.asList(GpuHost.Driver.PANVK, GpuHost.Driver.SYSTEM),
                true,
                false);
        int idxPanvkSmall = -1, idxAdapt = -1;
        for (int i = 0; i < panvkFirst.size(); i++) {
            GpuHost.Attempt a = panvkFirst.get(i);
            if (a.driver == GpuHost.Driver.PANVK && a.small && !a.adapt) idxPanvkSmall = i;
            if (a.driver == GpuHost.Driver.SYSTEM && a.adapt) idxAdapt = i;
        }
        assertTrue(idxPanvkSmall >= 0 && idxAdapt > idxPanvkSmall,
                "#3425 PanVK small floor precedes system adapter when PanVK precedes System");

        List<GpuHost.Attempt> sysFirst = GpuHost.attempts(
                ContainerDevice.PHONE,
                Arrays.asList(GpuHost.Driver.SYSTEM, GpuHost.Driver.PANVK),
                true,
                false);
        int sysSmall = -1, panvkFallback = -1, sysAdapt = -1;
        for (int i = 0; i < sysFirst.size(); i++) {
            GpuHost.Attempt a = sysFirst.get(i);
            if (a.driver == GpuHost.Driver.SYSTEM && a.small && !a.adapt) sysSmall = i;
            if (a.driver == GpuHost.Driver.SYSTEM && a.adapt) sysAdapt = i;
            if (a.driver == GpuHost.Driver.PANVK && a.small) panvkFallback = i;
        }
        assertTrue(sysSmall < sysAdapt && sysAdapt < panvkFallback,
                "#3425 system adapter precedes PanVK small floor when System precedes PanVK");

        assertTrue(GpuHost.supportsRenderBoxGpu(new GpuHost.Attempt(GpuHost.Driver.SYSTEM, false, false, GpuHost.Probe.YES)),
                "System full YES supports RenderBox GPU");
        assertTrue(!GpuHost.supportsRenderBoxGpu(new GpuHost.Attempt(GpuHost.Driver.PANVK, false, false, GpuHost.Probe.EXPERIMENTAL)),
                "PanVK keeps RB_DISABLE_GPU=1");
    }

    private static void testTorchLinkStatePr3444() {
        assertEq(1, TorchLinkState.levelToStrength(0.1f, 1), "binary torch strength");
        assertEq(3, TorchLinkState.levelToStrength(0.6f, 5), "multi-level torch strength");

        TorchLinkState st = new TorchLinkState();
        st.configureHardware(true, 5);
        long e1 = st.onLocalOnSucceeded(4);
        assertTrue(st.isOwnedOn(), "torch owned after ON");
        // Delayed OFF from earlier session before barrier must not drop ownership.
        boolean expectOff = st.beginLocalOff(true);
        assertTrue(expectOff, "beginLocalOff expects callback");
        long e2 = st.onLocalOnSucceeded(5);
        assertTrue(!st.onTorchModeChanged(false, 0), "superseded delayed OFF ignored");
        assertTrue(st.isOwnedOn(), "ownership preserved");
        st.onOwnershipBarrier(e1);
        st.onOwnershipBarrier(e2);
        assertTrue(st.isOwnedOn(), "ownership valid at barrier");

        int[] posted = new int[] {-1};
        TorchLinkState.Preview preview = strength -> posted[0] = strength;
        st.attachPreview(preview, 5);
        assertTrue(st.requestPreview(0.6f), "preview intercepts torch request");
        assertEq(3, posted[0], "preview torch strength posted");
        st.previewApplied(preview, 3);
        byte[] pkt = st.encodeStatus();
        ByteBuffer buf = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN);
        assertEq(TorchLinkState.STATUS_MAGIC, buf.getInt(), "status magic");
        int flags = buf.getInt();
        assertTrue((flags & TorchLinkState.FLAG_ON) != 0 && (flags & TorchLinkState.FLAG_AVAILABLE) != 0,
                "preview encodes ON+AVAILABLE");
        st.detachPreview(preview);
        assertTrue(!st.requestPreview(0.5f), "detached preview stops intercepting");
    }

    private static void testHapticDetectorPr3414() {
        // Separated attacks mode: short transient click triggers tap once on end/silence, no sustain.
        List<String> events = new ArrayList<>();
        HapticDetector detector = new HapticDetector(48000, new HapticDetector.Sink() {
            @Override public boolean separateAttacks() { return true; }
            @Override public void tap(float strength, float hz) { events.add("tap"); }
            @Override public void sustain(float strength, float hz) { events.add("sustain"); }
            @Override public void sustainEnd() { events.add("end"); }
        });
        feedSine(detector, 48000, 150f, 18000, 10); // 10ms click
        assertTrue(detector.awaitingAttack(), "short attack awaits settle/silence");
        detector.end();
        assertEq(Collections.singletonList("tap"), events, "separated attack emits single tap");

        // Separated attacks mode: steady >30ms 120Hz vibration enters sustain without spurious tap.
        events.clear();
        feedSine(detector, 48000, 120f, 16000, 60);
        detector.end();
        assertTrue(events.contains("sustain") && !events.contains("tap"),
                "separated steady wave emits sustain without leading tap: " + events);
    }

    private static void feedSine(HapticDetector d, int rate, float hz, int amp, int ms) {
        int samples = rate * ms / 1000;
        byte[] pcm = new byte[samples * 2];
        for (int i = 0; i < samples; i++) {
            short v = (short) Math.round(amp * Math.sin(2.0 * Math.PI * hz * i / rate));
            pcm[i * 2] = (byte) (v & 0xff);
            pcm[i * 2 + 1] = (byte) ((v >>> 8) & 0xff);
        }
        d.feed(pcm, pcm.length);
    }

    private static void testScrollPacingPr3095() {
        long w120 = ScrollPacing.dragWaitNanos(120, 120.0f);
        assertTrue(w120 > 8_000_000L && w120 < 8_500_000L, "120Hz matched drag wait ~8.33ms");
        assertEq(0L, ScrollPacing.dragWaitNanos(120, 60.0f), "mismatched screen has 0 drag wait");
        assertEq(w120, ScrollPacing.retouchPeriodNanos(120, 120.0f), "retouch active at matched 120Hz");
        assertEq(0L, ScrollPacing.retouchPeriodNanos(90, 90.0f), "retouch restricted to 120Hz");
    }

    private static void testContainerDatabasePr2681() throws IOException {
        Path tmp = Files.createTempDirectory("ipabox-db-test");
        try {
            Path mcm = tmp.resolve("private/var/mobile/Library/MobileContainerManager");
            Files.createDirectories(mcm);
            Path db = mcm.resolve("references.sqlite3");
            Files.write(db, new byte[4096]);
            assertTrue(ContainerDatabase.setAsideIfZero(tmp), "zero-filled db moved aside");
            assertTrue(!Files.exists(db) && Files.exists(mcm.resolve("references.sqlite3.zero")),
                    "references.sqlite3.zero created");

            // Non-zero db is left untouched.
            Files.delete(mcm.resolve("references.sqlite3.zero"));
            Files.write(db, new byte[] {1, 0, 0, 0});
            assertTrue(!ContainerDatabase.setAsideIfZero(tmp), "non-zero db ignored");
            assertTrue(Files.exists(db), "non-zero db kept");
        } finally {
            deleteRec(tmp);
        }
    }

    private static void testDeviceIdentityAndSerialPr2967() throws IOException {
        String sample = "serial=f2lxj0nn0d27\n"
                + "mlb=c02123456789abcde\n"
                + "uuid=12345678-1234-4234-8234-123456789abc\n"
                + "ecid=0x1a2b3c4d\n"
                + "mac_wifi=02:11:22:33:44:55\n"
                + "mac_bt=02:11:22:33:44:56\n"
                + "mac_eth=02:11:22:33:44:57\n";
        DeviceIdentity.Info info = DeviceIdentity.parse(sample);
        assertTrue(info != null, "valid identity parses");
        assertEq("F2LXJ0NN0D27", info.serial, "serial uppercased");
        assertEq("000000001A2B3C4D", info.ecid, "ecid formatted");
        assertTrue(DeviceIdentity.parse(sample.replace("02:11", "01:11")) == null, "multicast MAC rejected");

        Path home = Files.createTempDirectory("ipabox-id-test");
        try {
            Path dbDir = home.resolve("root/private/var/db/idroid");
            Files.createDirectories(dbDir);
            Files.write(dbDir.resolve(DeviceIdentity.FILE_NAME), sample.getBytes(StandardCharsets.UTF_8));
            Files.write(home.resolve(DeviceIdentity.APPLIED_MARKER), new byte[] {'1'});
            Files.write(home.resolve("serial"), "CUSTOMSERIAL\n".getBytes(StandardCharsets.UTF_8));
            Files.write(home.resolve("serial.applied"), "CUSTOMSERIAL\n".getBytes(StandardCharsets.UTF_8));
            Files.write(home.resolve("keep.txt"), new byte[] {'k'});

            assertTrue(DeviceIdentity.hasDataVolume(home.resolve("root").toFile()), "hasDataVolume true");
            assertTrue(DeviceIdentity.read(home.resolve("root").toFile()) != null, "read succeeds");
            DeviceIdentity.reset(home.toFile());
            assertTrue(!Files.exists(dbDir.resolve(DeviceIdentity.FILE_NAME)), "identity file deleted");
            assertTrue(!Files.exists(home.resolve("serial")), "serial deleted");
            assertTrue(Files.exists(home.resolve("keep.txt")), "unrelated files kept");
        } finally {
            deleteRec(home);
        }

        assertEq("SAVED", Kernel.resolveBootSerial(
                "DEF", "SAVED", Arrays.asList("--keyboard", "0", "1", "--serial", "3", "4", "5", "/sbin/launchd")),
                "resolveBootSerial ignores --serial inside --keyboard");
        assertEq("OVERRIDE1", Kernel.resolveBootSerial(
                "DEF", "SAVED", Arrays.asList("--serial", "OVERRIDE1", "/sbin/launchd")),
                "resolveBootSerial applies --serial override");
        assertEq("DEF", Kernel.resolveBootSerial(
                "DEF", "SAVED", Arrays.asList("--serial", "", "/sbin/launchd")),
                "resolveBootSerial empty resets to default");
    }

    private static void testCameraSelectionPr2529() {
        CameraSelection<String> inv = new CameraSelection<>(CameraSelection.Request.INVENTORY);
        assertTrue(inv.needs(true, false), "needs front");
        inv.add("cam-front", true, false);
        assertTrue(inv.needs(false, false), "needs back");
        inv.add("cam-back-1x", false, false);
        assertTrue(inv.needs(false, true), "still needs wide");
        inv.add("cam-back-wide", false, true);
        assertTrue(inv.complete(), "inventory complete once front+back+wide found");
        assertEq("cam-front", inv.front, "inventory front");
        assertEq("cam-back-1x", inv.back, "inventory back");
        assertEq("cam-back-wide", inv.wide, "inventory wide");

        boolean threw = false;
        try {
            inv.selected();
        } catch (IllegalStateException expected) {
            threw = true;
        }
        assertTrue(threw, "inventory selected throws");

        CameraSelection<String> preferWide = new CameraSelection<>(CameraSelection.Request.PREFER_WIDE);
        preferWide.add("cam-back-only", false, false);
        assertEq("cam-back-only", preferWide.selected(), "PREFER_WIDE falls back to back");
        preferWide.add("cam-ultra", false, true);
        assertEq("cam-ultra", preferWide.selected(), "PREFER_WIDE prefers wide when present");
    }

    private static void testFirmwareDownloadSizesPr2206() throws Exception {
        assertEq(51568L, ContainerDevice.PHONE.fileSizes[0], "PHONE inflated DeviceTree fileSize");
        assertEq(2415919104L, ContainerDevice.PHONE.fileSizes[1], "PHONE cryptex1 fileSize");
        assertEq(40079L, ContainerDevice.PAD.fileSizes[0], "PAD inflated DeviceTree fileSize");

        byte[] cd = buildCentralDir(ContainerDevice.PHONE, ContainerDevice.PHONE.fileSizes);
        assertEq(3, FirmwareDownload.members(ContainerDevice.PHONE, cd).size(), "valid CD parses 3 members");

        long[] badSizes = ContainerDevice.PHONE.fileSizes.clone();
        badSizes[0] = ContainerDevice.PHONE.sizes[0]; // compressed size instead of inflated size
        boolean rejected = false;
        try {
            FirmwareDownload.members(ContainerDevice.PHONE, buildCentralDir(ContainerDevice.PHONE, badSizes));
        } catch (IOException expected) {
            rejected = true;
        }
        assertTrue(rejected, "mismatched inflated size rejected");
    }

    private static byte[] buildCentralDir(ContainerDevice d, long[] uncompSizes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        long offset = 0;
        for (int i = 0; i < d.members.length; i++) {
            byte[] name = d.members[i].getBytes(StandardCharsets.UTF_8);
            long comp = d.sizes[i];
            long uncomp = uncompSizes[i];
            int method = comp == uncomp ? 0 : 8;
            ByteBuffer extra = ByteBuffer.allocate(28).order(ByteOrder.LITTLE_ENDIAN);
            extra.putShort((short) 1).putShort((short) 24).putLong(uncomp).putLong(comp).putLong(offset);
            ByteBuffer hdr = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN);
            hdr.putInt(0x02014b50);
            hdr.putShort((short) 20).putShort((short) 45).putShort((short) 0).putShort((short) method);
            hdr.putShort((short) 0).putShort((short) 0).putInt(0);
            hdr.putInt(-1).putInt(-1);
            hdr.putShort((short) name.length).putShort((short) extra.capacity()).putShort((short) 0);
            hdr.putShort((short) 0).putShort((short) 0).putInt(0).putInt(-1);
            out.write(hdr.array());
            out.write(name);
            out.write(extra.array());
            offset += 1000;
        }
        return out.toByteArray();
    }

    private static void deleteRec(Path p) throws IOException {
        if (!Files.exists(p)) return;
        List<Path> paths = new ArrayList<>();
        try (var s = Files.walk(p)) {
            s.forEach(paths::add);
        }
        Collections.reverse(paths);
        for (Path item : paths) Files.deleteIfExists(item);
    }

    private static void assertEq(Object expected, Object actual, String label) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(label + ": expected " + expected + ", got " + actual);
        }
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError(label);
    }
}
