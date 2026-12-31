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
        testTorchLinkStatePr3433();
        testHapticDetectorPr3414();
        testScrollPacingPr3095();
        testContainerDatabasePr2681();
        testResolveBootSerial();
        testCameraSelectionPr2529();
        testFirmwareDownloadSizesPr2206();
        testUpstreamD10d0d8fAdditions();
        testResourceSavingsOptimizations();
        testDeviceModelDisplayNames();
        testUpstream2a991cbcAdditions();
        testMoveAsideToTrash();
        testBackgroundAudioProfileAndHold();
        testUpstreamB39c8ec7Additions();
        testUpstream4e0982a3Additions();
        testMicAndHapticFixes();
        testCarPlaySync4213And4291();
        testUpstreamC7d081bfSync();
        testUpstreamBa0340b2Sync();
        testIpaPayloadPr4680();
        testDevBridgeLanIpSelection();
        testSetupInitialStepPhantomRouting();
        testRecordLogAndSparseLogEnds();
        testAdaptiveLayout();
        testClipboardLinkProtocol();
        testUpstreamV0141Sync();
        testUpstream61eae4bfSync();
        testUpstream39168d720Sync();
        System.out.println("PASS: UpstreamSyncTestSuite (39168d720 verified)");
    }

    private static void testBootStatsPr3470() {
        assertEq(7, BootStats.optionWidth("--keyboard"), "keyboard optionWidth");
        assertEq(7, BootStats.optionWidth("--mouse"), "mouse optionWidth");
        assertEq(7, BootStats.optionWidth("--gamepad"), "gamepad optionWidth");
        assertEq(1, BootStats.optionWidth("--packages"), "packages optionWidth");
        assertEq(1, BootStats.optionWidth("--pacga-trap"), "pacga optionWidth");
        assertEq(1, BootStats.optionWidth("--direct-lookup"), "direct-lookup optionWidth");
        assertEq(2, BootStats.optionWidth("--gpu"), "gpu optionWidth");

        List<String> args = Arrays.asList(
                "--packages", "--keyboard", "0", "1", "--tweaks", "3", "4", "5", "--tweaks", "--gpu", "@sock", "/sbin/launchd");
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

    private static void testTorchLinkStatePr3433() {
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

        st.setCamera(true);
        st.setCameraOn(true);
        byte[] pkt = st.encodeStatus();
        ByteBuffer buf = ByteBuffer.wrap(pkt).order(ByteOrder.LITTLE_ENDIAN);
        assertEq(TorchLinkState.STATUS_MAGIC, buf.getInt(), "status magic");
        int flags = buf.getInt();
        assertTrue((flags & TorchLinkState.FLAG_ON) != 0 && (flags & TorchLinkState.FLAG_AVAILABLE) != 0,
                "camera torch encodes ON+AVAILABLE");
        st.setCamera(false);
        byte[] offPkt = st.encodeStatus();
        ByteBuffer offBuf = ByteBuffer.wrap(offPkt).order(ByteOrder.LITTLE_ENDIAN);
        assertEq(TorchLinkState.STATUS_MAGIC, offBuf.getInt(), "off status magic");
        assertTrue((offBuf.getInt() & TorchLinkState.FLAG_ON) != 0, "falls back to owned torch state after camera closes");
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

    private static void testResolveBootSerial() {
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

    private static void testUpstreamD10d0d8fAdditions() {
        // #3909: driver stamp includes mode so switching modes invalidates cached driver probe
        String sAuto = GpuHost.driverStamp("base", ContainerSettings.GPU_DRIVER_AUTO);
        String sPanvk = GpuHost.driverStamp("base", ContainerSettings.GPU_DRIVER_PANVK);
        assertTrue(!sAuto.equals(sPanvk), "#3909 driverStamp distinguishes driver modes");
        assertTrue(sAuto.contains("base"), "#3909 driverStamp retains base stamp");

        // #3734: PhoneDisplay.overrides recognizes real --phone-display flags only
        assertTrue(PhoneDisplay.overrides(Arrays.asList("--phone-display", "1170x2532@3", "/sbin/launchd")),
                "#3734 overrides true for --phone-display");
        assertTrue(!PhoneDisplay.overrides(Arrays.asList("--gpu-only", "--phone-display", "/sbin/launchd")),
                "#3734 overrides ignores --phone-display inside --gpu-only value");

        // #3621: AudioIdlePolicy adaptive silence hold escalates on churn and caps at MAX_HOLD_MS
        AudioIdlePolicy policy = new AudioIdlePolicy();
        assertEq((long) AudioIdlePolicy.BASE_HOLD_MS, policy.currentHoldMs(), "#3621 initial holdMs");
        long deadline = policy.beginHold(1000L);
        assertEq(1000L + AudioIdlePolicy.BASE_HOLD_MS, deadline, "#3621 hold deadline");
        assertTrue(policy.shouldKeepHolding(1050L), "#3621 keeps holding within window");
        assertTrue(!policy.shouldKeepHolding(deadline), "#3621 stops holding at deadline");
        policy.onRealAudio(1050L);
        assertEq((long) AudioIdlePolicy.BASE_HOLD_MS * 2L, policy.currentHoldMs(), "#3621 hold doubles on churn");
        assertEq(0, AudioIdlePolicy.silencePadFrames(100, 100), "#3621 no pad when ahead >= keep");
        assertEq(40, AudioIdlePolicy.silencePadFrames(60, 100), "#3621 pads up to keepFrames");

        // #3866: ExitSummary.likelyPhantomKill and Setup.phantomSummary
        assertTrue(ExitSummary.likelyPhantomKill(34, true, ExitSummary.SIGKILL_STATUS, null, 32),
                "#3866 likelyPhantomKill true at API 34 SIGKILL with 32 survivors");
        assertTrue(ExitSummary.likelyPhantomKill(31, true, ExitSummary.SIGKILL_STATUS, "last log: x", 16),
                "#3866 likelyPhantomKill true at floor 16 with last log");
        assertTrue(!ExitSummary.likelyPhantomKill(30, true, ExitSummary.SIGKILL_STATUS, null, 32),
                "#3866 likelyPhantomKill false on API 30");
        assertTrue(!ExitSummary.likelyPhantomKill(34, true, ExitSummary.SIGKILL_STATUS, "panic: boom", 32),
                "#3866 likelyPhantomKill false when crash log present");
        assertTrue(!ExitSummary.likelyPhantomKill(34, true, ExitSummary.SIGKILL_STATUS, null, 0),
                "#3866 likelyPhantomKill false with 0 survivors");
        assertEq("monitor on", Setup.phantomSummary(Setup.Phantom.ON), "#3866 phantomSummary ON");
        assertEq("ADB confirmed (monitor on)", Setup.phantomSummary(Setup.Phantom.ADB), "#3866 phantomSummary ADB");

        // PerformanceOverlay.Sample and formatting
        PerformanceOverlay.Sample gpu = PerformanceOverlay.Sample.compute(10, 70, 0, 0, 1_000_000_000L, true, null, "panvk");
        assertTrue(gpu.valid && !gpu.mixed && "GPU/panvk".equals(gpu.path), "PerformanceOverlay GPU/panvk path");
        assertEq("Deliv 60 fps | Mode 120 Hz | GPU/panvk", PerformanceOverlay.formatFirstLine(gpu, 120),
                "PerformanceOverlay GPU formatFirstLine");
        PerformanceOverlay.Sample cpu = PerformanceOverlay.Sample.compute(5, 5, 0, 30, 1_000_000_000L, true, null, null);
        assertTrue(cpu.valid && !cpu.mixed && "CPU/link".equals(cpu.path), "PerformanceOverlay CPU/link path");
        PerformanceOverlay.Sample mixed = PerformanceOverlay.Sample.compute(0, 10, 0, 5, 1_000_000_000L, true, null, "panvk");
        assertTrue(mixed.valid && mixed.mixed, "PerformanceOverlay mixed path");
        assertEq("Mixed G:10 L:5 | Mode 60 Hz", PerformanceOverlay.formatFirstLine(mixed, 60),
                "PerformanceOverlay mixed formatFirstLine");
        PerformanceOverlay.Sample off = PerformanceOverlay.Sample.compute(0, 0, 0, 0, 1_000_000_000L, false, null, null);
        assertEq("Deliv -- | Mode -- | offline", PerformanceOverlay.formatFirstLine(off, 0),
                "PerformanceOverlay offline formatFirstLine");

        // Download connections clamping
        assertEq(1, ContainerSettings.clampDownloadConnections(0), "clampDownloadConnections low");
        assertEq(6, ContainerSettings.clampDownloadConnections(6), "clampDownloadConnections mid");
        assertEq(12, ContainerSettings.clampDownloadConnections(99), "clampDownloadConnections high");
    }

    private static void testResourceSavingsOptimizations() {
        assertEq("yes", GuestFiles.islandFillArg(true, ContainerSettings.CUTOUT_ISLAND),
                "islandFillArg enables fill for phone Island cutout");
        assertEq("no", GuestFiles.islandFillArg(true, ContainerSettings.CUTOUT_NOTCH),
                "islandFillArg disables fill for phone Notch cutout");
        assertEq("no", GuestFiles.islandFillArg(true, ContainerSettings.CUTOUT_OFF),
                "islandFillArg disables fill when cutout is off");
        assertEq("no", GuestFiles.islandFillArg(false, ContainerSettings.CUTOUT_ISLAND),
                "islandFillArg disables fill on iPad");

        assertEq("yes", Locales.reduceTransparencyArg(true, ""),
                "reduceTransparencyArg enables from empty stamp");
        assertEq("yes", Locales.reduceTransparencyArg(true, "no"),
                "reduceTransparencyArg enables from no stamp");
        assertEq(null, Locales.reduceTransparencyArg(true, "yes"),
                "reduceTransparencyArg skips when already yes");
        assertEq(null, Locales.reduceTransparencyArg(false, ""),
                "reduceTransparencyArg skips initial no so iOS opt-in stays");
        assertEq(null, Locales.reduceTransparencyArg(false, "no"),
                "reduceTransparencyArg skips when already no");
        assertEq("no", Locales.reduceTransparencyArg(false, "yes"),
                "reduceTransparencyArg reverts our own yes");

        assertEq(320L, ContainerActivity.revealSettleMs(true, false, true),
                "fast revealSettleMs from home");
        assertEq(650L, ContainerActivity.revealSettleMs(true, false, false),
                "default revealSettleMs from home");
        assertEq(120L, ContainerActivity.revealSettleMs(false, true, true),
                "fast revealSettleMs switching apps");
        assertEq(200L, ContainerActivity.revealSettleMs(false, false, true),
                "fast revealSettleMs cold launch");
        assertEq(80L, ContainerActivity.revealHomeQuietMs(true),
                "fast revealHomeQuietMs");
        assertEq(150L, ContainerActivity.revealHomeQuietMs(false),
                "default revealHomeQuietMs");
        assertEq(800L, ContainerActivity.revealHomeMaxMs(true),
                "fast revealHomeMaxMs");
        assertEq(1300L, ContainerActivity.revealHomeMaxMs(false),
                "default revealHomeMaxMs");
    }

    private static void testDeviceModelDisplayNames() {
        assertEq("iPhone 17e", ContainerSettings.deviceModelDisplayName("iPhone18,5"), "iPhone18,5 display name");
        assertEq("iPhone 18 Pro", ContainerSettings.deviceModelDisplayName("iPhone19,2"), "iPhone19,2 display name");
        assertEq("iPhone 18 Pro Max", ContainerSettings.deviceModelDisplayName("iPhone19,3"), "iPhone19,3 display name");
        assertEq("iPhone Duo", ContainerSettings.deviceModelDisplayName("iPhone19,4"), "iPhone19,4 display name");
        assertEq("iPhone 18 Pro Max", ContainerSettings.deviceModelDisplayName("iPhone19,7"), "iPhone19,7 display name");
        assertEq("iPad Air 11-inch (M4)", ContainerSettings.deviceModelDisplayName("iPad16,8"), "iPad16,8 display name");
        assertEq("iPad Pro 13-inch (M5)", ContainerSettings.deviceModelDisplayName("iPad17,3"), "iPad17,3 display name");
        assertEq("iPad Mini 8 (A20 Pro)", ContainerSettings.deviceModelDisplayName("iPad19,1"), "iPad19,1 display name");
        assertEq("iPod Touch 7", ContainerSettings.deviceModelDisplayName("iPod9,1"), "iPod9,1 display name");
    }

    private static void testUpstream2a991cbcAdditions() throws Exception {
        // #4116: PhoneDisplay.surfaceScale maps view pixels to drawing pixels across rotation
        float shortAxis = PhoneDisplay.surfaceScale(2400, 1080);
        float longAxis = PhoneDisplay.surfaceScale(1080, 2400);
        assertEq(170, Math.round(378 * shortAxis), "#4116 shortAxis left edge");
        assertEq(910, Math.round(2022 * shortAxis), "#4116 shortAxis right edge");
        assertEq(2400, Math.round(1080 * longAxis), "#4116 longAxis edge");
        assertEq(-90, Math.round(-200 * shortAxis), "#4116 zoomed negative edge");
        assertEq(1f, PhoneDisplay.surfaceScale(2400, 2400), "#4116 settled surface");
        assertEq(1f, PhoneDisplay.surfaceScale(0, 1080), "#4116 zero view");
        assertEq(1f, PhoneDisplay.surfaceScale(1080, 0), "#4116 zero surface");

        // #4126: IconCache.eligible and IconCache.prepare
        List<String> normal = Arrays.asList("--gpu", "socket", "--gpu-not", "cameracaptured");
        List<String> empty = new ArrayList<>();
        assertTrue(IconCache.eligible(true, empty, normal, empty), "#4126 eligible normal boot");
        assertTrue(!IconCache.eligible(false, empty, normal, empty), "#4126 ineligible non-ios");
        assertTrue(!IconCache.eligible(true, Arrays.asList("/bin/test"), normal, empty), "#4126 ineligible custom program");
        assertTrue(!IconCache.eligible(true, empty, empty, empty), "#4126 ineligible no gpu");
        assertTrue(!IconCache.eligible(true, empty, Arrays.asList("--gpu-only", "CollectionsPoster"), empty),
                "#4126 ineligible --gpu-only in gpu args");
        assertTrue(!IconCache.eligible(true, empty, Arrays.asList("--gpu-not", "backboardd"), empty),
                "#4126 ineligible --gpu-not backboardd in gpu args");
        assertTrue(!IconCache.eligible(true, empty, normal, Arrays.asList("--gpu-only", "CollectionsPoster")),
                "#4126 ineligible --gpu-only in extra");
        assertTrue(!IconCache.eligible(true, empty, normal, Arrays.asList("--home-cores", "--gpu-not", "backboardd")),
                "#4126 ineligible --gpu-not backboardd in extra");
        assertTrue(!IconCache.eligible(true, empty, normal, Arrays.asList("--gpu-not")),
                "#4126 ineligible dangling --gpu-not");
        assertTrue(!IconCache.eligible(true, empty, normal, Arrays.asList("/bin/test")),
                "#4126 ineligible positional extra");
        assertTrue(IconCache.eligible(true, empty, normal, Arrays.asList("--only", "backboardd",
                "--serial", "--gpu-only", "--gpu-not", "cameracaptured")),
                "#4126 ignores flag-like values");
        assertTrue(IconCache.eligible(true, empty, normal, Arrays.asList("--mouse", "1", "--gpu-not",
                "backboardd", "4", "5", "6")),
                "#4126 ignores --gpu-not inside --mouse values");

        Path home = Files.createTempDirectory("icon-test").toRealPath();
        try {
            Path cache = home.resolve("root").resolve(IconCache.CACHE);
            Path pad = home.resolve("pad/root").resolve(IconCache.CACHE);
            Files.createDirectories(pad);
            Files.createDirectories(cache.resolve("store"));
            Path sibling = Files.createFile(cache.resolveSibling("other"));
            Files.createFile(cache.resolve("store/store-source-registry.map"));
            Files.createFile(cache.resolve("store/shared.isdata"));
            List<String> cmd = new ArrayList<>(Arrays.asList("--gpu-not", "cameracaptured"));
            java.io.File old = IconCache.prepare(home.toFile(), cmd);
            assertEq(Arrays.asList("--gpu-not", "cameracaptured", "--gpu-not", "iconservicesagent"), cmd,
                    "#4126 prepare appends --gpu-not iconservicesagent");
            assertTrue(!Files.exists(cache) && Files.isDirectory(pad) && Files.exists(sibling),
                    "#4126 prepare moves only target cache");
            assertEq(home, old.toPath().getParent(), "#4126 temp dir under home");
            assertTrue(Files.exists(old.toPath().resolve("cache/store/store-source-registry.map")),
                    "#4126 moved index intact");
            assertTrue(Files.exists(old.toPath().resolve("cache/store/shared.isdata")),
                    "#4126 moved bitmap store intact");

            cmd.clear();
            assertEq(null, IconCache.prepare(home.toFile(), cmd), "#4126 prepare on cold cache returns null");
            assertEq(Arrays.asList("--gpu-not", "iconservicesagent"), cmd, "#4126 cold cache still disables icon gpu");

            Files.createFile(cache);
            assertIconCacheRejected(home, "#4126 rejects regular file cache");
            Files.delete(cache);

            boolean symlinkTested = false;
            try {
                Files.createSymbolicLink(cache, pad);
                symlinkTested = true;
            } catch (UnsupportedOperationException | java.nio.file.FileSystemException ignored) { }
            if (symlinkTested) {
                assertIconCacheRejected(home, "#4126 rejects symlink cache");
                Files.delete(cache);
                Files.move(home.resolve("root"), home.resolve("saved"));
                Files.createSymbolicLink(home.resolve("root"), home.resolve("pad/root"));
                assertIconCacheRejected(home, "#4126 rejects symlink root");
                assertTrue(Files.isDirectory(pad), "#4126 pad cache untouched");
            }
        } finally {
            deleteRec(home);
        }
    }

    private static void assertIconCacheRejected(Path home, String label) {
        List<String> cmd = new ArrayList<>();
        boolean threw = false;
        try {
            IconCache.prepare(home.toFile(), cmd);
        } catch (IOException expected) {
            threw = true;
        }
        assertTrue(threw && cmd.isEmpty(), label);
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
        assertEq(16777216L, ContainerDevice.PHONE.fileSizes[1], "PHONE inflated App cryptex fileSize");
        assertEq(2415919104L, ContainerDevice.PHONE.fileSizes[2], "PHONE cryptex1 fileSize");
        assertEq(40079L, ContainerDevice.PAD.fileSizes[0], "PAD inflated DeviceTree fileSize");
        assertEq(16777216L, ContainerDevice.PAD.fileSizes[1], "PAD inflated App cryptex fileSize");

        byte[] cd = buildCentralDir(ContainerDevice.PHONE, ContainerDevice.PHONE.fileSizes);
        assertEq(4, FirmwareDownload.members(ContainerDevice.PHONE, cd).size(), "valid CD parses 4 members");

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

    private static void testMoveAsideToTrash() throws Exception {
        Path root = Files.createTempDirectory("trash-move-test");
        try {
            java.io.File trash = root.resolve("deleting").toFile();
            java.io.File target = root.resolve("app-container").toFile();
            java.io.File nested = new java.io.File(target, "Payload/Demo.app/Info.plist");
            assertTrue(nested.getParentFile().mkdirs(), "create nested app dir");
            Files.write(nested.toPath(), "plist".getBytes(StandardCharsets.UTF_8));

            java.io.File moved = AppRegistry.moveAsideToTrash(trash, target, "app");
            assertTrue(moved != null && moved.isDirectory(), "moved directory returned");
            assertTrue(!target.exists(), "original directory disappears immediately");
            assertEq(trash.toPath(), moved.toPath().getParent(), "moved under trash dir");
            assertTrue(moved.getName().startsWith("app-"), "staged name uses prefix");
            assertTrue(new java.io.File(moved, "Payload/Demo.app/Info.plist").isFile(), "nested files preserved");

            assertEq(null, AppRegistry.moveAsideToTrash(trash, root.resolve("missing").toFile(), "app"),
                    "missing target returns null");
        } finally {
            deleteRec(root);
        }
    }

    private static void testBackgroundAudioProfileAndHold() {
        AudioLink.AudioProfile fg = AudioLink.AudioProfile.forMode(false);
        assertTrue(!fg.lowLatency, "fg audio disables low latency to preserve system audio effects");
        assertEq(100, fg.bufferMs, "fg bufferMs");
        assertEq(45, fg.targetMs, "fg targetMs");
        assertEq(180, fg.maxLagMs, "fg maxLagMs");
        assertEq(250, fg.drainMs, "fg drainMs");

        AudioLink.AudioProfile bg = AudioLink.AudioProfile.forMode(true);
        assertTrue(!bg.lowLatency, "bg audio disables low latency");
        assertEq(400, bg.bufferMs, "bg bufferMs");
        assertEq(160, bg.targetMs, "bg targetMs");
        assertEq(700, bg.maxLagMs, "bg maxLagMs");
        assertEq(700, bg.drainMs, "bg drainMs");
        assertTrue(bg.drainMs > bg.bufferMs, "bg drainMs exceeds bg bufferMs");

        // Deadband-hysteresis rate controller keeps exact 1:1 48kHz inside deadband and caps drift at ±0.15%.
        assertEq(48000, AudioLink.computeTargetRate(48000, 2160f, 2160, 48000, false), "rate exact at fg target");
        assertEq(48000, AudioLink.computeTargetRate(48000, 2800f, 2160, 48000, false), "rate locked inside fg deadband");
        assertEq(48072, AudioLink.computeTargetRate(48000, 4500f, 2160, 48000, false), "rate capped at +0.15%");
        assertEq(47928, AudioLink.computeTargetRate(48000, 500f, 7680, 48000, true), "rate capped at -0.15%");
        assertEq(48000, AudioLink.computeTargetRate(48000, 2300f, 2160, 48024, false), "rate hysteresis returns to 1:1");

        // Fade-in ramp verification (32-bit float stereo, 4 frames).
        byte[] f32 = new byte[4 * 2 * 4];
        for (int f = 0; f < 4; f++) {
            for (int c = 0; c < 2; c++) {
                int bits = Float.floatToRawIntBits(1.0f);
                int off = (f * 2 + c) * 4;
                f32[off] = (byte) (bits & 0xFF);
                f32[off + 1] = (byte) ((bits >>> 8) & 0xFF);
                f32[off + 2] = (byte) ((bits >>> 16) & 0xFF);
                f32[off + 3] = (byte) ((bits >>> 24) & 0xFF);
            }
        }
        assertEq(2, AudioLink.applyFadeIn(f32, f32.length, 2, 32, 0, 2), "f32 fade cursor");
        int f0 = (f32[0] & 0xFF) | ((f32[1] & 0xFF) << 8) | ((f32[2] & 0xFF) << 16) | ((f32[3] & 0xFF) << 24);
        int f1 = (f32[8] & 0xFF) | ((f32[9] & 0xFF) << 8) | ((f32[10] & 0xFF) << 16) | ((f32[11] & 0xFF) << 24);
        int f2 = (f32[16] & 0xFF) | ((f32[17] & 0xFF) << 8) | ((f32[18] & 0xFF) << 16) | ((f32[19] & 0xFF) << 24);
        assertTrue(Math.abs(Float.intBitsToFloat(f0) - 0.0f) < 1e-6f, "f32 frame 0 scaled to 0");
        assertTrue(Math.abs(Float.intBitsToFloat(f1) - 0.5f) < 1e-6f, "f32 frame 1 scaled to 0.5");
        assertTrue(Math.abs(Float.intBitsToFloat(f2) - 1.0f) < 1e-6f, "f32 frame 2 untouched");

        // Fade-in ramp verification (16-bit signed PCM mono, 4 frames).
        byte[] s16 = new byte[4 * 2];
        for (int f = 0; f < 4; f++) {
            short v = 10000;
            s16[f * 2] = (byte) (v & 0xFF);
            s16[f * 2 + 1] = (byte) ((v >>> 8) & 0xFF);
        }
        assertEq(2, AudioLink.applyFadeIn(s16, s16.length, 1, 16, 0, 2), "s16 fade cursor");
        short s0 = (short) ((s16[0] & 0xFF) | ((s16[1] & 0xFF) << 8));
        short s1 = (short) ((s16[2] & 0xFF) | ((s16[3] & 0xFF) << 8));
        short s2 = (short) ((s16[4] & 0xFF) | ((s16[5] & 0xFF) << 8));
        assertEq(0, (int) s0, "s16 frame 0 scaled to 0");
        assertEq(5000, (int) s1, "s16 frame 1 scaled to 5000");
        assertEq(10000, (int) s2, "s16 frame 2 untouched");

        AudioIdlePolicy policy = new AudioIdlePolicy();
        policy.setBackground(true);
        long bgDeadline = policy.beginHold(1000L);
        assertTrue(bgDeadline >= 1000L + AudioIdlePolicy.BG_HOLD_MS, "bg hold >= BG_HOLD_MS");
        assertTrue(policy.shouldKeepHolding(2500L), "bg hold remains active at 2500ms");
        policy.onStopped(bgDeadline);
        policy.setBackground(false);
        long fgDeadline = policy.beginHold(10000L);
        assertEq(10000L + AudioIdlePolicy.BASE_HOLD_MS, fgDeadline, "fg hold restored to BASE_HOLD_MS");
    }

    private static void testUpstreamB39c8ec7Additions() throws IOException {
        // #4287 (updated from #4218): packed Annex B SPS+PPS in a single ByteBuffer & split csd0/csd1
        byte[] packed = new byte[] {
            0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1e,
            0, 0, 0, 1, 0x68, (byte) 0xce, 0x38, (byte) 0x80
        };
        java.nio.ByteBuffer csd = java.nio.ByteBuffer.wrap(packed);
        csd.position(0).limit(packed.length);
        byte[][] sets = AvcProtocol.encoderParameterSets(csd, null);
        assertEq(0, csd.position(), "encoderParameterSets leaves csd0 position intact");
        assertEq(packed.length, csd.limit(), "encoderParameterSets leaves csd0 limit intact");
        assertEq(4, sets[0].length, "SPS length");
        assertEq(0x67, sets[0][0] & 0xff, "SPS header");
        assertEq(4, sets[1].length, "PPS length");
        assertEq(0x68, sets[1][0] & 0xff, "PPS header");

        java.nio.ByteBuffer spsBuf = java.nio.ByteBuffer.wrap(new byte[] {0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1e});
        java.nio.ByteBuffer ppsBuf = java.nio.ByteBuffer.wrap(new byte[] {0, 0, 0, 1, 0x68, (byte) 0xce, 0x38, (byte) 0x80});
        byte[][] splitSets = AvcProtocol.encoderParameterSets(spsBuf, ppsBuf);
        assertEq(0, spsBuf.position(), "split sps position intact");
        assertEq(0, ppsBuf.position(), "split pps position intact");
        assertEq(0x67, splitSets[0][0] & 0xff, "split SPS header");
        assertEq(0x68, splitSets[1][0] & 0xff, "split PPS header");

        boolean rejectedExtra = false;
        try {
            byte[] extra = new byte[] {
                0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1e,
                0, 0, 0, 1, 0x68, (byte) 0xce, 0x38, (byte) 0x80,
                0, 0, 0, 1, 0x68, (byte) 0xce, 0x38, (byte) 0x81
            };
            AvcProtocol.encoderParameterSets(java.nio.ByteBuffer.wrap(extra), null);
        } catch (IOException expected) {
            rejectedExtra = true;
        }
        assertTrue(rejectedExtra, "encoderParameterSets rejects extra parameter set");

        // #4312: GpuHost.cachedDriver
        assertEq("none", GpuHost.cachedDriver(Collections.emptyList(), "s1"), "empty cached driver");
        assertEq("system (stamp matches)",
                GpuHost.cachedDriver(java.util.Arrays.asList("system", "s1"), "s1"),
                "matching system driver");
        assertEq("turnip/adapt (stale)",
                GpuHost.cachedDriver(java.util.Arrays.asList("turnip", "old", "adapt"), "s1"),
                "stale turnip adapt driver");
        assertEq("invalid",
                GpuHost.cachedDriver(java.util.Arrays.asList("bogus", "s1"), "s1"),
                "unknown driver id");
        assertEq("invalid",
                GpuHost.cachedDriver(java.util.Arrays.asList("system", "s1", "badmode"), "s1"),
                "invalid driver mode");

        // #3972: OrientationLockSyncState getters
        OrientationLockSyncState orient = new OrientationLockSyncState(false, true);
        assertTrue(orient.androidLocked(), "orientation androidLocked getter");
        assertTrue(orient.effectiveLocked(), "orientation effectiveLocked getter");

        // #4306: ThermalSnapshot.describe on synthetic sysfs
        Path sys = Files.createTempDirectory("ipabox-thermal-");
        try {
            Path cpu0 = sys.resolve("devices/system/cpu/cpufreq/policy0");
            Files.createDirectories(cpu0);
            Files.writeString(cpu0.resolve("scaling_cur_freq"), "2112000\n");
            Path gpu = sys.resolve("class/kgsl/kgsl-3d0");
            Files.createDirectories(gpu);
            Files.writeString(gpu.resolve("gpuclk"), "680000000\n");
            Path tz0 = sys.resolve("class/thermal/thermal_zone0");
            Files.createDirectories(tz0);
            Files.writeString(tz0.resolve("type"), "cpu-0\n");
            Files.writeString(tz0.resolve("temp"), "43200\n");
            String desc = ThermalSnapshot.describe(sys.toFile(), 1);
            assertTrue(desc.contains("Thermal status at export: light"), "thermal status line");
            assertTrue(desc.contains("policy0=2112000"), "cpu freq line");
            assertTrue(desc.contains("kgsl-3d0=680000000"), "gpu freq line");
            assertTrue(desc.contains("thermal_zone0(cpu-0)=43200"), "thermal zone line");
        } finally {
            deleteRec(sys);
        }

        // #4307: LogShare.keepTail preserves modification timestamp
        Path logDir = Files.createTempDirectory("ipabox-logmtime-");
        try {
            java.io.File src = logDir.resolve("ikernel.log").toFile();
            Files.writeString(src.toPath(), "line1\nline2\nline3\n");
            long oldTime = 1700000000_000L;
            assertTrue(src.setLastModified(oldTime), "setLastModified source");
            LogShare.keepTail(logDir.toFile(), "ikernel.log", "prev.log", 12);
            java.io.File prev = logDir.resolve("prev.log").toFile();
            assertTrue(prev.isFile(), "prev.log created");
            assertEq(oldTime / 1000L, prev.lastModified() / 1000L, "keepTail preserves mtime seconds");
        } finally {
            deleteRec(logDir);
        }
    }

    private static void testCpuFallbackHealthCheck() {
        // In-process CPU fallback must NOT expect gpu-host even when GPU setting is on.
        assertTrue(!Kernel.expectsGpu(true, false, false, null, true, true, false),
                "in-process CPU fallback does not expect GPU");
        assertTrue(Kernel.expectsGpu(true, false, true, null, false, false, true),
                "in-process GPU boot expects GPU");
        assertTrue(!Kernel.expectsGpu(true, true, true, "gpu", true, true, false),
                "safe mode never expects GPU");
        // Reattaching without in-memory process respects persisted boot mode.
        assertTrue(!Kernel.expectsGpu(false, false, false, "cpu", true, true, false),
                "persisted cpu mode does not expect GPU");
        assertTrue(!Kernel.expectsGpu(false, false, false, "safe", true, true, false),
                "persisted safe mode does not expect GPU");
        assertTrue(Kernel.expectsGpu(false, false, false, "gpu", false, false, true),
                "persisted gpu mode expects GPU");
        assertTrue(Kernel.expectsGpu(false, false, false, null, true, true, false),
                "missing persisted mode falls back to settings/host/marker");
        assertTrue(!Kernel.expectsGpu(false, false, false, null, true, true, true),
                "no-gpu marker disables GPU expectation");
    }

    private static void testBootReadyTimeoutPolicy() {
        assertEq(300_000L, ContainerActivity.bootReadyTimeoutMs(true, true),
                "CPU mode first boot timeout is 300s");
        assertEq(150_000L, ContainerActivity.bootReadyTimeoutMs(true, false),
                "GPU mode first boot timeout is 150s");
        assertEq(150_000L, ContainerActivity.bootReadyTimeoutMs(false, true),
                "CPU mode warm boot timeout is 150s");
        assertEq(90_000L, ContainerActivity.bootReadyTimeoutMs(false, false),
                "GPU mode warm boot timeout is 90s");
    }

    private static void testMediaBridgeNowPlayingParse() {
        MediaBridge.NowPlayingState empty = MediaBridge.NowPlayingState.parse(null);
        assertTrue(!empty.hasTrack(), "null json is inactive");
        MediaBridge.NowPlayingState inactive = MediaBridge.NowPlayingState.parse("{\"active\":false}\n");
        assertTrue(!inactive.hasTrack(), "active=false has no track");

        String sample = "{\"active\":true,\"playing\":true,\"title\":\"Track \\\"A\\\"\\n1\","
                + "\"artist\":\"Artist\\u0020One\",\"album\":\"Album X\",\"app\":\"Music\","
                + "\"bundle\":\"com.apple.Music\",\"durationMs\":240000,\"elapsedMs\":60000,"
                + "\"rate\":1.000,\"updatedMs\":1000000,\"artHash\":\"0123456789abcdef\"}\n";
        MediaBridge.NowPlayingState st = MediaBridge.NowPlayingState.parse(sample);
        assertTrue(st.hasTrack(), "valid json has track");
        assertTrue(st.playing, "playing parsed");
        assertEq("Track \"A\"\n1", st.title, "escaped title");
        assertEq("Artist One", st.artist, "unicode escaped artist");
        assertEq("Artist One · Album X", st.subtitle(), "subtitle format");
        assertEq("com.apple.Music", st.bundleId, "bundleId");
        assertEq(240000L, st.durationMs, "durationMs");
        assertEq(65000L, st.estimatedPositionMs(1005000L), "live estimated position");
        assertEq(240000L, st.estimatedPositionMs(2000000L), "clamped to duration");
        MediaBridge.NowPlayingState paused = st.withPlaying(false, 1005000L);
        assertTrue(!paused.playing, "optimistic pause");
        assertEq(65000L, paused.estimatedPositionMs(1015000L), "paused position stops advancing");
        assertEq("0123456789abcdef", st.artHash, "artHash parsed");
    }

    private static void testUpstream4e0982a3Additions() throws IOException {
        // #4334: ExitReport.archiveDetail filters strictly by version, system, valid time, and unexpected code
        java.util.Map<String, Object> rec = new java.util.HashMap<>();
        rec.put("latest", "uuid-1");
        rec.put("version", "0.28.0");
        rec.put("system", "iOS");
        rec.put("code", 137);
        rec.put("seconds", 42L);
        rec.put("time", "2026-12-22T10:00:00Z");
        String detail = ExitReport.archiveDetail(rec, "0.28.0", "iOS");
        assertTrue(detail.contains("Last recorded iOS failure"), "matching failure summary included");
        assertTrue(detail.contains("status 137 after 42 s"), "failure code and duration included");
        assertEq("", ExitReport.archiveDetail(rec, "0.27.0", "iOS"), "version mismatch excluded");
        assertEq("", ExitReport.archiveDetail(rec, "0.28.0", "iPadOS"), "system mismatch excluded");
        rec.put("code", 0);
        assertTrue(ExitReport.archiveDetail(rec, "0.28.0", "iOS").contains("kernel launch failed"), "code 0 launch failure");
        rec.put("code", 143);
        assertEq("", ExitReport.archiveDetail(rec, "0.28.0", "iOS"), "expected exit code excluded");

        // #4335: LogShare.writeLogcat coverage report, ring truncation, and partial read preservation
        String logBody = "12-22 10:00:01.000  100  200 I Tag: first\n"
                + "12-22 10:05:02.500  100  200 I Tag: last\n";
        java.io.ByteArrayOutputStream zipBuf = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(zipBuf)) {
            LogShare.writeLogcat(zos, new java.io.ByteArrayInputStream(logBody.getBytes(StandardCharsets.UTF_8)), 1024);
        }
        java.util.Map<String, String> entries = readZipEntries(zipBuf.toByteArray());
        assertEq(logBody, entries.get("logcat.txt"), "complete logcat preserved");
        String cov = entries.get("logcat-coverage.txt");
        assertTrue(cov != null && cov.contains("Bytes omitted by IpaBox: 0"), "zero omitted bytes");
        assertTrue(cov.contains("Read completed: true"), "read completed true");
        assertTrue(cov.contains("12-22 10:00:01.000 to 12-22 10:05:02.500"), "threadtime range parsed");

        // Ring truncation + IOException partial read
        java.io.InputStream failing = new java.io.InputStream() {
            final byte[] data = "12-22 11:00:00.000  1  1 I A: line1\n12-22 11:01:00.000  1  1 I A: line2\n"
                    .getBytes(StandardCharsets.UTF_8);
            int idx;
            @Override public int read() throws IOException {
                if (idx >= data.length) throw new IOException("simulated read error");
                return data[idx++] & 0xff;
            }
        };
        java.io.ByteArrayOutputStream partZip = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(partZip)) {
            LogShare.writeLogcat(zos, failing, 40);
        }
        java.util.Map<String, String> partEntries = readZipEntries(partZip.toByteArray());
        assertEq(40, partEntries.get("logcat.txt").getBytes(StandardCharsets.UTF_8).length, "ring tail length capped");
        String partCov = partEntries.get("logcat-coverage.txt");
        assertTrue(partCov.contains("Read completed: false"), "partial read flagged");
        assertTrue(partCov.contains("Bytes omitted by IpaBox: 32"), "omitted bytes recorded");
    }

    private static void testMicAndHapticFixes() {
        assertTrue(RichTapHaptics.blockedBySystem(37, "Xiaomi", "duchamp"), "Xiaomi API 37 duchamp blocked");
        assertTrue(RichTapHaptics.blockedBySystem(37, "Xiaomi", "warsaw"), "Xiaomi API 37 warsaw blocked");
        assertTrue(RichTapHaptics.blockedBySystem(37, "xiaomi", "pudding"), "xiaomi API 37 pudding blocked");
        assertTrue(!RichTapHaptics.blockedBySystem(34, "Xiaomi", "xaga"), "Xiaomi API 34 xaga allowed");
        assertTrue(!RichTapHaptics.blockedBySystem(37, "vivo", "PD2419"), "vivo API 37 allowed");

        assertTrue(MicLink.shouldNotifyRestartOnGrant(true, true, false), "phone newly granted notifies restart");
        assertTrue(!MicLink.shouldNotifyRestartOnGrant(true, true, true), "phone already available does not notify");
        assertTrue(!MicLink.shouldNotifyRestartOnGrant(true, false, false), "phone denied does not notify");
        assertTrue(!MicLink.shouldNotifyRestartOnGrant(false, true, false), "iPad granted does not notify");
    }

    private static void testCarPlaySync4213And4291() {
        assertEq(1, BootStats.optionWidth("--carplay"), "carplay optionWidth");
        assertEq(1, BootStats.optionWidth("--carplay-bluetooth"), "carplay-bluetooth optionWidth");

        List<String> args1 = new ArrayList<>(Arrays.asList("--packages", "--carplay", "--serial", "ABC"));
        assertTrue(BootStats.takeCarPlay(args1), "takeCarPlay removes flag");
        assertEq(Arrays.asList("--packages", "--serial", "ABC"), args1, "other flags preserved");

        List<String> args2 = new ArrayList<>(Arrays.asList("--serial", "--carplay"));
        assertTrue(!BootStats.takeCarPlay(args2), "carplay as option value ignored");
        assertEq(Arrays.asList("--serial", "--carplay"), args2, "value untouched");

        List<String> args3 = new ArrayList<>(Arrays.asList("--carplay-bluetooth", "/sbin/launchd", "--carplay"));
        assertTrue(!BootStats.takeCarPlay(args3), "post-program --carplay rejected");
        assertTrue(!BootStats.takeCarPlayBluetooth(args3), "post-program stops takeCarPlayBluetooth too");

        List<String> args4 = new ArrayList<>(Arrays.asList("--carplay-bluetooth", "--packages"));
        assertTrue(BootStats.takeCarPlayBluetooth(args4), "takeCarPlayBluetooth removes flag");
        assertEq(Collections.singletonList("--packages"), args4, "packages preserved");

        assertTrue(CarPlayRoute.ipv4("192.168.43.1") != null, "valid unicast ipv4");
        assertTrue(CarPlayRoute.ipv4("127.0.0.1") == null, "loopback rejected");
        assertTrue(CarPlayRoute.ipv4("224.0.0.1") == null, "multicast rejected");
        assertTrue(CarPlayRoute.ipv4("192.168.01.1") == null, "leading zero rejected");
        assertTrue(CarPlayRoute.ipv4("bad.host") == null, "hostname rejected");
        assertTrue(CarPlayRoute.onLink(CarPlayRoute.ipv4("192.168.43.2"), 24, CarPlayRoute.ipv4("192.168.43.1")), "same /24 onLink");
        assertTrue(!CarPlayRoute.onLink(CarPlayRoute.ipv4("192.168.44.2"), 24, CarPlayRoute.ipv4("192.168.43.1")), "different /24 offLink");

        // BluetoothHandoff: iAP2 link packet wrapping CarPlayStartSession (0x4301) with Wi-Fi group + endpoint port
        final String[] got = new String[4];
        BluetoothHandoff handoff = new BluetoothHandoff((ssid, pass, host, port) -> {
            got[0] = ssid;
            got[1] = pass;
            got[2] = host;
            got[3] = Integer.toString(port);
        });
        handoff.accept(buildCarPlayStartSessionPacket("CarAP", "pass1234", "172.20.10.1", 5000));
        assertEq("CarAP", got[0], "handoff ssid");
        assertEq("pass1234", got[1], "handoff passphrase");
        assertEq("172.20.10.1", got[2], "handoff host");
        assertEq("5000", got[3], "handoff port");
    }

    private static byte[] buildIapParam(int type, byte[] val) {
        ByteBuffer b = ByteBuffer.allocate(4 + val.length);
        b.putShort((short) (4 + val.length));
        b.putShort((short) type);
        b.put(val);
        return b.array();
    }

    private static byte[] buildIapCStringParam(int type, String text) {
        byte[] utf8 = (text + "\0").getBytes(StandardCharsets.UTF_8);
        return buildIapParam(type, utf8);
    }

    private static byte[] buildCarPlayStartSessionPacket(String ssid, String pass, String host, int port) {
        ByteArrayOutputStream group = new ByteArrayOutputStream();
        try {
            group.write(buildIapCStringParam(0, ssid));
            group.write(buildIapCStringParam(1, pass));
            group.write(buildIapCStringParam(3, host));
            group.write(buildIapParam(4, new byte[]{2}));
            byte[] wifiGroup = buildIapParam(1, group.toByteArray());
            byte[] portParam = buildIapParam(2, new byte[]{0, 0, (byte) (port >> 8), (byte) port});
            int msgLen = 6 + wifiGroup.length + portParam.length;
            ByteArrayOutputStream msg = new ByteArrayOutputStream();
            msg.write(new byte[]{0x40, 0x40, (byte) (msgLen >> 8), (byte) msgLen, 0x43, 0x01});
            msg.write(wifiGroup);
            msg.write(portParam);
            byte[] payload = msg.toByteArray();
            int pktLen = 9 + payload.length + 1;
            byte[] hdr = new byte[]{(byte) 0xff, 0x5a, (byte) (pktLen >> 8), (byte) pktLen, 0, 0, 0, 1, 0};
            int hsum = 0;
            for (int i = 0; i < 8; i++) hsum += hdr[i];
            hdr[8] = (byte) (-hsum);
            int psum = 0;
            for (byte v : payload) psum += v;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            out.write(hdr);
            out.write(payload);
            out.write((byte) (-psum));
            return out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static java.util.Map<String, String> readZipEntries(byte[] zipBytes) throws IOException {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] b = new byte[1024];
                int n;
                while ((n = zis.read(b)) > 0) out.write(b, 0, n);
                map.put(e.getName(), out.toString("UTF-8"));
            }
        }
        return map;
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

    private static void testUpstreamC7d081bfSync() throws Exception {
        // 1. AudioCatchUp (#4459): crossfade PCM discontinuities across all rates/channels/bits
        for (int rate : new int[]{8000, 44100, 48000, 192000}) {
            for (int channels : new int[]{1, 2}) {
                for (int bits : new int[]{16, 32}) {
                    for (boolean silent : new boolean[]{false, true}) {
                        int frame = channels * bits / 8;
                        int fade = rate / 500, skip = rate / 10;
                        byte[] buf = new byte[rate / 100 * frame];
                        AudioCatchUp join = new AudioCatchUp(rate, channels, bits, buf);
                        ByteBuffer data = ByteBuffer.allocate((skip + fade + 1) * frame).order(ByteOrder.LITTLE_ENDIAN);
                        for (int i = 0; i < skip + fade; i++) {
                            for (int ch = 0; ch < channels; ch++) {
                                int sign = (i < skip ? -1 : 1) * (ch == 0 ? 1 : -1);
                                if (bits == 32) data.putFloat(sign);
                                else data.putShort((short) (sign * 32000));
                            }
                        }
                        java.io.DataInputStream in = new java.io.DataInputStream(
                                new java.io.ByteArrayInputStream(data.array()));
                        int n = join.readJoin(in, in.available(), (long) skip * frame);
                        assertEq(fade * frame, n, "AudioCatchUp bytes");
                        assertEq(frame, in.available(), "AudioCatchUp remainder");
                        join.blend(n, silent);
                        ByteBuffer out = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN);
                        for (int i = 0; i < fade; i++) {
                            for (int ch = 0; ch < channels; ch++) {
                                double value = bits == 32 ? out.getFloat() : out.getShort() / 32000.0;
                                double w = (i + 1.0) / (fade + 1);
                                double expected = silent ? w : 2 * w - 1;
                                assertTrue(Math.abs(value - (ch == 0 ? expected : -expected)) < 0.00002,
                                        "AudioCatchUp sample " + rate + "/" + channels + "/" + bits);
                            }
                        }
                        for (int available = 0; available < 8 * frame; available++) {
                            in = new java.io.DataInputStream(
                                    new java.io.ByteArrayInputStream(data.array(), 0, available));
                            n = join.readJoin(in, available, Long.MAX_VALUE);
                            assertEq(available / frame / 2 * frame, n, "AudioCatchUp short bytes");
                            assertEq(available % frame, in.available(), "AudioCatchUp short remainder");
                        }
                    }
                }
            }
        }

        // 2. RichTapWorker (#4359): guard vendor executor thread without swallowing OOM
        java.util.Queue<Throwable> fatal = new java.util.concurrent.ConcurrentLinkedQueue<>();
        Thread.UncaughtExceptionHandler prevHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> fatal.add(e));
        try {
            // Working executor
            java.util.concurrent.ExecutorService okExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = java.util.concurrent.Executors.defaultThreadFactory().newThread(r);
                t.setDaemon(true);
                return t;
            });
            java.util.concurrent.atomic.AtomicInteger okRan = new java.util.concurrent.atomic.AtomicInteger();
            RichTapWorker okGuard = new RichTapWorker(okExec, e -> { throw new AssertionError(e); });
            for (int i = 0; i < 3; i++) {
                okGuard.arm();
                okExec.execute(okRan::incrementAndGet);
            }
            okExec.shutdown();
            assertTrue(okExec.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS), "okExec done");
            assertEq(3, okRan.get(), "okExec count");
            assertTrue(!okGuard.failed() && fatal.isEmpty(), "okExec clean");

            // Failing RuntimeException caught + single report + queued behind failure
            java.util.List<Thread> failThreads = new ArrayList<>();
            java.util.concurrent.ExecutorService failExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = java.util.concurrent.Executors.defaultThreadFactory().newThread(r);
                t.setDaemon(true);
                synchronized (failThreads) { failThreads.add(t); }
                return t;
            });
            java.util.concurrent.atomic.AtomicInteger reports = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.CountDownLatch gate = new java.util.concurrent.CountDownLatch(1);
            RichTapWorker failGuard = new RichTapWorker(failExec, e -> reports.incrementAndGet());
            failExec.execute(() -> {
                try { gate.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
            });
            for (int i = 0; i < 3; i++) {
                failGuard.arm();
                failExec.execute(() -> { throw new NullPointerException("vibrator service"); });
            }
            gate.countDown();
            failExec.shutdown();
            assertTrue(failExec.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS), "failExec done");
            for (Thread t : failThreads) t.join();
            assertTrue(failGuard.failed(), "failGuard marked failed");
            assertEq(1, reports.get(), "failGuard single report");
            assertTrue(fatal.isEmpty(), "RuntimeException must not reach default handler");

            // OutOfMemoryError is NOT swallowed
            java.util.List<Thread> oomThreads = new ArrayList<>();
            java.util.concurrent.ExecutorService oomExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = java.util.concurrent.Executors.defaultThreadFactory().newThread(r);
                t.setDaemon(true);
                synchronized (oomThreads) { oomThreads.add(t); }
                return t;
            });
            RichTapWorker oomGuard = new RichTapWorker(oomExec, e -> { throw new AssertionError(e); });
            Error oom = new OutOfMemoryError("test oom");
            oomGuard.arm();
            oomExec.execute(() -> { throw oom; });
            oomExec.shutdown();
            assertTrue(oomExec.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS), "oomExec done");
            for (Thread t : oomThreads) t.join();
            assertTrue(!oomGuard.failed(), "OOM must not flip failed");
            assertTrue(fatal.contains(oom), "OOM must reach default handler");
            fatal.clear();

            // Null worker
            RichTapWorker nullGuard = new RichTapWorker(null, e -> { throw new AssertionError(e); });
            nullGuard.arm();
            assertTrue(!nullGuard.failed(), "null worker not failed");
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(prevHandler);
        }

        // 3. PhoneDisplay.IPHONE_14 (#4112): fixed 390x844 layout even on tall panels
        PhoneDisplay fixed = new PhoneDisplay(PhoneDisplay.IPHONE_14, 3, false, 1080, 2400);
        assertEq(PhoneDisplay.IPHONE_14, fixed.requestedWidth, "IPHONE_14 requestedWidth");
        assertEq(390, fixed.points, "IPHONE_14 points");
        assertTrue(fixed.standard(), "IPHONE_14 standard 1170x2532");
        assertEq("1170x2532@3", fixed.spec(), "IPHONE_14 3x spec");
        assertTrue(fixed.effective(Collections.emptyList()) == null, "IPHONE_14 default effective null");
        PhoneDisplay saver = new PhoneDisplay(PhoneDisplay.IPHONE_14, PhoneDisplay.AUTO, true, 1080, 2400);
        assertEq("780x1688@2", saver.spec(), "IPHONE_14 auto+saving spec");
        assertEq("1170x2598@3",
                fixed.effective(Arrays.asList("--phone-display", "1170x2598@3")).spec(),
                "IPHONE_14 explicit override");

        // 4. Setup.phantomComputerOnly (#4396): Android 12/12L only
        assertTrue(Setup.phantomComputerOnly(31), "phantomComputerOnly(31)");
        assertTrue(Setup.phantomComputerOnly(32), "phantomComputerOnly(32)");
        for (int sdk : new int[]{30, 33, 34, 35, 36, 37}) {
            assertTrue(!Setup.phantomComputerOnly(sdk), "phantomComputerOnly(" + sdk + ") must be false");
        }

        // 5. AudioIdlePolicy mid-hold deadline recalculation on foreground/background switch
        AudioIdlePolicy idle = new AudioIdlePolicy();
        idle.beginHold(1000L);
        assertTrue(idle.shouldKeepHolding(1099L) && !idle.shouldKeepHolding(1100L), "fg hold window");
        idle.setBackground(true);
        assertTrue(idle.shouldKeepHolding(2999L) && !idle.shouldKeepHolding(3000L), "bg mid-hold extend");
        idle.setBackground(false);
        assertTrue(idle.shouldKeepHolding(1099L) && !idle.shouldKeepHolding(1100L), "fg mid-hold shrink");
    }

    private static void testUpstreamBa0340b2Sync() {
        // 1. ExitReport.storedFailure (#4333): legacy expected exits (143) are hidden; 0 means launch failure.
        assertTrue(ExitReport.storedFailure(0), "storedFailure(0) launch failure");
        assertTrue(!ExitReport.storedFailure(143), "storedFailure(143) normal shutdown hidden");
        assertTrue(ExitReport.storedFailure(1), "storedFailure(1) failure");
        assertTrue(ExitReport.storedFailure(137), "storedFailure(137) killed");

        // 2. MotionAxes.isExactIdentityQuaternion (#4242)
        assertTrue(MotionAxes.isExactIdentityQuaternion(new float[]{1f, 0f, 0f, 0f}), "identity +1");
        assertTrue(MotionAxes.isExactIdentityQuaternion(new float[]{-1f, 0f, 0f, 0f}), "identity -1");
        assertTrue(!MotionAxes.isExactIdentityQuaternion(new float[]{0.99f, 0.1f, 0f, 0f}), "non-identity");
        assertTrue(!MotionAxes.isExactIdentityQuaternion(new float[]{0f, 0f, 0f, 1f}), "wrong order");
        assertTrue(!MotionAxes.isExactIdentityQuaternion(null), "null quaternion");
        assertTrue(!MotionAxes.isExactIdentityQuaternion(new float[]{1f, 0f, 0f}), "short quaternion");

        // 3. PhoneDisplay Immersive (#4498): >21:9 extends up to 22.5:9 when fillTall=true; IPHONE_14 stays 390x844.
        PhoneDisplay tallOff = new PhoneDisplay(390, 3, false, 1080, 2640, false);
        assertEq(844, tallOff.heightPoints, "22:9 without immersive falls back to 844");
        PhoneDisplay tallOn = new PhoneDisplay(390, 3, false, 1080, 2640, true);
        assertTrue(tallOn.heightPoints > 900 && tallOn.heightPoints <= PhoneDisplay.maxHeight(390),
                "22:9 with immersive extends heightPoints");
        PhoneDisplay ultraTall = new PhoneDisplay(390, 3, false, 1080, 2800, true);
        assertEq(2 * Math.round(390 * PhoneDisplay.TALL_MAX / 2f), ultraTall.heightPoints,
                ">22.5:9 capped at 22.5:9");
        PhoneDisplay i14Immersive = new PhoneDisplay(PhoneDisplay.IPHONE_14, 3, false, 1080, 2640, true);
        assertEq(844, i14Immersive.heightPoints, "IPHONE_14 stays 844 with immersive");
        assertTrue(PhoneDisplay.parse("1080x2700@3") != null, "parse accepts 22.5:9 (360x900@3)");
        assertTrue(PhoneDisplay.parse("1080x2706@3") == null, "parse rejects >22.5:9");
    }

    private static byte[] bplistObj(int marker, byte[] body) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(marker);
        out.write(body);
        return out.toByteArray();
    }

    private static byte[] bplistExtInt(long value) {
        return new byte[]{
            0x13,
            (byte) (value >>> 56), (byte) (value >>> 48), (byte) (value >>> 40), (byte) (value >>> 32),
            (byte) (value >>> 24), (byte) (value >>> 16), (byte) (value >>> 8), (byte) value
        };
    }

    private static byte[] buildBplist(List<byte[]> objects, int top) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write("bplist00".getBytes(StandardCharsets.US_ASCII));
        int[] offsets = new int[objects.size()];
        for (int i = 0; i < objects.size(); i++) {
            offsets[i] = out.size();
            out.write(objects.get(i));
        }
        int table = out.size();
        for (int off : offsets) {
            out.write((off >>> 8) & 0xff);
            out.write(off & 0xff);
        }
        ByteBuffer trailer = ByteBuffer.allocate(32);
        trailer.position(6);
        trailer.put((byte) 2).put((byte) 1);
        trailer.putLong(objects.size()).putLong(top).putLong(table);
        out.write(trailer.array());
        return out.toByteArray();
    }

    private static void testIpaPayloadPr4680() throws Exception {
        Path home = Files.createTempDirectory("ipapayload-4680");
        try {
            // 1. Valid UTF-16BE bplist00 Info.plist passes.
            Path ok = home.resolve("ok");
            Path okApp = ok.resolve("Payload/Reader.app");
            Files.createDirectories(okApp);
            List<byte[]> okObjs = Arrays.asList(
                new byte[]{(byte) 0xd2, 1, 2, 3, 4},
                bplistObj(0x50 | 0x0f, new byte[]{0x10, 18, 'C', 'F', 'B', 'u', 'n', 'd', 'l', 'e', 'I', 'd', 'e', 'n', 't', 'i', 'f', 'i', 'e', 'r'}),
                bplistObj(0x50 | 0x0f, new byte[]{0x10, 16, 'C', 'F', 'B', 'u', 'n', 'd', 'l', 'e', 'E', 'x', 'e', 'c', 'u', 't', 'a', 'b', 'l', 'e'}),
                bplistObj(0x60 | 0x0f, new byte[]{0x10, 18, 0,'c',0,'o',0,'m',0,'.',0,'e',0,'x',0,'a',0,'m',0,'p',0,'l',0,'e',0,'.',0,'r',0,'e',0,'a',0,'d',0,'e',0,'r'}),
                bplistObj(0x60 | 0x0f, new byte[]{0x10, 6, 0,'R',0,'e',0,'a',0,'d',0,'e',0,'r'})
            );
            // Fix CFBundleExecutable length byte (18 chars, not 16)
            okObjs.set(2, bplistObj(0x50 | 0x0f, new byte[]{0x10, 18, 'C', 'F', 'B', 'u', 'n', 'd', 'l', 'e', 'E', 'x', 'e', 'c', 'u', 't', 'a', 'b', 'l', 'e'}));
            Files.write(okApp.resolve("Info.plist"), buildBplist(okObjs, 0));
            Files.writeString(okApp.resolve("Reader"), "Mach-O");
            assertEq(null, IpaPayload.check(ok.toFile()), "#4680 valid UTF-16BE bplist00");

            // 2. CFBundleExecutable containing NUL (in bplist00) is rejected.
            Path nul = home.resolve("nul-exe");
            Path nulApp = nul.resolve("Payload/Reader.app");
            Files.createDirectories(nulApp);
            List<byte[]> nulObjs = Arrays.asList(
                new byte[]{(byte) 0xd2, 1, 2, 3, 4},
                bplistObj(0x50 | 0x0f, new byte[]{0x10, 18, 'C', 'F', 'B', 'u', 'n', 'd', 'l', 'e', 'I', 'd', 'e', 'n', 't', 'i', 'f', 'i', 'e', 'r'}),
                bplistObj(0x50 | 0x0f, new byte[]{0x10, 18, 'C', 'F', 'B', 'u', 'n', 'd', 'l', 'e', 'E', 'x', 'e', 'c', 'u', 't', 'a', 'b', 'l', 'e'}),
                bplistObj(0x50 | 0x0f, new byte[]{0x10, 18, 'c', 'o', 'm', '.', 'e', 'x', 'a', 'm', 'p', 'l', 'e', '.', 'r', 'e', 'a', 'd', 'e', 'r'}),
                bplistObj(0x5b, new byte[]{'R', 'e', 'a', 'd', 'e', 'r', 0, 'E', 'v', 'i', 'l'})
            );
            Files.write(nulApp.resolve("Info.plist"), buildBplist(nulObjs, 0));
            Files.writeString(nulApp.resolve("Reader"), "Mach-O");
            assertEq(IpaPayload.NO_NAMES, IpaPayload.check(nul.toFile()), "#4680 NUL executable rejected");

            // 3. UTF-16BE length 0x4000_0000_0000_0001 overflow rejected.
            Path ovf = home.resolve("ovf");
            Path ovfApp = ovf.resolve("Payload/Reader.app");
            Files.createDirectories(ovfApp);
            byte[] badStr = new byte[10];
            badStr[0] = 0x6f;
            System.arraycopy(bplistExtInt(0x4000_0000_0000_0001L), 0, badStr, 1, 9);
            Files.write(ovfApp.resolve("Info.plist"), buildBplist(Arrays.asList(
                new byte[]{(byte) 0xd1, 1, 2},
                bplistObj(0x51, new byte[]{'k'}),
                badStr
            ), 0));
            Files.writeString(ovfApp.resolve("Reader"), "Mach-O");
            assertEq(IpaPayload.BAD_INFO, IpaPayload.check(ovf.toFile()), "#4680 UTF-16BE length overflow rejected");

            // 4. Dictionary refs spilling past offset table start rejected.
            Path spill = home.resolve("spill");
            Path spillApp = spill.resolve("Payload/Reader.app");
            Files.createDirectories(spillApp);
            Files.write(spillApp.resolve("Info.plist"), buildBplist(Arrays.asList(
                new byte[]{(byte) 0xd2, 1, 1, 1, 1},
                bplistObj(0x51, new byte[]{'a'})
            ), 0));
            // Corrupt dict count at offset 8 from 0xd2 (2) to 0xd5 (5) so refs spill into offset table.
            byte[] rawSpill = Files.readAllBytes(spillApp.resolve("Info.plist"));
            rawSpill[8] = (byte) 0xd5;
            Files.write(spillApp.resolve("Info.plist"), rawSpill);
            Files.writeString(spillApp.resolve("Reader"), "Mach-O");
            assertEq(IpaPayload.BAD_INFO, IpaPayload.check(spill.toFile()), "#4680 dict ref spill rejected");
        } finally {
            deleteRec(home);
        }
    }

    private static void testDevBridgeLanIpSelection() {
        assertEq("192.168.31.42", DevBridgeServer.selectLanIpv4(Arrays.asList(
                new DevBridgeServer.IfaceAddr("rmnet_data0", "10.88.1.2"),
                new DevBridgeServer.IfaceAddr("tun0", "198.18.0.1"),
                new DevBridgeServer.IfaceAddr("wlan0", "192.168.31.42")
        )), "prefers wlan0 over cellular and VPN");

        assertEq(null, DevBridgeServer.selectLanIpv4(Arrays.asList(
                new DevBridgeServer.IfaceAddr("rmnet_data0", "10.88.1.2"),
                new DevBridgeServer.IfaceAddr("ccmni0", "10.10.10.2"),
                new DevBridgeServer.IfaceAddr("tun0", "198.18.0.1"),
                new DevBridgeServer.IfaceAddr("lo", "127.0.0.1")
        )), "returns null when only cellular, VPN, or loopback exist");

        assertEq("192.168.43.1", DevBridgeServer.selectLanIpv4(Arrays.asList(
                new DevBridgeServer.IfaceAddr("rmnet_data1", "10.20.30.40"),
                new DevBridgeServer.IfaceAddr("ap0", "192.168.43.1")
        )), "selects hotspot ap0 over cellular");

        assertEq("192.168.1.10", DevBridgeServer.selectLanIpv4(Collections.singletonList(
                new DevBridgeServer.IfaceAddr("eth0", "192.168.1.10")
        )), "selects eth0 LAN address");
    }

    private static void testSetupInitialStepPhantomRouting() {
        assertEq("BACKGROUND",
                Setup.resolveInitialStepName(null, false, true, Setup.Phantom.ON, true, null),
                "installed + phantom ON + leftover firmware goes to BACKGROUND");
        assertEq("BACKGROUND",
                Setup.resolveInitialStepName(null, false, true, Setup.Phantom.ON, false, "FIRST_BOOT"),
                "installed + phantom ON overrides persisted FIRST_BOOT");
        assertEq("FIRMWARE",
                Setup.resolveInitialStepName(null, true, false, Setup.Phantom.ON, false, null),
                "active download/install goes to FIRMWARE");
        assertEq("FIRMWARE",
                Setup.resolveInitialStepName(null, false, false, Setup.Phantom.OFF, true, null),
                "uninstalled + downloaded files goes to FIRMWARE");
        assertEq("WELCOME",
                Setup.resolveInitialStepName(null, false, true, Setup.Phantom.OFF, true, null),
                "installed + phantom OFF ignores leftover files");
        assertEq("GPU",
                Setup.resolveInitialStepName("GPU", true, true, Setup.Phantom.ON, true, "FIRST_BOOT"),
                "saved instance bundle step wins");
    }

    private static void testRecordLogAndSparseLogEnds() throws Exception {
        Path tmp = Files.createTempDirectory("ipabox-record-log-test-");
        try {
            // 1. RecordLog.programs(bundleDir): main executable + sorted .appex, deduped, comma filtered.
            Path appDir = tmp.resolve("Sample.app");
            Path plugIns = appDir.resolve("PlugIns");
            Path extensions = appDir.resolve("Extensions");
            Path widget = plugIns.resolve("Widget.appex");
            Path dup = plugIns.resolve("DupRunner.appex");
            Path badComma = extensions.resolve("Bad,Name.appex");
            Files.createDirectories(widget);
            Files.createDirectories(dup);
            Files.createDirectories(badComma);
            String plistTemplate = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<plist version=\"1.0\"><dict>"
                    + "<key>CFBundleExecutable</key><string>%s</string>"
                    + "</dict></plist>";
            Files.writeString(appDir.resolve("Info.plist"), String.format(plistTemplate, "Runner"));
            Files.writeString(widget.resolve("Info.plist"), String.format(plistTemplate, "WidgetExt"));
            Files.writeString(dup.resolve("Info.plist"), String.format(plistTemplate, "Runner"));
            Files.writeString(badComma.resolve("Info.plist"), String.format(plistTemplate, "Bad,Name"));
            assertEq("Runner,WidgetExt", RecordLog.programs(appDir.toFile()),
                    "RecordLog.programs collects main + extensions, deduplicates and filters commas");

            // 2. LogShare.ends with large file (> head + tail): keeps head, omission marker, aligned tail.
            Path bigLog = tmp.resolve("big.log");
            String headPart = "HEAD_START_0123456789_ABCDEFGHI\n"; // 32 bytes
            String midPart = "MIDDLE_DROPPED_LINE_1\nMIDDLE_DROPPED_LINE_2\nMIDDLE_DROPPED_LINE_3\n";
            String tailPart = "TAIL_AAA_111111\nTAIL_BBB_222222\n"; // 32 bytes
            String content = headPart + midPart + tailPart;
            Files.write(bigLog, content.getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream bigZosBytes = new ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bigZosBytes)) {
                LogShare.ends(zos, "ikernel.log", bigLog.toFile(), 32L, 32L);
            }
            String extractedBig = readSingleZipEntry(bigZosBytes.toByteArray(), "ikernel.log");
            assertTrue(extractedBig.startsWith(headPart), "LogShare.ends keeps head bytes");
            assertTrue(extractedBig.contains("bytes are left out here"), "LogShare.ends writes omission marker");
            assertTrue(extractedBig.endsWith(tailPart), "LogShare.ends keeps aligned tail lines");
            assertTrue(!extractedBig.contains("MIDDLE_DROPPED_LINE_1"), "LogShare.ends omits middle content");

            // 3. LogShare.ends with small file (<= head + tail): archived verbatim without omission marker.
            Path smallLog = tmp.resolve("small.log");
            String smallContent = "LINE_1\nLINE_2\n";
            Files.write(smallLog, smallContent.getBytes(StandardCharsets.UTF_8));
            ByteArrayOutputStream smallZosBytes = new ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(smallZosBytes)) {
                LogShare.ends(zos, "ikernel.log", smallLog.toFile(), 32L, 32L);
            }
            String extractedSmall = readSingleZipEntry(smallZosBytes.toByteArray(), "ikernel.log");
            assertEq(smallContent, extractedSmall, "LogShare.ends keeps small files verbatim");
        } finally {
            deleteRec(tmp);
        }
    }

    private static void testAdaptiveLayout() {
        assertTrue(!AdaptiveLayout.shouldUseSideNav(390, 844), "phone portrait uses bottom bar");
        assertTrue(!AdaptiveLayout.shouldUseSideNav(760, 1130), "tablet portrait uses bottom bar");
        assertTrue(AdaptiveLayout.shouldUseSideNav(1130, 760), "OnePlus Pad 2 Pro landscape uses sidebar");
        assertTrue(AdaptiveLayout.shouldUseSideNav(800, 600), "compact tablet landscape uses sidebar");
        assertTrue(!AdaptiveLayout.shouldUseSideNav(560, 800), "tablet split-screen uses bottom bar");

        assertEq(4, AdaptiveLayout.adaptiveGridColumns(4, 390), "phone grid unchanged");
        assertEq(8, AdaptiveLayout.adaptiveGridColumns(4, 906), "tablet landscape 4-col expands to 8");
        assertEq(6, AdaptiveLayout.adaptiveGridColumns(3, 906), "tablet landscape 3-col expands to 6");
        assertEq(8, AdaptiveLayout.adaptiveGridColumns(5, 1200), "wide screen capped at 8 columns");
    }

    private static void testClipboardLinkProtocol() {
        assertEq("cbf29ce484222325", ClipboardLink.formatHex64(ClipboardLink.fnv1a64(new byte[0])),
                "FNV-1a-64 empty vector");
        assertEq("a430d84680aabd0b", ClipboardLink.formatHex64(
                ClipboardLink.fnv1a64("hello".getBytes(StandardCharsets.UTF_8))),
                "FNV-1a-64 hello vector");

        String sample = "https://github.com/wkbin/IpaBox\n剪贴板互通测试 ✓";
        byte[] pkt = ClipboardLink.encodePacket(sample);
        assertTrue(pkt != null, "encodePacket produces bytes");
        ClipboardLink.Packet decoded = ClipboardLink.decodePacket(pkt);
        assertTrue(decoded != null, "decodePacket parses encoded packet");
        assertEq(sample, decoded.text, "clipboard UTF-8 round-trip");
        assertEq(ClipboardLink.fnv1a64(sample.getBytes(StandardCharsets.UTF_8)), decoded.hash,
                "decoded hash matches UTF-8 payload");

        assertEq(null, ClipboardLink.encodePacket(""), "empty text rejected");
        assertEq(null, ClipboardLink.encodePacket("a".repeat(ClipboardLink.MAX_BYTES + 1)),
                "oversized payload rejected");
        assertEq(null, ClipboardLink.decodePacket("badheader\nhi".getBytes(StandardCharsets.UTF_8)),
                "malformed header rejected");
        assertEq(null, ClipboardLink.decodePacket("0123456789abcdef\n".getBytes(StandardCharsets.UTF_8)),
                "empty body rejected");
    }

    private static void testUpstreamV0141Sync() {
        // #5894: near-square rectangle cutout in top edge is a drop; deep rectangle (>1.75x width) is a window.
        // 1080x2400 panel, 1080x2400@3 (360x800 pt), point=3px:
        // Drop: 90x120 (ratio 1.33 <= 1.75) -> cameraTop=120-90=30, cameraBottom=120, centre=75px=25.00pt, size=30pt.
        String dropOk = PhoneDisplay.cameraHole(1080, 2400, 3, 0, 0, 1080, 2400, 495, 0, 585, 120, true);
        assertEq("25.00,30.00,30.00", dropOk, "#5894 90x120 rectangle treated as drop");
        // 116x140 (ratio 1.21 <= 1.75) on a 1440x3200 panel displaying 1080x2400@3 (point=4px) -> 29pt wide, centre=(24+140)/2/4=20.50pt.
        String drop116 = PhoneDisplay.cameraHole(1080, 2400, 3, 0, 0, 1440, 3200, 662, 0, 778, 140, true);
        assertEq("20.50,29.00,29.00", drop116, "#5894 116x140 near-square rectangle treated as drop");
        // Deep window: 68x144 (ratio 2.12 > 1.75) -> cameraTop=(144-68)/2=38, centre=72px=24.00pt.
        String windowOk = PhoneDisplay.cameraHole(1080, 2400, 3, 0, 0, 1080, 2400, 506, 0, 574, 144, true);
        assertEq("24.00,22.67,22.67", windowOk, "#5894 68x144 rectangle treated as window");

        // #5644: cap allowed refresh rate above 120 Hz to max(120, active).
        assertEq(120f, GpuHost.capHighRefreshAbove120(144f, 60f), "#5644 144Hz @ 60 active -> 120");
        assertEq(120f, GpuHost.capHighRefreshAbove120(144f, 120f), "#5644 144Hz @ 120 active -> 120");
        assertEq(144f, GpuHost.capHighRefreshAbove120(144f, 144f), "#5644 144Hz @ 144 active -> 144");
        assertEq(144f, GpuHost.capHighRefreshAbove120(165f, 144f), "#5644 165Hz @ 144 active -> 144");
        assertEq(120f, GpuHost.capHighRefreshAbove120(120f, 60f), "#5644 120Hz @ 60 active -> 120");
        assertEq(90f, GpuHost.capHighRefreshAbove120(90f, 60f), "#5644 90Hz @ 60 active -> 90");

        // #5876: require at least 6 GB RAM (unreadable/0 stays allowed).
        assertEq(0, DeviceTier.soldMemoryGb(0L), "#5876 0 bytes -> 0");
        assertEq(4, DeviceTier.soldMemoryGb((3900L << 20)), "#5876 3.8 GiB -> 4 GB");
        assertEq(6, DeviceTier.soldMemoryGb((5800L << 20)), "#5876 5.6 GiB -> 6 GB");
        assertEq(8, DeviceTier.soldMemoryGb((7600L << 20)), "#5876 7.4 GiB -> 8 GB");
        assertTrue(DeviceTier.memorySupported(0L), "#5876 unknown RAM allowed");
        assertTrue(!DeviceTier.memorySupported(3900L << 20), "#5876 4 GB rejected");
        assertTrue(DeviceTier.memorySupported(5800L << 20), "#5876 6 GB supported");
        assertTrue(DeviceTier.memorySupported(7600L << 20), "#5876 8 GB supported");
    }

    private static void testUpstream61eae4bfSync() throws Exception {
        // #5766: BootWait.logMarker finds marker past 64 KiB and spanning the 64 KiB boundary.
        Path logTmp = Files.createTempDirectory("ipabox-logmarker-");
        try {
            java.io.File logFile = logTmp.resolve("gpu.log").toFile();
            String marker = "GPU_READY_MARKER";
            byte[] pad = new byte[65536 - 6];
            Arrays.fill(pad, (byte) 'x');
            Files.write(logFile.toPath(), pad);
            java.util.function.BooleanSupplier before = BootWait.logMarker(logFile, 0L, marker);
            assertTrue(!before.getAsBoolean(), "#5766 false before marker");
            byte[] tail = new byte[pad.length + marker.length()];
            System.arraycopy(pad, 0, tail, 0, pad.length);
            System.arraycopy(marker.getBytes(StandardCharsets.ISO_8859_1), 0, tail, pad.length, marker.length());
            Files.write(logFile.toPath(), tail);
            java.util.function.BooleanSupplier watch = BootWait.logMarker(logFile, 0L, marker);
            assertTrue(!watch.getAsBoolean(), "#5766 first 64 KiB chunk ends mid-marker");
            assertTrue(watch.getAsBoolean(), "#5766 second chunk matches marker across 64 KiB boundary");
            java.util.function.BooleanSupplier past = BootWait.logMarker(logFile, logFile.length(), marker);
            assertTrue(!past.getAsBoolean(), "#5766 false when from is past marker");
        } finally {
            deleteRec(logTmp);
        }

        // #5201: Locales.iosLang normalizes legacy Java language codes.
        assertEq("he", Locales.iosLang(new java.util.Locale("iw", "IL")), "#5201 iw->he");
        assertEq("yi", Locales.iosLang(new java.util.Locale("ji")), "#5201 ji->yi");
        assertEq("id", Locales.iosLang(new java.util.Locale("in", "ID")), "#5201 in->id");
        assertEq("en", Locales.iosLang(new java.util.Locale("en", "US")), "#5201 en preserved");
        assertEq("zh", Locales.iosLang(new java.util.Locale("zh", "CN")), "#5201 zh preserved");

        // #5742: LocationLink accuracy, altitude, and vertical accuracy filtering.
        assertTrue(!LocationLink.isValidAccuracy(false, 10f), "#5742 !hasAccuracy");
        assertTrue(!LocationLink.isValidAccuracy(true, 0f), "#5742 0 accuracy");
        assertTrue(!LocationLink.isValidAccuracy(true, -5f), "#5742 negative accuracy");
        assertTrue(!LocationLink.isValidAccuracy(true, Float.NaN), "#5742 NaN accuracy");
        assertTrue(!LocationLink.isValidAccuracy(true, Float.POSITIVE_INFINITY), "#5742 Inf accuracy");
        assertTrue(LocationLink.isValidAccuracy(true, 12.5f), "#5742 valid accuracy");
        assertTrue(Float.isNaN(LocationLink.filterAltitude(false, 100.0)), "#5742 !hasAltitude -> NaN");
        assertTrue(Float.isNaN(LocationLink.filterAltitude(true, Double.NaN)), "#5742 NaN altitude -> NaN");
        assertTrue(Float.isNaN(LocationLink.filterAltitude(true, Double.POSITIVE_INFINITY)), "#5742 Inf altitude -> NaN");
        assertEq(42.5f, LocationLink.filterAltitude(true, 42.5), "#5742 finite altitude");
        assertEq(-1f, LocationLink.filterVerticalAccuracy(false, 5f), "#5742 !hasVertAcc -> -1");
        assertEq(-1f, LocationLink.filterVerticalAccuracy(true, -0.5f), "#5742 neg vertAcc -> -1");
        assertEq(-1f, LocationLink.filterVerticalAccuracy(true, Float.NaN), "#5742 NaN vertAcc -> -1");
        assertEq(0f, LocationLink.filterVerticalAccuracy(true, 0f), "#5742 zero vertAcc kept");
        assertEq(3.5f, LocationLink.filterVerticalAccuracy(true, 3.5f), "#5742 valid vertAcc kept");

        // #5646: LogShare.tail propagates ZipOutputStream write failure; missing source stays safe.
        Path tailTmp = Files.createTempDirectory("ipabox-logtail-");
        try {
            java.io.File src = tailTmp.resolve("src.log").toFile();
            Files.writeString(src.toPath(), "hello log line\n");
            java.io.OutputStream failingOut = new java.io.OutputStream() {
                @Override public void write(int b) throws IOException { throw new IOException("disk full"); }
                @Override public void write(byte[] b, int off, int len) throws IOException { throw new IOException("disk full"); }
            };
            boolean propagated = false;
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(failingOut)) {
                LogShare.tail(zos, "src.log", src, 1024L);
            } catch (IOException expected) {
                propagated = true;
            }
            assertTrue(propagated, "#5646 ZipOutputStream write failure propagated");

            ByteArrayOutputStream okBuf = new ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(okBuf)) {
                LogShare.tail(zos, "missing.log", tailTmp.resolve("missing.log").toFile(), 1024L);
            }
            assertTrue(okBuf.size() > 0, "#5646 missing source does not throw");
        } finally {
            deleteRec(tailTmp);
        }

        // #5496: OrientationLockSyncState boot restore window re-pushes lock unless onUserPress ran.
        OrientationLockSyncState s1 = new OrientationLockSyncState(false, true);
        OrientationLockSyncState.Decision home1 = s1.onHomeReady(true, 1000L);
        assertTrue(home1.shouldPush && home1.pushLocked, "#5496 home ready pushes initial lock");
        s1.onPushSent(1000L);
        s1.onGuestReport(true, 1500L);
        OrientationLockSyncState.Decision repush = s1.onGuestReport(false, 2000L);
        assertTrue(repush.shouldPush && repush.pushLocked, "#5496 unsolicited unlock in boot window re-pushes lock");

        OrientationLockSyncState s2 = new OrientationLockSyncState(false, true);
        s2.onHomeReady(true, 1000L);
        s2.onPushSent(1000L);
        s2.onGuestReport(true, 1500L);
        s2.onUserPress();
        OrientationLockSyncState.Decision userUnlock = s2.onGuestReport(false, 2500L);
        assertTrue(!userUnlock.shouldPush && !s2.effectiveLocked(), "#5496 unlock after onUserPress accepted");

        // #5535: SileoBootstrap.moveEntryInto recursively merges nested directories.
        Path mergeTmp = Files.createTempDirectory("ipabox-sileo-merge-");
        try {
            Path src = mergeTmp.resolve("src");
            Path dst = mergeTmp.resolve("dst");
            Files.createDirectories(src.resolve("sub/deep"));
            Files.createDirectories(dst.resolve("sub/deep"));
            Files.writeString(src.resolve("a.txt"), "from-src");
            Files.writeString(src.resolve("sub/deep/new.txt"), "nested-src");
            Files.writeString(dst.resolve("keep.txt"), "from-dst");
            Files.writeString(dst.resolve("sub/deep/existing.txt"), "nested-dst");
            SileoBootstrap.moveEntryInto(src, dst);
            assertEq("from-src", Files.readString(dst.resolve("a.txt")), "#5535 moved top-level file");
            assertEq("nested-src", Files.readString(dst.resolve("sub/deep/new.txt")), "#5535 merged nested file");
            assertEq("from-dst", Files.readString(dst.resolve("keep.txt")), "#5535 kept existing top-level file");
            assertEq("nested-dst", Files.readString(dst.resolve("sub/deep/existing.txt")), "#5535 kept existing nested file");
            assertTrue(!Files.exists(src), "#5535 source directory removed after merge");
        } finally {
            deleteRec(mergeTmp);
        }
    }

    private static void testUpstream39168d720Sync() throws Exception {
        // #5525: AudioReconnectPolicy backs off after FAST_ATTEMPTS and rate-limits logs.
        AudioReconnectPolicy rp = new AudioReconnectPolicy();
        assertEq(AudioReconnectPolicy.LogLevel.FULL, rp.recordFailure(), "#5525 first failure logs full");
        for (int i = 1; i < AudioReconnectPolicy.LOG_EVERY_FAILURES; i++) {
            assertEq(AudioReconnectPolicy.LogLevel.NONE, rp.recordFailure(), "#5525 repeated failure suppressed");
        }
        assertEq(AudioReconnectPolicy.LogLevel.SUMMARY, rp.recordFailure(), "#5525 20th failure logs summary");
        assertTrue(AudioReconnectPolicy.delayForAttempt(0) < AudioReconnectPolicy.IDLE_DELAY_MS,
                "#5525 fast retry delay < idle delay");
        assertEq(AudioReconnectPolicy.IDLE_DELAY_MS,
                AudioReconnectPolicy.delayForAttempt(AudioReconnectPolicy.FAST_ATTEMPTS),
                "#5525 idle delay after FAST_ATTEMPTS");
        rp.onSessionReady();
        assertEq(0, rp.failureCount(), "#5525 session ready resets failure count");
        assertEq(AudioReconnectPolicy.LogLevel.FULL, rp.recordFailure(), "#5525 post-reset failure logs full");

        // #5879: DaemonClient.parseHttpResponse enforces strict HTTP/1.1 framing.
        byte[] validChunked = ("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "5;ext=1\r\nhello\r\n0\r\nX-Trailer: ok\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        DaemonClient.HttpResponse ok = DaemonClient.parseHttpResponse(validChunked);
        assertEq(200, ok.status, "#5879 valid chunked status");
        assertEq("hello", new String(ok.body, StandardCharsets.UTF_8), "#5879 valid chunked body");

        String[] badHttp = {
            "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nContent-Length: 3\r\n\r\nab",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked;ext=1\r\n\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\nhi\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nhi\r\n0\r\n",
        };
        for (String raw : badHttp) {
            boolean threw = false;
            try {
                DaemonClient.parseHttpResponse(raw.getBytes(StandardCharsets.ISO_8859_1));
            } catch (IOException expected) {
                threw = true;
            }
            assertTrue(threw, "#5879 rejects malformed HTTP: " + raw.replace("\r", "\\r").replace("\n", "\\n"));
        }

        // #5502: IpaPayload.check rejects non-arm64 and App Store encrypted Mach-O executables.
        Path ipaTmp = Files.createTempDirectory("ipabox-ipa-check-");
        try {
            Path app = ipaTmp.resolve("Payload/Demo.app");
            Files.createDirectories(app);
            String plist = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<plist version=\"1.0\"><dict>"
                    + "<key>CFBundleIdentifier</key><string>com.example.demo</string>"
                    + "<key>CFBundleExecutable</key><string>Demo</string>"
                    + "</dict></plist>";
            Files.writeString(app.resolve("Info.plist"), plist);
            Path exe = app.resolve("Demo");

            // Valid arm64 Mach-O (0 load commands).
            ByteBuffer arm64 = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
            arm64.putInt(0xFEEDFACF).putInt(0x0100000C);
            Files.write(exe, arm64.array());
            assertEq(null, IpaPayload.check(ipaTmp.toFile()), "#5502 accepts valid arm64 Mach-O");

            // Wrong CPU type (x86_64).
            ByteBuffer x86 = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN);
            x86.putInt(0xFEEDFACF).putInt(0x01000007);
            Files.write(exe, x86.array());
            assertEq(IpaPayload.NO_ARM64, IpaPayload.check(ipaTmp.toFile()), "#5502 rejects non-arm64 Mach-O");

            // Encrypted arm64 Mach-O (LC_ENCRYPTION_INFO_64 with cryptid=1).
            ByteBuffer enc = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
            enc.putInt(0xFEEDFACF).putInt(0x0100000C).putInt(0).putInt(2).putInt(1).putInt(24).putInt(0).putInt(0);
            enc.putInt(0x2C).putInt(24).putInt(0).putInt(0).putInt(1).putInt(0);
            Files.write(exe, enc.array());
            assertEq(IpaPayload.ENCRYPTED, IpaPayload.check(ipaTmp.toFile()), "#5502 rejects encrypted Mach-O");
        } finally {
            deleteRec(ipaTmp);
        }

        // #5311: BundleAssets flushes written files when stampFile != null.
        Path baTmp = Files.createTempDirectory("ipabox-ba-flush-");
        BundleAssets.Flush prevFlush = BundleAssets.flush;
        int[] flushes = {0};
        try {
            Path zipPath = baTmp.resolve("test.zip");
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipPath))) {
                zos.putNextEntry(new java.util.zip.ZipEntry("assets/b/file.bin"));
                zos.write(new byte[]{1, 2, 3, 4});
                zos.closeEntry();
            }
            BundleAssets.flush = out -> {
                out.getFD().sync();
                flushes[0]++;
            };
            BundleAssets.install(zipPath.toFile(), "assets/b/", baTmp.resolve("out1").toFile(), false,
                    (f, m) -> { }, null);
            assertEq(0, flushes[0], "#5311 no flush without stamp");
            BundleAssets.install(zipPath.toFile(), "assets/b/", baTmp.resolve("out2").toFile(), false,
                    (f, m) -> { }, baTmp.resolve("stamp").toFile());
            assertEq(1, flushes[0], "#5311 flushes with stamp");
        } finally {
            BundleAssets.flush = prevFlush;
            deleteRec(baTmp);
        }
    }

    private static String readSingleZipEntry(byte[] zipBytes, String expectedName) throws IOException {
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(
                new java.io.ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry entry = zis.getNextEntry();
            assertTrue(entry != null, "zip entry exists");
            assertEq(expectedName, entry.getName(), "zip entry name");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = zis.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        }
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
