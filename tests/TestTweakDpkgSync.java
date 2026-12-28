// SPDX-License-Identifier: GPL-3.0-or-later

import dev.ipabox.app.TweakDpkgSync;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class TestTweakDpkgSync {
    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("ipabox-tweak-sync-test").toFile();
        try {
            testGuestSymlinkResolution(tmp);
            testRootHideBrokenSymlinkHealing(tmp);
            testBidirectionalDpkgSyncAndSyntheticDeb(tmp);
            System.out.println("PASS: TestTweakDpkgSync (RootHide/Rootless symlink healing, Irisin dpkg status sync & synthetic .deb)");
        } finally {
            deleteTree(tmp);
        }
    }

    private static void testGuestSymlinkResolution(File tmp) throws Exception {
        File guestRoot = new File(tmp, "rootless-guest");
        File prebootTarget = new File(guestRoot, "private/preboot/ABCD1234/procursus");
        prebootTarget.mkdirs();
        File privateVar = new File(guestRoot, "private/var");
        privateVar.mkdirs();
        try {
            Files.createSymbolicLink(
                    new File(privateVar, "jb").toPath(),
                    Paths.get("/private/preboot/ABCD1234/procursus"));
            File resolved = TweakDpkgSync.resolveInGuest(guestRoot, "/var/jb");
            assertEq(prebootTarget.getCanonicalPath(), resolved.getCanonicalPath(), "guest /var/jb -> /private/preboot symlink");
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException winNoPriv) {
            // Windows without Developer Mode symlink privilege: still test non-symlink /var -> /private/var fallback.
            File plainJb = new File(privateVar, "jb-plain");
            plainJb.mkdirs();
            File resolved = TweakDpkgSync.resolveInGuest(guestRoot, "/var/jb-plain");
            assertEq(plainJb.getCanonicalPath(), resolved.getCanonicalPath(), "guest /var -> /private/var fallback");
        }
    }

    private static void testRootHideBrokenSymlinkHealing(File tmp) throws Exception {
        File guestRoot = new File(tmp, "roothide-guest");
        File jb = new File(guestRoot, "private/var/containers/Bundle/Application/.jbroot-000114514191980C");
        File vrootOrphan = new File(jb, "var/jb/usr/lib/TweakInject");
        vrootOrphan.mkdirs();
        Files.write(new File(vrootOrphan, "WeChatHelper.dylib").toPath(), new byte[] {1, 2, 3, 4});
        Files.write(new File(vrootOrphan, "WeChatHelper.plist").toPath(), "{ Filter = {}; }".getBytes(StandardCharsets.UTF_8));

        File dynParent = new File(jb, "Library/MobileSubstrate");
        dynParent.mkdirs();
        boolean symlinksSupported = true;
        try {
            Files.createSymbolicLink(new File(jb, ".jbroot").toPath(), Paths.get("."));
            Files.createSymbolicLink(
                    new File(dynParent, "DynamicLibraries").toPath(),
                    Paths.get("/var/jb/usr/lib/TweakInject"));
        } catch (UnsupportedOperationException | java.nio.file.FileSystemException e) {
            symlinksSupported = false;
            File dynDir = new File(dynParent, "DynamicLibraries");
            dynDir.mkdirs();
            Files.write(new File(dynDir, "FromIrisin.dylib").toPath(), new byte[] {9, 8, 7});
        }

        TweakDpkgSync.healAndNormalizeLayout(guestRoot, jb, true);

        File rescued = new File(jb, "usr/lib/TweakInject/WeChatHelper.dylib");
        assertTrue(rescued.isFile(), "rescued WeChatHelper.dylib from vroot var/jb orphan");
        if (symlinksSupported) {
            String linkTarget = Files.readSymbolicLink(new File(dynParent, "DynamicLibraries").toPath())
                    .toString().replace('\\', '/');
            assertEq(TweakDpkgSync.REL_DYNLIBS_TO_TWEAKINJECT, linkTarget, "portable relative DynamicLibraries symlink");
            assertTrue(Files.exists(new File(jb, "usr/lib/TweakInject/.jbroot").toPath(), LinkOption.NOFOLLOW_LINKS),
                    "RootHide .jbroot link inside TweakInject");
        } else {
            assertTrue(new File(jb, "usr/lib/TweakInject/FromIrisin.dylib").isFile(),
                    "migrated FromIrisin.dylib from DynamicLibraries directory");
        }
    }

    private static void testBidirectionalDpkgSyncAndSyntheticDeb(File tmp) throws Exception {
        File guestRoot = new File(tmp, "sync-guest");
        File jb = new File(guestRoot, "private/var/containers/Bundle/Application/.jbroot-000114514191980C");
        File ti = new File(jb, "usr/lib/TweakInject");
        ti.mkdirs();

        // 1. Simulate firmware + a tweak installed inside Irisin (into /Library/MobileSubstrate/DynamicLibraries)
        File dpkgDir = new File(jb, "Library/dpkg");
        File infoDir = new File(dpkgDir, "info");
        infoDir.mkdirs();
        String initialStatus = "Package: firmware\n"
                + "Essential: yes\n"
                + "Status: install ok installed\n"
                + "Version: 27.2.1\n\n"
                + "Package: com.opa334.choicy\n"
                + "Name: Choicy\n"
                + "Status: install ok installed\n"
                + "Architecture: iphoneos-arm64e\n"
                + "Version: 1.5.1\n"
                + "Description: Advanced Tweak Configuration\n\n";
        Files.write(new File(dpkgDir, "status").toPath(), initialStatus.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(infoDir, "com.opa334.choicy.list").toPath(),
                "/.\n/Library\n/Library/MobileSubstrate\n/Library/MobileSubstrate/DynamicLibraries\n/Library/MobileSubstrate/DynamicLibraries/Choicy.dylib\n/Library/MobileSubstrate/DynamicLibraries/Choicy.plist\n"
                        .getBytes(StandardCharsets.UTF_8));
        Files.write(new File(ti, "Choicy.dylib").toPath(), new byte[] {10, 20, 30});

        Set<String> core = new HashSet<>(Arrays.asList("tweakinject.dylib", "tweakloader.dylib", "libellekit.dylib"));
        TweakDpkgSync.DpkgSnapshot snap1 = TweakDpkgSync.readDpkgSnapshot(guestRoot, jb, true, core);
        assertTrue(snap1.hasStatusFile, "hasStatusFile");
        TweakDpkgSync.DpkgPackageMeta choicy = snap1.byTweakId.get("Choicy");
        assertTrue(choicy != null, "Irisin-installed Choicy discovered");
        assertEq("com.opa334.choicy", choicy.packageId, "Choicy packageId");
        assertEq("Choicy", choicy.displayName, "Choicy displayName");
        assertEq("1.5.1", choicy.version, "Choicy version");

        // 2. Simulate importing a standalone .dylib in TweakManager -> registered for Irisin
        String localPkg = TweakDpkgSync.localPackageId("MyCustom_Plugin");
        assertEq("local.ipabox.tweak.mycustom-plugin", localPkg, "localPackageId slug");
        TweakDpkgSync.upsertOfflineDpkgRecord(
                jb, true, localPkg, "MyCustom_Plugin", "1.0.0", "iphoneos-arm64e",
                "IpaBox", "Custom imported dylib",
                Collections.singletonList("/usr/lib/TweakInject/MyCustom_Plugin.dylib"));
        Files.write(new File(ti, "MyCustom_Plugin.dylib").toPath(), new byte[] {55, 66});

        TweakDpkgSync.DpkgSnapshot snap2 = TweakDpkgSync.readDpkgSnapshot(guestRoot, jb, true, core);
        assertTrue(snap2.installedPackages.containsKey("firmware"), "firmware record preserved");
        assertTrue(snap2.installedPackages.containsKey("com.opa334.choicy"), "Choicy record preserved");
        assertTrue(snap2.byTweakId.containsKey("MyCustom_Plugin"), "TweakManager-imported plugin visible in dpkg status");

        // 3. Simulate deleting MyCustom_Plugin in TweakManager -> removed from Irisin dpkg status
        TweakDpkgSync.removeOfflineDpkgRecord(jb, localPkg);
        TweakDpkgSync.DpkgSnapshot snap3 = TweakDpkgSync.readDpkgSnapshot(guestRoot, jb, true, core);
        assertTrue(!snap3.installedPackages.containsKey(localPkg), "deleted plugin removed from dpkg status");
        assertTrue(snap3.installedPackages.containsKey("com.opa334.choicy"), "other packages intact");

        // 4. Verify synthetic .deb binary structure
        byte[] deb = TweakDpkgSync.buildSyntheticDeb("DemoDylib", new byte[] {1, 2, 3, 4}, "<plist/>".getBytes(StandardCharsets.UTF_8), true);
        String magic = new String(deb, 0, 8, StandardCharsets.US_ASCII);
        assertEq("!<arch>\n", magic, "Unix ar magic");
        String bodyAscii = new String(deb, StandardCharsets.ISO_8859_1);
        assertTrue(bodyAscii.contains("debian-binary"), "ar contains debian-binary");
        assertTrue(bodyAscii.contains("control.tar.gz"), "ar contains control.tar.gz");
        assertTrue(bodyAscii.contains("data.tar.gz"), "ar contains data.tar.gz");
    }

    private static void deleteTree(File f) {
        if (!Files.isSymbolicLink(f.toPath())) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteTree(c);
        }
        f.delete();
    }

    private static void assertEq(String expected, String actual, String label) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(label + ": expected '" + expected + "', got '" + actual + "'");
        }
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError(label + ": expected true");
    }
}
