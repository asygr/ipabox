// SPDX-License-Identifier: GPL-3.0-or-later

import dev.ipabox.app.IpaPayload;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public final class TestIpaPayloadEncryption {
    public static void main(String[] args) throws Exception {
        File staging = Files.createTempDirectory("ipabox-enc-test").toFile();
        try {
            File app = new File(staging, "Payload/Demo.app");
            File encExt = new File(app, "PlugIns/EncryptedWidget.appex");
            File decExt = new File(app, "PlugIns/DecryptedShare.appex");
            File fatEncExt = new File(app, "Extensions/FatEncrypted.appex");
            encExt.mkdirs();
            decExt.mkdirs();
            fatEncExt.mkdirs();

            writeXmlInfoPlist(new File(encExt, "Info.plist"), "EncryptedWidget");
            writeXmlInfoPlist(new File(decExt, "Info.plist"), "DecryptedShare");
            writeXmlInfoPlist(new File(fatEncExt, "Info.plist"), "FatEncrypted");

            Files.write(new File(encExt, "EncryptedWidget").toPath(), buildThinArm64MachO(1));
            Files.write(new File(decExt, "DecryptedShare").toPath(), buildThinArm64MachO(0));
            Files.write(new File(fatEncExt, "FatEncrypted").toPath(), buildFatArm64MachO(1));

            assertTrue(IpaPayload.isEncryptedMachO(new File(encExt, "EncryptedWidget")), "thin cryptid=1");
            assertTrue(!IpaPayload.isEncryptedMachO(new File(decExt, "DecryptedShare")), "thin cryptid=0");
            assertTrue(IpaPayload.isEncryptedMachO(new File(fatEncExt, "FatEncrypted")), "fat cryptid=1");

            List<File> found = IpaPayload.encryptedExtensions(staging);
            assertTrue(found.size() == 2, "expected 2 encrypted extensions, got " + found.size());
            assertTrue("EncryptedWidget.appex".equals(found.get(0).getName()), "first encrypted ext name");
            assertTrue("FatEncrypted.appex".equals(found.get(1).getName()), "second encrypted ext name");

            System.out.println("PASS: TestIpaPayloadEncryption (thin & fat Mach-O cryptid detection)");
        } finally {
            deleteTree(staging);
        }
    }

    private static void writeXmlInfoPlist(File out, String exe) throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<plist version=\"1.0\"><dict>"
                + "<key>CFBundleIdentifier</key><string>com.demo." + exe + "</string>"
                + "<key>CFBundleExecutable</key><string>" + exe + "</string>"
                + "</dict></plist>";
        Files.write(out.toPath(), xml.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] buildThinArm64MachO(int cryptId) {
        ByteBuffer b = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0xfeedfacf); // MH_MAGIC_64
        b.putInt(0x0100000c); // CPU_TYPE_ARM64
        b.putInt(0);          // cpusubtype
        b.putInt(2);          // MH_EXECUTE
        b.putInt(1);          // ncmds = 1
        b.putInt(24);         // sizeofcmds = 24
        b.putInt(0);          // flags
        b.putInt(0);          // reserved
        // LC_ENCRYPTION_INFO_64 (0x2c), cmdsize = 24
        b.putInt(0x2c);
        b.putInt(24);
        b.putInt(4096);       // cryptoff
        b.putInt(16384);      // cryptsize
        b.putInt(cryptId);    // cryptid
        b.putInt(0);          // pad
        return b.array();
    }

    private static byte[] buildFatArm64MachO(int cryptId) {
        byte[] slice = buildThinArm64MachO(cryptId);
        int sliceOffset = 64;
        ByteBuffer fat = ByteBuffer.allocate(sliceOffset + slice.length).order(ByteOrder.BIG_ENDIAN);
        fat.putInt(0xcafebabe); // FAT_MAGIC
        fat.putInt(1);          // nfat_arch = 1
        fat.putInt(0x0100000c); // CPU_TYPE_ARM64
        fat.putInt(0);          // cpusubtype
        fat.putInt(sliceOffset);
        fat.putInt(slice.length);
        fat.putInt(14);         // align
        fat.position(sliceOffset);
        fat.put(slice);
        return fat.array();
    }

    private static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        f.delete();
    }

    private static void assertTrue(boolean cond, String label) {
        if (!cond) throw new AssertionError(label + ": expected true");
    }
}
